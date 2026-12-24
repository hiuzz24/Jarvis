package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ToolRequestsAiAutoTest {

    private final ObjectMapper json = AgentProtocol.mapper();
    private final ToolRequestStore store = mock(ToolRequestStore.class);
    private final ToolPolicy policy = mock(ToolPolicy.class);
    private final AiAutoApprovalSettings aiAutoSettings = mock(AiAutoApprovalSettings.class);
    private final ToolRequests requests = new ToolRequests(store, policy, aiAutoSettings);

    private final UUID owner = UUID.randomUUID();
    private final UUID device = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final UUID connection = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();

    @BeforeEach
    void setUp() {
        when(store.replay(owner, key)).thenReturn(Optional.empty());
        when(store.now()).thenReturn(now);
        when(store.create(any(), any(), any(), any(), any(), any(), anyBoolean(), any()))
                .thenAnswer(invocation -> UUID.randomUUID());
        when(store.view(eq(owner), any())).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(1);
            return new ToolHistory.View(id, device, "MyPC", "youtube_entities",
                    json.createObjectNode(), "MEDIUM", ToolState.QUEUED, null,
                    now, now, null, null, true, null);
        });
    }

    @Test
    void whenSettingOffAiStepStillOpensApprovalEvenIfToolPolicyHasManualGrant() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(false);
        var args = json.createObjectNode().put("query", "music");
        var tool = tool("youtube_entities", "MEDIUM");
        when(policy.evaluate(owner, device, "youtube_entities", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.TRUSTED, tool, connection, null, UUID.randomUUID(), null));

        requests.propose(owner, key, device, "youtube_entities", args, ToolRequests.TrustSource.AI_AUTO, null);

        verify(policy).evaluate(owner, device, "youtube_entities", args, false);
        verify(policy, never()).evaluate(any(), any(), any(), any(), eq(true));
        verify(store).create(owner, device, tool.id(), key, args, null, false, null);
        verify(store).openApproval(any(), eq(now.plusSeconds(120)));
        verify(aiAutoSettings, never()).set(any(), any(), anyBoolean());
    }

    @Test
    void whenSettingOnSafeAiToolQueuesWithoutApprovalAndDoesNotMutateSettings() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var args = json.createObjectNode().put("query", "music");
        var tool = tool("youtube_entities", "MEDIUM");
        when(policy.evaluate(owner, device, "youtube_entities", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));

        var proposal = requests.propose(owner, key, device, "youtube_entities", args,
                ToolRequests.TrustSource.AI_AUTO, null);

        assertNull(proposal.errorCode());
        verify(policy).evaluate(owner, device, "youtube_entities", args, false);
        verify(policy, never()).evaluate(any(), any(), any(), any(), eq(true));
        verify(store).create(owner, device, tool.id(), key, args, AiAutoApproval.GRANT_ID, true, null);
        verify(store, never()).openApproval(any(), any());
        verify(aiAutoSettings, never()).set(any(), any(), anyBoolean());
    }

    @Test
    void directRequestsLockDeviceWhileAiAutoRequestsDoNot() {
        var args = json.createObjectNode().put("query", "music");
        var tool = tool("youtube_entities", "MEDIUM");
        UUID manualGrant = UUID.randomUUID();

        UUID createKey = UUID.randomUUID();
        UUID directKey = UUID.randomUUID();
        UUID aiKey = UUID.randomUUID();
        when(store.replay(owner, createKey)).thenReturn(Optional.empty());
        when(store.replay(owner, directKey)).thenReturn(Optional.empty());
        when(store.replay(owner, aiKey)).thenReturn(Optional.empty());
        when(policy.evaluate(owner, device, "youtube_entities", args, true))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.TRUSTED, tool, connection, null, manualGrant, null));
        when(policy.evaluate(owner, device, "youtube_entities", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.TRUSTED, tool, connection, null, manualGrant, null));
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);

        requests.create(owner, createKey, device, "youtube_entities", args);
        requests.propose(owner, directKey, device, "youtube_entities", args, ToolRequests.TrustSource.DIRECT, null);
        requests.propose(owner, aiKey, device, "youtube_entities", args, ToolRequests.TrustSource.AI_AUTO, null);

        verify(policy).evaluate(owner, device, "youtube_entities", args, false);
        verify(store).create(owner, device, tool.id(), createKey, args, manualGrant, false, null);
        verify(store).create(owner, device, tool.id(), directKey, args, manualGrant, false, null);
        verify(store).create(owner, device, tool.id(), aiKey, args, AiAutoApproval.GRANT_ID, true, null);
    }

    @Test
    void whenSettingOnResolvedEligibleApplicationQueuesWithoutApprovalWhileUnresolvedAppKeyOpensApproval() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var tool = tool("open_application", "LOW");
        String appId = "a".repeat(64);
        String fingerprint = "b".repeat(64);
        var resolvedArgs = json.createObjectNode().put("applicationId", appId).put("fingerprint", fingerprint);
        var eligibleApp = new ApplicationProtocol.Entry(appId, "Notepad", "Microsoft", "C:/Windows/notepad.exe",
                "EXE", "START_MENU", fingerprint, true, true, "", "");
        when(policy.evaluate(owner, device, "open_application", resolvedArgs, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, eligibleApp));

        requests.propose(owner, key, device, "open_application", resolvedArgs,
                ToolRequests.TrustSource.AI_AUTO, null);

        verify(store).create(owner, device, tool.id(), key, resolvedArgs, AiAutoApproval.GRANT_ID, true, eligibleApp);
        verify(store, never()).openApproval(any(), any());

        UUID key2 = UUID.randomUUID();
        when(store.replay(owner, key2)).thenReturn(Optional.empty());
        var unresolvedArgs = json.createObjectNode().put("appKey", "notepad");
        when(policy.evaluate(owner, device, "open_application", unresolvedArgs, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));

        requests.propose(owner, key2, device, "open_application", unresolvedArgs,
                ToolRequests.TrustSource.AI_AUTO, null);

        verify(store).create(owner, device, tool.id(), key2, unresolvedArgs, AiAutoApproval.GRANT_ID, true, null);
        verify(store, never()).openApproval(any(), any());
    }

    @Test
    void whenSettingOnSafeTextOpenQueuesWithoutAnotherApproval() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var args = json.createObjectNode().put("root", "DOCUMENTS").put("path", "notes.txt");
        var tool = tool("open_file", "MEDIUM");
        when(policy.evaluate(owner, device, "open_file", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));

        requests.propose(owner, key, device, "open_file", args, ToolRequests.TrustSource.AI_AUTO, null);

        verify(store).create(owner, device, tool.id(), key, args, AiAutoApproval.GRANT_ID, true, null);
        verify(store, never()).openApproval(any(), any());
    }

    @Test
    void whenToolBlockedPolicyDenyAlwaysWinsEvenWhenSettingOn() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var args = json.createObjectNode();
        when(policy.evaluate(owner, device, "get_system_metrics", args, false))
                .thenReturn(ToolPolicy.Decision.deny(ToolPolicy.Denial.PERMISSION_REQUIRED));

        var proposal = requests.propose(owner, key, device, "get_system_metrics", args,
                ToolRequests.TrustSource.AI_AUTO, null);

        assertNull(proposal.request());
        assertEquals("PERMISSION_REQUIRED", proposal.errorCode());
        verify(store, never()).create(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        verify(store, never()).openApproval(any(), any());
    }

    @Test
    void browserReadPageUsesVerifiedTabUrlOnly() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var tool = tool("browser_read_page", "HIGH");
        var args = json.createObjectNode();
        when(policy.evaluate(owner, device, "browser_read_page", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));

        requests.propose(owner, key, device, "browser_read_page", args,
                ToolRequests.TrustSource.AI_AUTO, "https://www.youtube.com/watch?v=abcdefghijk");

        verify(store).create(owner, device, tool.id(), key, args, AiAutoApproval.GRANT_ID, true, null);
        verify(store, never()).openApproval(any(), any());

        UUID key2 = UUID.randomUUID();
        when(store.replay(owner, key2)).thenReturn(Optional.empty());
        requests.propose(owner, key2, device, "browser_read_page", args,
                ToolRequests.TrustSource.AI_AUTO, "https://example.com/");

        verify(store).create(owner, device, tool.id(), key2, args, null, false, null);
        verify(store).openApproval(any(), eq(now.plusSeconds(120)));
    }

    @Test
    void storeRecordsDistinctAiAutoAuditEventWithoutTouchingToolPermissions() {
        JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        when(jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single()).thenReturn(now);
        AuditEvents audit = mock(AuditEvents.class);
        ToolRequestStore realStore = new ToolRequestStore(jdbc, json, audit);

        UUID id = realStore.create(owner, device, UUID.randomUUID(), key, json.createObjectNode(),
                AiAutoApproval.GRANT_ID, true, null);

        verify(audit).record(AuditEvents.Kind.TOOL_REQUEST_CREATED, owner, device, id);
        verify(audit).record(AuditEvents.Kind.TOOL_AI_AUTO_QUEUED, owner, device, id);
        verify(audit, never()).record(AuditEvents.Kind.TOOL_TRUSTED_QUEUED, owner, device, id);
        verify(jdbc, never()).sql(org.mockito.ArgumentMatchers.contains("tool_permissions"));
    }

    @Test
    void dispatcherCancelsQueuedAndRunningAiAutoRequestsIfDisabledOrBlockedBeforeDispatch() throws Exception {
        ToolRequestStore storeMock = mock(ToolRequestStore.class);
        ToolPolicy policyMock = mock(ToolPolicy.class);
        ApprovalService approvalsMock = mock(ApprovalService.class);
        ToolResults resultsMock = mock(ToolResults.class);
        AgentConnections agentsMock = mock(AgentConnections.class);
        PlatformTransactionManager txMock = mock(PlatformTransactionManager.class);
        AiAutoApprovalSettings settingsMock = mock(AiAutoApprovalSettings.class);
        ToolDispatcher dispatcher = new ToolDispatcher(storeMock, policyMock, approvalsMock, resultsMock,
                agentsMock, txMock, settingsMock);

        UUID reqId = UUID.randomUUID();
        JsonNode args = json.createObjectNode();
        var queuedView = new ToolHistory.View(reqId, device, "MyPC", "get_system_metrics", args, "LOW",
                ToolState.QUEUED, null, now, now, null, null, true, null);
        var queuedRow = new ToolRequestStore.Row(owner, now.plusSeconds(15), null, null,
                AiAutoApproval.GRANT_ID, queuedView);
        var tool = tool("get_system_metrics", "LOW");

        when(storeMock.lock(reqId)).thenReturn(Optional.of(queuedRow));
        when(storeMock.now()).thenReturn(now);
        when(policyMock.evaluate(owner, device, "get_system_metrics", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));
        when(settingsMock.isEnabled(device)).thenReturn(false);

        assertNull(dispatcher.claim(reqId));
        verify(storeMock).stopQueued(queuedRow, ToolState.CANCELLED, "TRUST_REVOKED");
        verify(storeMock, never()).claim(any(), any(), any(), any());

        var runningView = new ToolHistory.View(reqId, device, "MyPC", "get_system_metrics", args, "LOW",
                ToolState.RUNNING, null, now, now, null, null, true, null);
        var runningRow = new ToolRequestStore.Row(owner, null, connection, now.plusSeconds(15),
                AiAutoApproval.GRANT_ID, runningView);
        when(storeMock.lock(reqId)).thenReturn(Optional.of(runningRow));
        when(policyMock.evaluate(owner, device, "get_system_metrics", args, true))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null));

        dispatcher.dispatch(runningRow);
        verify(storeMock).finish(runningRow, ToolState.CANCELLED, "TRUST_REVOKED", null, now);
        verify(agentsMock, never()).sendTool(any(), any(), any(ToolProtocol.Execute.class));
        assertTrue(dispatcher.trustRevoked(runningRow,
                new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null)));
    }

    @Test
    void settingsDefaultsOffPersistsPerDeviceAndAuditsChanges() {
        JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        ToolPermissions permissionsMock = mock(ToolPermissions.class);
        AuditEvents auditMock = mock(AuditEvents.class);
        AiAutoApprovalSettings settings = new AiAutoApprovalSettings(jdbc, permissionsMock, auditMock);

        when(permissionsMock.device(owner, device, false)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(permissionsMock.device(owner, device, true)).thenReturn(ToolPermissions.DeviceAccess.ACTIVE);
        when(jdbc.sql("SELECT metadata_value FROM app_metadata WHERE metadata_key = ?")
                .param("ai_auto_approve:" + device).query(String.class).optional())
                .thenReturn(Optional.empty());

        assertFalse(settings.get(owner, device).enabled());

        var enabled = settings.set(owner, device, true);
        assertTrue(enabled.enabled());
        verify(auditMock).record(AuditEvents.Kind.AI_AUTO_APPROVE_ENABLED, owner, device);

        var disabled = settings.set(owner, device, false);
        assertFalse(disabled.enabled());
        verify(auditMock).record(AuditEvents.Kind.AI_AUTO_APPROVE_DISABLED, owner, device);

        UUID revoked = UUID.randomUUID();
        when(permissionsMock.device(owner, revoked, true)).thenReturn(ToolPermissions.DeviceAccess.REVOKED);
        var ex = assertThrows(ResponseStatusException.class, () -> settings.set(owner, revoked, true));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    private ToolRegistry.Tool tool(String code, String risk) {
        return new ToolRegistry.Tool(UUID.randomUUID(), code, code, code,
                json.createObjectNode(), risk, true, json.createArrayNode(), 15);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"DRIVE","BACKGROUND"})
    void highInputAutoQueuesOnlyWithServerOwnedRoutineEvidence(String executionMode) {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var registry=new InputPermitRegistry();requests.inputPermits(registry);
        var args=json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef")
                .put("ref","u1").put("action","type").put("effect_class","LOCAL_UI").put("text","NEXA draft")
                .put("execution_mode",executionMode).put("input_policy","ROUTINE");
        var p=registry.issue(owner,device,UUID.randomUUID(),"routine","window",args.path("binding_id").asText(),args.path("snapshot_id").asText(),"u1","type","LOCAL_UI",0,java.time.Instant.now().plusSeconds(60));
        args.put("permit_id",p.permitId());
        var observation=json.createObjectNode().put("status","OK").put("app","draft-editor")
                .put("bindingId",args.path("binding_id").asText()).put("snapshotId",args.path("snapshot_id").asText());
        observation.putArray("refs").addObject().put("r","u1").put("k","edit").putArray("p").add("value");
        assertTrue(registry.authorizeRoutine(p.permitId(),observation,args));
        var t=tool("window_input_action","HIGH");
        when(policy.evaluate(owner,device,"window_input_action",args,false))
            .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL,t,connection,null,null,null));
        requests.propose(owner,key,device,"window_input_action",args,ToolRequests.TrustSource.AI_AUTO,null);
        verify(store).create(owner,device,t.id(),key,args,AiAutoApproval.GRANT_ID,true,null);
        verify(store,never()).openApproval(any(),any());
    }

    @Test
    void highVisionReadAutoQueuesOnlyWithServerOwnedLargePayloadAuthorization() {
        when(aiAutoSettings.isEnabled(device)).thenReturn(true);
        var staging = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "nexa-vision-req-test-" + UUID.randomUUID());
        var payloadStore = new LargePayloadStore(staging.toString());
        requests.payloadStore(payloadStore);
        var runId = UUID.randomUUID();
        var alloc = payloadStore.allocate(owner, device, runId, "v1", device + ":vision",
                dev.jarvis.shared.protocol.LargePayloadProtocol.Kind.IMAGE, "image/jpeg", 1_048_576);
        var args = json.createObjectNode().put("app", "DESKTOP_SHELL").put("question", "What is visible?")
                .put("payload_ref", alloc.ref());
        var t = tool("window_vision_read", "HIGH");
        when(policy.evaluate(owner, device, "window_vision_read", args, false))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.REQUIRE_APPROVAL, t, connection, null, null, null));

        // 1. Unbound payload_ref MUST NOT auto-approve (fail-closed)
        assertFalse(payloadStore.visionAuthorizedFor(owner, device, args));
        assertFalse(payloadStore.matchesBoundVisionPayload(alloc.ref(), args));

        // 2. Bind write-once succeeds once; re-bind (same or tampered) fails
        assertTrue(payloadStore.authorizeVisionRead(alloc.ref(), owner, device, runId, "v1", device + ":vision", args));
        assertFalse(payloadStore.authorizeVisionRead(alloc.ref(), owner, device, runId, "v1", device + ":vision", args));
        assertFalse(payloadStore.authorizeVisionRead(alloc.ref(), owner, device, runId, "v1", device + ":vision",
                args.deepCopy().put("app", "other")));

        // 3. Wrong owner/device/tampered args fail closed
        assertFalse(payloadStore.visionAuthorizedFor(UUID.randomUUID(), device, args));
        assertFalse(payloadStore.visionAuthorizedFor(owner, UUID.randomUUID(), args));
        assertFalse(payloadStore.visionAuthorizedFor(owner, device, args.deepCopy().put("question", "tampered")));
        assertTrue(payloadStore.visionAuthorizedFor(owner, device, args));

        // 4. Valid server-owned authorization auto-queues with ZERO openApproval
        requests.propose(owner, key, device, "window_vision_read", args, ToolRequests.TrustSource.AI_AUTO, null);
        verify(store).create(owner, device, t.id(), key, args, AiAutoApproval.GRANT_ID, true, null);
        verify(store, never()).openApproval(any(), any());

        // 5. Revoke clears authorization immediately
        payloadStore.revoke(alloc.ref());
        assertFalse(payloadStore.visionAuthorizedFor(owner, device, args));
        assertFalse(payloadStore.matchesBoundVisionPayload(alloc.ref(), args));
    }
}
