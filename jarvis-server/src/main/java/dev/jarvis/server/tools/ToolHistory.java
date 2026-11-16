package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class ToolHistory {

    private final ToolRequestStore store;

    ToolHistory(ToolRequestStore store) {
        this.store = store;
    }

    public View get(UUID owner, UUID id) {
        return store.view(owner, id);
    }

    public List<View> list(UUID owner) {
        return store.history(owner);
    }

    public record View(UUID id, UUID deviceId, String deviceName, String toolCode, JsonNode arguments, String riskLevel,
                       ToolState status, String errorCode, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                       Approval approval, Execution execution, boolean trusted,
                       dev.jarvis.shared.protocol.ApplicationProtocol.Entry application) {
    }

    public record Approval(UUID id, ApprovalDecision status, OffsetDateTime expiresAt, OffsetDateTime decidedAt) {
    }

    public record Execution(OffsetDateTime dispatchedAt, OffsetDateTime acceptedAt,
                            OffsetDateTime finishedAt, JsonNode output) {
    }
}
