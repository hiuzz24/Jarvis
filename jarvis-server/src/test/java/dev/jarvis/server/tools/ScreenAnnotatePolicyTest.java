package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScreenAnnotatePolicyTest {
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_0123456789abcdef";

    @Test void aiAutoApprovalAllowsScreenAnnotateButStillBlocksWindowInputAction() {
        var json = AgentProtocol.mapper();
        var showArgs = json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "callout").put("color", "cyan")
                .put("label", "Bấm nút này").put("step", 1).put("duration_seconds", 8);
        assertTrue(AiAutoApproval.allows(ToolCatalog.SCREEN_ANNOTATE, null, showArgs));

        var inputArgs = json.createObjectNode()
                .put("binding_id", BINDING).put("snapshot_id", SNAP).put("ref", "u1")
                .put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        assertFalse(AiAutoApproval.allows(ToolCatalog.WINDOW_INPUT_ACTION, null, inputArgs));
    }

    @Test void toolResultsRejectsMismatchedOverlayTargetAndAcceptsMatchingShowAndClear() {
        var json = AgentProtocol.mapper();
        var reqArgs = json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "box").put("color", "cyan")
                .put("label", "").put("step", 0).put("duration_seconds", 8);
        var now = OffsetDateTime.now();
        var view = new ToolHistory.View(UUID.randomUUID(), UUID.randomUUID(), "Desktop",
                ToolCatalog.SCREEN_ANNOTATE, reqArgs, "LOW", ToolState.RUNNING,
                null, now, now, null, null, true, null);

        var matching = json.createObjectNode()
                .put("status", "SHOWN").put("action", "show")
                .put("bindingId", BINDING).put("snapshotId", SNAP).put("ref", "u1")
                .put("style", "box").put("color", "cyan")
                .put("step", 0).put("durationSeconds", 8).put("visible", true);
        assertNull(ToolResults.resultFailure(view, matching));

        var mismatched = matching.deepCopy().put("ref", "u2");
        assertEquals("OVERLAY_TARGET_MISMATCH", ToolResults.resultFailure(view, mismatched));

        var clearArgs = json.createObjectNode()
                .put("action", "clear").put("binding_id", "").put("snapshot_id", "")
                .put("ref", "").put("style", "box").put("color", "cyan")
                .put("label", "").put("step", 0).put("duration_seconds", 8);
        var clearView = new ToolHistory.View(UUID.randomUUID(), UUID.randomUUID(), "Desktop",
                ToolCatalog.SCREEN_ANNOTATE, clearArgs, "LOW", ToolState.RUNNING,
                null, now, now, null, null, true, null);
        var clearOut = json.createObjectNode()
                .put("status", "CLEARED").put("action", "clear")
                .put("bindingId", "").put("snapshotId", "").put("ref", "")
                .put("style", "box").put("color", "cyan")
                .put("step", 0).put("durationSeconds", 8).put("visible", false);
        assertNull(ToolResults.resultFailure(clearView, clearOut));
    }

    @Test void revokingScreenAnnotateOrUiaSnapshotSendsOverlayRevokeCancelToAgent() throws Exception {
        var jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.simple.JdbcClient.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        var registry = org.mockito.Mockito.mock(ToolRegistry.class);
        var agents = org.mockito.Mockito.mock(dev.jarvis.server.devices.AgentConnections.class);
        var apps = org.mockito.Mockito.mock(ApplicationCatalog.class);
        var audit = org.mockito.Mockito.mock(dev.jarvis.server.audit.AuditEvents.class);

        UUID owner = UUID.randomUUID();
        UUID device = UUID.randomUUID();
        UUID connId = UUID.randomUUID();
        UUID toolId = UUID.fromString("28e3ee75-f379-4a8d-8cf7-000000000710");

        org.mockito.Mockito.when(jdbc.sql(org.mockito.ArgumentMatchers.contains("FROM devices"))
                .params(owner, device)
                .query(org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<ToolPermissions.DeviceAccess>>any())
                .optional())
                .thenReturn(java.util.Optional.of(ToolPermissions.DeviceAccess.ACTIVE));
        var permsNode = AgentProtocol.mapper().createArrayNode().add(ToolCatalog.SCREEN_ANNOTATE);
        org.mockito.Mockito.when(registry.permissionTool(ToolCatalog.SCREEN_ANNOTATE))
                .thenReturn(java.util.Optional.of(new ToolRegistry.Tool(toolId, ToolCatalog.SCREEN_ANNOTATE, "screen annotation overlay",
                        "desc", ToolCatalog.get(ToolCatalog.SCREEN_ANNOTATE).inputSchema(), "LOW", true, permsNode, 15)));
        org.mockito.Mockito.when(agents.toolConnection(device, ToolCatalog.SCREEN_ANNOTATE)).thenReturn(connId);

        var perms = new ToolPermissions(jdbc, registry, agents, apps, audit);
        perms.set(owner, device, ToolCatalog.SCREEN_ANNOTATE, false);

        org.mockito.Mockito.verify(agents).sendTool(device, connId,
                new dev.jarvis.shared.protocol.ToolProtocol.Cancel(ToolCatalog.OVERLAY_REVOKE_REQUEST_ID));
    }
}
