package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.BrowserDestination;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/** Only explicitly enumerated operations can acquire a non-application automatic scope. */
final class AutomaticScope {
    static final Set<String> READ_ONLY = Set.of("get_system_metrics", "get_disk_information",
            "get_battery_information", "get_system_volume", "get_process_memory", "youtube_entities",
            "list_open_windows", "focus_window", "media_control", "lock_screen");

    /**
     * Scope marker for "YouTube in this browser": the YouTube home page, YouTube search results and strict
     * {@code watch?v=<11 chars>} video URLs, in one verified browser identity and normal mode. Video URLs reach a
     * request only after Java resolved them from verified lookup evidence; the planner rejects model-written watch URLs.
     */
    static final String SITE_SCOPE = "siteScope";

    static boolean youtubeDestination(String url) {
        return BrowserDestination.YOUTUBE.equals(url) || "youtube".equals(BrowserDestination.searchSite(url))
                || ToolCatalog.videoUrl(url);
    }

    static boolean valid(String code, JsonNode scope) {
        if (scope == null || !scope.isObject() || ToolCatalog.interactiveOnly(code)) return false;
        if (READ_ONLY.contains(code)) return scope.isEmpty();
        if ("browser_open_in".equals(code)) {
            var wire = ((ObjectNode) scope).deepCopy();
            if (wire.has(SITE_SCOPE)) {
                if (!"youtube".equals(wire.remove(SITE_SCOPE).asText())
                        || !BrowserDestination.YOUTUBE.equals(wire.path("url").asText())) return false;
            } else if (wire.has("searchSite")) {
                String site = wire.remove("searchSite").asText();
                if (!site.equals(BrowserDestination.searchSite(wire.path("url").asText()))) return false;
            } else if (!BrowserDestination.isHome(wire.path("url").asText())) {
                return false;
            }
            return wire.size() == 5 && "normal".equals(wire.path("mode").asText())
                    && ToolCatalog.arguments(code, wire) != null;
        }
        return "set_system_volume".equals(code) && scope.size() == 2
                && scope.path("minPercent").isIntegralNumber() && scope.path("maxPercent").isIntegralNumber()
                && scope.path("minPercent").canConvertToInt() && scope.path("maxPercent").canConvertToInt()
                && scope.path("minPercent").asInt() >= 0 && scope.path("maxPercent").asInt() <= 100
                && scope.path("minPercent").asInt() <= scope.path("maxPercent").asInt();
    }

    static ObjectNode browserGrant(JsonNode arguments) {
        if (!(arguments instanceof ObjectNode request)) return null;
        var scope = request.deepCopy();
        String site = BrowserDestination.searchSite(scope.path("url").asText());
        if (ToolCatalog.videoUrl(scope.path("url").asText())) {
            // Trusting a selected video grants the YouTube site scope; the video ID itself is not retained.
            scope.put("url", BrowserDestination.YOUTUBE).put(SITE_SCOPE, "youtube");
        } else if (site != null) {
            scope.put("searchSite", site);
            // Persist the endpoint scope without retaining the owner's actual query.
            scope.put("url", BrowserDestination.search(site, "scope"));
        }
        return valid("browser_open_in", scope) ? scope : null;
    }

    static boolean matches(String code, JsonNode scope, JsonNode arguments) {
        if ("browser_open_in".equals(code)) {
            if (!valid(code, scope)) return false;
            if (scope.has(SITE_SCOPE)) {
                if (!(arguments instanceof ObjectNode wire) || ToolCatalog.arguments(code, wire) == null
                        || !youtubeDestination(wire.path("url").asText())) return false;
                var comparable = wire.deepCopy().put("url", BrowserDestination.YOUTUBE).put(SITE_SCOPE, "youtube");
                return scope.equals(comparable);
            }
            if (!scope.has("searchSite")) return scope.equals(arguments);
            if (!(arguments instanceof ObjectNode wire) || ToolCatalog.arguments(code, wire) == null
                    || !scope.path("searchSite").asText().equals(BrowserDestination.searchSite(wire.path("url").asText()))) {
                return false;
            }
            var comparable = wire.deepCopy().put("url", scope.path("url").asText())
                    .put("searchSite", scope.path("searchSite").asText());
            return scope.equals(comparable);
        }
        return valid(code, scope) && (READ_ONLY.contains(code)
                || arguments.path("percent").asInt(-1) >= scope.path("minPercent").asInt()
                && arguments.path("percent").asInt(101) <= scope.path("maxPercent").asInt());
    }
}
