package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.devices.ApplicationSnapshotsTestSupport;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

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

    @Test void recognizedDownloadCannotInheritAnExistingTrustedWebsiteGrant() {
        String downloadCode="browser_open_url";
        var definition=dev.jarvis.shared.protocol.ToolCatalog.get(downloadCode);
        var tool=new ToolRegistry.Tool(toolId,downloadCode,"Download candidate","",definition.inputSchema(),"MEDIUM",true,
                json.createArrayNode().add(downloadCode),15);
        when(registry.find(downloadCode)).thenReturn(Optional.of(tool));
        when(permissions.device(owner,device,false)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(permissions.allowed(device,toolId)).thenReturn(true);
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(device,downloadCode)).thenReturn(connection);
        when(permissions.grant(device,toolId)).thenReturn(new ToolPermissions.Grant(UUID.randomUUID(),"https://example.com/",null));
        var decision=policy.evaluate(owner,device,downloadCode,json.createObjectNode().put("url","https://example.com/setup.exe"),false);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL,decision.outcome());
        assertNull(decision.grant());
        verify(permissions,never()).grant(device,toolId);
    }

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

    @Test
    void freshBrowserSnapshotWithinSixtySecondsValidatesWithoutRefresh() throws Exception {
        var ctx = new BrowserPolicyFixture(150);
        var brave = braveEntry(ctx.id, ctx.fingerprint, "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(ctx.deviceId, ctx.conn, ctx.clock.millis(), List.of(brave), null);

        ctx.clock.advanceMillis(30_000L);
        var decision = ctx.policy.evaluate(owner, ctx.deviceId, "browser_open_in", ctx.args, false);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, decision.outcome());
        verify(ctx.agents, never()).sendTool(any(), any(), any());
    }

    @Test
    void expiredBrowserSnapshotRefreshesOnceAndAllowsWhenSameIdentityReturned() throws Exception {
        var ctx = new BrowserPolicyFixture(500);
        var brave = braveEntry(ctx.id, ctx.fingerprint, "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(ctx.deviceId, ctx.conn, ctx.clock.millis(), List.of(brave), null);

        AtomicInteger refreshCalls = new AtomicInteger();
        when(ctx.agents.sendTool(eq(ctx.deviceId), eq(ctx.conn), any(ApplicationProtocol.Refresh.class)))
                .thenAnswer(call -> {
                    refreshCalls.incrementAndGet();
                    ApplicationProtocol.Refresh req = call.getArgument(2);
                    assertEquals("browsers", req.scope());
                    CompletableFuture.runAsync(() -> ApplicationSnapshotsTestSupport.deliver(
                            ctx.deviceId, ctx.conn, req.revision(), List.of(brave), null));
                    return true;
                });

        ctx.clock.advanceMillis(61_000L);
        var decision = ctx.policy.evaluate(owner, ctx.deviceId, "browser_open_in", ctx.args, false);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, decision.outcome());
        assertEquals(brave, decision.application());
        assertEquals(1, refreshCalls.get());
    }

    @Test
    void expiredBrowserSnapshotDeniesIdentityChangedWhenRefreshReturnsDifferentFingerprint() throws Exception {
        var ctx = new BrowserPolicyFixture(500);
        var original = braveEntry(ctx.id, ctx.fingerprint, "Brave Software, Inc.", true, "EXE");
        var updated = braveEntry(ctx.id, "c".repeat(64), "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(ctx.deviceId, ctx.conn, ctx.clock.millis(), List.of(original), null);

        when(ctx.agents.sendTool(eq(ctx.deviceId), eq(ctx.conn), any(ApplicationProtocol.Refresh.class)))
                .thenAnswer(call -> {
                    ApplicationProtocol.Refresh req = call.getArgument(2);
                    ApplicationSnapshotsTestSupport.deliver(ctx.deviceId, ctx.conn, req.revision(), List.of(updated), null);
                    return true;
                });

        ctx.clock.advanceMillis(61_000L);
        assertEquals(ToolPolicy.Denial.BROWSER_IDENTITY_CHANGED,
                ctx.policy.evaluate(owner, ctx.deviceId, "browser_open_in", ctx.args, false).denial());
    }

    @Test
    void expiredBrowserSnapshotDeniesSnapshotUnavailableWhenRefreshFailsOrTimesOutAndRecoversOnRetry() throws Exception {
        // 1) Agent socket sendTool returns false -> BROWSER_SNAPSHOT_UNAVAILABLE
        var sendFalseCtx = new BrowserPolicyFixture(150);
        var brave = braveEntry(sendFalseCtx.id, sendFalseCtx.fingerprint, "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(sendFalseCtx.deviceId, sendFalseCtx.conn, sendFalseCtx.clock.millis(), List.of(brave), null);
        when(sendFalseCtx.agents.sendTool(any(), any(), any(ApplicationProtocol.Refresh.class))).thenReturn(false);
        sendFalseCtx.clock.advanceMillis(61_000L);
        assertEquals(ToolPolicy.Denial.BROWSER_SNAPSHOT_UNAVAILABLE,
                sendFalseCtx.policy.evaluate(owner, sendFalseCtx.deviceId, "browser_open_in", sendFalseCtx.args, false).denial());

        // 2) Agent socket sendTool throws IOException -> BROWSER_SNAPSHOT_UNAVAILABLE
        var ioCtx = new BrowserPolicyFixture(150);
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(ioCtx.deviceId, ioCtx.conn, ioCtx.clock.millis(), List.of(brave), null);
        when(ioCtx.agents.sendTool(any(), any(), any(ApplicationProtocol.Refresh.class))).thenThrow(new IOException("closed"));
        ioCtx.clock.advanceMillis(61_000L);
        assertEquals(ToolPolicy.Denial.BROWSER_SNAPSHOT_UNAVAILABLE,
                ioCtx.policy.evaluate(owner, ioCtx.deviceId, "browser_open_in", ioCtx.args, false).denial());

        // 3) Agent returns snapshot error -> BROWSER_SNAPSHOT_UNAVAILABLE
        var errCtx = new BrowserPolicyFixture(150);
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(errCtx.deviceId, errCtx.conn, errCtx.clock.millis(), List.of(brave), null);
        when(errCtx.agents.sendTool(eq(errCtx.deviceId), eq(errCtx.conn), any(ApplicationProtocol.Refresh.class)))
                .thenAnswer(call -> {
                    ApplicationProtocol.Refresh req = call.getArgument(2);
                    ApplicationSnapshotsTestSupport.deliver(errCtx.deviceId, errCtx.conn, req.revision(), List.of(), "AGENT_SCAN_FAILED");
                    return true;
                });
        errCtx.clock.advanceMillis(61_000L);
        assertEquals(ToolPolicy.Denial.BROWSER_SNAPSHOT_UNAVAILABLE,
                errCtx.policy.evaluate(owner, errCtx.deviceId, "browser_open_in", errCtx.args, false).denial());

        // 4) Timeout (no response) -> BROWSER_SNAPSHOT_UNAVAILABLE; retry sends fresh Refresh and succeeds
        var timeoutCtx = new BrowserPolicyFixture(80);
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(timeoutCtx.deviceId, timeoutCtx.conn, timeoutCtx.clock.millis(), List.of(brave), null);
        AtomicInteger attempts = new AtomicInteger();
        when(timeoutCtx.agents.sendTool(eq(timeoutCtx.deviceId), eq(timeoutCtx.conn), any(ApplicationProtocol.Refresh.class)))
                .thenAnswer(call -> {
                    if (attempts.incrementAndGet() == 1) {
                        return true; // first attempt drops/never completes
                    }
                    ApplicationProtocol.Refresh req = call.getArgument(2);
                    ApplicationSnapshotsTestSupport.deliver(timeoutCtx.deviceId, timeoutCtx.conn, req.revision(), List.of(brave), null);
                    return true;
                });
        timeoutCtx.clock.advanceMillis(61_000L);
        assertEquals(ToolPolicy.Denial.BROWSER_SNAPSHOT_UNAVAILABLE,
                timeoutCtx.policy.evaluate(owner, timeoutCtx.deviceId, "browser_open_in", timeoutCtx.args, false).denial());
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL,
                timeoutCtx.policy.evaluate(owner, timeoutCtx.deviceId, "browser_open_in", timeoutCtx.args, false).outcome());
        assertEquals(2, attempts.get());
    }

    @Test
    void blocksIneligibleNonExeOrWrongPublisherBrowserEntriesAfterFreshOrRefreshedLookup() throws Exception {
        var cases = List.of(
                braveEntry("a".repeat(64), "b".repeat(64), "Brave Software, Inc.", false, "EXE"),
                braveEntry("a".repeat(64), "b".repeat(64), "Brave Software, Inc.", true, "AUMID"),
                braveEntry("a".repeat(64), "b".repeat(64), "Untrusted Publisher", true, "EXE")
        );
        for (var badEntry : cases) {
            // Fresh snapshot case
            var freshCtx = new BrowserPolicyFixture(150);
            ApplicationSnapshotsTestSupport.seedBrowserSnapshot(freshCtx.deviceId, freshCtx.conn, freshCtx.clock.millis(), List.of(badEntry), null);
            assertEquals(ToolPolicy.Denial.BROWSER_IDENTITY_CHANGED,
                    freshCtx.policy.evaluate(owner, freshCtx.deviceId, "browser_open_in", freshCtx.args, false).denial());

            // Expired snapshot + refresh returning same bad entry
            var refreshedCtx = new BrowserPolicyFixture(150);
            ApplicationSnapshotsTestSupport.seedBrowserSnapshot(refreshedCtx.deviceId, refreshedCtx.conn, refreshedCtx.clock.millis(), List.of(badEntry), null);
            when(refreshedCtx.agents.sendTool(eq(refreshedCtx.deviceId), eq(refreshedCtx.conn), any(ApplicationProtocol.Refresh.class)))
                    .thenAnswer(call -> {
                        ApplicationProtocol.Refresh req = call.getArgument(2);
                        ApplicationSnapshotsTestSupport.deliver(refreshedCtx.deviceId, refreshedCtx.conn, req.revision(), List.of(badEntry), null);
                        return true;
                    });
            refreshedCtx.clock.advanceMillis(61_000L);
            assertEquals(ToolPolicy.Denial.BROWSER_IDENTITY_CHANGED,
                    refreshedCtx.policy.evaluate(owner, refreshedCtx.deviceId, "browser_open_in", refreshedCtx.args, false).denial());
        }
    }

    @Test
    void lockedEvaluateDoesNotRefreshOrWaitWhenBrowserSnapshotExpired() throws Exception {
        var ctx = new BrowserPolicyFixture(3_000);
        when(permissions.device(owner, ctx.deviceId, true)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        var brave = braveEntry(ctx.id, ctx.fingerprint, "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(ctx.deviceId, ctx.conn, ctx.clock.millis(), List.of(brave), null);
        when(ctx.agents.sendTool(eq(ctx.deviceId), eq(ctx.conn), any(ApplicationProtocol.Refresh.class)))
                .thenAnswer(call -> {
                    ApplicationProtocol.Refresh req = call.getArgument(2);
                    ApplicationSnapshotsTestSupport.deliver(ctx.deviceId, ctx.conn, req.revision(), List.of(brave), null);
                    return true;
                });

        ctx.clock.advanceMillis(61_000L);
        long startedNanos = System.nanoTime();
        var decision = ctx.policy.evaluate(owner, ctx.deviceId, "browser_open_in", ctx.args, true);
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000;

        assertEquals(ToolPolicy.Denial.BROWSER_SNAPSHOT_UNAVAILABLE, decision.denial());
        assertTrue(elapsedMs < 1_000, "Expected no wait while holding device lock, took " + elapsedMs + "ms");
        verify(ctx.agents, never()).sendTool(any(), any(), any());

        assertEquals(ApplicationCatalog.BrowserLookupStatus.SNAPSHOT_UNAVAILABLE,
                ctx.catalog.verifyBrowser(ctx.deviceId, ctx.id, ctx.fingerprint, false).status());
        verify(ctx.agents, never()).sendTool(any(), any(), any());
    }

    @Test
    void lockedEvaluateUsesFreshCachedBrowserSnapshotAndPreservesIdentityChecks() throws Exception {
        var validCtx = new BrowserPolicyFixture(500);
        when(permissions.device(owner, validCtx.deviceId, true)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        var brave = braveEntry(validCtx.id, validCtx.fingerprint, "Brave Software, Inc.", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(validCtx.deviceId, validCtx.conn, validCtx.clock.millis(), List.of(brave), null);
        validCtx.clock.advanceMillis(30_000L);

        var ok = validCtx.policy.evaluate(owner, validCtx.deviceId, "browser_open_in", validCtx.args, true);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL, ok.outcome());
        assertEquals(brave, ok.application());
        verify(validCtx.agents, never()).sendTool(any(), any(), any());

        var badCtx = new BrowserPolicyFixture(500);
        when(permissions.device(owner, badCtx.deviceId, true)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        var untrusted = braveEntry(badCtx.id, badCtx.fingerprint, "Untrusted Publisher", true, "EXE");
        ApplicationSnapshotsTestSupport.seedBrowserSnapshot(badCtx.deviceId, badCtx.conn, badCtx.clock.millis(), List.of(untrusted), null);
        badCtx.clock.advanceMillis(30_000L);

        var denied = badCtx.policy.evaluate(owner, badCtx.deviceId, "browser_open_in", badCtx.args, true);
        assertEquals(ToolPolicy.Denial.BROWSER_IDENTITY_CHANGED, denied.denial());
        verify(badCtx.agents, never()).sendTool(any(), any(), any());
    }

    private final class BrowserPolicyFixture {
        final UUID deviceId = UUID.randomUUID();
        final UUID conn = UUID.randomUUID();
        final UUID browserToolId = UUID.randomUUID();
        final String id = "a".repeat(64);
        final String fingerprint = "b".repeat(64);
        final MutableClock clock = new MutableClock(1_700_000_000_000L);
        final AgentConnections localAgents = mock(AgentConnections.class);
        final AgentConnections agents = localAgents;
        final ApplicationCatalog catalog;
        final ToolPolicy policy;
        final com.fasterxml.jackson.databind.node.ObjectNode args;

        BrowserPolicyFixture(long timeoutMillis) {
            this.catalog = new ApplicationCatalog(localAgents, null, clock, Duration.ofMillis(timeoutMillis));
            this.policy = new ToolPolicy(registry, permissions, localAgents, catalog);
            this.args = browserArgs(id, fingerprint);
            var browserTool = new ToolRegistry.Tool(browserToolId, "browser_open_in", "Open in Browser",
                    "Opens URL", json.createObjectNode(), "MEDIUM", true, json.createArrayNode(), 30);
            when(registry.find("browser_open_in")).thenReturn(Optional.of(browserTool));
            when(permissions.device(owner, deviceId, false)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
            when(permissions.allowed(deviceId, browserToolId)).thenReturn(true);
            when(localAgents.online(deviceId)).thenReturn(true);
            when(localAgents.toolConnection(deviceId, "youtube_entities")).thenReturn(conn);
            when(localAgents.toolConnection(deviceId, ApplicationProtocol.CAPABILITY)).thenReturn(conn);
            when(localAgents.toolConnection(deviceId, ApplicationProtocol.BROWSER_CAPABILITY)).thenReturn(conn);
        }
    }

    private ToolRegistry.Tool tool(boolean enabled) {
        return new ToolRegistry.Tool(toolId, code, "Open Notepad", "Starts Notepad", json.createObjectNode(),
                "LOW", enabled, json.createArrayNode().add(code), 10);
    }

    private com.fasterxml.jackson.databind.node.ObjectNode browserArgs(String id, String fingerprint) {
        return json.createObjectNode()
                .put("mode", "normal")
                .put("url", "https://www.youtube.com/watch?v=ce44wXk__wY")
                .put("browser", "brave")
                .put("applicationId", id)
                .put("fingerprint", fingerprint);
    }

    private static ApplicationProtocol.Entry braveEntry(
            String id, String fingerprint, String publisher, boolean autoEligible, String mechanism) {
        return new ApplicationProtocol.Entry(
                id, "Brave", publisher,
                "C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe",
                mechanism, "APP_PATHS", fingerprint, true, autoEligible, "", "");
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong millis;

        MutableClock(long initialMillis) {
            this.millis = new AtomicLong(initialMillis);
        }

        void advanceMillis(long delta) {
            millis.addAndGet(delta);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
        @Override public long millis() { return millis.get(); }
    }
}
