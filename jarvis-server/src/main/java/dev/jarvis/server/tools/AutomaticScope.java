package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.Set;

/** Only explicitly enumerated operations can acquire a non-application automatic scope. */
final class AutomaticScope {
    static final Set<String> READ_ONLY = Set.of("get_system_metrics", "get_disk_information",
            "get_battery_information", "get_system_volume");

    static boolean valid(String code, JsonNode scope) {
        if (scope == null || !scope.isObject()) return false;
        if (READ_ONLY.contains(code)) return scope.isEmpty();
        if ("browser_open_in".equals(code)) {
            return scope.size() == 5 && ToolCatalog.arguments(code, scope) != null
                    && "normal".equals(scope.path("mode").asText())
                    && "https://www.youtube.com/".equals(scope.path("url").asText());
        }
        return "set_system_volume".equals(code) && scope.size() == 2
                && scope.path("minPercent").isIntegralNumber() && scope.path("maxPercent").isIntegralNumber()
                && scope.path("minPercent").canConvertToInt() && scope.path("maxPercent").canConvertToInt()
                && scope.path("minPercent").asInt() >= 0 && scope.path("maxPercent").asInt() <= 100
                && scope.path("minPercent").asInt() <= scope.path("maxPercent").asInt();
    }

    static boolean matches(String code, JsonNode scope, JsonNode arguments) {
        if ("browser_open_in".equals(code)) return valid(code, scope) && scope.equals(arguments);
        return valid(code, scope) && (READ_ONLY.contains(code)
                || arguments.path("percent").asInt(-1) >= scope.path("minPercent").asInt()
                && arguments.path("percent").asInt(101) <= scope.path("maxPercent").asInt());
    }
}
