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
    private final Map<String,Integer> segments = new LinkedHashMap<>();

    static boolean boundVideo(String canonical,Integer seconds,String actual) {
        if (!ToolCatalog.videoUrl(canonical)) return false;
        if (seconds==null) return canonical.equals(actual);
        return seconds>0 && seconds<=86400 && (canonical+"&t="+seconds+"s").equals(actual);
    }

    private final Map<String,Boolean> requestedMute = new LinkedHashMap<>();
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
        if (ToolCatalog.videoUrl(url) && url.equals(page.url())) videos.put(tabId, url);
        result.put("url", url);
        return result.put("browser", args.get("browser")).put("applicationId", id);
    }

    JsonNode siteSearch(Map<String, String> args, java.util.function.BooleanSupplier permit) throws Exception {
        String url = dev.jarvis.shared.protocol.BrowserDestination.siteSearch(args.get("site"), args.get("query"));
        if (url == null || !args.containsKey("applicationId") || !args.containsKey("fingerprint"))
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        long pid = InstalledApplications.INSTANCE.openBrowser(args.get("applicationId"), args.get("fingerprint"),
                args.get("browser"), url, permit);
        return WindowsTools.JSON.objectNode().put("site", args.get("site")).put("browser", args.get("browser"))
                .put("applicationId", args.get("applicationId")).put("launchPid", pid);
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
        segments.remove(selected); requestedMute.remove(selected);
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
            if(response.ok()&&ToolCatalog.videoUrl(page.url()))videos.put(selected,page.url());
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

    static boolean youtubeRequestAllowed(String url,String method) {
        if(!ToolCatalog.https(url))return false;
        URI target=URI.create(url);String host=target.getHost().toLowerCase(java.util.Locale.ROOT);
        boolean video=host.endsWith(".googlevideo.com");
        if("GET".equals(method))return host.equals("www.youtube.com")||video||host.endsWith(".ytimg.com");
        if(!"POST".equals(method))return false;
        return host.equals("www.youtube.com")&&target.getPath().startsWith("/youtubei/v1/")
            ||video&&"/videoplayback".equals(target.getPath());
    }

    private BrowserContext youtubeContext() {
        if (youtubeContext == null) {
            youtubeContext = browser.newContext(new Browser.NewContextOptions().setAcceptDownloads(false)
                    .setServiceWorkers(ServiceWorkerPolicy.BLOCK));
            youtubeContext.setDefaultTimeout(4000);
            youtubeContext.route("**/*", route -> {
                String url = route.request().url();
                if (youtubeRequestAllowed(url,route.request().method())) route.resume();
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
            // Snapshot a bounded set atomically. Never pair a title with another row's href.
            var rows=(java.util.List<?>)links.evaluateAll("""
                links=>links.slice(0,12).filter(e=>e.isConnected && !e.closest('ytd-ad-slot-renderer'))
                    .map(e=>[e.getAttribute('href')||'',e.getAttribute('title')||e.textContent||''])
                """);
            String video=null;
            int best=0;
            for(Object row:rows) {
                WindowsTools.check(permit);
                if(!(row instanceof java.util.List<?> pair) || pair.size()!=2)continue;
                String candidate="https://www.youtube.com"+pair.get(0).toString().split("&",2)[0];
                if(!ToolCatalog.videoUrl(candidate))continue;
                int rank=titleRank(query,pair.get(1).toString());
                if(rank>best){video=candidate;best=rank;}
            }
            if(video==null)throw new ToolFailure(Error.VIDEO_NOT_FOUND);
            WindowsTools.check(permit);
            if(pages.get(id)!=previous || previous.isClosed() || !youtubeHost(page.url()))
                throw new ToolFailure(Error.TAB_NOT_FOUND);
            lifecycle("search_tab_replaced",id);
            previous.close();
            pages.put(id,page);
            // A reused tab ID must not carry an old timestamp or mute directive to another video.
            segments.remove(id);
            requestedMute.remove(id);
            videos.put(id,video);
            keep=true;
            return WindowsTools.JSON.objectNode().put("tabId",id).put("videoId",video.substring(video.length()-11))
                    .put("url",video);
        } catch (PlaywrightException unavailable) {
            throw new ToolFailure(Error.VIDEO_NOT_FOUND);
        } finally {
            if (!keep) page.close();
        }
    }

    private static String titleWords(String value) {
        return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD)
                .toLowerCase(java.util.Locale.ROOT).replace('đ','d')
                .replaceAll("\\p{M}+","").replaceAll("[^\\p{L}\\p{N}]+"," ").strip();
    }

    static int titleRank(String query,String title) {
        if(title==null || title.isBlank() || title.length()>512 || ToolCatalog.sensitive(title)
                || title.matches("(?iu).*(?:18\\+|nsfw|explicit|age.restricted).*"))return 0;
        if(query==null || query.isBlank())return 1;
        String words=titleWords(title),requested=titleWords(query);
        if(requested.isEmpty())return 0;
        if(words.equals(requested))return 3;
        if((" "+words+" ").contains(" "+requested+" "))return 2;
        var terms=new java.util.HashSet<>(java.util.List.of(words.split(" ")));
        return terms.containsAll(java.util.List.of(requested.split(" "))) ? 1 : 0;
    }

    static String videoKey(String action) {
        return switch (action) {
            case "seek_forward" -> "l";
            case "seek_back" -> "j";
            case "fullscreen" -> "f";
            case "captions" -> "c";
            case "speed_up" -> "Shift+Period";
            case "speed_down" -> "Shift+Comma";
            case "next_video" -> "Shift+KeyN";
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        };
    }

    JsonNode videoControl(String id, String action, java.util.function.BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
        return sendVideoCommand(youtubePage(id), videos.get(id), action, permit);
    }

    static void requireVideoTarget(String expected, String actual) {
        if (expected==null || !expected.equals(actual) || !ToolCatalog.videoUrl(actual))
            throw new ToolFailure(Error.TAB_NOT_FOUND);
    }

    static JsonNode sendVideoCommand(Page page, String expected, String action, java.util.function.BooleanSupplier permit) {
        requireVideoTarget(expected,page.url());
        try {
            var player = page.querySelector("#movie_player:not(.ad-showing)");
            if (player==null || player.querySelectorAll("video.html5-main-video").size()!=1)
                throw new ToolFailure(Error.PLAYBACK_BLOCKED);
            WindowsTools.check(permit);
            if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
            requireVideoTarget(expected,page.url());
            if ("pip".equals(action)) {
                player.evaluate("""
                    async (player,expected) => {
                        const video=player.querySelector('video.html5-main-video');
                        if (!video || !player.isConnected || location.href!==expected || player.classList.contains('ad-showing')
                            || (document.pictureInPictureElement && document.pictureInPictureElement!==video)
                            || !document.pictureInPictureEnabled) throw Error('PiP unavailable');
                        if (document.pictureInPictureElement === video) await document.exitPictureInPicture();
                        else await video.requestPictureInPicture();
                    }
                    """,expected);
            } else {
                player.press(videoKey(action), new com.microsoft.playwright.ElementHandle.PressOptions().setTimeout(2000));
            }
            return WindowsTools.JSON.objectNode().put("action", action).put("sent", true);
        } catch (PlaywrightException failed) {
            throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        }
    }

    JsonNode media(String id, String action, String url, java.util.function.BooleanSupplier permit) {
        return media(id,action,url,null,permit);
    }
    JsonNode media(String id, String action, String url, String seconds, java.util.function.BooleanSupplier permit) {
        Page page = youtubePage(id);
        proxy.takeFailure();
        String phase = "VIDEO_OPEN";
        lifecycle("media_" + action, id);
        try {
            if ("play".equals(action)) {
                if (!ToolCatalog.videoUrl(url) || !url.equals(videos.get(id))) throw new ToolFailure(Error.INVALID_ARGUMENTS);
                WindowsTools.check(permit);
                if (!boundVideo(url,segments.get(id),page.url())) {
                    if(segments.containsKey(id)) throw new ToolFailure(Error.TAB_NOT_FOUND);
                    // A pending search selection can navigate, but never replace a different video.
                    if (ToolCatalog.videoUrl(page.url())) throw new ToolFailure(Error.TAB_NOT_FOUND);
                    var response = page.navigate(url, new Page.NavigateOptions().setTimeout(13_000)
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                    if (response == null || response.status() >= 400 || !url.equals(page.url()))
                        throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                }
            }
            String current = page.url();
            String canonical=videos.get(id);
            if (!boundVideo(canonical,segments.get(id),current)) throw new ToolFailure(Error.TAB_NOT_FOUND);
            if (("resume".equals(action) || "pause".equals(action)) && url != null && !canonical.equals(url))
                throw new ToolFailure(Error.TAB_NOT_FOUND);
            phase = "MEDIA_ELEMENT";
            var video = page.locator("video.html5-main-video").first();
            video.waitFor(new com.microsoft.playwright.Locator.WaitForOptions()
                    .setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED).setTimeout(6000));
            WindowsTools.check(permit);
            String state;
            int advancedMs = 0;
            if(action.equals("play")) page.waitForFunction("()=>document.querySelector('video.html5-main-video')?.readyState>=1",null,new Page.WaitForFunctionOptions().setTimeout(9000));
            boolean wasPaused=Boolean.TRUE.equals(video.evaluate("v=>v.paused"));
            boolean wasMuted=Boolean.TRUE.equals(video.evaluate("v=>v.muted"));
            boolean changed=true;
            switch (action) {
                case "play", "resume" -> {
                    phase = "PLAY_CLICK";
                    Boolean desiredMute=requestedMute.get(id);
                    if(desiredMute!=null)setBoundMute(page,current,desiredMute,permit);
                    if ("resume".equals(action) && url != null) {
                        if (!Boolean.TRUE.equals(video.evaluate("""
                                (v, expected) => {
                                    if (location.href !== expected || v.ended || document.querySelector('.ad-showing')) return false;
                                    return v.paused ? v.play().then(() => true) : true;
                                }
                                """,current)))
                            throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                    } else if (Boolean.TRUE.equals(video.evaluate("v => v.paused"))) {
                        page.locator(".ytp-play-button").first().click(new com.microsoft.playwright.Locator.ClickOptions().setTimeout(3500));
                    }
                    double start = ((Number) video.evaluate("v => v.currentTime")).doubleValue();
                    lifecycle("PLAY_REQUESTED", id);
                    phase = "PLAY_PROGRESS";
                    advancedMs = waitForProgress(page, start, permit);
                    if(desiredMute!=null)setBoundMute(page,current,desiredMute,permit);
                    changed=wasPaused;
                    state = action.equals("resume") ? "RESUMED_VERIFIED" : "PLAYING_VERIFIED";
                }
                case "pause" -> {
                    video.evaluate("v => v.pause()");
                    if (!Boolean.TRUE.equals(video.evaluate("v => v.paused"))) throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                    state = "PAUSED_VERIFIED";changed=!wasPaused;
                }
                case "mute", "unmute" -> {
                    boolean mute = action.equals("mute");
                    setBoundMute(page,current,mute,permit);
                    requestedMute.put(id,mute);
                    state = mute ? "MUTED" : "UNMUTED";changed=wasMuted!=mute;
                }
                case "seek_to" -> {
                    if (!canonical.equals(url) || seconds==null || !seconds.matches("[0-9]{1,5}") || Integer.parseInt(seconds)>86400)
                        throw new ToolFailure(Error.INVALID_ARGUMENTS);
                    int target=Integer.parseInt(seconds);
                    phase="ABSOLUTE_SEEK";
                    // A time outside the buffered ranges can leave MSE stuck in seeking.
                    // Request the segment from the same video only, then verify decoded playback.
                    if (Boolean.TRUE.equals(video.evaluate("""
                        (v,[url,t])=>location.href===url && !document.querySelector('.ad-showing') &&
                          Number.isFinite(v.duration) && t>0 && t<v.duration && Math.abs(v.currentTime-t)>10 &&
                          !Array.from({length:v.buffered.length},(_,i)=>i)
                            .some(i=>v.buffered.start(i)<=t && t<v.buffered.end(i))
                        """,java.util.List.of(current,target)))) {
                        return loadSegment(page,id,canonical,target,wasPaused,wasMuted,permit);
                    }
                    lifecycle("LOCAL_SEEK",id);
                    // Pin a single DOM element for both local attempts. Never replay a toggle.
                    var element=video.elementHandle();
                    try {
                        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
                        int writes=0;
                        boolean confirmed=false;
                        while(System.nanoTime()<deadline) {
                            WindowsTools.check(permit);
                            Object readback=element.evaluate("""
                                (v,url)=>{
                                  if(location.href!==url || !v.isConnected ||
                                     document.querySelector('video.html5-main-video')!==v ||
                                     document.querySelector('.ad-showing'))return null;
                                  if(v.seeking || v.readyState<2 || !Number.isFinite(v.duration))return -1;
                                  return Math.round(v.currentTime*1000);
                                }
                                """,current);
                            if (!(readback instanceof Number ms)) break;
                            if (ms.intValue()>=0 && Math.abs(ms.longValue()-1000L*target)<=1000) {
                                if(confirmed) {
                                    WindowsTools.check(permit);
                                    if(!current.equals(page.url()))break;
                                    return WindowsTools.JSON.objectNode().put("tabId",id).put("url",canonical)
                                        .put("state","SEEKED_TO").put("positionMs",ms.intValue()).put("advancedMs",0)
                                        .put("changed",writes>0);
                                }
                                confirmed=true;
                            } else if(ms.intValue()>=0) {
                                confirmed=false;
                                if(writes>=2) break;
                                WindowsTools.check(permit);
                                if(!Boolean.TRUE.equals(element.evaluate("""
                                    (v,[url,t])=>{
                                      if(!v.isConnected || location.href!==url || v.seeking ||
                                         document.querySelector('video.html5-main-video')!==v ||
                                         document.querySelector('.ad-showing') || !Number.isFinite(v.duration) ||
                                         t>=v.duration) return false;
                                      v.currentTime=t;
                                      return true;
                                    }
                                    """,java.util.List.of(current,target))))break;
                                writes++;
                            } else confirmed=false;
                            page.waitForTimeout(100);
                        }
                    } finally {element.dispose();}
                    throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                }
                case "seek_forward_30", "seek_back_30" -> {
                    phase="SEEK_READBACK";
                    boolean forward=action.equals("seek_forward_30");
                    var seek=video.evaluate("""
                        (v,forward)=>{if(!Number.isFinite(v.duration)||v.duration<=0||document.querySelector('.ad-showing'))return null;
                        const before=v.currentTime,target=Math.max(0,Math.min(v.duration,before+(forward?30:-30)));
                        if(Math.abs(target-before)<0.25)return null;v.currentTime=target;return {before,target};}
                        """,forward);
                    if(!(seek instanceof java.util.Map<?,?> values))throw new ToolFailure(Error.PLAYBACK_BLOCKED);
                    double before=((Number)values.get("before")).doubleValue(),destination=((Number)values.get("target")).doubleValue();
                    page.waitForFunction("t=>{const v=document.querySelector('video.html5-main-video');return v&&!v.seeking&&Math.abs(v.currentTime-t)<1.5;}",destination,new Page.WaitForFunctionOptions().setPollingInterval(100).setTimeout(10000));
                    advancedMs=(int)Math.round(Math.abs(destination-before)*1000);state=forward?"SEEKED_FORWARD":"SEEKED_BACK";
                }
                default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
            }
            if (!current.equals(page.url())) throw new ToolFailure(Error.PLAYBACK_BLOCKED);
            return WindowsTools.JSON.objectNode().put("tabId", id).put("url", canonical).put("state", state).put("advancedMs", advancedMs).put("changed",changed)
                    .put("muted",Boolean.TRUE.equals(video.evaluate("v=>v.muted")))
                    .put("paused",Boolean.TRUE.equals(video.evaluate("v=>v.paused")));
        } catch (PlaywrightException unavailable) {
            diagnostic(phase, unavailable, proxy.takeFailure());
            try {
                Object media = page.evaluate("""
                        () => {const v=document.querySelector('video.html5-main-video');
                          return v ? {ready:v.readyState,network:v.networkState,paused:v.paused,ended:v.ended,
                            time:v.currentTime,seeking:v.seeking,visibility:document.visibilityState,error:v.error?.code ?? 0,hasSource:!!v.currentSrc,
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

    /** Fixed player operation on the already owner/device-bound canonical video; no arbitrary script input. */
    private JsonNode loadSegment(Page page, String id, String url, int seconds, boolean paused,
                                 boolean muted, java.util.function.BooleanSupplier permit) {
        if (!ToolCatalog.videoUrl(url) || !url.equals(videos.get(id)) || !boundVideo(url,segments.get(id),page.url()))
            throw new ToolFailure(Error.TAB_NOT_FOUND);
        String prior = page.url();
        String timed = url + "&t=" + seconds + "s";
        lifecycle("SEGMENT_LOADING",id);
        WindowsTools.check(permit);
        // Keep autoplay silent until the new player and its identity are verified.
        var session = page.context().newCDPSession(page);
        var script = new com.google.gson.JsonObject();
        script.addProperty("source", "if(window===top && location.href==='" + timed +
            "') document.addEventListener('play',e=>{if(!window.__nexaReady && location.href==='" + timed +
            "' && e.target instanceof HTMLVideoElement){e.target.muted=true;e.target.pause()}},true)");
        String key = session.send("Page.addScriptToEvaluateOnNewDocument",script).get("identifier").getAsString();
        try {
            WindowsTools.check(permit);
            if (!Boolean.TRUE.equals(page.evaluate("""
                ([url,timed])=>{
                  if(location.href!==url || document.querySelector('.ad-showing'))return false;
                  location.replace(timed); return true;
                }
                """,java.util.List.of(prior,timed)))) throw new ToolFailure(Error.TAB_NOT_FOUND);
            segments.put(id,seconds);
            page.waitForURL(timed,new Page.WaitForURLOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(9000));
            WindowsTools.check(permit);
            page.waitForFunction("""
                ([url,t])=>{
                  const v=document.querySelector('video.html5-main-video'),p=document.querySelector('#movie_player');
                  return location.href===url && v && !v.seeking && v.readyState>=2 &&
                    !document.querySelector('.ad-showing') && p?.getVideoData?.().video_id===new URL(url).searchParams.get('v') &&
                    Math.abs(v.currentTime-t)<=1;
                }
                """,java.util.List.of(timed,seconds),new Page.WaitForFunctionOptions().setTimeout(8500));
        } finally {
            try {
                var remove = new com.google.gson.JsonObject();
                remove.addProperty("identifier",key);
                session.send("Page.removeScriptToEvaluateOnNewDocument",remove);
            } finally { session.detach(); }
        }
        WindowsTools.check(permit);
        if (!timed.equals(page.url())) throw new ToolFailure(Error.TAB_NOT_FOUND);
        lifecycle("SEGMENT_READY",id);
        setBoundMute(page,timed,muted,permit);
        WindowsTools.check(permit);
        var v=page.locator("video.html5-main-video").first();
        // Establish position on a paused decoded frame first. A background timer can run
        // seconds late, so do not use a later playback sample as the seek position.
        WindowsTools.check(permit);
        var value=v.evaluate("""
            (v,[url,t,muted])=>{
              const valid=()=>v.isConnected && location.href===url &&
                document.querySelector('video.html5-main-video')===v &&
                !document.querySelector('.ad-showing') && !v.ended &&
                document.querySelector('#movie_player')?.getVideoData?.().video_id===new URL(url).searchParams.get('v');
              if(!valid())return -1;
              v.pause();
              return new Promise(resolve=>{
                const deadline=performance.now()+3500;
                let first=null;
                function sample(){
                  if(!valid() || performance.now()>deadline)return resolve(-1);
                  const ms=Math.round(v.currentTime*1000);
                  if(!v.seeking && v.readyState>=2 && v.paused && v.muted===muted &&
                      Math.abs(ms-t*1000)<=1000){
                    if(first===ms)return resolve(ms);
                    first=ms;
                  }else first=null;
                  setTimeout(sample,60);
                }
                sample();
              });
            }
            """,java.util.List.of(timed,seconds,muted));
        WindowsTools.check(permit);
        int ms=((Number)value).intValue();
        if(ms<0 || !timed.equals(page.url()) || !url.equals(videos.get(id))){
            lifecycle("SEGMENT_UNVERIFIED",id);
            throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        }
        lifecycle("SEGMENT_POSITION_VERIFIED",id);
        WindowsTools.check(permit);
        if (!Boolean.TRUE.equals(v.evaluate("""
            (v,[url,ms,paused,muted])=>{
              if(location.href!==url || document.querySelector('.ad-showing') || v.ended ||
                 v.seeking || !v.paused || v.muted!==muted || Math.abs(v.currentTime*1000-ms)>5 ||
                 document.querySelector('#movie_player')?.getVideoData?.().video_id!==new URL(url).searchParams.get('v'))return false;
              window.__nexaReady=true;
              if(!paused)v.play().catch(()=>{});
              return true;
            }
            """,java.util.List.of(timed,ms,paused,muted))))throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        if(!paused)waitForProgress(page,ms/1000.0,permit);
        WindowsTools.check(permit);
        if(!Boolean.TRUE.equals(v.evaluate("""
            (v,[url,paused,muted])=>location.href===url && !document.querySelector('.ad-showing') &&
              !v.seeking && v.readyState>=2 && !v.ended && v.paused===paused && v.muted===muted
            """,java.util.List.of(timed,paused,muted))))throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        return WindowsTools.JSON.objectNode().put("tabId",id).put("url",url)
            .put("state","SEEKED_TO").put("positionMs",ms).put("advancedMs",0).put("changed",true);
    }

    /** Only directly address canonical videos here. Timed URLs are scoped by boundVideo. */
    static void setPlayerMuted(Page page,String expected,boolean muted,java.util.function.BooleanSupplier permit) {
        WindowsTools.check(permit);
        requireVideoTarget(expected,page.url());
        setBoundMute(page,expected,muted,permit);
    }

    private static void setBoundMute(Page page,String expected,boolean muted,java.util.function.BooleanSupplier permit) {
        WindowsTools.check(permit);
        if(!expected.equals(page.url()))throw new ToolFailure(Error.TAB_NOT_FOUND);
        boolean accepted=Boolean.TRUE.equals(page.evaluate("""
            ({expected,muted})=>{const p=document.getElementById('movie_player'),v=document.querySelector('video.html5-main-video');
              if(location.href!==expected||!v||!p||p.classList.contains('ad-showing')||
                typeof p.mute!=='function'||typeof p.unMute!=='function'||typeof p.isMuted!=='function')return false;
              if(muted)p.mute();else p.unMute();return true;}
            """,Map.of("expected",expected,"muted",muted)));
        if(!accepted)throw new ToolFailure(Error.PLAYBACK_BLOCKED);
        page.waitForFunction("""
            ({expected,muted})=>{const p=document.getElementById('movie_player'),v=document.querySelector('video.html5-main-video');
              return location.href===expected&&v&&p&&!p.classList.contains('ad-showing')&&
                typeof p.isMuted==='function'&&p.isMuted()===muted&&v.muted===muted;}
            """,Map.of("expected",expected,"muted",muted),new Page.WaitForFunctionOptions().setPollingInterval(100).setTimeout(2500));
        WindowsTools.check(permit);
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

    static final String READ_TEXT_SCRIPT = """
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
                    """;

    String publicPageUrl(String id) {
        prune();
        Page page = pages.get(id == null ? selected : id);
        if (page == null) throw new ToolFailure(Error.TAB_NOT_FOUND);
        if (!ToolCatalog.https(page.url())) throw new ToolFailure(Error.URL_BLOCKED);
        return page.url();
    }

    JsonNode read(String id) {
        prune();
        String tab = id == null ? selected : id;
        Page page = pages.get(tab);
        if (page == null) throw new ToolFailure(Error.TAB_NOT_FOUND);
        if (!ToolCatalog.https(page.url())) throw new ToolFailure(Error.URL_BLOCKED);
        try {
            String text = (String) page.evaluate(READ_TEXT_SCRIPT, EXCERPT_LIMIT + 1);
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
        segments.remove(id); requestedMute.remove(id);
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
        return WindowsTools.JSON.objectNode().put("tabId", id).put("url", clean(ToolCatalog.videoUrl(page.url())?page.url():safeUrl))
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
        segments.clear(); requestedMute.clear();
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
