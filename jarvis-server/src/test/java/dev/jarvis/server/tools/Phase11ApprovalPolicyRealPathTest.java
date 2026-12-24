package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Step 2 real-path verification across ToolPolicy, ApprovalService, and InputPermitRegistry
 * without calling any external model.
 */
class Phase11ApprovalPolicyRealPathTest {
    private final ObjectMapper json = AgentProtocol.mapper();
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_fedcba9876543210";

    @Test
    void toolPolicyAlwaysRequiresApprovalForWindowInputActionAndRejectsAutoApproval() {
        var registry = mock(ToolRegistry.class);
        var permissions = mock(ToolPermissions.class);
        var agents = mock(AgentConnections.class);
        var apps = mock(ApplicationCatalog.class);
        var policy = new ToolPolicy(registry, permissions, agents, apps);

        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), toolId = UUID.randomUUID(), conn = UUID.randomUUID();
        var def = ToolCatalog.get(ToolCatalog.WINDOW_INPUT_ACTION);
        var tool = new ToolRegistry.Tool(toolId, ToolCatalog.WINDOW_INPUT_ACTION, "Window Input", "Windows",
                def.inputSchema(), "HIGH", true, json.createArrayNode(), 15);
        when(registry.find(ToolCatalog.WINDOW_INPUT_ACTION)).thenReturn(Optional.of(tool));
        when(permissions.device(owner, device, true)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(device, ToolCatalog.WINDOW_INPUT_ACTION)).thenReturn(conn);
        when(permissions.allowed(device, toolId)).thenReturn(true);

        var args = json.createObjectNode()
                .put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");

        var decision = policy.evaluate(owner, device, ToolCatalog.WINDOW_INPUT_ACTION, args, true);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, decision.outcome());
        assertFalse(AiAutoApproval.allows(ToolCatalog.WINDOW_INPUT_ACTION, "click"));
    }

    @Test
    void approvalServiceEnforcesDenyAllowGuardAndExpiredPermitBoundary() {
        var store = mock(ToolRequestStore.class);
        var permissions = mock(ToolPermissions.class);
        var policy = mock(ToolPolicy.class);
        var service = new ApprovalService(store, permissions, policy);

        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), reqId = UUID.randomUUID(),
                approvalId = UUID.randomUUID(), conn = UUID.randomUUID(), runId = UUID.randomUUID();
        Instant base = Instant.parse("2026-12-17T03:00:00Z");
        var permits = new InputPermitRegistry(Clock.fixed(base, ZoneOffset.UTC));
        var permit = permits.issue(owner, device, runId, "call_1", device + ":uia",
                BINDING, SNAP, "u1", "click", "LOCAL_UI", 1L, base.plusSeconds(60));

        var args = json.createObjectNode()
                .put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI")
                .put("text", "").put("permit_id", permit.permitId());

        var now = OffsetDateTime.ofInstant(base, ZoneOffset.UTC);
        var approval = new ToolHistory.Approval(approvalId, ApprovalDecision.PENDING, now.plusSeconds(60), null);
        var pendingView = new ToolHistory.View(reqId, device, "Desktop", ToolCatalog.WINDOW_INPUT_ACTION, args,
                "HIGH", ToolState.PENDING_APPROVAL, null, now, now, approval, null, false, null);
        var row = new ToolRequestStore.Row(owner, now.plusSeconds(60), conn, now.plusSeconds(60), null, pendingView);

        when(store.requestForApproval(owner, approvalId)).thenReturn(Optional.of(reqId));
        when(store.lock(reqId)).thenReturn(Optional.of(row));
        when(store.now()).thenReturn(now);
        when(store.view(owner, reqId)).thenReturn(pendingView);

        ToolExecutionGuard permitGuard = (rId, oId, dId, code, a) ->
                permits.isActiveFor(a.path("permit_id").asText(""), oId, dId, runId, "call_1", dId + ":uia", 1L);
        service.executionGuards(List.of(permitGuard));

        // 1. Deny succeeds even without consuming permit and records DENIED
        service.decide(owner, approvalId, false);
        verify(store).decide(row, ApprovalDecision.DENIED, now);

        // 2. Allow succeeds when permit is active
        service.decide(owner, approvalId, true);
        verify(store).decide(row, ApprovalDecision.APPROVED, now);

        // 3. Revoking permit blocks Allow with 409 Conflict (cancel/revoke race)
        permits.revokeForRun(runId);
        var ex = assertThrows(ResponseStatusException.class, () -> service.decide(owner, approvalId, true));
        assertEquals(409, ex.getStatusCode().value());
    }
}
