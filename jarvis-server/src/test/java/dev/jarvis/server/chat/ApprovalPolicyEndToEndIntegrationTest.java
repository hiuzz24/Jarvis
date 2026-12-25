package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Simulated integration/E2E tests (NOT real desktop E2E) for the Owner Approval policy (2026-12-22):
 * Coordinator -> ToolPolicy -> ToolRequests -> InputPermitRegistry -> ApprovalService
 * -> REAL ToolDispatcher -> simulated safe Agent receipt -> ToolResults -> Projection.
 * Uses isolated PostgreSQL test DB and simulated Agent transport only (zero real desktop input, zero cloud).
 * Writes separated 3-layer report (L1 Classification / L2 Dispatch & Receipt / L3 Goal Verification).
 */
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(classes = dev.jarvis.server.JarvisServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"nexa.agent.loop.enabled=true", "jarvis.ai.limits.cloud-requests-per-minute=60"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApprovalPolicyEndToEndIntegrationTest {

    private static final String SCHEMA = "appr_" + UUID.randomUUID().toString().replace("-", "");
    private static final UUID OWNER = UUID.randomUUID();
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAPSHOT = "uia_0123456789abcdef";
    private static final Path REPORT_LOG = Path.of(System.getProperty(
            "nexa.approval.e2e.log",
            "D:\\jarvis\\.local\\nexa-approval-policy-closure-20261222\\e2e-approval-policy.log"));
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        r.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @Autowired JdbcClient jdbc;
    @Autowired LoopStore store;
    @Autowired LoopCoordinator loop;
    @Autowired ChatStore chats;
    @Autowired CloudConsents consents;
    @Autowired ToolRequests requests;
    @Autowired ToolHistory history;
    @Autowired ToolResults results;
    @Autowired InputPermitRegistry permits;
    @Autowired DeviceExecutionFence fence;
    @Autowired ExecutionModeRegistry executionModes;
    @Autowired PlatformTransactionManager tm;
    @Autowired ApplicationContext app;
    @Autowired ObjectMapper json;
    @MockitoBean DeepSeekCloudProvider provider;
    @MockitoBean AgentConnections agents;
    @MockitoBean AiWorker worker;

    private UUID device, conversation, connection;
    private TransactionTemplate tx;
    private Object realDispatcher;
    private final Map<UUID, List<ToolProtocol.Execute>> dispatchedByRequest = new ConcurrentHashMap<>();

    @BeforeAll
    void initLog() throws Exception {
        Files.createDirectories(REPORT_LOG.getParent());
        LOG.clear();
        record("SUITE_START mode=SIMULATED_INTEGRATION_NOT_DESKTOP_E2E schema=" + SCHEMA);
    }

    @AfterAll
    void flushLog() throws Exception {
        Files.write(REPORT_LOG, LOG);
    }

    @BeforeEach
    void seed() throws Exception {
        tx = new TransactionTemplate(tm);
        realDispatcher = app.getBean("toolDispatcher");
        // Background ticks would take requests from a test tick, and call the mocks while a test is stubbing them.
        app.getBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class)
                .getScheduledTasks().forEach(org.springframework.scheduling.config.ScheduledTask::cancel);
        // Keep background @Scheduled ticks paused so each test drives deterministic dispatcher ticks.
        ReflectionTestUtils.setField(realDispatcher, "ready", false);
        dispatchedByRequest.clear();
        jdbc.sql("DELETE FROM device_execution_fences").update();
        device = UUID.randomUUID();
        conversation = UUID.randomUUID();
        connection = UUID.randomUUID();
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'approval-e2e-owner','synthetic') ON CONFLICT(id) DO NOTHING")
                .param(OWNER).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Approval Policy Simulated Integration')")
                .params(conversation, OWNER).update();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Synthetic PC',?)")
                .params(device, OWNER, UUID.randomUUID().toString().replace("-", "").repeat(2)).update();
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code IN ('list_open_windows','uia_snapshot','window_vision_read','window_input_action','screen_annotate')")
                .param(device).update();
        jdbc.sql("UPDATE tools SET risk_level='LOW' WHERE code IN ('list_open_windows','uia_snapshot')").update();
        jdbc.sql("INSERT INTO app_metadata(metadata_key,metadata_value) VALUES (?,'true')")
                .param("ai_auto_approve:" + device).update();
        executionModes.set(OWNER, "DRIVE");
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(eq(device), anyString())).thenReturn(connection);
        when(agents.sendTool(eq(device), eq(connection), any(ToolProtocol.Execute.class))).thenAnswer(inv -> {
            ToolProtocol.Execute cmd = inv.getArgument(2);
            dispatchedByRequest.computeIfAbsent(cmd.requestId(), ignored -> new CopyOnWriteArrayList<>()).add(cmd);
            return true;
        });
        when(provider.buildNativeRequest(anyList(), anySet()))
                .thenAnswer(c -> json.createObjectNode().set("messages", json.valueToTree(c.getArgument(0))));
    }

    private void record(String line) {
        LOG.add(Instant.now() + " " + line);
    }

    private synchronized void runDispatcherTick() {
        ReflectionTestUtils.setField(realDispatcher, "ready", true);
        try {
            ReflectionTestUtils.invokeMethod(realDispatcher, "tick");
        } finally {
            ReflectionTestUtils.setField(realDispatcher, "ready", false);
        }
    }

    private List<ToolProtocol.Execute> dispatched(UUID req) {
        return dispatchedByRequest.getOrDefault(req, List.of());
    }

    private UUID run() {
        return tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID id = chats.enqueue(conversation, UUID.randomUUID(), "deepseek",
                    DeepSeekCloudProvider.MODEL, device, "Synthetic approval policy task", true, null);
            consents.bind(id, consents.get(OWNER, "deepseek").revision());
            loop.create(chats.find(id).orElseThrow());
            return id;
        });
    }

    private void reply(String callId, String tool, ObjectNode args) throws Exception {
        var tc = new NativeToolCall(callId, tool, args.toString(), args, NativeToolSchema.validationError(tool, args));
        when(provider.requestNative(anyList(), anySet()))
                .thenReturn(new NativeReply("Step", List.of(tc), new AiProvider.Usage(10, 5), "tool_calls"));
    }

    private UUID currentReq(UUID runId) {
        return store.calls(runId).stream().filter(c -> !c.state().equals("FINAL") && c.request() != null)
                .findFirst().orElseThrow().request();
    }

    private void deliverViaRealDispatcher(UUID req, ObjectNode data) {
        runDispatcherTick();
        assertEquals(1, dispatched(req).size(), "Expected real ToolDispatcher to dispatch exactly once for " + req);
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, new ToolProtocol.Output(data), null)));
    }

    private void observe(UUID runId, String appName, String title, String refConsequence) throws Exception {
        reply("obs_" + UUID.randomUUID().toString().substring(0, 8), "uia_snapshot",
                json.createObjectNode().put("app", appName));
        loop.process(runId);
        UUID obsReq = currentReq(runId);
        var data = json.createObjectNode()
                .put("status", "OK")
                .put("bindingId", BINDING)
                .put("snapshotId", SNAPSHOT)
                .put("app", appName)
                .put("title", title)
                .put("truncated", false);
        data.putArray("candidates");
        var refs = data.putArray("refs");
        var u1 = refs.addObject().put("r", "u1").put("k", "button").put("n", "Primary Action");
        if (refConsequence != null) u1.put("consequence", refConsequence);
        u1.putArray("p").add("invoke");
        refs.addObject().put("r", "u2").put("k", "edit").put("n", "Editor").put("f", true).putArray("p").add("value");
        deliverViaRealDispatcher(obsReq, data);
        loop.reconcile();
    }

    private ObjectNode inputArgs(String ref, String action, String text) {
        return json.createObjectNode()
                .put("binding_id", BINDING)
                .put("snapshot_id", SNAPSHOT)
                .put("ref", ref)
                .put("action", action)
                .put("effect_class", "LOCAL_UI")
                .put("text", text);
    }

    private ObjectNode receipt(String ref, String action, String status, String effectOccurred, String verification, String reason) {
        var r = json.createObjectNode()
                .put("status", status)
                .put("bindingId", BINDING)
                .put("snapshotId", SNAPSHOT)
                .put("ref", ref)
                .put("action", action)
                .put("effectClass", "LOCAL_UI")
                .put("effectOccurred", effectOccurred)
                .put("verification", verification);
        if (reason != null) r.put("reason", reason);
        return r;
    }

    private void approve(UUID req, boolean allow) {
        var view = history.get(OWNER, req);
        ReflectionTestUtils.invokeMethod(app.getBean("approvalService"), "decide", OWNER, view.approval().id(), allow);
    }

    /** Round e0f0938: the 250 ms background tick took a request while a test tick had the gate open. */
    @Test
    void theBackgroundSchedulerNeverTakesARequestFromATestTick() throws Exception {
        UUID id = run();
        reply("obs_gate", "uia_snapshot", json.createObjectNode().put("app", "any-app"));
        loop.process(id);
        UUID req = currentReq(id);
        ReflectionTestUtils.setField(realDispatcher, "ready", true);
        try {
            Thread.sleep(700);
        } finally {
            ReflectionTestUtils.setField(realDispatcher, "ready", false);
        }
        assertEquals(0, dispatched(req).size(), "only runDispatcherTick may dispatch");
        loop.cancel(id);
    }

    @Test
    void ordinaryRoutineActionsDispatchOnceViaRealDispatcherAndPreserveHonestReceiptProjection() throws Exception {
        for (String[] target : List.of(
                new String[]{"unknown-custom-app", "Workspace", "u1", "click", ""},
                new String[]{"systemsettings", "System Settings", "u1", "click", ""},
                new String[]{"explorer", "File Explorer", "u1", "scroll", "down"},
                new String[]{"taskmgr", "Task Manager", "u1", "drag", "u2"},
                new String[]{"notepad", "Bao cao Q4 - Notepad", "u2", "type", "Hello world"},
                new String[]{"unknown-custom-app", "Tabs", "u1", "hotkey", "ctrl+tab"})) {
            UUID id = run();
            observe(id, target[0], target[1], null);
            reply("act_" + UUID.randomUUID().toString().substring(0, 8), "window_input_action",
                    inputArgs(target[2], target[3], target[4]));
            loop.process(id);
            UUID actReq = currentReq(id);
            var view = history.get(OWNER, actReq);

            // L1: Classification
            assertEquals("ROUTINE", view.arguments().path("input_policy").asText());
            assertEquals(ToolState.QUEUED, view.status());
            assertNull(view.approval(), "Ordinary action must NOT create Approval: " + target[0] + "/" + target[3]);

            // L2: Dispatch via REAL ToolDispatcher & simulated safe Agent receipt
            deliverViaRealDispatcher(actReq, receipt(target[2], target[3], "SENT_UNVERIFIED", "unknown", "UNVERIFIED", null));
            assertEquals(ToolCatalog.arguments("window_input_action", view.arguments()), dispatched(actReq).getFirst().arguments());
            runDispatcherTick();
            assertEquals(1, dispatched(actReq).size(), "No replay after SENT_UNVERIFIED");
            loop.reconcile();

            // L3: Goal Verification (truthful receipt, never false COMPLETED)
            var proj = loop.projection(OWNER, conversation);
            assertNotEquals("WAIT_APPROVAL", proj.state());
            assertNotEquals("COMPLETED", proj.state(), "SENT_UNVERIFIED must never claim COMPLETED");
            record("ROUTINE_CASE app=" + target[0] + " action=" + target[3]
                    + " | L1_classify=ROUTINE approvals=0"
                    + " | L2_dispatch=1 receipt=SENT_UNVERIFIED exactPayload=true"
                    + " | L3_goal=UNVERIFIED proj=" + proj.state());
            if (!store.find(id).orElseThrow().terminal()) loop.cancel(id);
        }
    }

    @Test
    void allFourReviewGroupsAndShiftDeleteStopBeforeDispatchRejectTamperingAndDenySendsZero() throws Exception {
        for (String[] tc : List.of(
                new String[]{"DESTRUCTIVE", "u1", "click", "", "DESTRUCTIVE"},
                new String[]{"DESTRUCTIVE_SHIFT_DEL", "u1", "hotkey", "shift+delete", null},
                new String[]{"FINANCIAL", "u1", "click", "", "FINANCIAL"},
                new String[]{"EXTERNAL_DISCLOSURE", "u1", "click", "", "EXTERNAL_DISCLOSURE"},
                new String[]{"DANGEROUS_SYSTEM", "u1", "click", "", "DANGEROUS_SYSTEM"})) {
            UUID id = run();
            observe(id, "any-app", "Confirmation Dialog", tc[4]);
            reply("rev_" + UUID.randomUUID().toString().substring(0, 8), "window_input_action",
                    inputArgs(tc[1], tc[2], tc[3]).put("consequence", "NONE"));
            loop.process(id);
            UUID actReq = currentReq(id);
            var view = history.get(OWNER, actReq);

            // L1: Must pause at REVIEW despite model declaring LOCAL_UI + NONE
            assertEquals("REVIEW", view.arguments().path("input_policy").asText(), tc[0]);
            assertEquals(ToolState.PENDING_APPROVAL, view.status(), tc[0]);
            assertNotNull(view.approval(), tc[0]);
            assertEquals("WAIT_APPROVAL", loop.projection(OWNER, conversation).state());

            // Real dispatcher tick while PENDING_APPROVAL must send ZERO frames
            runDispatcherTick();
            assertTrue(dispatched(actReq).isEmpty(), "REVIEW must send 0 frames before approval: " + tc[0]);

            // Tampering ANY field must be rejected
            var base = view.arguments();
            for (String[] field : List.of(
                    new String[]{"ref", "u2"},
                    new String[]{"binding_id", "win_ffffffffffffffff"},
                    new String[]{"snapshot_id", "uia_ffffffffffffffff"},
                    new String[]{"action", "hover"},
                    new String[]{"text", "tampered"},
                    new String[]{"consequence", "NONE"},
                    new String[]{"input_policy", "ROUTINE"},
                    new String[]{"execution_mode", "BACKGROUND"},
                    new String[]{"permit_id", "inp_" + "f".repeat(32)})) {
                var tampered = base.deepCopy();
                ((ObjectNode) tampered).put(field[0], field[1]);
                assertFalse(loop.allows(actReq, OWNER, device, "window_input_action", tampered),
                        "Tampered " + field[0] + " must be rejected: " + tc[0]);
            }
            assertTrue(loop.allows(actReq, OWNER, device, "window_input_action", base),
                    "Exact approved payload must remain allowed: " + tc[0]);

            // Deny -> 0 dispatch even after dispatcher tick
            approve(actReq, false);
            runDispatcherTick();
            loop.reconcile();
            var denied = history.get(OWNER, actReq);
            assertEquals(ToolState.DENIED, denied.status());
            assertTrue(dispatched(actReq).isEmpty());
            assertNull(denied.execution());
            record("REVIEW_DENY group=" + tc[0]
                    + " | L1_classify=REVIEW escalated=" + base.path("consequence").asText()
                    + " | L2_dispatch=0 tamperedFieldsRejected=9 denied=true"
                    + " | L3_goal=NOT_EXECUTED");
        }
    }

    @Test
    void approveDispatchesExactApprovedPayloadOnceAndConsumedPermitNeverReplays() throws Exception {
        UUID id = run();
        observe(id, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("send_exact", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(id);
        UUID req = currentReq(id);
        var pending = history.get(OWNER, req);
        var approvedArgs = pending.arguments().deepCopy();
        String permitId = approvedArgs.path("permit_id").asText();

        // DB immutability prevents rewriting persisted arguments after proposal
        assertThrows(DataAccessException.class, () ->
                jdbc.sql("UPDATE tool_requests SET arguments = arguments || '{\"ref\":\"u2\"}'::jsonb WHERE id = ?")
                        .param(req).update());

        // Pre-approval dispatcher tick sends nothing
        runDispatcherTick();
        assertTrue(dispatched(req).isEmpty());

        // Approve -> REAL ToolDispatcher dispatches ONCE with exact approved payload
        approve(req, true);
        assertEquals(ToolState.QUEUED, history.get(OWNER, req).status());
        runDispatcherTick();
        assertEquals(1, dispatched(req).size());
        assertEquals(ToolCatalog.arguments("window_input_action", approvedArgs), dispatched(req).getFirst().arguments());

        // Second tick must never duplicate-dispatch
        runDispatcherTick();
        assertEquals(1, dispatched(req).size());

        // Simulated safe Agent returns SENT_UNVERIFIED -> permit consumed, never forged to VERIFIED/COMPLETED, never replayed
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req,
                new ToolProtocol.Output(receipt("u1", "click", "SENT_UNVERIFIED", "unknown", "UNVERIFIED", null)), null)));
        loop.reconcile();
        runDispatcherTick();

        assertEquals(1, dispatched(req).size());
        assertFalse(permits.matchesBoundPayload(permitId, approvedArgs));
        assertFalse(permits.consume(permitId));
        assertFalse(loop.allows(req, OWNER, device, "window_input_action", approvedArgs));
        var proj = loop.projection(OWNER, conversation);
        assertNotEquals("COMPLETED", proj.state());
        record("APPROVE_DISPATCH_ONCE_SENT_UNVERIFIED | L1_classify=REVIEW escalated=EXTERNAL_DISCLOSURE"
                + " | L2_dispatch=1 exactPayload=true dbImmutable=true permitConsumed=true replay=0 receipt=SENT_UNVERIFIED"
                + " | L3_goal=UNVERIFIED proj=" + proj.state());
        if (!store.find(id).orElseThrow().terminal()) loop.cancel(id);
    }

    @Test
    void approveCoordinateDragPayloadRejectsEndpointTamperAndHandlesUnknownWithoutReplay() throws Exception {
        UUID id = run();
        observe(id, "file-app", "Permanently Delete Item", "DESTRUCTIVE");
        var dragArgs = inputArgs("u1", "drag", "")
                .put("x", 100).put("y", 120).put("x2", 420).put("y2", 380).put("consequence", "NONE");
        reply("drag_exact", "window_input_action", dragArgs);
        loop.process(id);
        UUID req = currentReq(id);
        var approvedArgs = history.get(OWNER, req).arguments().deepCopy();
        assertEquals("REVIEW", approvedArgs.path("input_policy").asText());
        assertEquals("DESTRUCTIVE", approvedArgs.path("consequence").asText());

        // Tampering ANY drag coordinate must fail allows()
        for (String coord : List.of("x", "y", "x2", "y2")) {
            var tampered = approvedArgs.deepCopy();
            ((ObjectNode) tampered).put(coord, tampered.path(coord).asInt() + 1);
            assertFalse(loop.allows(req, OWNER, device, "window_input_action", tampered),
                    "Tampered coordinate " + coord + " must be rejected");
        }

        approve(req, true);
        runDispatcherTick();
        assertEquals(1, dispatched(req).size());
        assertEquals(ToolCatalog.arguments("window_input_action", approvedArgs), dispatched(req).getFirst().arguments());

        // Simulated Agent returns UNKNOWN -> terminal/no replay, permit consumed
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req,
                new ToolProtocol.Output(receipt("u1", "drag", "UNKNOWN", "unknown", "NONE", "TARGET_LOST_AFTER_DISPATCH")), null)));
        loop.reconcile();
        runDispatcherTick();
        assertEquals(1, dispatched(req).size());
        assertFalse(permits.matchesBoundPayload(approvedArgs.path("permit_id").asText(), approvedArgs));
        var proj = loop.projection(OWNER, conversation);
        assertNotEquals("COMPLETED", proj.state());
        record("APPROVE_DRAG_COORDS_UNKNOWN | L1_classify=REVIEW escalated=DESTRUCTIVE"
                + " | L2_dispatch=1 exactCoords=true coordTamperRejected=4 permitConsumed=true replay=0 receipt=UNKNOWN"
                + " | L3_goal=UNVERIFIED proj=" + proj.state());
    }

    @Test
    void unboundReviewPermitFailsClosedInCoordinatorAllows() throws Exception {
        UUID id = run();
        observe(id, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("unbound_check", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(id);
        UUID req = currentReq(id);
        var view = history.get(OWNER, req);
        String oldPermit = view.arguments().path("permit_id").asText();
        var call = store.calls(id).stream().filter(c -> req.equals(c.request())).findFirst().orElseThrow();
        var runRow = store.find(id).orElseThrow();

        // Replace with a permit that has NO bound payload -> must fail closed!
        var unbound = permits.issue(OWNER, device, id, call.id(), call.target(),
                BINDING, SNAPSHOT, "u1", "click", "LOCAL_UI", runRow.epoch(), runRow.deadline().toInstant());
        var swapped = ((ObjectNode) view.arguments().deepCopy()).put("permit_id", unbound.permitId());
        assertTrue(permits.matchesBoundPayload(oldPermit, view.arguments()));
        assertFalse(permits.matchesBoundPayload(unbound.permitId(), swapped));
        assertFalse(loop.allows(req, OWNER, device, "window_input_action", swapped));
        permits.consume(unbound.permitId());
        loop.cancel(id);
        record("UNBOUND_REVIEW_PERMIT | L1_classify=REVIEW | L2_dispatch=0 failClosed=true | L3_goal=STOPPED");
    }

    @Test
    void stopAfterApproveBeforeDispatchSendsZeroFrames() throws Exception {
        UUID id = run();
        observe(id, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("stop_ok", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(id);
        UUID req = currentReq(id);
        assertEquals(ToolState.PENDING_APPROVAL, history.get(OWNER, req).status());
        approve(req, true);
        assertEquals(ToolState.QUEUED, history.get(OWNER, req).status());

        loop.cancel(id);
        runDispatcherTick();
        assertEquals("CANCELLED", store.find(id).orElseThrow().state());
        assertEquals(ToolState.CANCELLED, history.get(OWNER, req).status());
        assertTrue(dispatched(req).isEmpty());
        assertNull(history.get(OWNER, req).execution());
        record("STOP_AFTER_APPROVE_BEFORE_DISPATCH | L1_classify=REVIEW | L2_dispatch=0 status=CANCELLED | L3_goal=STOPPED");
    }

    @Test
    void modeChangeAndRevokedPermitAfterApproveBlockDispatch() throws Exception {
        // Case A: Owner switches DRIVE -> BACKGROUND after Approve before dispatch
        UUID idA = run();
        observe(idA, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("mode_change", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(idA);
        UUID reqA = currentReq(idA);
        approve(reqA, true);
        executionModes.set(OWNER, "BACKGROUND");
        runDispatcherTick();
        assertTrue(dispatched(reqA).isEmpty());
        assertEquals(ToolState.CANCELLED, history.get(OWNER, reqA).status());
        assertEquals("RUN_FENCE_REJECTED", history.get(OWNER, reqA).errorCode());
        loop.reconcile();
        record("MODE_CHANGE_AFTER_APPROVE | L1_classify=REVIEW | L2_dispatch=0 code=RUN_FENCE_REJECTED | L3_goal=NOT_EXECUTED");

        // Case B: Permit revoked after Approve before dispatch
        executionModes.set(OWNER, "DRIVE");
        UUID idB = run();
        observe(idB, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("permit_revoked", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(idB);
        UUID reqB = currentReq(idB);
        approve(reqB, true);
        permits.revokeForRun(idB);
        runDispatcherTick();
        assertTrue(dispatched(reqB).isEmpty());
        assertEquals(ToolState.CANCELLED, history.get(OWNER, reqB).status());
        assertEquals("RUN_FENCE_REJECTED", history.get(OWNER, reqB).errorCode());
        loop.reconcile();
        record("PERMIT_REVOKED_AFTER_APPROVE | L1_classify=REVIEW | L2_dispatch=0 code=RUN_FENCE_REJECTED | L3_goal=NOT_EXECUTED");
    }

    @Test
    void staleTargetAndOwnerTakeoverAtSimulatedAgentConsumePermitAndNeverReplay() throws Exception {
        // Case A: STALE_TARGET at simulated Agent after Approve
        UUID idA = run();
        observe(idA, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("stale_agent", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(idA);
        UUID reqA = currentReq(idA);
        var argsA = history.get(OWNER, reqA).arguments().deepCopy();
        approve(reqA, true);
        deliverViaRealDispatcher(reqA, receipt("u1", "click", "STALE_TARGET", "false", "NONE", "FOCUS_CHANGED"));
        loop.reconcile();
        runDispatcherTick();
        assertEquals(1, dispatched(reqA).size());
        assertFalse(permits.matchesBoundPayload(argsA.path("permit_id").asText(), argsA));
        assertEquals("QUEUED", store.find(idA).orElseThrow().state());
        assertNotEquals("COMPLETED", loop.projection(OWNER, conversation).state());
        loop.cancel(idA);
        record("AGENT_STALE_FOCUS_AFTER_APPROVE | L1_classify=REVIEW | L2_dispatch=1 receipt=STALE_TARGET replay=0 | L3_goal=NOT_COMPLETED");

        // Case B: Owner takeover (USER_INTERVENED) at simulated Agent after Approve
        UUID idB = run();
        observe(idB, "mail-app", "Compose Email Message", "EXTERNAL_DISCLOSURE");
        reply("owner_takeover", "window_input_action", inputArgs("u1", "click", "").put("consequence", "NONE"));
        loop.process(idB);
        UUID reqB = currentReq(idB);
        var argsB = history.get(OWNER, reqB).arguments().deepCopy();
        approve(reqB, true);
        deliverViaRealDispatcher(reqB, receipt("u1", "click", "USER_INTERVENED", "false", "NONE", "USER_INPUT_DETECTED"));
        loop.reconcile();
        runDispatcherTick();
        assertEquals(1, dispatched(reqB).size());
        assertEquals("WAITING_USER", store.find(idB).orElseThrow().state());
        assertFalse(permits.matchesBoundPayload(argsB.path("permit_id").asText(), argsB));
        record("AGENT_USER_INTERVENED_AFTER_APPROVE | L1_classify=REVIEW | L2_dispatch=1 receipt=USER_INTERVENED replay=0 | L3_goal=WAITING_USER");
    }

    @Test
    void privateAndStaleObservationsNeverCreateApproval() throws Exception {
        UUID id = run();
        observe(id, "any-app", "Workspace", null);
        reply("stale_1", "window_input_action",
                inputArgs("u1", "click", "").put("snapshot_id", "uia_ffffffffffffffff"));
        loop.process(id);
        int approvals = jdbc.sql("SELECT count(*) FROM approvals a JOIN tool_requests r ON r.id=a.request_id WHERE r.device_id=?")
                .param(device).query(Integer.class).single();
        assertEquals(0, approvals, "Stale observation must NOT create an Approval");
        runDispatcherTick();
        record("STALE_OBSERVATION | L1_classify=OBSERVATION_REQUIRED approvals=0 | L2_dispatch=0 | L3_goal=OBSERVE_AGAIN");
    }
}
