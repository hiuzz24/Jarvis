package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Optional MCP backends behind the existing NEXA tool contracts and dispatcher permission checks. */
final class McpWebTools implements AutoCloseable {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private final McpConfiguration config;
    private final ManagedBrowser legacyBrowser;
    private final PublicWebSearch legacySearch;
    private final PublicWebSearch.DnsResolver dns;
    private final Map<String, ObjectNode> pages = new LinkedHashMap<>();
    private McpStdioClient playwright;
    private McpStdioClient fetch;
    private PublicBrowserProxy proxy;
    private java.nio.file.Path browserGuardConfig;
    private String selected;

    McpWebTools(ManagedBrowser legacyBrowser, PublicWebSearch legacySearch) {
        this(McpConfiguration.load(), legacyBrowser, legacySearch);
    }

    McpWebTools(McpConfiguration config, ManagedBrowser legacyBrowser, PublicWebSearch legacySearch) {
        this(config, legacyBrowser, legacySearch, java.net.InetAddress::getAllByName);
    }

    McpWebTools(McpConfiguration config, ManagedBrowser legacyBrowser, PublicWebSearch legacySearch, PublicWebSearch.DnsResolver dns) {
        this.dns = dns;
        this.config = config;
        this.legacyBrowser = legacyBrowser;
        this.legacySearch = legacySearch;
    }

    synchronized JsonNode open(String url, boolean newTab, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if (!config.enabled("playwright") || legacyMediaRoute(url) || config.server("playwright").command().contains("--headless")) return legacyBrowser.open(url, newTab);
        PublicWebSearch.validatePublicHttps(URI.create(url), dns);
        String id = newTab || selected == null ? UUID.randomUUID().toString() : selected;
        if (!pages.containsKey(id) && pages.size() >= 4) throw new ToolFailure(Error.TAB_LIMIT);
        String code = "async (page) => { const c=page.context(); let p=c.pages().find(p=>p.__nexaManagedId===" + quote(id)
                + "); if(!p){ p=c.pages().find(p=>!p.__nexaManagedId && p.url()==='about:blank') || await c.newPage(); p.__nexaManagedId="
                + quote(id) + "; } const response=await p.goto(" + quote(url)
                + ",{waitUntil:'domcontentloaded',timeout:14000}); if(!response) throw new Error('NO_RESPONSE');"
                + " return {url:p.url(),title:await p.title(),status:response.status()}; }";
        JsonNode observed = run(code, permit);
        if (!ToolCatalog.https(observed.path("url").asText()) || !observed.path("status").isInt()) {
            invalidateBrowser();
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        ObjectNode metadata = JSON.createObjectNode().put("tabId", id)
                .put("url", observed.path("url").asText()).put("title", observed.path("title").asText());
        pages.put(id, metadata);
        selected = id;
        return publicMetadata(metadata).put("status", observed.path("status").asInt());
    }

    synchronized JsonNode searchBrowser(String query, BooleanSupplier permit) throws Exception {
        JsonNode result=open("https://www.google.com/search?q="+URLEncoder.encode(query,StandardCharsets.UTF_8),true,permit);
        String path=URI.create(result.path("url").asText()).getPath();
        if(path.startsWith("/sorry")||path.contains("recaptcha"))throw new ToolFailure(Error.CONTENT_NOT_READY);
        return result;
    }

    synchronized JsonNode search(String query, int limit, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if (!config.enabled("playwright")) return legacySearch.search(query, limit, permit);
        if (query == null || query.isBlank() || query.length() > 160 || limit < 1 || limit > 5
                || ToolCatalog.containsTypeCredential(query) || query.chars().anyMatch(Character::isISOControl)) {
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        String normalized = query.strip();
        boolean bing = "bing".equals(config.searchEngine());
        String url = (bing ? "https://www.bing.com/search?q=" : "https://html.duckduckgo.com/html/?q=")
                + URLEncoder.encode(normalized, StandardCharsets.UTF_8);
        PublicWebSearch.validatePublicHttps(URI.create(url), dns);
        // Selectors and code are fixed by the host. Model input is only a JSON-quoted query URL.
        String selector = bing ? "li.b_algo" : ".result";
        String link = bing ? "h2 a" : ".result__a";
        String snippet = bing ? ".b_caption p" : ".result__snippet";
        String code = "async(page)=>{const p=await page.context().newPage(); try { const r=await p.goto(" + quote(url)
                + ",{waitUntil:'domcontentloaded',timeout:14000}); if(!r || !r.ok())throw new Error('SEARCH_FAILED');"
                + " const items=await p.locator(" + quote(selector) + ").evaluateAll((nodes,args)=>nodes.slice(0,10).map(n=>({"
                + "url:n.querySelector(args.link)?.href||'',title:n.querySelector(args.link)?.textContent||'',"
                + "snippet:n.querySelector(args.snippet)?.textContent||''})),{link:" + quote(link) + ",snippet:" + quote(snippet) + "});"
                + " return {items,status:r.status(),challenge:await p.locator('#b_captcha,.b_captcha,.anomaly-modal__modal,.anomaly-modal__mask').count()>0};"
                + " } finally {await p.close();}}";
        JsonNode observation = run(code, permit);
        if (observation.path("challenge").asBoolean(false) || observation.path("status").asInt() == 202) {
            throw new ToolFailure(Error.CONTENT_NOT_READY);
        }
        JsonNode results = observation.path("items");
        if (!results.isArray()) throw new ToolFailure(Error.NAVIGATION_FAILED);
        List<PublicWebSearch.RawItem> items = new ArrayList<>();
        for (JsonNode item : results) {
            String resultUrl = item.path("url").asText();
            // DuckDuckGo sometimes wraps public links in a redirect URL.
            items.add(new PublicWebSearch.RawItem(searchDestination(resultUrl),
                    item.path("title").asText(), item.path("snippet").asText()));
        }
        return legacySearch.buildBoundedOutput(normalized, "playwright_mcp", items, limit);
    }

    synchronized JsonNode read(String id, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        String target = id == null ? selected : id;
        if (!pages.containsKey(target)) {
            if (!config.enabled("fetch")) return legacyBrowser.read(id);
            String url = legacyBrowser.publicPageUrl(id);
            // Keep dynamic player/search state on the actual owned browser tab.
            if (legacyMediaRoute(url)) return legacyBrowser.read(id);
            JsonNode metadata = legacyBrowser.read(id);
            return withFetchedText((ObjectNode) metadata.deepCopy(), url, permit);
        }
        ObjectNode saved = pages.get(target);
        JsonNode observed = run(targetCode(target, "return {url:p.url(),title:await p.title()};"), permit);
        String url = observed.path("url").asText();
        if (!ToolCatalog.https(url)) throw new ToolFailure(Error.URL_BLOCKED);
        saved.put("url", url).put("title", observed.path("title").asText());
        ObjectNode result = publicMetadata(saved);
        if (config.enabled("fetch")) return withFetchedText(result, url, permit);
        String expression = "const text=await p.evaluate(" + quote(ManagedBrowser.READ_TEXT_SCRIPT) + ",751);return {text};";
        String text = run(targetCode(target, expression), permit).path("text").asText();
        return withText(result, text);
    }

    private ObjectNode withFetchedText(ObjectNode metadata, String url, BooleanSupplier permit) throws Exception {
        PublicWebSearch.validatePublicHttps(URI.create(url), dns);
        if (fetch == null) fetch = new McpStdioClient(withNetworkGuard("fetch"));
        ObjectNode args = JSON.createObjectNode().put("url", url).put("max_length", 751).put("start_index", 0).put("raw", false);
        return withText(metadata, McpStdioClient.text(fetch.call("fetch", args, permit)));
    }

    synchronized JsonNode list(BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        ObjectNode result = (ObjectNode) legacyBrowser.list();
        var tabs = (com.fasterxml.jackson.databind.node.ArrayNode) result.path("tabs");
        if (playwright != null && !pages.isEmpty()) {
            JsonNode live = run("async(page)=>Promise.all(page.context().pages().filter(p=>p.__nexaManagedId).map(async p=>({tabId:p.__nexaManagedId,url:p.url(),title:await p.title()})))", permit);
            Set<String> seen = new HashSet<>();
            for (JsonNode item : live) {
                String id = item.path("tabId").asText();
                if (pages.containsKey(id)) { pages.put(id, (ObjectNode) item.deepCopy()); seen.add(id); }
            }
            pages.keySet().retainAll(seen);
            if (!pages.containsKey(selected)) selected = pages.isEmpty() ? null : pages.keySet().iterator().next();
        }
        pages.values().forEach(p -> tabs.add(publicMetadata(p)));
        return result;
    }

    synchronized JsonNode closeTab(String id, BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!pages.containsKey(id)) return legacyBrowser.closeTab(id);
        run(targetCode(id, "await p.close();return {closed:true};"), permit);
        pages.remove(id);
        if (id.equals(selected)) selected = pages.isEmpty() ? null : pages.keySet().iterator().next();
        return JSON.createObjectNode().put("closed", true);
    }

    private JsonNode run(String code, BooleanSupplier permit) {
        try {
            if (playwright == null) playwright = new McpStdioClient(withNetworkGuard("playwright"));
            JsonNode reply = playwright.call("browser_run_code_unsafe", JSON.createObjectNode().put("code", code), permit);
            String text = McpStdioClient.text(reply);
            int marker = text.indexOf("### Result\n");
            if (marker < 0) throw new IOException("Missing MCP result");
            String body = text.substring(marker + "### Result\n".length());
            int next = body.indexOf("\n### ");
            if (next >= 0) body = body.substring(0, next);
            JsonNode result = JSON.readTree(body.strip());
            if (result == null) throw new IOException();
            return result;
        } catch (ToolFailure failed) {
            invalidateBrowser();
            throw failed;
        } catch (Exception failed) {
            invalidateBrowser();
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
    }

    private McpConfiguration.Server withNetworkGuard(String name) throws IOException {
        if (proxy == null) proxy = new PublicBrowserProxy();
        McpConfiguration.Server server = config.server(name);
        List<String> command = new ArrayList<>(server.command());
        if ("playwright".equals(name)) {
            // Managed web navigation never implicitly grants file downloads, including redirects.
            // A separate download workflow must bind an explicit destination and approval first.
            if (command.stream().anyMatch(arg -> arg.equals("--config") || arg.startsWith("--config=")))
                throw new IOException("Custom MCP browser config cannot bypass download guard");
            if (browserGuardConfig == null) {
                browserGuardConfig = java.nio.file.Files.createTempFile(server.directory(), "nexa-download-guard-", ".json");
                java.nio.file.Files.writeString(browserGuardConfig,
                        "{\"browser\":{\"contextOptions\":{\"acceptDownloads\":false}}}", StandardCharsets.UTF_8);
            }
            command.addAll(List.of("--config", browserGuardConfig.toString()));
            command.addAll(List.of("--isolated", "--block-service-workers", "--proxy-server", proxy.url(), "--proxy-bypass", "<-loopback>"));
        } else command.addAll(List.of("--proxy-url", proxy.url()));
        return new McpConfiguration.Server(command, server.directory(), server.environment());
    }

    private static String targetCode(String id, String body) {
        return "async(page)=>{const p=page.context().pages().find(p=>p.__nexaManagedId===" + quote(id)
                + ");if(!p)throw new Error('TAB_NOT_FOUND');" + body + "}";
    }

    static String searchDestination(String url) {
        String plain = PublicWebSearch.unwrapSearchRedirect(url);
        try {
            URI uri = URI.create(plain);
            String host = uri.getHost();
            if (host != null && (host.equalsIgnoreCase("bing.com") || host.toLowerCase(Locale.ROOT).endsWith(".bing.com"))
                    && "/ck/a".equals(uri.getPath()) && uri.getRawQuery() != null) {
                for (String pair : uri.getRawQuery().split("&")) {
                    if (!pair.startsWith("u=")) continue;
                    String value = java.net.URLDecoder.decode(pair.substring(2), StandardCharsets.UTF_8);
                    return value.startsWith("a1")
                            ? new String(Base64.getUrlDecoder().decode(value.substring(2)), StandardCharsets.UTF_8) : value;
                }
            }
        } catch (IllegalArgumentException invalid) { return ""; }
        return plain;
    }

    static boolean legacyMediaRoute(String url) {
        try {
            String host = URI.create(url).getHost();
            return host != null && (host.equalsIgnoreCase("youtube.com") || host.toLowerCase(Locale.ROOT).endsWith(".youtube.com")
                    || host.equalsIgnoreCase("youtu.be"));
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static String quote(String value) {
        try { return JSON.writeValueAsString(value); }
        catch (IOException invalid) { throw new ToolFailure(Error.INVALID_ARGUMENTS); }
    }

    private static ObjectNode publicMetadata(ObjectNode raw) {
        String url = PublicWebSearch.cleanPublicUrl(raw.path("url").asText());
        if (url == null) throw new ToolFailure(Error.URL_BLOCKED);
        URI uri = URI.create(url);
        String safeUrl = "https://" + uri.getHost() + (uri.getRawPath() == null ? "" : uri.getRawPath());
        return JSON.createObjectNode().put("tabId", raw.path("tabId").asText())
                .put("url", PublicWebSearch.sanitizeText(safeUrl, 260))
                .put("title", PublicWebSearch.sanitizeText(raw.path("title").asText(), 100));
    }

    private static ObjectNode withText(ObjectNode metadata, String text) {
        boolean sensitive = ToolCatalog.sensitive(text);
        return metadata.put("text", sensitive ? "" : PublicWebSearch.sanitizeText(text, 750))
                .put("truncated", sensitive || text.codePointCount(0, text.length()) > 750);
    }

    private void invalidateBrowser() {
        pages.clear();
        selected = null;
        if (playwright != null) playwright.close();
        playwright = null;
        if (browserGuardConfig != null) {
            try { java.nio.file.Files.deleteIfExists(browserGuardConfig); } catch (IOException ignored) { /* retain exact task-owned config for later cleanup */ }
            browserGuardConfig = null;
        }
    }

    @Override public synchronized void close() {
        invalidateBrowser();
        if (fetch != null) fetch.close();
        fetch = null;
        if (proxy != null) proxy.close();
        proxy = null;
    }
}
