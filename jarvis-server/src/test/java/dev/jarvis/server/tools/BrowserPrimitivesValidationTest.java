package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BrowserPrimitivesValidationTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    private ObjectNode snapshotOutput(int refCount, String labelPrefix) {
        var out = json.createObjectNode()
                .put("browser", "brave")
                .put("status", "OK")
                .put("snapshotId", "snap_1234567890abcdef")
                .put("documentId", "DOC_1234567890ABCDEF")
                .put("urlHost", "vi.wikipedia.org")
                .put("title", "Wikipedia")
                .put("truncated", false);
        var refs = out.putArray("refs");
        for (int i = 1; i <= refCount; i++) {
            refs.addObject().put("r", "e" + i).put("k", i == 1 ? "input" : "link").put("n", labelPrefix + i);
        }
        return out;
    }

    private ToolHistory.View view(String code, ObjectNode args) {
        var now = OffsetDateTime.now();
        var exec = new ToolHistory.Execution(now, now, now, null);
        return new ToolHistory.View(UUID.randomUUID(), UUID.randomUUID(), "Device", code, args, "MEDIUM",
                ToolState.RUNNING, null, now, now, null, exec, false, null);
    }

    @Test
    void snapshotValidatorEnforcesSizeRefCountAndSensitiveContent() throws Exception {
        var ok = snapshotOutput(45, "Mục ");
        assertTrue(json.writeValueAsBytes(ok).length <= ToolCatalog.MAX_BROWSER_SNAPSHOT_BYTES);
        assertTrue(ToolCatalog.validOutput("browser_snapshot", ok));

        var tooManyRefs = snapshotOutput(51, "A");
        assertFalse(ToolCatalog.validOutput("browser_snapshot", tooManyRefs));

        var oversized = snapshotOutput(50, "Ten rất dài để vượt giới hạn ba phẩy năm kilobyte ");
        assertTrue(json.writeValueAsBytes(oversized).length > ToolCatalog.MAX_BROWSER_SNAPSHOT_BYTES);
        assertFalse(ToolCatalog.validOutput("browser_snapshot", oversized));

        var leaked = snapshotOutput(1, "password=secretvalue ");
        assertFalse(ToolCatalog.validOutput("browser_snapshot", leaked));

        var privateOut = json.createObjectNode()
                .put("browser", "brave").put("status", "PRIVATE")
                .put("snapshotId", "").put("documentId", "DOC_1234567890ABCDEF")
                .put("urlHost", "example.com").put("title", "")
                .put("truncated", false).put("reason", "SENSITIVE_PAGE");
        privateOut.putArray("refs");
        assertTrue(ToolCatalog.validOutput("browser_snapshot", privateOut));
    }

    @Test
    void browserTypeBlocksCredentialsAndAllowsNormalText() {
        var ok = json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e1").put("text", "Hà Nội");
        assertNotNull(ToolCatalog.arguments("browser_type", ok));

        for (String secret : List.of(
                "sk-1234567890abcdef",
                "gsk_1234567890abcdefghij",
                "password=mySecret123",
                "otp: 123456",
                "mật khẩu=abc123",
                "4111 1111 1111 1111",
                "Bearer eyJhbGciOiJIUzI1NiJ9")) {
            var bad = json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e1").put("text", secret);
            assertNull(ToolCatalog.arguments("browser_type", bad), "Expected credential rejected: " + secret);
        }
    }

    @Test
    void toolResultsVerifiesSnapshotIdDocumentIdAndRefMatch() {
        var clickArgs = json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e2");
        var clickOk = json.createObjectNode()
                .put("browser", "brave").put("status", "VERIFIED")
                .put("snapshotId", "snap_12345678").put("documentId", "DOC_12345678")
                .put("ref", "e2").put("navigated", true);
        assertTrue(ToolCatalog.validOutput("browser_click", clickOk));
        assertNull(ToolResults.resultFailure(view("browser_click", clickArgs), clickOk));

        var clickWrongSnap = clickOk.deepCopy().put("snapshotId", "snap_99999999");
        assertEquals("BROWSER_TARGET_MISMATCH", ToolResults.resultFailure(view("browser_click", clickArgs), clickWrongSnap));

        var typeArgs = json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e1").put("text", "Hà Nội");
        var typeWaiting = json.createObjectNode()
                .put("browser", "brave").put("status", "WAITING_USER")
                .put("snapshotId", "snap_12345678").put("documentId", "DOC_12345678")
                .put("ref", "e1").put("length", 0).put("reason", "SENSITIVE_FIELD");
        assertTrue(ToolCatalog.validOutput("browser_type", typeWaiting));
        assertNull(ToolResults.resultFailure(view("browser_type", typeArgs), typeWaiting));
    }

    @Test
    void aiAutoApprovalAllowsReadScrollOnlyAndRequiresApprovalForClickType() {
        assertTrue(AiAutoApproval.allows("browser_snapshot", null, json.createObjectNode().put("browser", "brave")));
        assertTrue(AiAutoApproval.allows("browser_scroll", null, json.createObjectNode().put("browser", "brave").put("direction", "down")));
        assertFalse(AiAutoApproval.allows("browser_click", null, json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e1")));
        assertFalse(AiAutoApproval.allows("browser_type", null, json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_12345678").put("ref", "e1").put("text", "Hà Nội")));
    }
}
