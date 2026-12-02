package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * "What I just did" for the planner: a few verified results of earlier steps, reduced to an allowlist of short
 * fields so a follow-up like "đóng nó đi" has facts to point at. It is data for the model, never an instruction,
 * and Java still re-verifies every resulting step.
 */
final class RecentActions {
    static final int MAX_ITEMS = 6;
    static final int MAX_BYTES = 1200;
    static final int MAX_TEXT = 60;

    record Row(String tool, JsonNode result, JsonNode arguments, Instant at) {}

    private static final Map<String, List<String>> FIELDS = Map.ofEntries(
            Map.entry("open_application", List.of("name")),
            Map.entry("close_application", List.of("app", "closed", "waitingForUser")),
            Map.entry("focus_window", List.of("app", "title")),
            Map.entry("media_control", List.of("action")),
            Map.entry("get_system_volume", List.of("currentVolume", "muted")),
            Map.entry("set_system_volume", List.of("currentVolume", "muted")),
            Map.entry("adjust_system_volume", List.of("currentVolume", "muted")),
            Map.entry("set_system_mute", List.of("currentVolume", "muted")),
            Map.entry("browser_open_in", List.of("browser")),
            Map.entry("read_text_file", List.of("path", "chunk", "totalChunks")),
            Map.entry("list_open_windows", List.of()),
            Map.entry("browser_open_url", List.of()),
            Map.entry("write_clipboard", List.of()),
            Map.entry("lock_screen", List.of()));

    private RecentActions() {}

    /** {@code newestFirst} rows become at most six small objects, newest first, under 1200 bytes in total. */
    static ArrayNode build(List<Row> newestFirst, Instant now, ObjectMapper json) {
        var out = json.createArrayNode();
        for (Row row : newestFirst) {
            if (out.size() >= MAX_ITEMS) break;
            var allowed = FIELDS.get(row.tool());
            if (allowed == null || row.result() == null || !row.result().isObject()) continue;
            ObjectNode item = json.createObjectNode().put("tool", row.tool())
                    .put("ageSeconds", Math.max(0, Duration.between(row.at(), now).toSeconds()));
            for (String key : allowed) {
                JsonNode value = row.result().path(key);
                if (value.isTextual() && !value.asText().isBlank()) {
                    item.put(key, cut(value.asText()));
                } else if (value.isIntegralNumber() || value.isBoolean()) {
                    item.set(key, value);
                }
            }
            if ("read_text_file".equals(row.tool()) && row.arguments() != null
                    && row.arguments().path("root").asText("").matches("DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}")) {
                item.put("root", row.arguments().path("root").asText());
            }
            if ("list_open_windows".equals(row.tool())) {
                var apps = item.putArray("apps");
                for (JsonNode window : row.result().path("windows")) {
                    if (apps.size() >= 5) break;
                    if (window.path("app").isTextual()) apps.add(cut(window.path("app").asText()));
                }
            }
            String text = item.toString();
            if (ChatText.containsCredential(text) || dev.jarvis.shared.protocol.ToolCatalog.sensitive(text)) continue;
            out.add(item);
            if (ChatText.bytes(out.toString()) > MAX_BYTES) {
                out.remove(out.size() - 1);
                break;
            }
        }
        return out;
    }

    private static String cut(String text) {
        String clean = text.replaceAll("\\p{Cntrl}", " ").strip();
        return clean.length() > MAX_TEXT ? clean.substring(0, MAX_TEXT) : clean;
    }
}
