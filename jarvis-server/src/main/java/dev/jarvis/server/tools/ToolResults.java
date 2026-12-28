package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.InputInterruption;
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
    private final ToolHistory history;
    private DeviceExecutionFence executionFence;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void executionFence(DeviceExecutionFence executionFence) {
        this.executionFence = executionFence;
    }

    ToolResults(ToolRequestStore store, ObjectMapper json, ToolHistory history) {
        this.store = store;
        this.json = json;
        this.history = history;
    }

    @Transactional
    public java.util.List<UUID> reconcileHalts(UUID device, String agentSession, java.util.List<UUID> ids) {
        return reconcileHalts(device,agentSession,new ToolProtocol.Halted(ids));
    }

    @Transactional
    public java.util.List<UUID> reconcileHalts(UUID device, String agentSession, ToolProtocol.Halted halted) {
        var ids=halted.requestIds();
        if (executionFence == null) return java.util.List.of();
        var processed = new java.util.ArrayList<UUID>();
        for (UUID id : ids) {
            var row = store.lock(id).orElse(null);
            if (row == null || !device.equals(row.view().deviceId())) {
                processed.add(id);
                continue;
            }
            // A halt can arrive before the disconnect transition commits. Retry in that case.
            if (row.view().status() == ToolState.RUNNING) continue;
            if (row.view().status() == ToolState.UNCERTAIN) {
                if (executionFence.markReconnectedAgentHalted(device,id,agentSession)) {
                    var progress=halted.interruptions().get(id);
                    if (progress!=null && matches(row,progress))
                        store.recordInterruption(row,interruptedOutput(progress));
                }
            }
            processed.add(id);
        }
        return processed;
    }

    private static boolean matches(ToolRequestStore.Row row,JsonNode progress) {
        var v=row.view();
        var args=v.arguments();
        return ToolCatalog.WINDOW_INPUT_ACTION.equals(v.toolCode()) && v.execution()!=null
                && v.execution().dispatchedAt()!=null && v.execution().acceptedAt()!=null
                && InputInterruption.matches(progress,args.path("action").asText(),args.path("text").asText(""));
    }

    private JsonNode interruptedOutput(JsonNode progress) {
        return json.createObjectNode().put("status","UNKNOWN").put("effectOccurred","unknown")
                .put("verification","NONE").set("interruption",progress.deepCopy());
    }

    private static JsonNode counts(Result result) {
        if (result.interruption()!=null) return result.interruption();
        return result.output()==null || result.output().data()==null ? null : result.output().data().get("interruption");
    }

    /** Why the Server refused an Agent receipt; the socket is then closed with 1008 (policy violation). */
    public record Rejection(String code, UUID requestId, String toolCode, String shape) {}

    @Transactional
    public boolean receive(UUID device, UUID connection, Message frame) {
        return rejection(device, connection, frame) == null;
    }

    /** Same checks as {@link #receive}; returns null when accepted, otherwise the first rule that refused it. */
    @Transactional
    public Rejection rejection(UUID device, UUID connection, Message frame) {
        UUID requestId = frame instanceof Accepted accepted ? accepted.requestId() : ((Result) frame).requestId();
        var row = store.lock(requestId).orElse(null);
        if (row == null) return new Rejection("UNKNOWN_REQUEST", requestId, "", "");
        String tool = row.view().toolCode();
        if (!device.equals(row.view().deviceId())) return new Rejection("DEVICE_MISMATCH", requestId, tool, "");
        if (!connection.equals(row.connection())) return new Rejection("CONNECTION_MISMATCH", requestId, tool, "");
        var progress=frame instanceof Result r ? counts(r) : null;
        if (progress!=null) {
            if (!matches(row,progress)) return new Rejection("INTERRUPTION_MISMATCH",requestId,tool,"");
            var out=((Result)frame).output();
            if (out!=null) {
                var args=row.view().arguments();
                var data=out.data();
                if (!ToolCatalog.validOutput(tool,data)
                        || !InputInterruption.bound(data,args.path("action").asText(),args.path("text").asText(""))
                        || !args.path("binding_id").equals(data.path("bindingId"))
                        || !args.path("snapshot_id").equals(data.path("snapshotId"))
                        || !args.path("action").equals(data.path("action"))
                        || !args.path("ref").equals(data.path("ref"))
                        || !args.path("effect_class").equals(data.path("effectClass")))
                    return new Rejection("INTERRUPTION_BINDING_MISMATCH",requestId,tool,"");
            }
        }
        if (row.view().status() != ToolState.RUNNING) {
            if (progress!=null && row.view().status()==ToolState.UNCERTAIN)
                store.recordInterruption(row,interruptedOutput(progress));
            // Positive Agent halt confirmation clears the per-device steering fence without overwriting UNCERTAIN/FINAL DB state.
            // Keep the durable fence active if Agent reported STOP_FAILED or OPERATION_STILL_ALIVE!
            if (frame instanceof Result result && executionFence != null && !reportsStopUnquiesced(result)) {
                executionFence.markAgentHalted(device, requestId);
            }
            return null;
        }
        var execution = row.view().execution();
        if (execution.dispatchedAt() == null) {
            return new Rejection("NOT_DISPATCHED", requestId, tool, "");
        }
        var now = store.now();
        if (!now.isBefore(row.executionExpires())) {
            store.finish(row, ToolState.UNCERTAIN, "RESULT_TIMEOUT",
                    progress==null ? null : interruptedOutput(progress), now);
        } else if (frame instanceof Accepted) {
            store.accepted(row, now);
        } else if (frame instanceof Result result) {
            JsonNode output = progress==null ? null : interruptedOutput(progress);
            String failure = result.errorCode() == null ? null : result.errorCode().name();
            if (result.output() != null) {
                boolean isolated = ToolProtocol.OPEN_APPLICATION.equals(row.view().toolCode())
                        && "isolated_draft".equals(row.view().arguments().path("mode").asText());
                boolean application = ToolProtocol.OPEN_APPLICATION.equals(row.view().toolCode())
                        && !row.view().arguments().has("applicationId") && !isolated;
                if (isolated && (result.output().data() == null
                        || !row.view().arguments().path("appKey").equals(result.output().data().path("appKey"))
                        || !result.output().data().path("isolatedDraft").asBoolean()))
                    return new Rejection("ISOLATED_DRAFT_MISMATCH", requestId, tool, "");
                if (row.view().arguments().has("applicationId") && (result.output().data() == null
                        || !row.view().arguments().path("applicationId").equals(result.output().data().path("applicationId"))))
                    return new Rejection("APPLICATION_ID_MISMATCH", requestId, tool, "");
                if (execution.acceptedAt() == null) return new Rejection("RESULT_BEFORE_ACCEPTED", requestId, tool, "");
                if (application && !row.view().arguments().path("appKey").asText().equals(result.output().appKey()))
                    return new Rejection("APP_KEY_MISMATCH", requestId, tool, "");
                output = application ? json.valueToTree(result.output()) : result.output().data();
                if (!ToolCatalog.validOutput(row.view().toolCode(), output))
                    return new Rejection("OUTPUT_INVALID", requestId, tool, dev.jarvis.shared.protocol.ReceiptShape.of(output));
                failure = resultFailure(row.view(), output);
                if ("uia_snapshot".equals(tool))
                    output=history.retainLinks(row.owner(),device,requestId,output,failure==null);
                if ("uia_snapshot".equals(tool) && output.has("localCitation")) {
                    var safe = (com.fasterxml.jackson.databind.node.ObjectNode) output.deepCopy();
                    String address = safe.remove("localCitation").asText();
                    output = safe;
                    if (failure == null && row.view().arguments().hasNonNull("citation_for"))
                        history.rememberSource(row.owner(), device, requestId, safe, address);
                }
            }
            if (ToolCatalog.temporaryResult(row.view().toolCode(), row.view().arguments()) && failure == null && output != null) {
                history.rememberTemporaryResult(requestId, output);
                output = json.createObjectNode();
            }
            store.finish(row, failure == null && output != null ? ToolState.SUCCEEDED : ToolState.FAILED,
                    failure, output, now);
        }
        if (frame instanceof Result result && executionFence != null && !reportsStopUnquiesced(result)) {
            executionFence.markAgentHalted(device, requestId);
        }
        return null;
    }

    public static boolean reportsStopUnquiesced(Result result) {
        if (result != null && result.errorCode() == ToolProtocol.Error.STOP_UNQUIESCED) return true;
        if (result == null || result.output() == null || result.output().data() == null) {
            return false;
        }
        var data = result.output().data();
        String status = data.path("status").asText("");
        String reason = data.path("reason").asText("");
        return "STOP_FAILED".equals(status)
                || "STOP_FAILED".equals(reason)
                || "STOP_UNQUIESCED".equals(reason)
                || "OPERATION_STILL_ALIVE".equals(reason)
                || data.path("operationStillAlive").asBoolean(false);
    }

    static String resultFailure(ToolHistory.View tool, com.fasterxml.jackson.databind.JsonNode output) {
        if (output.has("sampledAt") || output.has("retrievedAt")) {
            String tsField = output.has("sampledAt") ? "sampledAt" : "retrievedAt";
            try {
                var sample = java.time.Instant.parse(output.path(tsField).asText());
                var dispatched = tool.execution().dispatchedAt().toInstant();
                if (sample.isBefore(dispatched.minusSeconds(120)) || sample.isAfter(java.time.Instant.now().plusSeconds(120))) {
                    return "STALE_EVIDENCE";
                }
            } catch (java.time.format.DateTimeParseException invalid) {
                return "STALE_EVIDENCE";
            }
        }
        if(dev.jarvis.shared.protocol.SurfacePointerProtocol.TOOLS.contains(tool.toolCode())) {
            boolean ok=output.path("surfaceId").asText().equals(tool.arguments().path("surface_id").asText());
            if("surface_pointer".equals(tool.toolCode()))ok &= output.path("snapshotId").asText().equals(tool.arguments().path("snapshot_id").asText())&&output.path("ref").equals(tool.arguments().path("ref"))&&output.path("target_ref").equals(tool.arguments().path("target_ref"))&&output.path("action").equals(tool.arguments().path("action"));
            return ok?null:"SURFACE_TARGET_MISMATCH";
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
            case "system_info", "network_info", "file_control" -> output.path("action").equals(tool.arguments().path("action"))
                    && ToolCatalog.validMachineResult(tool.toolCode(), output, tool.arguments()) ? null : "MACHINE_RESULT_MISMATCH";
            case "site_search" -> output.path("site").equals(tool.arguments().path("site"))
                    && output.path("browser").equals(tool.arguments().path("browser"))
                    && (output.path("launchPid").asLong() > 0 || "extension".equals(output.path("navigationReceipt").asText())) ? null : "NAVIGATION_FAILED";
            case "personal_tab" -> output.path("action").equals(tool.arguments().path("action"))
                    && output.path("browser").equals(tool.arguments().path("browser"))
                    && (!java.util.Set.of("pause","resume","result_index","result_title","result_random","result_channel").contains(tool.arguments().path("action").asText())
                        || "verified".equals(output.path("state").asText())) ? null : "PLAYBACK_BLOCKED";
            case "vision_counter" -> output.path("count").asInt(-1) ==
                    ("increment".equals(tool.arguments().path("action").asText()) ? 1 : 0) ? null : "COUNTER_NOT_VERIFIED";
            case "window_assist" -> "focus_editor".equals(tool.arguments().path("action").asText())
                    && (!output.path("focused").asBoolean() || output.path("documents").asInt()!=1)
                    ? "FOCUS_NOT_CONFIRMED" : null;
            case "video_control" -> output.path("action").equals(tool.arguments().path("action"))
                    && output.path("sent").asBoolean() ? null : "PLAYBACK_BLOCKED";
            case "browser_open_in" -> output.path("url").equals(tool.arguments().path("url"))
                    && output.path("browser").equals(tool.arguments().path("browser"))
                    && ("normal".equals(tool.arguments().path("mode").asText()) ? output.path("launchPid").asLong() > 0 || java.util.Set.of("extension","CURRENT","SELECTED","OPENED").contains(output.path("navigationReceipt").asText())
                        : output.path("status").asInt() >= 200 && output.path("status").asInt() < 400)
                    ? null : "NAVIGATION_HTTP_ERROR";
            case "youtube_find" -> ToolCatalog.videoUrl(output.path("url").asText())
                    && output.path("url").asText().endsWith("=" + output.path("videoId").asText())
                    && output.path("tabId").equals(tool.arguments().path("tabId")) ? null : "VIDEO_NOT_FOUND";
            case "youtube_media" -> {
                if ("seek_to".equals(tool.arguments().path("action").asText()))
                    yield ToolCatalog.validManagedMediaResult(output,tool.arguments()) ? null : "PLAYBACK_BLOCKED";
                String action = tool.arguments().path("action").asText();
                String state = switch (action) {
                    case "play" -> "PLAYING_VERIFIED";
                    case "resume" -> "RESUMED_VERIFIED";
                    case "pause" -> "PAUSED_VERIFIED";
                    case "mute" -> "MUTED";
                    case "unmute" -> "UNMUTED";
                    case "seek_forward_30" -> "SEEKED_FORWARD";
                    case "seek_back_30" -> "SEEKED_BACK";
                    default -> "";
                };
                yield ToolCatalog.videoUrl(output.path("url").asText())
                        && output.path("tabId").equals(tool.arguments().path("tabId"))
                        && (!(action.equals("play") || (action.equals("resume") || action.equals("pause")) && tool.arguments().hasNonNull("url"))
                            || output.path("url").equals(tool.arguments().path("url")))
                        && (!tool.arguments().hasNonNull("url") || output.path("url").equals(tool.arguments().path("url")))
                        && (!action.startsWith("seek_") || (output.path("advancedMs").asInt() >= 250 && output.path("advancedMs").asInt() <= 30001))
                        && (output.path("state").asText().equals(state)
                            || action.equals("resume") && output.path("state").asText().equals("PLAYING_VERIFIED")
                            || action.equals("pause") && output.path("state").asText().equals("PAUSED"))
                        && (!(action.equals("play") || action.equals("resume")) || output.path("advancedMs").asInt() >= 250)
                        ? null : "PLAYBACK_BLOCKED";
            }
            case "browser_snapshot" -> {
                String status = output.path("status").asText();
                boolean browserOk = output.path("browser").equals(tool.arguments().path("browser"));
                boolean idsOk = java.util.Set.of("PRIVATE", "WAITING_USER").contains(status)
                        || (!output.path("snapshotId").asText().isEmpty() && !output.path("documentId").asText().isEmpty());
                yield browserOk && idsOk ? null : "BROWSER_TARGET_MISMATCH";
            }
            case "browser_click", "browser_type" -> output.path("browser").equals(tool.arguments().path("browser"))
                    && output.path("snapshotId").asText().equals(tool.arguments().path("snapshot_id").asText())
                    && output.path("ref").asText().equals(tool.arguments().path("ref").asText())
                    && !output.path("documentId").asText().isEmpty()
                    ? null : "BROWSER_TARGET_MISMATCH";
            case "browser_scroll" -> {
                String status = output.path("status").asText();
                boolean ok = output.path("browser").equals(tool.arguments().path("browser"))
                        && output.path("direction").equals(tool.arguments().path("direction"))
                        && (java.util.Set.of("PRIVATE", "WAITING_USER").contains(status) || !output.path("documentId").asText().isEmpty());
                yield ok ? null : "BROWSER_TARGET_MISMATCH";
            }
            case "web_search" -> output.path("query").asText().equals(tool.arguments().path("query").asText().strip())
                    && output.path("results").size() <= tool.arguments().path("limit").asInt()
                    ? null : "WEB_SEARCH_MISMATCH";
            case "uia_snapshot" -> {
                String status = output.path("status").asText();
                boolean ok = !"OK".equals(status)
                        || (!output.path("bindingId").asText().isEmpty() && !output.path("snapshotId").asText().isEmpty());
                yield ok ? null : "UIA_TARGET_MISMATCH";
            }
            case "uia_invoke" -> output.path("bindingId").asText().equals(tool.arguments().path("binding_id").asText())
                    && output.path("snapshotId").asText().equals(tool.arguments().path("snapshot_id").asText())
                    && output.path("ref").asText().equals(tool.arguments().path("ref").asText())
                    && output.path("pattern").asText().equals(tool.arguments().path("pattern").asText())
                    ? null : "UIA_TARGET_MISMATCH";
            case "window_vision_read" -> {
                String status = output.path("status").asText();
                boolean ok = "CAPTURED".equals(status)
                        ? output.path("payloadRef").asText().equals(tool.arguments().path("payload_ref").asText())
                            && output.path("sizeBytes").asInt(0) > 0
                        : output.path("payloadRef").asText().isEmpty();
                yield ok ? null : "VISION_TARGET_MISMATCH";
            }
            case ToolCatalog.SCREEN_ANNOTATE -> {
                String act = tool.arguments().path("action").asText();
                boolean ok = output.path("action").asText().equals(act)
                        && ("clear".equals(act)
                            || (output.path("bindingId").asText().equals(tool.arguments().path("binding_id").asText())
                                && output.path("snapshotId").asText().equals(tool.arguments().path("snapshot_id").asText())
                                && output.path("ref").asText().equals(tool.arguments().path("ref").asText())));
                yield ok ? null : "OVERLAY_TARGET_MISMATCH";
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
        if (executionFence != null) {
            executionFence.markConnectionClosed(event.connectionId());
        }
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
