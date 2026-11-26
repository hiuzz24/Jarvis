package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class YouTubeEntities {
    private static final String HOME = "https://www.youtube.com";
    private static final int LIMIT = 5;

    private YouTubeEntities() {}

    static JsonNode search(Page page, Map<String, String> args, BooleanSupplier permit) {
        String order = args.getOrDefault("order", "relevance");
        var result = WindowsTools.JSON.objectNode().put("provider", "YOUTUBE_BROWSER").put("order", order);
        result.putObject("channel");
        var alternatives = result.putArray("channels");
        var videos = result.putArray("videos");
        if (!order.equals("relevance")) return finish(result, "UNSUPPORTED_ORDER");
        String name = args.get("channel");
        String query = args.get("query");
        boolean uploads = "uploads".equals(args.get("view"));
        if (name == null && query == null) throw new ToolFailure(Error.INVALID_ARGUMENTS);

        String channelId = null;
        if (name != null) {
            if (name.matches("UC[A-Za-z0-9_-]{22}")) {
                var details = read(page, HOME + "/channel/" + name, permit);
                var channel = channel(details.path("channel"));
                if (channel == null || !name.equals(channel.path("id").asText())) return finish(result, "NOT_FOUND");
                result.set("channel", channel);
            } else if (name.matches("@[\\p{L}\\p{N}._-]{2,99}")) {
                // Exact handles have a public page. Verify the returned identity independently.
                var details = read(page, HOME + "/" + name, permit);
                var channel = channel(details.path("channel"));
                if (channel == null || !fold(name).equals(fold(channel.path("handle").asText()))) return finish(result, "NOT_FOUND");
                result.set("channel", channel);
            } else {
                var search = read(page, HOME + "/results?search_query=" + encode(name), permit);
                var candidates = new LinkedHashMap<String, ObjectNode>();
                for (var raw : search.path("channels")) {
                    var channel = channel(raw);
                    if (channel != null && fold(name).equals(fold(channel.path("title").asText()))) {
                        candidates.putIfAbsent(channel.path("id").asText(), channel);
                    }
                }
                boolean exactMatch = candidates.values().stream().anyMatch(candidate -> fold(name).equals(fold(candidate.path("title").asText())));
                if (exactMatch) candidates.values().removeIf(candidate -> !fold(name).equals(fold(candidate.path("title").asText())));
                if (candidates.size() > 1) {
                    candidates.values().stream().limit(LIMIT).forEach(alternatives::add);
                    return finish(result, "AMBIGUOUS_CHANNEL");
                }
                if (candidates.isEmpty()) {
                    validateExtraction(search, search.path("videos").size(), 0, "channel");
                    return finish(result, "NOT_FOUND");
                }
                var candidate = candidates.values().iterator().next();
                var details = read(page, candidate.path("url").asText(), permit);
                var channel = channel(details.path("channel"));
                if (channel == null || !channel.path("id").equals(candidate.path("id"))
                        || !fold(candidate.path("title").asText()).equals(fold(channel.path("title").asText()))) return finish(result, "NOT_FOUND");

                result.set("channel", channel);
            }
            channelId = result.path("channel").path("id").asText();
            if (query == null && !uploads) return finish(result, "FOUND");
        }
        String target = channelId == null ? HOME + "/results?search_query=" + encode(query)
                : HOME + "/channel/" + channelId + (uploads ? "/videos" : "/search?query=" + encode(query));
        var search = read(page, target, permit);
        if (channelId != null && !channelId.equals(search.path("channel").path("id").asText())) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
        var rawRecords = search.path(uploads ? "uploads" : "videos");
        var accepted = filterVideos(rawRecords, channelId, query);
        validateExtraction(search, rawRecords.size(), accepted.size(), uploads ? "uploads" : channelId != null ? "channel_search" : "search");
        accepted.forEach(videos::add);
        return finish(result, accepted.isEmpty() ? "NOT_FOUND" : "FOUND");
    }

    static void validateExtraction(JsonNode pageData, int rawVideos, int acceptedCount, String mode) {
        var diag = pageData.path("diagnostics");
        boolean hasSearch = diag.path("hasSearchRenderer").asBoolean();
        boolean hasBrowse = diag.path("hasBrowseRenderer").asBoolean();
        boolean hasSignInPromo = diag.path("hasSignInPromo").asBoolean();
        int domWatch = diag.path("domWatchCount").asInt(0);
        System.out.println("JARVIS youtube_entities mode=" + mode
                + " rawVideos=" + rawVideos
                + " accepted=" + acceptedCount
                + " domWatch=" + domWatch
                + " searchRenderer=" + hasSearch
                + " browseRenderer=" + hasBrowse
                + " signInPromo=" + hasSignInPromo
                + " estimated=" + diag.path("estimatedResults").asText(""));
        if (acceptedCount > 0 || diag.isMissingNode()) return;
        if (hasSignInPromo || (!hasSearch && !hasBrowse) || ("search".equals(mode) && rawVideos == 0 && domWatch > 0)) {
            throw new ToolFailure(Error.CONTENT_NOT_READY);
        }
    }

    static java.util.List<ObjectNode> filterVideos(JsonNode records, String channelId, String query) {
        boolean includeShorts = query != null && query.toLowerCase(Locale.ROOT).contains("short");
        var accepted = new LinkedHashMap<String, ObjectNode>();
        var shortFallback = new LinkedHashMap<String, ObjectNode>();
        for (var record : records) {
            if (record.path("ad").asBoolean()) continue;
            String id = record.path("id").asText();
            String title = safe(record.path("title").asText());
            if (!id.matches("[A-Za-z0-9_-]{11}") || title.isEmpty()
                    || channelId != null && !channelId.equals(record.path("channelId").asText())) continue;
            var video = WindowsTools.JSON.objectNode().put("id", id).put("title", title)
                    .put("url", HOME + "/watch?v=" + id);
            if (channelId == null) video.putNull("channelId");
            else video.put("channelId", channelId);
            if (!includeShorts && record.path("shortVideo").asBoolean()) {
                shortFallback.putIfAbsent(id, video);
                continue;
            }
            accepted.putIfAbsent(id, video);
            if (accepted.size() == LIMIT) break;
        }
        if (accepted.isEmpty() && !shortFallback.isEmpty()) {
            for (var entry : shortFallback.entrySet()) {
                accepted.putIfAbsent(entry.getKey(), entry.getValue());
                if (accepted.size() == LIMIT) break;
            }
        }
        return java.util.List.copyOf(accepted.values());
    }

    private static JsonNode read(Page page, String url, BooleanSupplier permit) {
        WindowsTools.check(permit);
        try {
            var response = page.navigate(url, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(10_000));
            if (response == null || !response.ok()
                    || !"www.youtube.com".equals(URI.create(page.url()).getHost())) throw new ToolFailure(Error.NAVIGATION_FAILED);
            page.waitForFunction("() => window.ytInitialData?.contents || window.ytInitialData?.metadata",
                    null, new Page.WaitForFunctionOptions().setTimeout(4000));
            WindowsTools.check(permit);
            return dev.jarvis.shared.protocol.AgentProtocol.mapper().valueToTree(page.evaluate(EXTRACT));
        } catch (PlaywrightException unavailable) {
            throw new ToolFailure(Error.NAVIGATION_FAILED);
        }
    }

    private static ObjectNode channel(JsonNode raw) {
        String id = raw.path("id").asText();
        String title = safe(raw.path("title").asText());
        String handle = raw.path("handle").asText();
        if (!id.matches("UC[A-Za-z0-9_-]{22}") || title.isEmpty()) return null;
        var result = WindowsTools.JSON.objectNode().put("id", id).put("title", title).put("url", HOME + "/channel/" + id);
        if (handle.length() <= 100 && handle.matches("@[\\p{L}\\p{N}._-]+") && !ToolCatalog.sensitive(handle)) {
            result.put("handle", handle);
        } else result.putNull("handle");
        return result;
    }

    private static String safe(String text) {
        String value = text.replaceAll("[\\p{Cc}\\p{Cf}]", "").strip();
        if (ToolCatalog.sensitive(value)) return "";
        int limit = Math.min(value.codePointCount(0, value.length()), 68);
        return value.substring(0, value.offsetByCodePoints(0, limit));
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private static String fold(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static JsonNode finish(ObjectNode result, String status) {
        return result.put("status", status).put("sampledAt", Instant.now().toString());
    }

    // Read structured data backing the rendered public result list. Ignore ad/shelf/personalized renderers.
    private static final String EXTRACT = """
            () => {
              const data = window.ytInitialData ?? {};
              const plain = t => t?.simpleText ?? t?.runs?.map(x => x.text).join('') ?? '';
              const rows = [];
              const visit = (node, depth = 0) => {
                if (!node || depth > 16 || rows.length >= 60) return;
                if (Array.isArray(node)) {
                  for (const entry of node) visit(entry, depth + 1);
                  return;
                }
                if (node.videoRenderer || node.channelRenderer || node.lockupViewModel || node.backgroundPromoRenderer) {
                  rows.push(node);
                  return;
                }
                for (const [key, value] of Object.entries(node)) {
                  if (['twoColumnSearchResultsRenderer', 'twoColumnBrowseResultsRenderer', 'primaryContents',
                       'sectionListRenderer', 'itemSectionRenderer', 'tabs', 'tabRenderer', 'expandableTabRenderer',
                       'richGridRenderer', 'richItemRenderer', 'shelfRenderer', 'gridRenderer',
                       'content', 'contents', 'items'].includes(key)) visit(value, depth + 1);
                }
              };
              visit(data.contents);
              const meta = data.metadata?.channelMetadataRenderer;
              const selected = data.contents?.twoColumnBrowseResultsRenderer?.tabs
                ?.map(t => t.tabRenderer)?.find(t => t?.selected);
              const uploads = location.pathname.endsWith('/videos') && meta?.externalId
                ? (selected?.content?.richGridRenderer?.contents ?? []).flatMap(item => {
                    const video = item.richItemRenderer?.content?.videoRenderer;
                    const owner = (video?.ownerText ?? video?.shortBylineText)?.runs?.[0]?.navigationEndpoint?.browseEndpoint?.browseId;
                    if (video) return !owner || owner === meta.externalId
                      ? [{id:video.videoId, title:plain(video.title), channelId:meta.externalId}] : [];
                    const lockup = item.richItemRenderer?.content?.lockupViewModel;
                    const endpoint = lockup?.rendererContext?.commandContext?.onTap?.innertubeCommand?.watchEndpoint;
                    return lockup?.contentType === 'LOCKUP_CONTENT_TYPE_VIDEO'
                      && endpoint?.videoId === lockup.contentId
                      ? [{id:lockup.contentId, title:lockup.metadata?.lockupMetadataViewModel?.title?.content ?? '',
                          channelId:meta.externalId}] : [];
                  })
                : [];
              const handle = path => { try {
                const url = new URL(path ?? '/', location.origin);
                return url.hostname === 'www.youtube.com' && url.pathname.startsWith('/@')
                  ? decodeURIComponent(url.pathname.split('/')[1]) : '';
              } catch { return ''; } };
              const parsedVideos = rows.flatMap(r => {
                if (r.videoRenderer) {
                  const v = r.videoRenderer;
                  const urlMeta = v.navigationEndpoint?.commandMetadata?.webCommandMetadata?.url ?? '';
                  const hasShortOverlay = Array.isArray(v.thumbnailOverlays)
                    && v.thumbnailOverlays.some(o => o.thumbnailOverlayTimeStatusRenderer?.style === 'SHORTS');
                  const isAd = Boolean(v.adBadge || v.promotedBadge || v.badge?.metadataBadgeRenderer?.style === 'BADGE_STYLE_TYPE_AD');
                  const isShort = Boolean(v.navigationEndpoint?.reelWatchEndpoint || urlMeta.startsWith('/shorts/') || hasShortOverlay);
                  return [{
                    id: v.videoId,
                    title: plain(v.title),
                    channelId: (v.ownerText ?? v.shortBylineText ?? v.longBylineText)?.runs?.[0]?.navigationEndpoint?.browseEndpoint?.browseId,
                    ad: isAd,
                    shortVideo: isShort
                  }];
                }
                if (r.lockupViewModel && r.lockupViewModel.contentType === 'LOCKUP_CONTENT_TYPE_VIDEO') {
                  const lockup = r.lockupViewModel;
                  const endpoint = lockup.rendererContext?.commandContext?.onTap?.innertubeCommand?.watchEndpoint;
                  if (endpoint?.videoId === lockup.contentId) {
                    return [{
                      id: lockup.contentId,
                      title: lockup.metadata?.lockupMetadataViewModel?.title?.content ?? '',
                      channelId: lockup.metadata?.lockupMetadataViewModel?.image?.decoratedAvatarViewModel?.rendererContext?.commandContext?.onTap?.innertubeCommand?.browseEndpoint?.browseId ?? null,
                      ad: false,
                      shortVideo: false
                    }];
                  }
                }
                return [];
              });
              const hasSignInPromo = rows.some(r => {
                const p = r.backgroundPromoRenderer;
                if (!p) return false;
                const ctaUrl = p.ctaButton?.buttonRenderer?.navigationEndpoint?.commandMetadata?.webCommandMetadata?.url ?? '';
                const text = (plain(p.title) + ' ' + plain(p.bodyText)).toLowerCase();
                return ctaUrl.includes('accounts.google.com') || text.includes('confirm your age') || text.includes('sign in');
              });
              const domWatchCount = [...document.querySelectorAll('a[href*="/watch?v="]')]
                .filter(a => !a.closest('ytd-ad-slot-renderer, ytd-search-pyv-renderer, ytd-promoted-sparkles-web-renderer')).length;
              return {
                uploads,
                channel: meta ? {id: meta.externalId, title: meta.title,
                  handle: handle(meta.vanityChannelUrl || location.href)} : null,
                channels: rows.flatMap(r => {
                  if (r.channelRenderer) {
                    const c = r.channelRenderer;
                    return [{id:c.channelId, title:plain(c.title), handle:handle(c.navigationEndpoint?.browseEndpoint?.canonicalBaseUrl)}];
                  }
                  const byline = r.videoRenderer?.ownerText ?? r.videoRenderer?.shortBylineText;
                  const run = byline?.runs?.[0];
                  const endpoint = run?.navigationEndpoint?.browseEndpoint;
                  return endpoint?.browseId ? [{id:endpoint.browseId, title:run.text, handle:handle(endpoint.canonicalBaseUrl)}] : [];
                }),
                videos: parsedVideos,
                diagnostics: {
                  hasSearchRenderer: Boolean(data.contents?.twoColumnSearchResultsRenderer),
                  hasBrowseRenderer: Boolean(data.contents?.twoColumnBrowseResultsRenderer),
                  hasSignInPromo,
                  estimatedResults: String(data.estimatedResults ?? ''),
                  domWatchCount
                }
              };
            }
            """;
}
