package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.Proxy;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

final class ManagedBrowser implements AutoCloseable {
    private static final int TAB_LIMIT = 4;
    private static final int EXCERPT_LIMIT = 750;
    private static final Pattern CHROMIUM_ERROR = Pattern.compile("net::(ERR_[A-Z0-9_]+)");
    private final LinkedHashMap<String, Page> pages = new LinkedHashMap<>();
    private String selected;
    private Playwright playwright;
    private Browser browser;
    private BrowserContext context;
    private PublicBrowserProxy proxy;
    private BrowserContext youtubeContext;
    private String browserId;
    private UUID sessionId;
    private boolean disposing;
    private String browserFingerprint;
    private final Map<String, String> videos = new java.util.HashMap<>();

    JsonNode entities(Map<String, String> args, java.util.function.BooleanSupplier permit) {
        WindowsTools.check(permit);
        ensureContext();
        Page page = youtubeContext().newPage();
        try {
            return YouTubeEntities.search(page, args, permit);
        } finally {
            close(page);
        }
    }

    JsonNode search(String query) {
        return open("https://www.google.com/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8), true);
    }

    JsonNode open(String url, boolean newTab) {
        try {
            PublicBrowserProxy.destinations(url);
        } catch (IOException unreachable) {
            diagnostic("DNS", unreachable, null);
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        if (browserId != null) close();
        ensureContext();
        return navigate(url, newTab);
    }

    JsonNode openIn(Map<String, String> args, java.util.function.BooleanSupplier permit) throws Exception {
        String url = args.get("url");
        long started = System.nanoTime();
        String id = args.get("applicationId");
        if ("normal".equals(args.get("mode"))) {
            if (!dev.jarvis.shared.protocol.BrowserDestination.navigation(url)) throw new ToolFailure(Error.URL_BLOCKED);
            long pid = InstalledApplications.INSTANCE.openBrowser(id, args.get("fingerprint"), args.get("browser"), url, permit);
            timing("normal_launch", started);
            return WindowsTools.JSON.objectNode().put("url", url).put("applicationId", id)
                    .put("browser", args.get("browser")).put("launchPid", pid);
        }
        PublicBrowserProxy.destinations(url);
        var before = BrowserWindowActivator.INSTANCE.snapshotHandles();
        var resolvedExe = new java.util.concurrent.atomic.AtomicReference<java.nio.file.Path>();
        InstalledApplications.INSTANCE.withBrowser(id, args.get("fingerprint"), args.get("browser"), permit,
                path -> {
                    resolvedExe.set(path);
                    if (!id.equals(browserId) || !args.get("fingerprint").equals(browserFingerprint)
                            || browser == null || !browser.isConnected()) {
                        close();
                        ensureContext(path, args.get("browser"));
                        browserId = id;
                        browserFingerprint = args.get("fingerprint");
                    }
                    return browser;
                });
        timing("managed_startup", started);
        WindowsTools.check(permit);
        var result = (com.fasterxml.jackson.databind.node.ObjectNode) navigate(url, true);
        result.remove("title");
        String tabId = result.path("tabId").asText();
        Page page = pages.get(tabId);
        if (page == null || !URI.create(url).normalize().equals(URI.create(page.url()).normalize())
                || (dev.jarvis.shared.protocol.BrowserDestination.searchResults(url)
                    && (result.path("status").asInt() < 200 || result.path("status").asInt() >= 300))) {
            discard(tabId);
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        BrowserWindowActivator.INSTANCE.bringToFront(resolvedExe.get(), 0L, before, permit);
        result.put("url", url);
        return result.put("browser", args.get("browser")).put("applicationId", id);
    }

    private JsonNode navigate(String url, boolean newTab) {
        proxy.takeFailure();
        prune();
        BrowserContext target = youtubeHost(url) ? youtubeContext() : context;
        if (newTab || selected == null || pages.get(selected).context() != target) {
            if (pages.size() >= TAB_LIMIT) throw new ToolFailure(Error.TAB_LIMIT);
            selected = UUID.randomUUID().toString();
            pages.put(selected, observe(target.newPage(), selected));
        }
        Page page = pages.get(selected);
        videos.remove(selected);
        try {
            long started = System.nanoTime();
            var response = page.navigate(url, new Page.NavigateOptions().setTimeout(14_000)
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
            timing("navigation", started);
            if (response == null || !ToolCatalog.https(page.url())) throw new ToolFailure(Error.NAVIGATION_FAILED);
            if (youtubeHost(url) && response.ok()) {
                started = System.nanoTime();
                try {
                    page.waitForFunction("""
                            () => [...document.querySelectorAll("ytd-masthead input, yt-searchbox input, a[href^='/watch?v=']")]
                              .some(e => e.getBoundingClientRect().width > 0 && e.getBoundingClientRect().height > 0)
                            """, null, new Page.WaitForFunctionOptions().setTimeout(6500));
                    timing("youtube_ready", started);
                } catch (TimeoutError skeleton) {
                    diagnostic("CONTENT_NOT_READY", skeleton, proxy.takeFailure());
                    discard(selected);
                    throw new ToolFailure(Error.CONTENT_NOT_READY);
                }
            }
            return metadata(selected, page).put("status", response.status());
        } catch (TimeoutError timeout) {
            diagnostic("NAVIGATION_TIMEOUT", timeout, proxy.takeFailure());
            discard(selected);
            throw new ToolFailure(Error.DEADLINE_EXCEEDED);
        } catch (PlaywrightException blocked) {
            diagnostic("NAVIGATION", blocked, proxy.takeFailure());
            discard(selected);
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
    }

    private static void timing(String phase, long started) {
        System.out.println("JARVIS browser " + phase + " ms=" + (System.nanoTime() - started) / 1_000_000);
    }

    private Page youtubePage(String id) {
        prune();
        Page page = pages.get(id);
        if (page == null) throw new ToolFailure(Error.TAB_NOT_FOUND);
        if (!youtubeHost(page.url())) throw new ToolFailure(Error.URL_BLOCKED);
        return page;
    }

    private static boolean youtubeHost(String url) {
        return ToolCatalog.https(url) && "www.youtube.com".equalsIgnoreCase(URI.create(url).getHost());
    }

    private BrowserContext youtubeContext() {
        if (youtubeContext == null) {
            youtubeContext = browser.newContext(new Browser.NewContextOptions().setAcceptDownloads(false)
                    .setServiceWorkers(ServiceWorkerPolicy.BLOCK));
            youtubeContext.setDefaultTimeout(4000);
            youtubeContext.route("**/*", route -> {
                String url = route.request().url();
                String host = ToolCatalog.https(url) ? URI.create(url).getHost().toLowerCase(java.util.Locale.ROOT) : "";
                String method = route.request().method();
                boolean allowedHost = host.equals("www.youtube.com") || host.endsWith(".googlevideo.com")
                        || host.endsWith(".ytimg.com");
                if (allowedHost && ("GET".equals(method) || "POST".equals(method)
                        && host.equals("www.youtube.com") && URI.create(url).getPath().startsWith("/youtubei/v1/"))) route.resume();
                else route.abort();
            });
            youtubeContext.routeWebSocket("**/*", socket -> socket.close());
            youtubeContext.onPage(page -> page.onPopup(Page::close));
        }
        return youtubeContext;
    }

    JsonNode findVideo(String id, String query, java.util.function.BooleanSupplier permit) {
        Page previous = youtubePage(id);
        WindowsTools.check(permit);
        Page page = observe(youtubeContext().newPage(), id);
        boolean keep = false;
        try {
            // An unsigned home feed can be empty. Use a bounded educational query for an arbitrary video.
            String term = query == null ? "NASA official science education" : query;
            String url = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(term, StandardCharsets.UTF_8);
            var response = page.navigate(url, new Page.NavigateOptions().setTimeout(13_000)
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
            if (response == null || response.status() >= 400 || !youtubeHost(page.url()))
                throw new ToolFailure(Error.NAVIGATION_FAILED);
            var links = page.locator("ytd-video-renderer a#video-title[href^='/watch?v=']");
            links.first().waitFor(new com.microsoft.playwright.Locator.WaitForOptions().setTimeout(6000));
            for (int i = 0; i < Math.min(12, links.count()); i++) {
                WindowsTools.check(permit);
                var link = links.nth(i);
                String href = link.getAttribute("href");
                String title = link.getAttribute("title");
                if (href == null || title == null || ToolCatalog.sensitive(title)
                        || title.matches("(?iu).*(?:18\\+|nsfw|explicit|age.restricted).*")) continue;
                String video = "https://www.youtube.com" + href.split("&", 2)[0];
                if (!ToolCatalog.videoUrl(video)) continue;
                lifecycle("search_tab_replaced", id);
                previous.close();
                pages.put(id, page);
                videos.put(id, video);
                keep = true;
                return WindowsTools.JSON.objectNode().put("tabId", id).put("videoId", video.substring(video.length()-11))
                        .put("url", video);
            }
            throw new ToolFailure(Error.VIDEO_NOT_FOUND);
        } catch (PlaywrightException unavailable) {
            throw new ToolFailure(Error.VIDEO_NOT_FOUND);
        } finally {
            if (!keep) page.close();
        }
    }

    JsonNode media(String id, String action, String url, java.util.function.BooleanSupplier permit) {
        Page page = youtubePage(id);
        proxy.takeFailure();
        String phase = "VIDEO_OPEN";
        lifecycle("media_" + action, id);
        try {
            if ("play".equals(action)) {
                if (!ToolCatalog.videoUrl(url) || !url.equals(videos.get(id))) throw new ToolFailure(Error.INVALID_ARGUMENTS);
                WindowsTools.check(permit);
                var response = page.navigate(url, new Page.NavigateOptions().setTimeout(13_000)
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                if (response == null || response.status() >= 400 || !url.equals(page.url()))
                    throw new ToolFailure(Error.PLAYBACK_BLOCKED);
            }
            String current = page.url();
            if (!ToolCatalog.videoUrl(current) || !current.equals(videos.get(id))) throw new ToolFailure(Error.TAB_NOT_FOUND);
            phase = "MEDIA_ELEMENT";
            var video = page.locator("video.html5-main-video").first();
            video.waitFor(new com.microsoft.playwright.Locator.WaitForOptions()
                    .setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED).setTimeout(6000));
            WindowsTools.check(permit);
            String state;
            int advancedMs = 0;
            switch (action) {
                case "play", "resume" -> {
                    phase = "PLAY_CLICK";
                    if (Boolean.TRUE.equals(video.evaluate("v => v.paused"))) {
                        page.locator(".ytp-play-button").first().click(new com.microsoft.playwright.Locator.ClickOptions().setTimeout(3500));
                    }
                    double start = ((Number) video.evaluate("v => v.currentTime")).doubleValue();
                    lifecycle("PLAY_REQUESTED", id);
                    phase = "PLAY_PROGRESS";
                    advancedMs = waitForProgress(page, start, permit);
                    state = action.equals("resume") ? "RESUMED_VERIFIED" : "PLAYING_VERIFIED";
                }
                case "pause" -> {
                    video.evaluate("v => v.pause()");
                    if (!Boolean.TRUE.equals(video.evaluate("v => v.paused"))) throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                    state = "PAUSED_VERIFIED";
                }
                case "mute", "unmute" -> {
                    boolean mute = action.equals("mute");
                    if (!Boolean.TRUE.equals(video.evaluate("(v, mute) => {v.muted = mute; return v.muted === mute;}", mute)))
                        throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                    state = mute ? "MUTED" : "UNMUTED";
                }
                default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
            }
            if (!current.equals(page.url())) throw new ToolFailure(Error.PLAYBACK_BLOCKED);
            return WindowsTools.JSON.objectNode().put("tabId", id).put("url", current).put("state", state).put("advancedMs", advancedMs);
        } catch (PlaywrightException unavailable) {
            diagnostic(phase, unavailable, proxy.takeFailure());
            try {
                Object media = page.evaluate("""
                        () => {const v=document.querySelector('video.html5-main-video');
                          return v ? {ready:v.readyState,network:v.networkState,paused:v.paused,ended:v.ended,
                            time:v.currentTime,error:v.error?.code ?? 0,hasSource:!!v.currentSrc,
                            ad:!!document.querySelector('.ad-showing')} : {};}
                        """);
                System.err.println("JARVIS media state " + media);
            } catch (PlaywrightException closed) {
                // The diagnostics are optional if the browser has already closed.
            }
            boolean closed = page.isClosed() || browser == null || !browser.isConnected()
                    || unavailable.getClass().getSimpleName().equals("TargetClosedError");
            if (closed) throw new ToolFailure(Error.TARGET_CLOSED);
            if (unavailable instanceof TimeoutError) throw new ToolFailure(Error.PLAYBACK_TIMEOUT);
            throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        }
    }

    private static int waitForProgress(Page page, double start, java.util.function.BooleanSupplier permit) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(6);
        do {
            WindowsTools.check(permit);
            int advancedMs = ((Number) page.evaluate("""
                    start => {const v=document.querySelector('video.html5-main-video');
                    if (!v || v.paused || v.ended || v.readyState < 2 || document.querySelector('.ad-showing')) return 0;
                    return Math.floor((v.currentTime - start) * 1000);}
                    """, start)).intValue();
            if (advancedMs >= 250) return advancedMs;
            page.waitForTimeout(150);
        } while (System.nanoTime() < deadline);
        throw new TimeoutError("Playback time did not advance");
    }

    private Page observe(Page page, String tab) {
        page.onClose(ignored -> lifecycle(disposing ? "page_closed_by_cleanup" : "page_closed", tab));
        page.onCrash(ignored -> lifecycle("page_crashed", tab));
        page.onRequestFailed(request -> {
            if (!ToolCatalog.https(request.url())) return;
            String host = URI.create(request.url()).getHost().toLowerCase(java.util.Locale.ROOT);
            if (!host.equals("www.youtube.com") && !host.endsWith(".googlevideo.com")) return;
            var match = CHROMIUM_ERROR.matcher(String.valueOf(request.failure()));
            if (match.find() && !match.group(1).equals("ERR_ABORTED")) {
                lifecycle("resource_" + match.group(1) + " host=" + host, tab);
            }
        });
        return page;
    }

    private void lifecycle(String event, String tab) {
        System.err.printf("JARVIS browser session=%s tab=%s event=%s%n", sessionId, tab, event);
    }

    private static void diagnostic(String phase, Exception cause, String proxyFailure) {
        var match = CHROMIUM_ERROR.matcher(String.valueOf(cause.getMessage()));
        String error = match.find() ? match.group(1) : cause.getClass().getSimpleName();
        System.err.println("JARVIS browser " + phase + " " + error
                + (proxyFailure == null ? "" : " " + proxyFailure));
    }

    JsonNode read(String id) {
        prune();
        String tab = id == null ? selected : id;
        Page page = pages.get(tab);
        if (page == null) throw new ToolFailure(Error.TAB_NOT_FOUND);
        if (!ToolCatalog.https(page.url())) throw new ToolFailure(Error.URL_BLOCKED);
        try {
            String text = (String) page.evaluate("""
                    max => {
                      const region = document.querySelector('main, article, [role=main]') || document.body;
                      if (!region) return '';
                      const nodes = document.createTreeWalker(region, NodeFilter.SHOW_TEXT);
                      let content = '';
                      for (let i = 0; i < 4000 && content.length <= max; i++) {
                        const node = nodes.nextNode();
                        if (!node) break;
                        const parent = node.parentElement;
                        if (!parent || parent.closest('input, textarea, select, form, script, style, noscript, [hidden], [aria-hidden=true]')) continue;
                        if (!parent.checkVisibility({visibilityProperty: true, opacityProperty: true})) continue;
                        content += node.textContent.slice(0, max + 1 - content.length) + ' ';
                      }
                      return content;
                    }
                    """, EXCERPT_LIMIT + 1);
            boolean truncated = text.length() > EXCERPT_LIMIT;
            text = text.replaceAll("\\s+", " ").strip();
            boolean sensitive = ToolCatalog.sensitive(text);
            return metadata(tab, page).put("text", sensitive ? "" : limit(text, EXCERPT_LIMIT))
                    .put("truncated", truncated || sensitive);
        } catch (PlaywrightException failed) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
    }

    JsonNode list() {
        prune();
        var result = WindowsTools.JSON.objectNode();
        var tabs = result.putArray("tabs");
        pages.forEach((id, page) -> tabs.add(metadata(id, page)));
        return result;
    }

    JsonNode closeTab(String id) {
        prune();
        if (!pages.containsKey(id)) throw new ToolFailure(Error.TAB_NOT_FOUND);
        discard(id);
        if (pages.isEmpty()) close();
        return WindowsTools.JSON.objectNode().put("closed", true);
    }

    private void discard(String id) {
        videos.remove(id);
        Page page = pages.remove(id);
        if (page != null && !page.isClosed()) page.close();
        if (id.equals(selected)) selected = pages.isEmpty() ? null : pages.lastEntry().getKey();
    }

    private void prune() {
        pages.values().removeIf(Page::isClosed);
        videos.keySet().retainAll(pages.keySet());
        if (!pages.containsKey(selected)) selected = pages.isEmpty() ? null : pages.lastEntry().getKey();
    }

    private com.fasterxml.jackson.databind.node.ObjectNode metadata(String id, Page page) {
        URI uri = URI.create(page.url());
        String safeUrl = ToolCatalog.https(page.url()) ? limit("https://" + uri.getHost()
                + (uri.getRawPath() == null ? "" : uri.getRawPath()), 260) : "";
        return WindowsTools.JSON.objectNode().put("tabId", id).put("url", clean(safeUrl))
                .put("title", limit(clean(page.title()), 100));
    }

    private static String clean(String value) { return ToolCatalog.sensitive(value) ? "" : value; }

    private static String limit(String value, int limit) {
        int length = value.codePointCount(0, value.length());
        return length <= limit ? value : value.substring(0, value.offsetByCodePoints(0, limit));
    }

    private void ensureContext() {
        ensureContext(null, null);
    }

    private void ensureContext(java.nio.file.Path executable, String preferred) {
        if (browser != null && browser.isConnected()) return;
        close();
        try {
            proxy = new PublicBrowserProxy();
            playwright = Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
            var options = new BrowserType.LaunchOptions().setHeadless(false).setChannel("msedge")
                    .setTimeout(10_000).setChromiumSandbox(true).setProxy(new Proxy(proxy.url()).setBypass("<-loopback>"))
                    .setArgs(List.of("--disable-quic", "--disable-background-networking",
                            "--force-webrtc-ip-handling-policy=disable_non_proxied_udp"));
            if (executable != null && "firefox".equals(preferred)) {
                // Playwright Firefox requires its own patched distribution, not the personal installation.
                throw new ToolFailure(Error.BROWSER_UNAVAILABLE);
            }
            if (executable != null) {
                browser = playwright.chromium().launch(options.setChannel((String) null).setExecutablePath(executable));
                System.out.println("JARVIS managed browser launched " + preferred);
            } else try {
                browser = playwright.chromium().launch(options);
                System.out.println("JARVIS browser launched msedge");
            } catch (PlaywrightException noEdge) {
                diagnostic("LAUNCH_EDGE", noEdge, null);
                browser = playwright.chromium().launch(options.setChannel("chrome"));
                System.out.println("JARVIS browser launched chrome");
            }
            sessionId = UUID.randomUUID();
            browser.onDisconnected(ignored -> lifecycle(disposing ? "browser_closed_by_cleanup" : "browser_disconnected", null));
            context = browser.newContext(new Browser.NewContextOptions().setAcceptDownloads(false)
                    .setJavaScriptEnabled(false).setServiceWorkers(ServiceWorkerPolicy.BLOCK));
            context.setDefaultTimeout(3000);
            context.route("**/*", route -> {
                if (ToolCatalog.https(route.request().url()) && "GET".equals(route.request().method())) route.resume();
                else route.abort();
            });
            context.onPage(page -> page.onPopup(Page::close));
        } catch (IOException | PlaywrightException | ToolFailure unavailable) {
            diagnostic("LAUNCH", unavailable, null);
            close();
            throw new ToolFailure(Error.BROWSER_UNAVAILABLE);
        }
    }

    @Override public void close() {
        pages.clear();
        videos.clear();
        browserId = null;
        browserFingerprint = null;
        selected = null;
        disposing = true;
        if (browser != null) lifecycle("cleanup_started", null);
        close(context);
        close(youtubeContext);
        close(browser);
        close(playwright);
        close(proxy);
        context = null;
        youtubeContext = null;
        browser = null;
        playwright = null;
        proxy = null;
        sessionId = null;
        disposing = false;
    }

    private static void close(AutoCloseable resource) {
        if (resource != null) {
            try { resource.close(); } catch (Exception ignored) { }
        }
    }
}
