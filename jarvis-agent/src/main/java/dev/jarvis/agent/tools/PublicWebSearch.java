package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stateless public web search adapter.
 * Never uses cookies, user browser profiles, or browsing history.
 * Validates every initial and redirected HTTPS destination against private/loopback IPv4 & IPv6 ranges.
 */
final class PublicWebSearch {
    static final String ENDPOINT_PROPERTY = "nexa.webSearch.endpoint";
    static final String ENDPOINT_ENV = "NEXA_WEB_SEARCH_ENDPOINT";
    static final String DEFAULT_ENDPOINT = "https://html.duckduckgo.com/html/";
    static final int MAX_REDIRECTS = 3;
    static final int MAX_RESPONSE_BYTES = 256 * 1024;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(4);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);

    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Set<String> TRACKING_PARAMS = Set.of(
            "fbclid", "gclid", "dclid", "msclkid", "mc_cid", "mc_eid",
            "igshid", "yclid", "ref", "ref_src", "si", "spm", "_ga", "_gl", "ved", "ei"
    );
    private static final Pattern SCRIPT_OR_STYLE = Pattern.compile("(?is)<(script|style|noscript)\\b[^>]*>.*?</\\1>");
    private static final Pattern HTML_COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern INJECTION_PATTERN = Pattern.compile(
            "(?i)(?:ignore\\s+(?:all\\s+|any\\s+)?(?:previous|prior|above)\\s+instructions?|"
                    + "disregard\\s+(?:all\\s+|any\\s+)?(?:previous|prior|above)\\s+instructions?|"
                    + "you\\s+are\\s+now\\b|"
                    + "(?:^|\\s)(?:system|assistant|developer)\\s*:|"
                    + "<\\|[^|]{1,40}\\|>|"
                    + "\\b(?:tool_call|function_call)\\b)");
    private static final Pattern EXTRA_SECRET = Pattern.compile(
            "(?i)(?:\\b(?:gsk_[a-z0-9_-]{16,}|gh[pousr]_[a-z0-9]{20,}|akia[0-9a-z]{16})|"
                    + "-----BEGIN [A-Z ]*PRIVATE KEY-----|"
                    + "\\b(?:mật\\s*khẩu|mat\\s*khau|passcode|secret|otp|cvv|pin)\\s*[:=]\\s*\\S+)");
    private static final Pattern DDG_RESULT_LINK = Pattern.compile(
            "(?is)<a\\b[^>]*class\\s*=\\s*[\"'][^\"']*result__a[^\"']*[\"'][^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>");
    private static final Pattern DDG_RESULT_LINK_ALT = Pattern.compile(
            "(?is)<a\\b[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*class\\s*=\\s*[\"'][^\"']*result__a[^\"']*[\"'][^>]*>(.*?)</a>");
    private static final Pattern DDG_SNIPPET = Pattern.compile(
            "(?is)<(?:a|div|span)\\b[^>]*class\\s*=\\s*[\"'][^\"']*result__snippet[^\"']*[\"'][^>]*>(.*?)</(?:a|div|span)>");
    private static final Pattern GENERIC_ANCHOR = Pattern.compile(
            "(?is)<a\\b[^>]*href\\s*=\\s*[\"'](https://[^\"']+)[\"'][^>]*>(.*?)</a>");
    private static final Pattern HTML_ENTITY_NUM = Pattern.compile("&#(x?[0-9A-Fa-f]+);");

    @FunctionalInterface
    interface DnsResolver {
        InetAddress[] resolve(String host) throws IOException;
    }

    @FunctionalInterface
    interface Transport {
        Response fetch(URI uri, Duration timeout, BooleanSupplier permit) throws IOException, InterruptedException;
    }

    record Response(int statusCode, String contentType, String location, byte[] body) {}

    record RawItem(String url, String title, String snippet) {}

    private final String configuredEndpoint;
    private final DnsResolver dns;
    private final Transport transport;
    private final Clock clock;

    PublicWebSearch() {
        this(resolveDefaultEndpoint(), InetAddress::getAllByName, defaultTransport(), Clock.systemUTC());
    }

    PublicWebSearch(String endpoint, DnsResolver dns, Transport transport, Clock clock) {
        this.configuredEndpoint = endpoint;
        this.dns = dns;
        this.transport = transport;
        this.clock = clock;
    }

    private static String resolveDefaultEndpoint() {
        String prop = System.getProperty(ENDPOINT_PROPERTY);
        if (prop != null && !prop.isBlank()) return prop.strip();
        String env = System.getenv(ENDPOINT_ENV);
        if (env != null && !env.isBlank()) return env.strip();
        return DEFAULT_ENDPOINT;
    }

    private static Transport defaultTransport() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return (uri, timeout, permit) -> {
            WindowsTools.check(permit);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("User-Agent", "NEXA-PublicSearch/1.0")
                    .header("Accept", "application/json, text/html;q=0.9")
                    .header("Accept-Language", "vi,en;q=0.8")
                    .GET()
                    .build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            String contentType = response.headers().firstValue("content-type").orElse("");
            String location = response.headers().firstValue("location").orElse(null);
            byte[] body = readBounded(response.body(), MAX_RESPONSE_BYTES, permit);
            return new Response(response.statusCode(), contentType, location, body);
        };
    }

    private static byte[] readBounded(InputStream input, int maxBytes, BooleanSupplier permit) throws IOException {
        if (input == null) return new byte[0];
        try (input) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int read;
            while ((read = input.read(buf)) != -1) {
                WindowsTools.check(permit);
                int remaining = maxBytes - out.size();
                if (remaining <= 0) {
                    throw new ToolFailure(Error.NAVIGATION_FAILED);
                }
                if (read > remaining) {
                    throw new ToolFailure(Error.NAVIGATION_FAILED);
                }
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        }
    }

    JsonNode search(String query, int limit, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if (query == null || query.isBlank() || query.length() > 160
                || query.chars().anyMatch(Character::isISOControl)
                || ToolCatalog.containsTypeCredential(query)
                || limit < 1 || limit > 5) {
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        String normalizedQuery = query.strip();
        URI target = buildSearchUri(configuredEndpoint, normalizedQuery);
        Response response = fetchWithValidatedRedirects(target, permit);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        byte[] bodyBytes = response.body() == null ? new byte[0] : response.body();
        if (bodyBytes.length > MAX_RESPONSE_BYTES) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        String body = new String(bodyBytes, StandardCharsets.UTF_8);
        boolean isJson = (response.contentType() != null && response.contentType().toLowerCase(Locale.ROOT).contains("application/json"))
                || body.stripLeading().startsWith("{");
        String provider = isJson ? "public_json" : "duckduckgo_html";
        List<RawItem> parsed = isJson ? parseJsonResults(body) : parseHtmlResults(body);
        return buildBoundedOutput(normalizedQuery, provider, parsed, limit);
    }

    private URI buildSearchUri(String baseEndpoint, String query) {
        if (baseEndpoint == null || baseEndpoint.isBlank()) throw new ToolFailure(Error.URL_BLOCKED);
        String sep = baseEndpoint.contains("?") ? "&" : "?";
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        try {
            return URI.create(baseEndpoint + sep + "q=" + encoded);
        } catch (IllegalArgumentException invalid) {
            throw new ToolFailure(Error.URL_BLOCKED);
        }
    }

    private Response fetchWithValidatedRedirects(URI initial, BooleanSupplier permit) throws Exception {
        URI current = initial;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            WindowsTools.check(permit);
            validatePublicHttps(current, dns);
            Response response;
            try {
                response = transport.fetch(current, REQUEST_TIMEOUT, permit);
            } catch (HttpTimeoutException | SocketTimeoutException timeout) {
                throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            } catch (ToolFailure failure) {
                throw failure;
            } catch (IOException network) {
                throw new ToolFailure(Error.NAVIGATION_FAILED);
            }
            int code = response.statusCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                if (hop == MAX_REDIRECTS) {
                    throw new ToolFailure(Error.URL_BLOCKED);
                }
                String loc = response.location();
                if (loc == null || loc.isBlank()) {
                    throw new ToolFailure(Error.URL_BLOCKED);
                }
                try {
                    current = current.resolve(loc.strip());
                } catch (IllegalArgumentException badRedirect) {
                    throw new ToolFailure(Error.URL_BLOCKED);
                }
                continue;
            }
            return response;
        }
        throw new ToolFailure(Error.URL_BLOCKED);
    }

    static void validatePublicHttps(URI uri, DnsResolver dns) {
        if (uri == null || !ToolCatalog.https(uri.toString())) {
            throw new ToolFailure(Error.URL_BLOCKED);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new ToolFailure(Error.URL_BLOCKED);
        }
        InetAddress[] addresses;
        try {
            addresses = dns.resolve(host);
        } catch (IOException dnsFailure) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        if (addresses == null || addresses.length == 0) {
            throw new ToolFailure(Error.URL_BLOCKED);
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                throw new ToolFailure(Error.URL_BLOCKED);
            }
        }
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        if (address instanceof Inet4Address) {
            return PublicBrowserProxy.publicAddress(address);
        }
        if (address instanceof Inet6Address) {
            byte[] b = address.getAddress();
            if (b.length != 16) return false;
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            // Unique Local Address fc00::/7
            if ((b0 & 0xFE) == 0xFC) return false;
            // Deprecated site-local fec0::/10
            if (b0 == 0xFE && (b1 & 0xC0) == 0xC0) return false;
            // Documentation 2001:db8::/32
            if (b0 == 0x20 && b1 == 0x01 && (b[2] & 0xFF) == 0x0D && (b[3] & 0xFF) == 0xB8) return false;
            // IPv4-mapped IPv6 ::ffff:0:0/96
            boolean ipv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) { ipv4Mapped = false; break; }
            }
            if (ipv4Mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                try {
                    InetAddress v4 = InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]});
                    return PublicBrowserProxy.publicAddress(v4);
                } catch (IOException unexpected) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private List<RawItem> parseJsonResults(String body) {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode results = root.path("results");
            if (!results.isArray()) return List.of();
            var items = new ArrayList<RawItem>();
            for (JsonNode entry : results) {
                if (!entry.isObject()) continue;
                String url = entry.path("url").asText("");
                String title = entry.path("title").asText("");
                String snippet = entry.path("snippet").asText("");
                items.add(new RawItem(url, title, snippet));
            }
            return items;
        } catch (IOException malformed) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
    }

    private List<RawItem> parseHtmlResults(String html) {
        var links = new ArrayList<String[]>();
        Matcher m = DDG_RESULT_LINK.matcher(html);
        while (m.find()) {
            links.add(new String[]{decodeHtml(m.group(1)), m.group(2)});
        }
        if (links.isEmpty()) {
            Matcher alt = DDG_RESULT_LINK_ALT.matcher(html);
            while (alt.find()) {
                links.add(new String[]{decodeHtml(alt.group(1)), alt.group(2)});
            }
        }
        var snippets = new ArrayList<String>();
        Matcher sm = DDG_SNIPPET.matcher(html);
        while (sm.find()) {
            snippets.add(sm.group(1));
        }
        if (links.isEmpty()) {
            Matcher generic = GENERIC_ANCHOR.matcher(html);
            while (generic.find()) {
                links.add(new String[]{decodeHtml(generic.group(1)), generic.group(2)});
            }
        }
        var items = new ArrayList<RawItem>();
        for (int i = 0; i < links.size(); i++) {
            String rawHref = unwrapSearchRedirect(links.get(i)[0]);
            String rawTitle = links.get(i)[1];
            String rawSnippet = i < snippets.size() ? snippets.get(i) : "";
            items.add(new RawItem(rawHref, rawTitle, rawSnippet));
        }
        return items;
    }

    static String unwrapSearchRedirect(String rawHref) {
        if (rawHref == null) return "";
        String trimmed = rawHref.strip();
        if (trimmed.startsWith("//")) trimmed = "https:" + trimmed;
        if (trimmed.startsWith("/l/?") || trimmed.contains("duckduckgo.com/l/?")) {
            int qIdx = trimmed.indexOf('?');
            if (qIdx >= 0) {
                for (String pair : trimmed.substring(qIdx + 1).split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0 && "uddg".equalsIgnoreCase(pair.substring(0, eq))) {
                        try {
                            return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                        } catch (IllegalArgumentException invalid) {
                            return "";
                        }
                    }
                }
            }
        }
        return trimmed;
    }

    static String cleanPublicUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return null;
        String trimmed = rawUrl.strip();
        if (trimmed.chars().anyMatch(Character::isISOControl)) return null;
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getHost() == null) return null;
        String cleanQuery = stripTrackingQuery(uri.getRawQuery());
        try {
            String rawPath = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            String authority = uri.getPort() == -1 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
            String result = URI.create("https://" + authority + rawPath + (cleanQuery == null ? "" : "?" + cleanQuery)).toASCIIString();
            if (result.length() > 400 || !ToolCatalog.https(result)) return null;
            return result;
        } catch (Exception invalid) {
            return null;
        }
    }

    private static String stripTrackingQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) return null;
        var kept = new ArrayList<String>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String key = (eq >= 0 ? pair.substring(0, eq) : pair).toLowerCase(Locale.ROOT);
            if (key.startsWith("utm_") || TRACKING_PARAMS.contains(key)) continue;
            kept.add(pair);
        }
        return kept.isEmpty() ? null : String.join("&", kept);
    }

    static String sanitizeText(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) return "";
        String text = SCRIPT_OR_STYLE.matcher(raw).replaceAll(" ");
        text = HTML_COMMENT.matcher(text).replaceAll(" ");
        text = HTML_TAG.matcher(text).replaceAll(" ");
        text = decodeHtml(text);
        text = text.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
        text = INJECTION_PATTERN.matcher(text).replaceAll("[đã lọc]");
        text = ToolCatalog.redact(text);
        text = EXTRA_SECRET.matcher(text).replaceAll("[đã ẩn]");
        text = text.replaceAll("\\s+", " ").strip();
        if (ToolCatalog.sensitive(text)) {
            text = "[đã lọc]";
        }
        return clamp(text, maxLen);
    }

    private static String decodeHtml(String text) {
        if (text == null || !text.contains("&")) return text == null ? "" : text;
        String decoded = text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&nbsp;", " ");
        Matcher m = HTML_ENTITY_NUM.matcher(decoded);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String num = m.group(1);
            try {
                int cp = num.startsWith("x") || num.startsWith("X")
                        ? Integer.parseInt(num.substring(1), 16)
                        : Integer.parseInt(num, 10);
                if (Character.isValidCodePoint(cp) && !Character.isISOControl(cp)) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                } else {
                    m.appendReplacement(sb, " ");
                }
            } catch (NumberFormatException ignored) {
                m.appendReplacement(sb, " ");
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String clamp(String text, int maxLen) {
        if (text.length() <= maxLen) return text;
        int end = maxLen;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end).stripTrailing();
    }

    ObjectNode buildBoundedOutput(String query, String provider, List<RawItem> parsed, int limit) {
        var deduped = new LinkedHashMap<String, RawItem>();
        for (RawItem raw : parsed) {
            String cleanUrl = cleanPublicUrl(raw.url());
            if (cleanUrl == null) continue;
            String cleanTitle = sanitizeText(raw.title(), 100);
            if (cleanTitle.isBlank()) continue;
            String cleanSnippet = sanitizeText(raw.snippet(), 280);
            deduped.putIfAbsent(cleanUrl, new RawItem(cleanUrl, cleanTitle, cleanSnippet));
            if (deduped.size() >= limit) break;
        }
        var selected = new ArrayList<>(deduped.values());
        boolean truncated = parsed.size() > selected.size() && deduped.size() >= limit;
        String retrievedAt = clock.instant().toString();
        int snippetCap = 280;
        while (true) {
            ObjectNode out = assemble(query, retrievedAt, provider, selected, snippetCap, truncated);
            if (utf8Bytes(out) <= ToolCatalog.MAX_WEB_SEARCH_BYTES) {
                return out;
            }
            truncated = true;
            if (snippetCap > 80) {
                snippetCap -= 50;
            } else if (!selected.isEmpty()) {
                selected.remove(selected.size() - 1);
            } else {
                return assemble(query, retrievedAt, provider, List.of(), 0, true);
            }
        }
    }

    private ObjectNode assemble(String query, String retrievedAt, String provider,
                                List<RawItem> items, int snippetCap, boolean truncated) {
        ObjectNode root = JSON.createObjectNode();
        root.put("query", query);
        root.put("retrievedAt", retrievedAt);
        root.put("provider", provider);
        ArrayNode arr = root.putArray("results");
        for (int i = 0; i < items.size(); i++) {
            RawItem item = items.get(i);
            ObjectNode entry = arr.addObject();
            entry.put("sourceId", "S" + (i + 1));
            entry.put("url", item.url());
            entry.put("title", item.title());
            entry.put("snippet", clamp(item.snippet(), snippetCap));
        }
        root.put("truncated", truncated);
        return root;
    }

    private static int utf8Bytes(JsonNode node) {
        try {
            return JSON.writeValueAsBytes(node).length;
        } catch (IOException unexpected) {
            return Integer.MAX_VALUE;
        }
    }
}
