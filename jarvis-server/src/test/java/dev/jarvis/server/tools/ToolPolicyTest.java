package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ToolPolicyTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ToolRegistry registry = mock(ToolRegistry.class);
    private final ToolPermissions permissions = mock(ToolPermissions.class);
    private final AgentConnections agents = mock(AgentConnections.class);
    private final ApplicationCatalog applications = mock(ApplicationCatalog.class);
    private final ToolPolicy policy = new ToolPolicy(registry, permissions, agents, applications);
    private final UUID owner = UUID.randomUUID();
    private final UUID device = UUID.randomUUID();
    private final UUID toolId = UUID.randomUUID();
    private final UUID connection = UUID.randomUUID();
    private final String code = "open_application";

    @Test
    void applicationTrustRequiresCatalogIdentityAndCurrentEligibleFingerprint() throws Exception {
        String id = "a".repeat(64);
        String fingerprint = "b".repeat(64);
        String changed = "c".repeat(64);
        var arguments = json.createObjectNode().put("applicationId", id).put("fingerprint", fingerprint);
        var app = new dev.jarvis.shared.protocol.ApplicationProtocol.Entry(id, "Signed application", "Publisher",
                "C:/Apps/App.exe", "EXE", "START_MENU", fingerprint, true, true, "", "");
        when(registry.find(code)).thenReturn(Optional.of(tool(true)));
        when(permissions.device(owner, device, false)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(permissions.allowed(device, toolId)).thenReturn(true);
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(device, dev.jarvis.shared.protocol.ApplicationProtocol.CAPABILITY)).thenReturn(connection);
        when(applications.find(device, id, fingerprint)).thenReturn(app);
        UUID grant = UUID.randomUUID();
        when(permissions.grant(device, toolId)).thenReturn(new ToolPermissions.Grant(grant, null,
                json.createObjectNode().put(id, fingerprint).toString()));
        assertEquals(ToolPolicy.Outcome.TRUSTED, policy.evaluate(owner, device, code, arguments, false).outcome());
        when(permissions.grant(device, toolId)).thenReturn(new ToolPermissions.Grant(grant, null,
                json.createObjectNode().put(id, changed).toString()));
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, policy.evaluate(owner, device, code, arguments, false).outcome());
        when(applications.find(device, id, fingerprint)).thenReturn(null);
        assertEquals(ToolPolicy.Outcome.DENY, policy.evaluate(owner, device, code, arguments, false).outcome());
        arguments.put("command", "cmd /c anything");
        assertEquals(ToolPolicy.Denial.INVALID_ARGUMENTS, policy.evaluate(owner, device, code, arguments, false).denial());
    }

    @Test
    void knownToolWithValidInputAndPermissionRequiresApproval() throws Exception {
        var tool = tool(true);
        when(registry.find(code)).thenReturn(Optional.of(tool));
        when(permissions.device(owner, device, false)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(permissions.allowed(device, toolId)).thenReturn(true);
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(device, code)).thenReturn(connection);

        var decision = policy.evaluate(owner, device, code, json.readTree("""
                {"appKey":"notepad"}
                """), false);

        assertTrue(ToolRegistry.implemented(code));
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, decision.outcome());
        assertEquals(tool, decision.tool());
        assertEquals(connection, decision.connection());
    }

    @Test
    void rejectsUnknownDisabledInvalidAndUnlistedApplications() throws Exception {
        var valid = json.readTree("{\"appKey\":\"notepad\"}");
        assertEquals(ToolPolicy.Denial.UNKNOWN_TOOL, policy.evaluate(owner, device, "powershell", valid, false).denial());
        when(registry.find(code)).thenReturn(Optional.of(tool(false)));
        assertEquals(ToolPolicy.Denial.TOOL_DISABLED, policy.evaluate(owner, device, code, valid, false).denial());

        when(registry.find(code)).thenReturn(Optional.of(tool(true)));
        for (String input : new String[]{"[]", "{}", "{\"appKey\":12}", "{\"appKey\":\"calc\"}",
                "{\"appKey\":\"notepad\",\"arguments\":[]}", "{\"path\":\"C:/Windows/notepad.exe\"}"}) {
            assertEquals(ToolPolicy.Denial.INVALID_ARGUMENTS,
                    policy.evaluate(owner, device, code, json.readTree(input), false).denial());
        }
        verifyNoInteractions(permissions, agents);
    }

    @Test
    void approvalExpiresAtItsDeadlineAndCannotBeDecidedTwice() {
        var expires = OffsetDateTime.parse("2026-11-11T08:00:00Z");
        assertEquals(ApprovalDecision.EXPIRED, ApprovalDecision.PENDING.decide(expires, expires, true));
        var approved = ApprovalDecision.PENDING.decide(expires, expires.minusNanos(1), true);
        assertEquals(ApprovalDecision.APPROVED, approved);
        assertEquals(ApprovalDecision.DENIED, ApprovalDecision.PENDING.decide(expires, expires.minusSeconds(1), false));
        assertThrows(IllegalStateException.class, () -> approved.decide(expires, expires.minusSeconds(1), true));
    }

    @Test
    void stateMachineRejectsSkippingApprovalAndRestartingTerminalStates() {
        assertDoesNotThrow(() -> ToolState.QUEUED.requireTransitionTo(ToolState.RUNNING));
        assertThrows(IllegalStateException.class, () -> ToolState.CREATED.requireTransitionTo(ToolState.RUNNING));
        for (ToolState state : new ToolState[]{ToolState.SUCCEEDED, ToolState.FAILED, ToolState.DENIED,
                ToolState.EXPIRED, ToolState.CANCELLED, ToolState.UNCERTAIN}) {
            assertThrows(IllegalStateException.class, () -> state.requireTransitionTo(ToolState.RUNNING));
        }
    }

    private ToolRegistry.Tool tool(boolean enabled) {
        return new ToolRegistry.Tool(toolId, code, "Open Notepad", "Starts Notepad", json.createObjectNode(),
                "LOW", enabled, json.createArrayNode().add(code), 10);
    }
}
