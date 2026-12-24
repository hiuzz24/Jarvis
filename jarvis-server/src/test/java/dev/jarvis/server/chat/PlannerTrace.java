package dev.jarvis.server.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.List;

/** Takes the adapter's decoded function arguments. Never log content, IDs or user-controlled fields. */
final class PlannerTrace {
    private PlannerTrace() {}

    static JsonNode masked(String decoded) {
        var json = AgentProtocol.mapper();
        var out = json.createObjectNode();
        try {
            var root = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(decoded);
            if (!root.isObject()) return out.put("unparseable", true);
            var goal = out.putObject("goal");
            for (String flag : List.of("allowPlayback", "allowOpenVideo", "ambiguous")) {
                var value = root.path("goal").path(flag);
                if (value.isBoolean()) goal.put(flag, value.asBoolean());
            }
            var steps = out.putArray("steps");
            for (var step : root.path("steps")) {
                if (steps.size() == 5) break;
                String name = step.path("tool").asText();
                var row = steps.addObject().put("tool", ToolCatalog.get(name) == null ? "<unknown>" : name);
                var requested = step.path("playbackRequested");
                if (requested.isBoolean()) row.put("playbackRequested", requested.asBoolean());
            }
            return out;
        } catch (JsonProcessingException invalid) {
            return out.put("unparseable", true);
        }
    }
}