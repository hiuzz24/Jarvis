package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Result;

import java.util.Set;

/**
 * Checks every local tool receipt against the same {@link ToolCatalog#validOutput} contract the Server applies
 * before the Agent sends it. A receipt the Server would refuse closes the Agent socket with 1008, which then
 * fences the device until reconnect quiescence; catching it here keeps the socket and records which field broke.
 *
 * <ul>
 *   <li>Read-only observations become {@code NATIVE_ERROR}: nothing happened on screen, so nothing is lost.</li>
 *   <li>{@code window_input_action} becomes an honest {@code UNKNOWN} receipt ({@code effectOccurred=unknown}),
 *       never {@code CANCELLED}/{@code NATIVE_ERROR}, so the Server can never treat sent input as safe to replay.</li>
 *   <li>Any other tool is sent unchanged; only its shape is logged.</li>
 * </ul>
 * Logs carry shape only (keys, types, lengths, enum-like codes), never content.
 */
final class ReceiptGuard {
    static final Set<String> READ_ONLY = Set.of("list_open_windows", "uia_snapshot", "window_vision_read");

    private ReceiptGuard() {}

    static Result check(Execute request, Result result) {
        if (request == null || result == null || result.output() == null
                || ToolProtocol.OPEN_APPLICATION.equals(request.toolCode())) {
            return result;
        }
        JsonNode data = result.output().data();
        if (ToolCatalog.validOutput(request.toolCode(), data)) return result;
        String shape = shape(data);
        Result replacement = result;
        String action = "SENT_AS_IS";
        if (READ_ONLY.contains(request.toolCode())) {
            replacement = new Result(request.requestId(), null, Error.NATIVE_ERROR);
            action = "NATIVE_ERROR";
        } else if (ToolCatalog.WINDOW_INPUT_ACTION.equals(request.toolCode())) {
            var unknown = unknownInputReceipt(request);
            if (unknown != null) {
                replacement = new Result(request.requestId(), new ToolProtocol.Output(null, false, 0L, unknown), null);
                action = "UNKNOWN_EFFECT";
            }
        }
        System.err.println("NEXA receipt rejected locally tool=" + request.toolCode() + " requestId=" + request.requestId()
                + " replacement=" + action + " shape=" + shape);
        return replacement;
    }

    static ObjectNode unknownInputReceipt(Execute request) {
        var args = request.arguments();
        ObjectNode out = AgentProtocol.mapper().createObjectNode()
                .put("status", "UNKNOWN")
                .put("bindingId", args.getOrDefault("binding_id", ""))
                .put("snapshotId", args.getOrDefault("snapshot_id", ""))
                .put("ref", args.getOrDefault("ref", ""))
                .put("action", args.getOrDefault("action", ""))
                .put("effectClass", args.getOrDefault("effect_class", ""))
                .put("effectOccurred", "unknown")
                .put("verification", "NONE")
                .put("reason", "LOCAL_RECEIPT_INVALID");
        return ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out) ? out : null;
    }

    static String shape(JsonNode node) { return dev.jarvis.shared.protocol.ReceiptShape.of(node); }
}
