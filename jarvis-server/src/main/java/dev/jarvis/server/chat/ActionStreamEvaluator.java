package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Fail-closed action streaming evaluator.
 * - Buffers partial streamed tool-call argument deltas; NEVER emits incomplete actions.
 * - Releases an action candidate ONLY after complete JSON parsing, NativeToolSchema + ToolCatalog
 *   validation, and explicit permission/approval eligibility check.
 * - Enforces dependency barriers: any step depending on a prior mutating step or snapshot binding
 *   waits for the prior step's verified execution receipt.
 * - Performs zero natural-language / Vietnamese keyword intent routing.
 */
final class ActionStreamEvaluator {
    enum GateState {
        PENDING_INCOMPLETE,
        REJECTED_INVALID,
        REJECTED_UNAUTHORIZED,
        BLOCKED_ON_PRIOR_VERIFICATION,
        READY_FOR_APPROVAL_OR_DISPATCH
    }

    record EvaluatedCall(String callId, String toolName, JsonNode arguments, GateState state, String reason) {}

    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Set<String> SNAPSHOT_DEPENDENT = Set.of(
            "surface_pointer", "browser_click", "browser_type", "uia_invoke",
            ToolCatalog.WINDOW_INPUT_ACTION, ToolCatalog.SCREEN_ANNOTATE);
    private static final Set<String> READ_ONLY_TOOLS = Set.of(
            "surface_snapshot", "uia_snapshot", "browser_snapshot", "window_vision_read",
            "get_system_metrics", "get_disk_information", "get_battery_information",
            "get_system_volume", "network_info", "media_now_playing",
            "list_open_windows", "list_allowed_roots", "find_files", "read_text_file", "web_search", "system_info");

    private final Map<String, StringBuilder> buffers = new HashMap<>();
    private final Map<String, String> toolNames = new HashMap<>();
    private final List<String> order = new ArrayList<>();
    private boolean priorMutatingUnverified = false;
    private boolean priorObservationUnverified = false;

    void onToolDelta(String callId, String toolName, String argsFragment) {
        if (callId == null || callId.isBlank()) return;
        if (!buffers.containsKey(callId)) {
            buffers.put(callId, new StringBuilder());
            order.add(callId);
        }
        if (toolName != null && !toolName.isBlank()) {
            toolNames.put(callId, toolName);
        }
        if (argsFragment != null) {
            buffers.get(callId).append(argsFragment);
        }
    }

    void markPriorStepVerified(String toolName) {
        if (READ_ONLY_TOOLS.contains(toolName)) {
            priorObservationUnverified = false;
        } else {
            priorMutatingUnverified = false;
        }
    }

    EvaluatedCall evaluate(
            String callId,
            boolean streamFinishedForCall,
            Set<String> authorizedTools,
            BiPredicate<String, JsonNode> policyPermits) {
        StringBuilder buf = buffers.get(callId);
        String tool = toolNames.get(callId);
        if (!streamFinishedForCall || buf == null || tool == null || tool.isBlank()) {
            return new EvaluatedCall(callId, tool, null, GateState.PENDING_INCOMPLETE, "STREAM_INCOMPLETE");
        }
        JsonNode parsed;
        try {
            parsed = JSON.readTree(buf.toString());
        } catch (Exception incompleteOrMalformed) {
            return new EvaluatedCall(callId, tool, null, GateState.PENDING_INCOMPLETE, "JSON_INCOMPLETE");
        }
        if (parsed == null || !parsed.isObject()) {
            return new EvaluatedCall(callId, tool, null, GateState.REJECTED_INVALID, "ARGS_NOT_OBJECT");
        }
        if (authorizedTools == null || !authorizedTools.contains(tool)) {
            return new EvaluatedCall(callId, tool, parsed, GateState.REJECTED_UNAUTHORIZED, "TOOL_NOT_AUTHORIZED");
        }
        String schemaErr = NativeToolSchema.validationError(tool, parsed);
        if (schemaErr != null || ToolCatalog.arguments(tool, parsed) == null) {
            return new EvaluatedCall(callId, tool, parsed, GateState.REJECTED_INVALID,
                    schemaErr != null ? schemaErr : "$:catalog_rejected");
        }
        if (policyPermits != null && !policyPermits.test(tool, parsed)) {
            return new EvaluatedCall(callId, tool, parsed, GateState.REJECTED_UNAUTHORIZED, "POLICY_DENIED");
        }
        boolean dependsOnPrior = priorMutatingUnverified
                || (priorObservationUnverified && SNAPSHOT_DEPENDENT.contains(tool));
        if (dependsOnPrior) {
            return new EvaluatedCall(callId, tool, parsed, GateState.BLOCKED_ON_PRIOR_VERIFICATION, "WAITING_PRIOR_RECEIPT");
        }
        if (READ_ONLY_TOOLS.contains(tool)) {
            priorObservationUnverified = true;
        } else {
            priorMutatingUnverified = true;
        }
        return new EvaluatedCall(callId, tool, parsed, GateState.READY_FOR_APPROVAL_OR_DISPATCH, null);
    }
}
