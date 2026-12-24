package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Durable native-run fence, evaluated under the owner's database lock before execution. */
@FunctionalInterface
public interface ToolExecutionGuard {
    /** Unlinked legacy requests must remain eligible; false never grants execution rights. */
    boolean allows(UUID request, UUID owner, UUID device, String code, JsonNode arguments);
    default java.util.Optional<dev.jarvis.shared.protocol.ToolProtocol.ExecutionTask> executionTask(UUID request) {
        return java.util.Optional.empty();
    }
}
