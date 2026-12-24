package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic server-side verification for web_search citations and URLs in native loop replies.
 * Ensures the model can never invent a sourceId or cite an unretrieved URL.
 */
final class WebSearchCitations {
    private static final Pattern SOURCE_TAG = Pattern.compile("\\[S([0-9]+)]");
    private static final Pattern URL_TOKEN = Pattern.compile("(?i)https?://[^\\s<>\"'`]+");
    private static final String TRAILING_PUNCT = ".,;:!?)]}>\"'";

    record Source(String sourceId, String url, String title, String retrievedAt) {}

    record Verification(boolean valid, String reason, List<Source> citedSources) {}

    private WebSearchCitations() {}

    static boolean hasWebSearchCall(List<LoopStore.Call> calls) {
        if (calls == null) return false;
        for (var c : calls) {
            if ("web_search".equals(c.code())) return true;
        }
        return false;
    }

    static Map<String, Source> collectVerifiedSources(List<LoopStore.Call> calls) {
        var sources = new LinkedHashMap<String, Source>();
        if (calls == null) return sources;
        for (var c : calls) {
            if (!"web_search".equals(c.code()) || c.result() == null
                    || !"verified".equals(c.result().path("status").asText())) {
                continue;
            }
            JsonNode data = c.result().path("data");
            String retrievedAt = data.path("retrievedAt").asText("");
            JsonNode results = data.path("results");
            if (!results.isArray()) continue;
            for (JsonNode item : results) {
                String sourceId = item.path("sourceId").asText("");
                String url = item.path("url").asText("");
                String title = item.path("title").asText("");
                if (!sourceId.isEmpty() && !url.isEmpty()) {
                    sources.put(sourceId, new Source(sourceId, url, title, retrievedAt));
                }
            }
        }
        return sources;
    }

    static Set<String> collectVerifiedUrls(List<LoopStore.Call> calls) {
        var urls = new LinkedHashSet<String>();
        if (calls == null) return urls;
        for (var c : calls) {
            if (!"web_search".equals(c.code()) || c.result() == null
                    || !"verified".equals(c.result().path("status").asText())) {
                continue;
            }
            JsonNode results = c.result().path("data").path("results");
            if (!results.isArray()) continue;
            for (JsonNode item : results) {
                String url = item.path("url").asText("");
                if (!url.isEmpty()) urls.add(url);
            }
        }
        return urls;
    }

    static Verification verify(String replyText, List<LoopStore.Call> calls) {
        String text = replyText == null ? "" : replyText;
        Map<String, Source> verifiedById = collectVerifiedSources(calls);
        Set<String> verifiedUrls = collectVerifiedUrls(calls);
        boolean usedWebSearch = hasWebSearchCall(calls);

        var citedIds = new LinkedHashSet<String>();
        Matcher tagMatcher = SOURCE_TAG.matcher(text);
        while (tagMatcher.find()) {
            String sourceId = "S" + tagMatcher.group(1);
            if (!verifiedById.containsKey(sourceId)) {
                return new Verification(false, "UNKNOWN_SOURCE_ID", List.of());
            }
            citedIds.add(sourceId);
        }

        if (usedWebSearch || !verifiedUrls.isEmpty()) {
            Matcher urlMatcher = URL_TOKEN.matcher(text);
            while (urlMatcher.find()) {
                String raw = trimTrailingPunctuation(urlMatcher.group());
                if (!verifiedUrls.contains(raw)) {
                    return new Verification(false, "UNVERIFIED_URL", List.of());
                }
            }
        }

        var citedSources = new ArrayList<Source>();
        for (String id : citedIds) {
            citedSources.add(verifiedById.get(id));
        }
        return new Verification(true, null, List.copyOf(citedSources));
    }

    static String formatWithSources(String replyText, List<Source> citedSources) {
        if (replyText == null || citedSources == null || citedSources.isEmpty()) {
            return replyText;
        }
        var missing = new ArrayList<Source>();
        for (Source s : citedSources) {
            if (!replyText.contains(s.url())) {
                missing.add(s);
            }
        }
        if (missing.isEmpty()) {
            return replyText;
        }
        var sb = new StringBuilder(replyText).append("\n\nNguồn đã kiểm chứng:");
        for (Source s : missing) {
            sb.append("\n- [").append(s.sourceId()).append("] ").append(s.title()).append(" — ").append(s.url());
        }
        return sb.toString();
    }

    private static String trimTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0 && TRAILING_PUNCT.indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return url.substring(0, end);
    }
}
