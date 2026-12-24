package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UiaValidationTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    @Test
    void aiAutoApprovalAllowsReadOnlyUiaSnapshotOnlyAndNeverUiaInvoke() {
        var snapArgs = json.createObjectNode().put("app", "Calculator");
        assertTrue(AiAutoApproval.allows("uia_snapshot", null, snapArgs));

        var invArgs = json.createObjectNode()
                .put("binding_id", "win_0123456789abcdef")
                .put("snapshot_id", "uia_0123456789abcdef")
                .put("ref", "u1")
                .put("pattern", "invoke");
        assertFalse(AiAutoApproval.allows("uia_invoke", null, invArgs));
        assertFalse(AiAutoApproval.allows("uia_invoke", null));
    }

    @Test
    void toolResultsVerifiesUiaSnapshotAndInvokeCorrelation() {
        var now = OffsetDateTime.now();
        var invArgs = json.createObjectNode()
                .put("binding_id", "win_0123456789abcdef")
                .put("snapshot_id", "uia_0123456789abcdef")
                .put("ref", "u1")
                .put("pattern", "invoke");
        var exec = new ToolHistory.Execution(now, now, now, null);
        var view = new ToolHistory.View(
                UUID.randomUUID(), UUID.randomUUID(), "PC", "uia_invoke",
                invArgs, "MEDIUM", ToolState.SUCCEEDED, null, now, now, null, exec, true, null);

        var okOut = json.createObjectNode()
                .put("status", "VERIFIED")
                .put("bindingId", "win_0123456789abcdef")
                .put("snapshotId", "uia_0123456789abcdef")
                .put("ref", "u1")
                .put("pattern", "invoke")
                .put("applied", true);
        assertTrue(ToolCatalog.validOutput("uia_invoke", okOut));
        assertNull(ToolResults.resultFailure(view, okOut));

        var mismatch = okOut.deepCopy().put("bindingId", "win_fedcba9876543210");
        assertEquals("UIA_TARGET_MISMATCH", ToolResults.resultFailure(view, mismatch));
    }
}
