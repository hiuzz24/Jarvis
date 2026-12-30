package dev.jarvis.server.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned Phase B projection contract emitted from Coordinator state.
 * UI/Orb/Overlay render this single source of truth without inferring completion.
 */
public record CoordinatorProjection(
        String schemaVersion,
        UUID runId,
        UUID conversationId,
        long epoch,
        long revision,
        String state,
        String mode,
        String actionId,
        String observationId,
        String effectStatus,
        String evidenceRef,
        boolean canStop,
        boolean canResume,
        boolean approvalPending,
        String reasonCode,
        String summary,
        boolean goalVerified,
        String outcome,
        @JsonInclude(JsonInclude.Include.NON_NULL) String actionLabel) {

    public static final String SCHEMA_VERSION = "projection-v2";

    /** Clients predating labels omit the query parameter, and reject unknown schema versions. */
    CoordinatorProjection forClient(String requestedSchema) {
        if (SCHEMA_VERSION.equals(requestedSchema)) return this;
        return new CoordinatorProjection(
                "projection-v1", runId, conversationId, epoch, revision, state, mode,
                actionId, observationId, effectStatus, evidenceRef, canStop, canResume,
                approvalPending, reasonCode, summary, goalVerified, outcome, null);
    }

    private static final Set<String> OBSERVE_TOOLS = Set.of(
            "list_open_windows", "uia_snapshot", "window_vision_read");
    private static final Set<String> OWNER_PAUSE_REASONS = Set.of(
            "OWNER_PAUSED", "USER_INTERVENED", "OWNER_YIELD", "OWNER_INPUT_DURING_DISPATCH", "OWNER_INPUT_DURING_VERIFICATION");
    private static final Set<String> BLOCKED_REASONS = Set.of(
            "PRIVATE", "UAC_SECURE_DESKTOP", "BACKGROUND_UNSUPPORTED", "PAIRED_BROWSER", "CLOUD_CONSENT_REVOKED");

    public static CoordinatorProjection idle(UUID conversationId, String mode) {
        return new CoordinatorProjection(
                SCHEMA_VERSION, null, conversationId, 0L, 0L,
                "IDLE", safeMode(mode), null, null, null, null,
                false, false, false, null, "", false, null, null);
    }

    static CoordinatorProjection fromRun(
            LoopStore.Run run,
            ChatStore.Row chatRow,
            List<LoopStore.Call> calls,
            String mode) {
        return fromRun(run, chatRow, calls, mode, false);
    }

    static CoordinatorProjection fromRun(
            LoopStore.Run run,
            ChatStore.Row chatRow,
            List<LoopStore.Call> calls,
            String mode,
            boolean fencePending) {
        return fromRun(run, chatRow, calls, mode, fencePending, null, null);
    }

    static CoordinatorProjection fromRun(
            LoopStore.Run run, ChatStore.Row chatRow, List<LoopStore.Call> calls,
            String mode, boolean fencePending, String goal) {
        return fromRun(run, chatRow, calls, mode, fencePending, goal, null);
    }

    static CoordinatorProjection fromRun(
            LoopStore.Run run, ChatStore.Row chatRow, List<LoopStore.Call> calls,
            String mode, boolean fencePending, String goal, String actionLabel) {
        if (run == null) {
            return idle(chatRow == null ? null : chatRow.conversation(), mode);
        }
        var lastCall = (calls == null || calls.isEmpty()) ? null : calls.getLast();
        String actionId = lastCall == null ? null : lastCall.id();
        String observationId = extractField(lastCall == null ? null : lastCall.result(), "snapshotId");
        if (observationId == null && lastCall != null && lastCall.arguments() != null && lastCall.arguments().has("snapshot_id")) {
            String raw = lastCall.arguments().path("snapshot_id").asText("");
            if (!raw.isBlank()) observationId = raw;
        }
        String effectStatus = extractField(lastCall == null ? null : lastCall.result(), "effectOccurred");
        String evidenceRef = extractField(lastCall == null ? null : lastCall.result(), "verification");
        String resultStatus = extractField(lastCall == null ? null : lastCall.result(), "status");
        String callCode = extractField(lastCall == null ? null : lastCall.result(), "code");
        boolean stopFailed = hasStopFailed(calls);
        String reason = stopFailed
                ? "STOP_FAILED"
                : ("CANCELLED".equals(run.state()) && fencePending)
                ? "AWAITING_AGENT_QUIESCENCE"
                : "STEERING_HANDOFF_UNCERTAIN".equals(callCode)
                ? callCode
                : pausedByOwner(run,calls)
                ? "USER_INTERVENED"
                : firstNonBlank(
                        run.handoffReason(),
                        chatRow == null ? null : chatRow.error(),
                        extractField(lastCall == null ? null : lastCall.result(), "reason"));

        String projected = mapState(run, lastCall, resultStatus, reason, fencePending, stopFailed);
        boolean approvalPending = "WAIT_APPROVAL".equals(projected);
        boolean canStop = !run.terminal();
        boolean canResume = Set.of("WAIT_USER", "PAUSED_OWNER").contains(projected)
                && !"STEERING_HANDOFF_UNCERTAIN".equals(reason)
                && !fencePending
                && !stopFailed;
        String summary = chatRow != null && chatRow.reply() != null ? chatRow.reply() : "";
        boolean returning=canStop && !canResume && !approvalPending && !fencePending && !stopFailed
                && !run.stop() && BrowserReturn.pending(calls).active();
        if (returning) {
            reason=BrowserReturn.ONLY;
            summary=BrowserReturn.NOTICE;
        }
        String outcome = outcome(run, calls, goal);
        String shownLabel = returning && "EXECUTING".equals(projected) ? "Quay lại miền đã xác minh"
                : "EXECUTING".equals(projected) && actionLabel != null && !actionLabel.isBlank()
                ? actionLabel : null;
        return new CoordinatorProjection(
                SCHEMA_VERSION,
                run.id(),
                chatRow == null ? null : chatRow.conversation(),
                run.epoch(),
                run.revision(),
                projected,
                safeMode(mode),
                actionId,
                observationId,
                effectStatus,
                evidenceRef,
                canStop,
                canResume,
                approvalPending,
                reason,
                summary,
                OUTCOME_VERIFIED.equals(outcome),
                outcome,
                shownLabel);
    }

    static final String OUTCOME_ANSWERED = "ANSWERED";
    static final String OUTCOME_VERIFIED = "VERIFIED";
    static final String OUTCOME_UNVERIFIED = "UNVERIFIED";
    /** Read-only observations that can show the state of the target after an action. */
    private static final Set<String> FRESH_OBSERVATIONS = Set.of(
            "uia_snapshot", "window_vision_read", "browser_snapshot", "surface_snapshot", "browser_read_page");
    private static final Set<String> FAILED_OBSERVATION_STATUSES = Set.of(
            "NOT_FOUND", "AMBIGUOUS", "OCCLUDED", "UNAVAILABLE", "PRIVATE", "UAC_SECURE_DESKTOP", "PAIRED_BROWSER");

    /** Seeing the target again alone is not evidence of reaching the initial goal. */
    static String outcome(LoopStore.Run run, List<LoopStore.Call> calls) {
        return outcome(run, calls, null);
    }

    private static String outcome(LoopStore.Run run, List<LoopStore.Call> calls, String goal) {
        if (run == null || !"COMPLETED".equals(run.state())) return null;
        int[] marks = effectAndObservation(calls);
        if (marks[0] < 0) return OUTCOME_ANSWERED;
        if (NativeGoal.reached(goal, calls, marks[0], marks[1])) return OUTCOME_VERIFIED;
        // LaunchObservation checks the process window after activation, within the same tool call.
        // Its readback proves only this opening, never a page load or another step of a larger task.
        if ("open".equals(goal) && calls.size() == 1 && observedApplicationOpen(calls.getFirst())) return OUTCOME_VERIFIED;
        return OUTCOME_UNVERIFIED;
    }

    static boolean exactGoalReached(List<LoopStore.Call> calls, String goal) {
        if (goal==null) return false;
        int[] marks=effectAndObservation(calls);
        return NativeGoal.reached(goal,calls,marks[0],marks[1]);
    }

    private static boolean observedApplicationOpen(LoopStore.Call call) {
        var result = call.result();
        return "open_application".equals(call.code()) && "FINAL".equals(call.state()) && call.request() != null
                && "verified".equals(result.path("status").asText())
                && "AGENT_READBACK".equals(result.path("code").asText())
                && result.path("effectOccurred").isBoolean() && result.path("effectOccurred").booleanValue()
                && result.at("/data/windowVerified").isBoolean() && result.at("/data/windowVerified").booleanValue();
    }

    /**
     * True when the run changed something and a successful fresh observation came after its last effect. An input
     * receipt such as SENT_UNVERIFIED is never proof by itself; the later observation is what the model judged from.
     */
    static boolean lastEffectObserved(List<LoopStore.Call> calls) {
        int[] marks = effectAndObservation(calls);
        return marks[0] >= 0 && marks[1] > marks[0];
    }

    private static int[] effectAndObservation(List<LoopStore.Call> calls) {
        int lastEffect = -1, lastObservation = -1;
        for (int i = 0; calls != null && i < calls.size(); i++) {
            var c = calls.get(i);
            if (c.result() == null) continue;
            var effect = c.result().path("effectOccurred");
            boolean effectful = (effect.isBoolean() && effect.asBoolean()) || "unknown".equals(effect.asText(""))
                    || "SENT_UNVERIFIED".equals(extractField(c.result(), "code"));
            if (effectful && !FRESH_OBSERVATIONS.contains(c.code())) lastEffect = i;
            if (FRESH_OBSERVATIONS.contains(c.code()) && "verified".equals(c.result().path("status").asText())
                    && !FAILED_OBSERVATION_STATUSES.contains(c.result().path("data").path("status").asText())) lastObservation = i;
        }
        return new int[]{lastEffect, lastObservation};
    }

    private static boolean hasStopFailed(List<LoopStore.Call> calls) {
        if (calls == null) return false;
        for (var c : calls) {
            if (c.result() == null) continue;
            String st = extractField(c.result(), "status");
            String code = extractField(c.result(), "code");
            String reason = extractField(c.result(), "reason");
            if ("STOP_FAILED".equals(st) || "STOP_FAILED".equals(code) || "STOP_FAILED".equals(reason)
                    || "STOP_UNQUIESCED".equals(code) || "STOP_UNQUIESCED".equals(reason)
                    || "OPERATION_STILL_ALIVE".equals(reason)) {
                return true;
            }
        }
        return false;
    }

    private static String mapState(LoopStore.Run run, LoopStore.Call lastCall, String resultStatus, String reason,
                                   boolean fencePending, boolean stopFailed) {
        return switch (run.state()) {
            case "QUEUED", "THINKING", "VALIDATING" -> "DECIDING";
            case "WAITING_APPROVAL" -> "WAIT_APPROVAL";
            case "EXECUTING" -> {
                if (lastCall != null && OBSERVE_TOOLS.contains(lastCall.code())) {
                    yield "OBSERVING";
                }
                if (lastCall != null && "FINAL".equals(lastCall.state())) {
                    yield "VERIFYING";
                }
                yield "EXECUTING";
            }
            case "WAITING_USER" -> {
                if (stopFailed) yield "FAILED";
                if (reason != null && OWNER_PAUSE_REASONS.contains(reason)) yield fencePending ? "STOPPING" : "PAUSED_OWNER";
                if (reason != null && BLOCKED_REASONS.contains(reason)) yield "BLOCKED";
                yield "WAIT_USER";
            }
            case "CANCELLED" -> {
                if (stopFailed) yield "FAILED";
                if (fencePending) yield "STOPPING";
                yield "STOPPED";
            }
            case "COMPLETED", "GUIDED_HELP" -> "COMPLETED";
            case "EXPIRED", "FAILED" -> {
                if (stopFailed) yield "FAILED";
                if ("UNKNOWN".equals(resultStatus) || "SENT_UNVERIFIED".equals(resultStatus)) yield "UNKNOWN";
                if ("PARTIAL".equals(resultStatus) || "NATIVE_BATCH_STOPPED".equals(reason) || NativeNavigationCycle.PARTIAL.equals(reason)) yield "PARTIAL";
                if (reason != null && BLOCKED_REASONS.contains(reason)) yield "BLOCKED";
                yield "UNKNOWN";
            }
            default -> "UNKNOWN";
        };
    }

    // V36 intentionally persists a generic WAITING_USER handoff. Only a terminal input receipt
    // that actually handed control back can refine it. Never use an older action or UIA page text.
    private static boolean pausedByOwner(LoopStore.Run run, List<LoopStore.Call> calls) {
        if (!"WAITING_USER".equals(run.state()) || !"WAITING_USER".equals(run.handoffReason()) || calls == null)
            return false;
        for (var c : calls.reversed()) {
            JsonNode result = c.result();
            if (result == null || !"FINAL".equals(c.state())) return false;
            if ("cancelled".equals(result.path("status").asText()) && "NOT_EXECUTED".equals(result.path("code").asText()))
                continue;
            return "window_input_action".equals(c.code()) && "waiting_user".equals(result.path("status").asText())
                    && "WAITING_USER".equals(result.path("code").asText())
                    && "USER_INTERVENED".equals(result.at("/data/status").asText());
        }
        return false;
    }

    private static String safeMode(String mode) {
        if ("GUIDE".equals(mode) || "DRIVE".equals(mode)) return mode;
        return "BACKGROUND";
    }

    private static String extractField(JsonNode result, String key) {
        if (result == null || !result.isObject()) return null;
        if (result.has(key) && result.get(key).isTextual() && !result.get(key).asText().isBlank()) {
            return result.get(key).asText();
        }
        var data = result.path("data");
        if (data.isObject() && data.has(key) && data.get(key).isTextual() && !data.get(key).asText().isBlank()) {
            return data.get(key).asText();
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }
}
