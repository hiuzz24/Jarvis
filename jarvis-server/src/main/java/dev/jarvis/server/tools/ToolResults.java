package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections.Disconnected;
import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Accepted;
import dev.jarvis.shared.protocol.ToolProtocol.Result;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ToolResults {

    private final ToolRequestStore store;
    private final ObjectMapper json;

    ToolResults(ToolRequestStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    @Transactional
    public boolean receive(UUID device, UUID connection, Message frame) {
        UUID requestId = frame instanceof Accepted accepted ? accepted.requestId() : ((Result) frame).requestId();
        var row = store.lock(requestId).orElse(null);
        if (row == null || !device.equals(row.view().deviceId()) || !connection.equals(row.connection())) {
            return false;
        }
        if (row.view().status() != ToolState.RUNNING) {
            return true;
        }
        var execution = row.view().execution();
        if (execution.dispatchedAt() == null) {
            return false;
        }
        var now = store.now();
        if (!now.isBefore(row.executionExpires())) {
            store.finish(row, ToolState.UNCERTAIN, "RESULT_TIMEOUT", null, now);
        } else if (frame instanceof Accepted) {
            store.accepted(row, now);
        } else if (frame instanceof Result result) {
            com.fasterxml.jackson.databind.JsonNode output = null;
            String failure = result.errorCode() == null ? null : result.errorCode().name();
            if (result.output() != null) {
                boolean application = ToolProtocol.OPEN_APPLICATION.equals(row.view().toolCode())
                        && !row.view().arguments().has("applicationId");
                if (row.view().arguments().has("applicationId") && (result.output().data() == null
                        || !row.view().arguments().path("applicationId").equals(result.output().data().path("applicationId")))) return false;
                if (execution.acceptedAt() == null || (application
                        && !row.view().arguments().path("appKey").asText().equals(result.output().appKey()))) return false;
                output = application ? json.valueToTree(result.output()) : result.output().data();
                if (!ToolCatalog.validOutput(row.view().toolCode(), output)) return false;
                failure = resultFailure(row.view(), output);
            }
            store.finish(row, failure == null && output != null ? ToolState.SUCCEEDED : ToolState.FAILED,
                    failure, output, now);
        }
        return true;
    }

    static String resultFailure(ToolHistory.View tool, com.fasterxml.jackson.databind.JsonNode output) {
        if (output.has("sampledAt")) {
            var sample = java.time.Instant.parse(output.path("sampledAt").asText());
            var dispatched = tool.execution().dispatchedAt().toInstant();
            if (sample.isBefore(dispatched.minusSeconds(120)) || sample.isAfter(java.time.Instant.now().plusSeconds(120))) {
                return "STALE_EVIDENCE";
            }
        }
        return switch (tool.toolCode()) {
            case "get_process_memory" -> output.path("processes").size() <= tool.arguments().path("limit").asInt()
                    && processNamesAgree(tool, output) ? null : "PROCESS_RESULT_MISMATCH";
            case "youtube_entities" -> output.path("order").asText().equals(tool.arguments().path("order").asText("relevance"))
                    && youtubeScopeAgrees(tool, output) ? null : "YOUTUBE_RESULT_MISMATCH";
            case "set_system_volume" -> output.path("currentVolume").asInt(-1) == tool.arguments().path("percent").asInt(-2)
                    ? null : "VOLUME_NOT_CONFIRMED";
            case "browser_open_url", "browser_open_tab", "browser_search_web" -> {
                int status = output.path("status").asInt();
                yield status >= 200 && status < 400 && ToolCatalog.https(output.path("url").asText())
                        ? null : "NAVIGATION_HTTP_ERROR";
            }
            case "browser_open_in" -> output.path("url").equals(tool.arguments().path("url"))
                    && output.path("browser").equals(tool.arguments().path("browser"))
                    && ("normal".equals(tool.arguments().path("mode").asText()) ? output.path("launchPid").asLong() > 0
                        : output.path("status").asInt() >= 200 && output.path("status").asInt() < 400)
                    ? null : "NAVIGATION_HTTP_ERROR";
            case "youtube_find" -> ToolCatalog.videoUrl(output.path("url").asText())
                    && output.path("url").asText().endsWith("=" + output.path("videoId").asText())
                    && output.path("tabId").equals(tool.arguments().path("tabId")) ? null : "VIDEO_NOT_FOUND";
            case "youtube_media" -> {
                String action = tool.arguments().path("action").asText();
                String state = switch (action) {
                    case "play" -> "PLAYING_VERIFIED";
                    case "resume" -> "RESUMED_VERIFIED";
                    case "pause" -> "PAUSED_VERIFIED";
                    case "mute" -> "MUTED";
                    case "unmute" -> "UNMUTED";
                    default -> "";
                };
                yield ToolCatalog.videoUrl(output.path("url").asText())
                        && output.path("tabId").equals(tool.arguments().path("tabId"))
                        && (!action.equals("play") || output.path("url").equals(tool.arguments().path("url")))
                        && (output.path("state").asText().equals(state)
                            || action.equals("resume") && output.path("state").asText().equals("PLAYING_VERIFIED")
                            || action.equals("pause") && output.path("state").asText().equals("PAUSED"))
                        && (!(action.equals("play") || action.equals("resume")) || output.path("advancedMs").asInt() >= 250)
                        ? null : "PLAYBACK_BLOCKED";
            }
            default -> null;
        };
    }

    private static boolean processNamesAgree(ToolHistory.View tool, com.fasterxml.jackson.databind.JsonNode result) {
        if (!tool.arguments().has("name")) return true;
        String target = withoutExtension(tool.arguments().path("name").asText());
        for (var process : result.path("processes")) {
            if (!target.equals(withoutExtension(process.path("name").asText()))) return false;
        }
        return true;
    }

    private static String withoutExtension(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).replaceFirst("[.]exe$", "");
    }

    private static boolean youtubeScopeAgrees(ToolHistory.View tool, com.fasterxml.jackson.databind.JsonNode result) {
        var channel = result.path("channel");
        String target = tool.arguments().path("channel").asText();
        if (target.isEmpty()) return channel.isEmpty() && result.path("channels").isEmpty();
        if (channel.isEmpty()) return !result.path("status").asText().equals("FOUND");
        String field = target.startsWith("@") ? "handle" : target.matches("UC[A-Za-z0-9_-]{22}") ? "id" : "title";
        if (field.equals("id")) return target.equals(channel.path(field).asText());
        if (target.strip().equalsIgnoreCase(channel.path(field).asText())) return true;
        return false;
    }

    @EventListener
    @Transactional
    public void disconnected(Disconnected event) {
        for (UUID id : store.runningOn(event.connectionId())) {
            markUncertain(id, "CONNECTION_LOST");
        }
    }

    @Transactional
    public void recover() {
        for (UUID id : store.running()) {
            markUncertain(id, "SERVER_RESTARTED");
        }
    }

    private void markUncertain(UUID id, String error) {
        store.lock(id).filter(row -> row.view().status() == ToolState.RUNNING)
                .ifPresent(row -> store.finish(row, ToolState.UNCERTAIN, error, null, store.now()));
    }
}
