package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Offline cross-layer integration tests (0 cloud, 0 real desktop input) for Owner-requested
 * auto-approval of {@code window_vision_read} when all background safety/consent/permission/scope gates pass.
 * Drives the REAL ToolDispatcher, LargePayloadStore, CloudConsents, ToolPolicy, and LoopCoordinator
 * on an isolated PostgreSQL test DB with mocked DeepSeekCloudProvider (verified 0 real outbound).
 */
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
class VisionAutoApprovalIntegrationTest extends VisionIntegrationSupport {

    private static final String SCHEMA = "visauto_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path REPORT_LOG = Path.of(System.getProperty(
            "nexa.vision.integration.log",
            "D:\\jarvis\\.local\\nexa-vision-auto-approval-20261222\\vision-integration.log"));
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        bindPostgres(r,SCHEMA);
    }

    @BeforeAll
    void initLog() throws Exception {
        Files.createDirectories(REPORT_LOG.getParent());
        LOG.clear();
        record("SUITE_START mode=OFFLINE_INTEGRATION_ZERO_CLOUD schema=" + SCHEMA);
    }

    @AfterAll
    void flushLog() throws Exception {
        Files.write(REPORT_LOG, LOG);
    }

    private void record(String line) {
        LOG.add(Instant.now() + " " + line);
    }

    @Test
    void validWindowAndDesktopShellAutoQueueDispatchOnceAndRevokePayloadAfterCloudStub() throws Exception {
        assertFalse(AiAutoApproval.allows("window_vision_read", null));
        for (String[] scope : List.of(
                new String[]{"Blender", "blender", "scene.blend"},
                new String[]{"DESKTOP_SHELL", "SearchHost", "Search"})) {
            UUID id = run();
            replyVision("vis_" + UUID.randomUUID().toString().substring(0, 8), scope[0], "What is shown?");
            loop.process(id);
            UUID req = currentReq(id);
            var view = history.get(OWNER, req);
            assertEquals("HIGH", view.riskLevel(), "Risk level must stay HIGH globally");
            assertEquals(ToolState.QUEUED, view.status(), "Eligible window_vision_read must auto-queue: " + scope[0]);
            assertNull(view.approval(), "Eligible window_vision_read must create 0 Approval: " + scope[0]);
            String ref = view.arguments().path("payload_ref").asText();
            assertTrue(LargePayloadProtocol.validRef(ref));

            // Real ToolDispatcher sends exactly once with server-injected DRIVE execution_mode
            runDispatcherTick();
            assertEquals(1, dispatched(req).size());
            assertEquals(ref, dispatched(req).getFirst().arguments().get("payload_ref"));
            assertEquals("DRIVE", dispatched(req).getFirst().arguments().get("execution_mode"));
            runDispatcherTick();
            assertEquals(1, dispatched(req).size());

            // Upload synthetic JPEG to LargePayloadStore
            byte[] jpeg = tinyJpeg();
            String sha = LargePayloadProtocol.sha256Hex(jpeg);
            payloads.receive(device, OWNER, ref, "image/jpeg", sha, jpeg.length, new ByteArrayInputStream(jpeg), () -> false);
            var receipt = json.createObjectNode()
                    .put("status", "CAPTURED").put("bindingId", "win_1122334455667788")
                    .put("snapshotId", "uia_1122334455667788").put("ref", "u1").put("coordinateSpace", "IMAGE_PIXELS")
                    .put("payloadRef", ref).put("sha256", sha).put("sizeBytes", jpeg.length)
                    .put("width", 32).put("height", 24).put("app", scope[1]).put("title", scope[2]);
            receipt.putArray("candidates");
            assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
            assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, new ToolProtocol.Output(receipt), null)));

            when(provider.describeImage(eq("What is shown?"), any(byte[].class)))
                    .thenReturn(new DeepSeekCloudProvider.Description("Synthetic UI observed.", new AiProvider.Usage(50, 10)));
            // 1135 0e7c805: the capture landed after the vision step of a tick, just before its advance step.
            tx.executeWithoutResult(s -> loop.advance(id));
            assertFalse(store.find(id).orElseThrow().terminal(), "a capture waiting for its description is not a failure");
            loop.reconcile();
            verify(provider, times(1)).describeImage(eq("What is shown?"), any(byte[].class));
            assertFalse(payloads.visionAuthorizedFor(OWNER, device, view.arguments()));
            assertFalse(loop.allows(req, OWNER, device, "window_vision_read", view.arguments()));
            loop.cancel(id);
            reset(provider);
            when(provider.buildNativeRequest(anyList(), anySet()))
                    .thenAnswer(c -> json.createObjectNode().set("messages", json.valueToTree(c.getArgument(0))));
            record("AUTO_QUEUE_PASS scope=" + scope[0] + " approvals=0 dispatch=1 risk=HIGH payloadRevoked=true cloudStub=1");
        }
    }

    @Test
    void revokedConsentPermissionDeniedAndDisabledAutoApproveRespectBackgroundGates() throws Exception {
        // 1. Revoked consent BEFORE describeImage blocks cloud image send (0 describeImage calls)
        UUID idConsent = run();
        replyVision("vis_revoked", "DESKTOP_SHELL", "Check search");
        loop.process(idConsent);
        UUID reqConsent = currentReq(idConsent);
        String ref = history.get(OWNER, reqConsent).arguments().path("payload_ref").asText();
        runDispatcherTick();
        byte[] jpeg = tinyJpeg();
        String sha = LargePayloadProtocol.sha256Hex(jpeg);
        payloads.receive(device, OWNER, ref, "image/jpeg", sha, jpeg.length, new ByteArrayInputStream(jpeg), () -> false);
        var receipt = json.createObjectNode()
                .put("status", "CAPTURED").put("payloadRef", ref).put("sha256", sha).put("sizeBytes", jpeg.length)
                .put("width", 32).put("height", 24).put("app", "SearchHost").put("title", "Search");
        receipt.putArray("candidates");
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(reqConsent)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(reqConsent, new ToolProtocol.Output(receipt), null)));
        consents.update(OWNER, "deepseek", CloudConsents.Mode.NEVER, CloudConsents.POLICY, CloudConsents.SCOPE);
        loop.reconcile();
        verify(provider, never()).describeImage(anyString(), any());
        assertFalse(payloads.isAllocatedFor(ref, OWNER, device, idConsent, "vis_revoked", device + ":vision"));
        record("CONSENT_REVOKED_BEFORE_SEND | dispatch=1 cloudSend=0 payloadRevoked=true");

        // Restore consent, disable tool permission -> DENIED, 0 dispatch, 0 approval
        consents.update(OWNER, "deepseek", CloudConsents.Mode.ALWAYS, CloudConsents.POLICY, CloudConsents.SCOPE);
        jdbc.sql("UPDATE tool_permissions SET allowed=false WHERE device_id=? AND tool_id=(SELECT id FROM tools WHERE code='window_vision_read')")
                .param(device).update();
        UUID idPerm = run();
        replyVision("vis_perm", "DESKTOP_SHELL", "Check search");
        loop.process(idPerm);
        assertEquals("FAILED", store.find(idPerm).orElseThrow().state());
        assertEquals(0, jdbc.sql("SELECT count(*) FROM tool_requests r JOIN tools t ON t.id=r.tool_id WHERE r.device_id=? AND t.code='window_vision_read' AND r.id<>?")
                .params(device, reqConsent).query(Integer.class).single());
        record("PERMISSION_DENIED | dispatch=0 approval=0 cloudSend=0");

        // Re-enable permission, disable ai_auto_approve -> stays PENDING_APPROVAL
        jdbc.sql("UPDATE tool_permissions SET allowed=true WHERE device_id=? AND tool_id=(SELECT id FROM tools WHERE code='window_vision_read')")
                .param(device).update();
        jdbc.sql("UPDATE app_metadata SET metadata_value='false' WHERE metadata_key=?")
                .param("ai_auto_approve:" + device).update();
        UUID idOff = run();
        replyVision("vis_auto_off", "DESKTOP_SHELL", "Check search");
        loop.process(idOff);
        UUID reqOff = currentReq(idOff);
        assertEquals(ToolState.PENDING_APPROVAL, history.get(OWNER, reqOff).status());
        assertNotNull(history.get(OWNER, reqOff).approval());
        runDispatcherTick();
        assertTrue(dispatched(reqOff).isEmpty());
        loop.cancel(idOff);
        record("AI_AUTO_APPROVE_OFF | status=PENDING_APPROVAL dispatch=0 cloudSend=0");
    }

    @Test
    void stopBeforeDispatchAndPrivateUacNotFoundRevokePayloadWithZeroCloudCalls() throws Exception {
        // Stop before dispatch
        UUID idStop = run();
        replyVision("vis_stop", "DESKTOP_SHELL", "Read screen");
        loop.process(idStop);
        UUID reqStop = currentReq(idStop);
        String refStop = history.get(OWNER, reqStop).arguments().path("payload_ref").asText();
        loop.cancel(idStop);
        runDispatcherTick();
        assertTrue(dispatched(reqStop).isEmpty());
        assertFalse(payloads.isAllocatedFor(refStop, OWNER, device, idStop, "vis_stop", device + ":vision"));
        record("STOP_BEFORE_DISPATCH | dispatch=0 payloadRevoked=true cloudSend=0");

        // PRIVATE, UAC_SECURE_DESKTOP, NOT_FOUND (including FULL_DESKTOP_SCOPE_NOT_GRANTED) all revoke unused payload and send 0 cloud images
        for (String[] pair : List.of(
                new String[]{"PRIVATE", "SENSITIVE_WINDOW_BLOCKED"},
                new String[]{"UAC_SECURE_DESKTOP", "DESKTOP_LOCKED_OR_UAC"},
                new String[]{"NOT_FOUND", "WINDOW_NOT_FOUND"},
                new String[]{"NOT_FOUND", "FULL_DESKTOP_SCOPE_NOT_GRANTED"})) {
            String status = pair[0];
            String reason = pair[1];
            String callId = "vis_" + status.toLowerCase(Locale.ROOT) + "_" + Math.abs(reason.hashCode() % 1000);
            UUID id = run();
            replyVision(callId, "DESKTOP_SHELL", "Read");
            loop.process(id);
            UUID req = currentReq(id);
            var reqView = history.get(OWNER, req);
            assertNull(reqView.approval(), "Missing scope must not open Approval: " + reason);
            String ref = reqView.arguments().path("payload_ref").asText();
            runDispatcherTick();
            var out = json.createObjectNode().put("status", status).put("payloadRef", "").put("sha256", "")
                    .put("sizeBytes", 0).put("width", 0).put("height", 0)
                    .put("app", "FULL_DESKTOP_SCOPE_NOT_GRANTED".equals(reason) ? "DESKTOP" : "SomeApp")
                    .put("title", "Window").put("reason", reason);
            out.putArray("candidates");
            assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
            assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, new ToolProtocol.Output(out), null)));
            loop.reconcile();
            assertFalse(payloads.isAllocatedFor(ref, OWNER, device, id, callId, device + ":vision"));
            verify(provider, never()).describeImage(anyString(), any());
            if (!store.find(id).orElseThrow().terminal()) loop.cancel(id);
            record("NON_CAPTURED_REVOKED status=" + status + " reason=" + reason + " approvals=0 payloadRevoked=true cloudSend=0");
        }
    }

    @Test
    void modelSuppliedPayloadRefAndOtherHighToolsStayRestricted() throws Exception {
        // Model cannot self-supply payload_ref or execution_mode
        var spoofed = json.createObjectNode().put("app", "DESKTOP_SHELL").put("question", "x")
                .put("payload_ref", "pl_" + "a".repeat(32));
        assertNotNull(NativeToolSchema.validationError("window_vision_read", spoofed));
        var spoofedMode = json.createObjectNode().put("app", "DESKTOP").put("question", "x")
                .put("execution_mode", "DRIVE");
        assertNotNull(NativeToolSchema.validationError("window_vision_read", spoofedMode));
        assertFalse(AiAutoApproval.allows("surface_pointer", null));

        // Switching DRIVE->BACKGROUND before dispatch fences it (RUN_FENCE_REJECTED)
        executionModes.set(OWNER, "DRIVE");
        UUID idSwitch = run();
        replyVision("vis_mode_switch", "DESKTOP", "Read desktop");
        loop.process(idSwitch);
        UUID reqSwitch = currentReq(idSwitch);
        var switchArgs = history.get(OWNER, reqSwitch).arguments();
        executionModes.set(OWNER, "BACKGROUND");
        assertFalse(loop.allows(reqSwitch, OWNER, device, "window_vision_read", switchArgs));
        runDispatcherTick();
        assertTrue(dispatched(reqSwitch).isEmpty());
        assertEquals("RUN_FENCE_REJECTED", history.get(OWNER, reqSwitch).errorCode());
        loop.cancel(idSwitch);

        // BACKGROUND mode injects execution_mode=BACKGROUND
        executionModes.set(OWNER, "BACKGROUND");
        UUID idBg = run();
        replyVision("vis_bg_mode", "DESKTOP", "Read desktop");
        loop.process(idBg);
        UUID reqBg = currentReq(idBg);
        runDispatcherTick();
        assertEquals(1, dispatched(reqBg).size());
        assertEquals("BACKGROUND", dispatched(reqBg).getFirst().arguments().get("execution_mode"));
        var bgOut = json.createObjectNode().put("status", "NOT_FOUND").put("payloadRef", "").put("sha256", "")
                .put("sizeBytes", 0).put("width", 0).put("height", 0)
                .put("app", "DESKTOP").put("title", "").put("reason", "FULL_DESKTOP_SCOPE_NOT_GRANTED");
        bgOut.putArray("candidates");
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(reqBg)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(reqBg, new ToolProtocol.Output(bgOut), null)));
        loop.reconcile();
        if (!store.find(idBg).orElseThrow().terminal()) loop.cancel(idBg);
        executionModes.set(OWNER, "DRIVE");

        // Destructive window_input_action still requires Approval despite auto-approve enabled
        UUID id = run();
        var obsArgs = json.createObjectNode().put("app", "any-app");
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Obs", List.of(new NativeToolCall("obs1", "uia_snapshot", obsArgs.toString(), obsArgs, null)),
                        new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        UUID obsReq = currentReq(id);
        runDispatcherTick();
        var snap = json.createObjectNode().put("status", "OK").put("bindingId", "win_0123456789abcdef")
                .put("snapshotId", "uia_0123456789abcdef").put("app", "any-app").put("title", "Delete?").put("truncated", false);
        snap.putArray("candidates");
        snap.putArray("refs").addObject().put("r", "u1").put("k", "button").put("n", "Delete").put("consequence", "DESTRUCTIVE").putArray("p").add("invoke");
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(obsReq)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(obsReq, new ToolProtocol.Output(snap), null)));
        loop.reconcile();

        var actArgs = json.createObjectNode().put("binding_id", "win_0123456789abcdef").put("snapshot_id", "uia_0123456789abcdef")
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "").put("consequence", "NONE");
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Act", List.of(new NativeToolCall("act1", "window_input_action", actArgs.toString(), actArgs, null)),
                        new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        UUID actReq = currentReq(id);
        assertEquals(ToolState.PENDING_APPROVAL, history.get(OWNER, actReq).status());
        assertNotNull(history.get(OWNER, actReq).approval());
        runDispatcherTick();
        assertTrue(dispatched(actReq).isEmpty());
        loop.cancel(id);
        record("OTHER_HIGH_STILL_PROTECTED | surface_pointer=false destructive_input=PENDING_APPROVAL dispatch=0");
    }

    @Test
    void refusedCaptureRevokesPayloadAndLetsTheLoopObserveAgainInsteadOfStopping() throws Exception {
        UUID id = run();
        replyVision("vis_refused", "DESKTOP_SHELL", "Read search results");
        loop.process(id);
        UUID req = currentReq(id);
        String ref = history.get(OWNER, req).arguments().path("payload_ref").asText();
        runDispatcherTick();
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        // An older Agent (e.g. 1134) reports a refused SearchHost frame as a bare ACCESS_DENIED.
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, null, ToolProtocol.Error.ACCESS_DENIED)));
        loop.reconcile();
        var call = store.calls(id).stream().filter(c -> "vis_refused".equals(c.id())).findFirst().orElseThrow();
        assertEquals("VISION_CAPTURE_REFUSED", call.result().path("code").asText(), call.result().toString());
        assertEquals("uia_snapshot", call.result().path("nextObservation").asText());
        assertFalse(call.result().path("effectOccurred").asBoolean(true));
        assertFalse(payloads.isAllocatedFor(ref, OWNER, device, id, "vis_refused", device + ":vision"));
        assertFalse(store.find(id).orElseThrow().stop(), "a refused read-only frame must not stop the batch");
        verify(provider, never()).describeImage(anyString(), any());
        if (!store.find(id).orElseThrow().terminal()) loop.cancel(id);
        record("VISION_CAPTURE_REFUSED recoverable=true payloadRevoked=true cloudSend=0");
    }

    /** G1 offline: a negative command answered by a no-tool stub reply ends ANSWERED with no tool request. */
    @Test
    void negativeCommandStubReplyFinishesAsAnswerWithNoToolRequest() throws Exception {
        UUID id = run();
        when(provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply(
                "{\"schemaVersion\":\"reply-v1\",\"brief\":\"Mình sẽ không mở Máy tính.\",\"details\":\"\"}",
                List.of(), new AiProvider.Usage(10, 5), "stop"));
        loop.process(id);
        runDispatcherTick();
        var run = store.find(id).orElseThrow();
        assertEquals("COMPLETED", run.state());
        assertTrue(store.calls(id).isEmpty());
        assertTrue(dispatchedByRequest.isEmpty());
        var projection = loop.projection(OWNER, conversation);
        assertEquals("ANSWERED", projection.outcome());
        assertFalse(projection.goalVerified());
        record("NEGATIVE_COMMAND_STUB outcome=ANSWERED toolRequests=0 dispatch=0");
    }

    // ---- G4: flag-gated short routine chains (default OFF) ----

    @Test
    void multiStepFlagOffKeepsExecuteOne() throws Exception {
        MultiStepPlan.overrideForTest(false);
        try {
            String bid = "win_00000000000000a1", sid = "uia_00000000000000a1";
            UUID id = observedRun(uiaSnap(bid, sid, "button", "Next", "u1", "button", "Finish", "u2"));
            replyChain(clickArgs(bid, sid, "u1"), clickArgs(bid, sid, "u2"));
            loop.process(id);
            var run = store.find(id).orElseThrow();
            assertTrue(run.terminal());
            assertEquals(1, store.calls(id).size(), "no chain step is stored when the flag is off");
            record("G4_FLAG_OFF batch2=NATIVE_CALL_INVALID");
        } finally {
            MultiStepPlan.overrideForTest(null);
        }
    }

    @Test
    void multiStepChainSelfChecksEachStepAndKeepsModelMessagesPaired() throws Exception {
        MultiStepPlan.overrideForTest(true);
        try {
            String bid = "win_00000000000000b1", sid = "uia_00000000000000b1";
            UUID id = observedRun(uiaSnap(bid, sid, "button", "Next", "u1", "button", "Finish", "u2"));
            replyChain(clickArgs(bid, sid, "u1"), clickArgs(bid, sid, "u2"));
            loop.process(id);
            UUID step1 = currentReq(id);
            assertEquals("window_input_action", history.get(OWNER, step1).toolCode());
            runDispatcherTick();
            assertEquals(1, dispatched(step1).size());
            answer(step1, clickVerified(history.get(OWNER, step1).arguments())
                    .put("targetState","TRACKED").put("transition","EXPECTED"));

            // The coordinator observes the same window again before step 2.
            UUID check = currentReq(id);
            assertEquals("uia_snapshot", history.get(OWNER, check).toolCode());
            assertEquals("any-app", history.get(OWNER, check).arguments().path("app").asText());
            runDispatcherTick();
            String bid2 = "win_00000000000000b2", sid2 = "uia_00000000000000b2";
            // The page changed order: "Finish" is now u3, a new control sits in between.
            var secondView=uiaSnap(bid2,sid2,"button","Back","u1","link","Step 2","u2","button","Finish","u3");
            secondView.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
            answer(check,secondView);

            UUID step2 = currentReq(id);
            var a2 = history.get(OWNER, step2).arguments();
            assertEquals("window_input_action", history.get(OWNER, step2).toolCode());
            assertEquals(bid2, a2.path("binding_id").asText());
            assertEquals(sid2, a2.path("snapshot_id").asText());
            assertEquals(sid,a2.path("chain_from").textValue());
            assertEquals("u3", a2.path("ref").asText(), "remapped by kind and name, not by index");
            assertEquals("ROUTINE", a2.path("input_policy").asText());
            assertTrue(a2.path("permit_id").asText().startsWith("inp_"), "every step gets its own permit");
            runDispatcherTick();
            assertEquals(1, dispatched(step2).size());
            answer(step2, clickVerified(a2));

            assertEquals("QUEUED", store.find(id).orElseThrow().state());
            var msgs = store.messages(id);
            var toolIds = msgs.stream().filter(m -> "tool".equals(m.role())).map(NativeMessage::toolCallId).toList();
            assertEquals(List.of("obs1", "step1", "step2"), toolIds, "the hidden check gets no tool message");
            assertTrue(store.calls(id).stream().anyMatch(c -> MultiStepPlan.isCheckId(c.id())));
            loop.cancel(id);
            record("G4_CHAIN steps=2 selfChecks=1 remap=u2->u3 permits=2 toolMessages=paired");
        } finally {
            MultiStepPlan.overrideForTest(null);
        }
    }

    @Test
    void multiStepChainStopsAndAsksTheModelWhenTheCheckDiverges() throws Exception {
        MultiStepPlan.overrideForTest(true);
        try {
            String bid = "win_00000000000000c1", sid = "uia_00000000000000c1";
            UUID id = observedRun(uiaSnap(bid, sid, "button", "Next", "u1", "button", "Finish", "u2"));
            replyChain(clickArgs(bid, sid, "u1"), clickArgs(bid, sid, "u2"));
            loop.process(id);
            UUID step1 = currentReq(id);
            runDispatcherTick();
            answer(step1, clickVerified(history.get(OWNER, step1).arguments()));
            UUID check = currentReq(id);
            runDispatcherTick();
            answer(check, uiaSnap("win_00000000000000c2", "uia_00000000000000c2", "button", "Close", "u1"));

            var s2 = store.calls(id).stream().filter(c -> "step2".equals(c.id())).findFirst().orElseThrow();
            assertEquals("MULTISTEP_DIVERGED", s2.result().path("code").asText(), s2.result().toString());
            assertEquals("CHECK_REF_GONE", s2.result().path("detail").asText());
            assertEquals("uia_snapshot", s2.result().path("nextObservation").asText());
            assertNull(s2.request(), "a diverged step is never proposed");
            var run = store.find(id).orElseThrow();
            assertFalse(run.terminal());
            assertEquals("QUEUED", run.state());
            loop.cancel(id);
            record("G4_DIVERGED step2=MULTISTEP_DIVERGED reason=CHECK_REF_GONE dispatch=0 model=asked_again");
        } finally {
            MultiStepPlan.overrideForTest(null);
        }
    }

    @Test
    void multiStepRefusesAChainWithAConsequentialOrAmbiguousStep() throws Exception {
        MultiStepPlan.overrideForTest(true);
        try {
            String bid = "win_00000000000000d1", sid = "uia_00000000000000d1";
            UUID id = observedRun(uiaSnap(bid, sid, "button", "OK", "u1", "button", "OK", "u2", "button", "Next", "u3"));
            replyChain(clickArgs(bid, sid, "u3"), clickArgs(bid, sid, "u1"));
            loop.process(id);
            var refused = store.calls(id).stream().filter(c -> c.id().startsWith("step")).toList();
            assertEquals(2, refused.size());
            for (var c : refused) {
                assertEquals("NOT_EXECUTED", c.result().path("code").asText(), c.result().toString());
                assertNull(c.request(), "no step of a refused chain is ever proposed");
            }
            assertTrue(refused.getFirst().result().path("path").asText().startsWith("$:one_action_only:CHAIN_REF_NOT_UNIQUE"));
            assertEquals("QUEUED", store.find(id).orElseThrow().state(), "the model may send one step instead");
            replyChain(clickArgs(bid, sid, "u3"), clickArgs(bid, sid, "u2"));
            loop.process(id);
            assertTrue(store.find(id).orElseThrow().terminal(), "a second refused chain fails closed");
            record("G4_REFUSED ambiguous_ref dispatch=0 second=NATIVE_CALL_INVALID");
        } finally {
            MultiStepPlan.overrideForTest(null);
        }
    }

    // ---- 1135 Calculator: an unusable image must not end the run when nothing reached the desktop ----

    private UUID capturedVision(String callId, byte[] jpeg) throws Exception {
        UUID id = run();
        replyVision(callId, "DESKTOP_SHELL", "What is shown?");
        loop.process(id);
        UUID req = currentReq(id);
        String ref = history.get(OWNER, req).arguments().path("payload_ref").asText();
        runDispatcherTick();
        String sha = LargePayloadProtocol.sha256Hex(jpeg);
        payloads.receive(device, OWNER, ref, "image/jpeg", sha, jpeg.length, new ByteArrayInputStream(jpeg), () -> false);
        var receipt = json.createObjectNode()
                .put("status", "CAPTURED").put("bindingId", "win_1122334455667799")
                .put("snapshotId", "uia_1122334455667799").put("ref", "u1").put("coordinateSpace", "IMAGE_PIXELS")
                .put("payloadRef", ref).put("sha256", sha).put("sizeBytes", jpeg.length)
                .put("width", 32).put("height", 24).put("app", "SearchHost").put("title", "Search");
        receipt.putArray("candidates");
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, new ToolProtocol.Output(receipt), null)));
        return id;
    }

    @Test
    void visionProviderFaultIsNamedAndTheLoopObservesAgain() throws Exception {
        UUID id = capturedVision("vis_provider_fault", tinyJpeg());
        when(provider.describeImage(anyString(), any(byte[].class))).thenThrow(new IllegalStateException("socket closed"));
        loop.reconcile();
        var call = store.calls(id).stream().filter(c -> "vis_provider_fault".equals(c.id())).findFirst().orElseThrow();
        assertEquals("VISION_PROVIDER_FAILED", call.result().path("code").asText(), call.result().toString());
        assertTrue(call.result().path("retryable").asBoolean());
        assertEquals("uia_snapshot", call.result().path("nextObservation").asText());
        var run = store.find(id).orElseThrow();
        assertFalse(run.terminal(), "an unusable read-only image must not end the run");
        assertEquals("QUEUED", run.state());
        loop.cancel(id);
        record("VISION_PROVIDER_FAILED recoverable=true run=QUEUED");
    }

    @Test
    void undecodableJpegIsInvalidImageAndNeverReachesTheProvider() throws Exception {
        byte[] broken = new byte[64];
        broken[0] = (byte) 0xFF; broken[1] = (byte) 0xD8; broken[2] = (byte) 0xFF;
        UUID id = capturedVision("vis_broken_jpeg", broken);
        loop.reconcile();
        var call = store.calls(id).stream().filter(c -> "vis_broken_jpeg".equals(c.id())).findFirst().orElseThrow();
        assertEquals("INVALID_IMAGE", call.result().path("code").asText(), call.result().toString());
        assertEquals("uia_snapshot", call.result().path("nextObservation").asText());
        assertEquals("QUEUED", store.find(id).orElseThrow().state());
        verify(provider, never()).describeImage(anyString(), any());
        loop.cancel(id);
        record("INVALID_IMAGE recoverable=true provider=0");
    }

    /** 1135 c950e2c Calculator run d3165d3b: an older Agent's NATIVE_ERROR on a read-only capture stopped the batch. */
    @Test
    void nativeErrorOnAReadOnlyCaptureLetsTheLoopObserveAgain() throws Exception {
        UUID id = run();
        replyVision("vis_native_error", "SearchHost", "Read search results");
        loop.process(id);
        UUID req = currentReq(id);
        runDispatcherTick();
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, null, ToolProtocol.Error.NATIVE_ERROR)));
        loop.reconcile();
        var call = store.calls(id).stream().filter(c -> "vis_native_error".equals(c.id())).findFirst().orElseThrow();
        assertEquals("VISION_CAPTURE_REFUSED", call.result().path("code").asText(), call.result().toString());
        assertEquals("NATIVE_ERROR", call.result().path("agentError").asText());
        assertEquals("uia_snapshot", call.result().path("nextObservation").asText());
        assertFalse(store.find(id).orElseThrow().terminal());
        loop.cancel(id);
        record("VISION_NATIVE_ERROR recoverable=true");
    }

    /** 1135 c950e2c Edge run 96ad2cbb: the model asked again for the observation it had just received. */
    @Test
    void anIdenticalRereadWarnsOnceThenBlocksOnlyThatMethod() throws Exception {
        String bid = "win_00000000000000d9", sid = "uia_00000000000000d9";
        UUID id = observedRun(uiaSnap(bid, sid, "edit", "Address and search bar", "u1"));
        var again = json.createObjectNode().put("app", "any-app");
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Again", List.of(new NativeToolCall("obs2", "uia_snapshot", again.toString(), again, null)),
                        new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        var repeat = store.calls(id).stream().filter(c -> "obs2".equals(c.id())).findFirst().orElseThrow();
        assertEquals("INVALID_ARGUMENTS", repeat.result().path("code").asText(), repeat.result().toString());
        assertEquals(LoopCoordinator.UNCHANGED_OBSERVATION_PATH, repeat.result().path("path").asText());
        assertTrue(repeat.result().path("observationUnchanged").asBoolean());
        assertEquals(bid, repeat.result().path("activeObservation").path("bindingId").asText());
        assertNull(repeat.request(), "nothing is sent to the Agent for an unchanged re-read");
        var run = store.find(id).orElseThrow();
        assertFalse(run.terminal());
        assertTrue(LoopCoordinator.latestVerifiedUiaSnapshot(store.calls(id)).matches(bid, sid), "the observation stays current");

        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Again", List.of(new NativeToolCall("obs3", "uia_snapshot", again.toString(), again, null)),
                        new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        var blocked=store.calls(id).getLast();
        assertEquals("obs3",blocked.id());
        assertNull(blocked.request());
        assertTrue(NativeNavigationCycle.blocked(blocked));
        assertEquals(1,blocked.result().path("blockedAttempts").asInt());
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertTrue(LoopCoordinator.latestVerifiedUiaSnapshot(store.calls(id)).matches(bid,sid));
        assertEquals(1,store.calls(id).stream().filter(c->c.request()!=null).count());
        loop.cancel(id);
        record("OBSERVATION_UNCHANGED once then LOOP_BLOCKED dispatch=false methods=1");
    }

    // ---- 1135 790d6f8 Calculator: 56 was on screen, yet the run ended NATIVE_RESULT_UNVERIFIED ----

    private UUID clickedWithCua(String bid, String sid) throws Exception {
        return clickedWithCua(bid,sid,null);
    }
    private UUID clickedWithCua(String bid, String sid, String goal) throws Exception {
        UUID id = observedRun(uiaSnap(bid, sid, "button", "Equals", "u1"),goal);
        var click = clickArgs(bid, sid, "u1");
        when(provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("Click",
                List.of(new NativeToolCall("click1", "window_input_action", click.toString(), click, null)), new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        UUID req = currentReq(id);
        runDispatcherTick();
        answer(req, clickSentUnverified(history.get(OWNER, req).arguments()));
        long end = System.nanoTime() + 5_000_000_000L;
        while (store.calls(id).getLast().request() == null && System.nanoTime() < end) { Thread.sleep(50); loop.reconcile(); }
        assertEquals("uia_snapshot", store.calls(id).getLast().code(), "the server looks at the window by itself");
        return id;
    }

    @Test void expandingTheClickedControlSettlesOneInputOnlyAfterBoundReadback() throws Exception {
        String bid="win_0000000000000f01",sid="uia_0000000000000f01";
        var initial=uiaSnap(bid,sid,"button","More options","u1");
        ((ObjectNode)initial.at("/refs/0")).put("expanded",false);
        UUID id=observedRun(initial);
        replyChain(clickArgs(bid,sid,"u1"));
        loop.process(id);
        UUID click=currentReq(id);
        runDispatcherTick();
        var args=history.get(OWNER,click).arguments();
        assertFalse(args.has("expanded"));
        answer(click,clickSentUnverified(args).put("targetState","TRACKED").put("transition","UNKNOWN"));
        var read=awaitAutoRead(id);
        assertTrue(NativeFeedback.latest(store.calls(id)).needsRead());
        runDispatcherTick();
        var next=uiaSnap("win_0000000000000f02","uia_0000000000000f02","button","More options","u3","button","Export","u4");
        ((ObjectNode)next.at("/refs/0")).put("expanded",true);
        next.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
        answer(read,next);
        var calls=store.calls(id);
        assertEquals(1,calls.stream().filter(c->"window_input_action".equals(c.code())).count());
        assertEquals(1,dispatched(click).size());
        assertEquals(1,dispatched(read).size());
        assertTrue(calls.getLast().result().at("/data/refs/0/expanded").asBoolean());
        assertEquals("EXPECTED",calls.getLast().result().path("transition").asText());
        assertFalse(NativeFeedback.latest(calls).needsRead());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        assertFalse(store.find(id).orElseThrow().terminal());
        loop.cancel(id);
    }

    // V05. The refusal occurred before the pointer dispatch. The window still needs
    // to be witnessed twice before a different input can be proposed.
    @Test void refusedClickNeedsTwoFreshReadbacksBeforeADifferentControlCanBeDispatched() throws Exception {
        pointRefusalThenDifferentControl(false);
    }

    @Test void linkOutsideWindowCanOnlyYieldANewProposalAfterTwoFreshReads() throws Exception {
        pointRefusalThenDifferentControl(true);
    }

    private void pointRefusalThenDifferentControl(boolean link) throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        String bid="win_0000000000000c01",sid="uia_0000000000000c01";
        String role=link?"link":"button";
        UUID id=observedRun(uiaSnap(bid,sid,role,"Browse","u1").put("pageHostHash",host));
        var click=clickArgs(bid,sid,"u1");
        if (link) click.put("link_kind","PUBLIC_READING");
        replyChain(click);
        loop.process(id);
        UUID rejected=currentReq(id);
        runDispatcherTick();
        answer(rejected,clickVerified(history.get(OWNER,rejected).arguments())
                .put("status","STALE_TARGET").put("effectOccurred","false").put("verification","NONE")
                .put("reason",link?"UIA_REF_WINDOW_MISMATCH":"UIA_REF_NO_BOUNDS").put("transition","UNKNOWN"));
        assertTrue(NativeFeedback.refusedPoint(store.calls(id).getLast()),()->store.calls(id).toString());
        assertTrue(NativeFeedback.latest(store.calls(id)).needsRead());
        for(int i=2;i<4;i++) {
            var args=json.createObjectNode().put("app","any-app");
            var tc=new NativeToolCall("scan"+i,"uia_snapshot",args.toString(),args,null);
            when(provider.requestNative(anyList(),anySet())).thenReturn(
                    new NativeReply("Inspect",List.of(tc),new AiProvider.Usage(5,5),"tool_calls"));
            loop.process(id);
            UUID read=currentReq(id);
            runDispatcherTick();
            var view=uiaSnap("win_0000000000000c0"+i,"uia_0000000000000c0"+i,
                    role,"Browse","u1","button","Next","u2").put("pageHostHash",host);
            if (!link) ((ObjectNode)view.at("/refs/0")).put("noBounds",true);
            view.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
            answer(read,view);
            var feedback=NativeFeedback.latest(store.calls(id));
            assertEquals(!link,store.calls(id).getLast().result().at("/data/refs/0/noBounds").asBoolean());
            assertEquals(i==2,feedback.needsRead());
            assertEquals(i==2?"UNKNOWN":"NO_CHANGE",feedback.transition().name());
            assertEquals(1,dispatched(read).size());
        }
        var next=clickArgs("win_0000000000000c03","uia_0000000000000c03","u2");
        var tc=new NativeToolCall("other","window_input_action",next.toString(),next,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Use visible control",List.of(tc),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(id);
        UUID chosen=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,chosen).arguments();
        assertEquals("u2",bound.path("ref").asText());
        assertEquals("uia_0000000000000c03",bound.path("snapshot_id").asText());
        assertEquals(host,bound.path("expected_host_hash").asText());
        assertEquals(1,dispatched(rejected).size());
        assertEquals(1,dispatched(chosen).size());
        assertNotEquals(rejected,chosen);
        answer(chosen,clickSentUnverified(bound));
        var confirm=awaitAutoRead(id);
        runDispatcherTick();
        answer(confirm,uiaSnap("win_0000000000000c04","uia_0000000000000c04",
                "button","New content","u3").put("pageHostHash",host));
        assertEquals(2,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())).count());
        assertFalse(store.find(id).orElseThrow().terminal());
        loop.cancel(id);
    }

    // V03. The accessibility ref is gone, so the next input uses a fresh, scoped image.
    // This exercises the durable store, dispatch policy and receipt path. It sends no OS input.
    @Test void pixelClickReadsBackPinnedHostAndRejectsRedirectWithoutReplaying() throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        String first="win_0000000000000a01", firstSnap="uia_0000000000000a01";
        UUID id=observedRun(uiaSnap(first,firstSnap,"button","Details","u1").put("pageHostHash",host));
        replyChain(clickArgs(first,firstSnap,"u1"));
        loop.process(id);
        UUID firstClick=currentReq(id);
        runDispatcherTick();
        assertEquals(host,history.get(OWNER,firstClick).arguments().path("expected_host_hash").asText());
        answer(firstClick,clickSentUnverified(history.get(OWNER,firstClick).arguments()));
        UUID observed=awaitAutoRead(id);
        runDispatcherTick();
        answer(observed,uiaSnap("win_0000000000000a02","uia_0000000000000a02","button","Search","u1").put("pageHostHash",host));

        String bid="win_0000000000000a03", sid="uia_0000000000000a03";
        captureForPixelAction(id,bid,sid);
        var pixel=clickArgs(bid,sid,"u1").put("x",12).put("y",11);
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Select",
                List.of(new NativeToolCall("pixel1","window_input_action",pixel.toString(),pixel,null)),new AiProvider.Usage(4,3),"tool_calls"));
        loop.process(id);
        UUID click=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,click).arguments();
        assertEquals(host,bound.path("expected_host_hash").asText());
        assertFalse(bound.hasNonNull("link_policy"));
        answer(click,clickSentUnverified(bound));
        UUID read=awaitAutoRead(id);
        assertEquals("any-app",history.get(OWNER,read).arguments().path("app").asText());
        runDispatcherTick();
        answer(read,uiaSnap("win_0000000000000a04","uia_0000000000000a04","button","Different","u1")
                .put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("elsewhere.org")));
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertEquals(OwnerWebLaunch.REDIRECT,chats.find(id).orElseThrow().error());
        assertFalse(store.calls(id).getLast().result().toString().contains("Different"));
        assertEquals(1,dispatched(click).size());
        assertEquals(1,dispatched(read).size());
        assertFalse(loop.allows(click,OWNER,device,"window_input_action",bound));
    }

    private void finalClaim() throws Exception {
        String brief = "Đã mở ứng dụng Máy tính và tính được 56.";
        assertTrue(ChatText.claimsDeviceAction(brief));
        when(provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply(
                "{\"schemaVersion\":\"reply-v1\",\"brief\":\"" + brief + "\",\"details\":\"\"}",
                List.of(), new AiProvider.Usage(5, 5), "stop"));
    }

    @Test
    void anUnverifiedClickFollowedByAFreshObservationOnlyShowsThatWeLooked() throws Exception {
        UUID id = clickedWithCua("win_00000000000000e5", "uia_00000000000000e5");
        UUID look = currentReq(id);
        runDispatcherTick();
        answer(look, uiaSnap("win_00000000000000e6", "uia_00000000000000e6", "button", "Equals", "u1"));
        finalClaim();
        loop.process(id);
        var run = store.find(id).orElseThrow();
        assertEquals("COMPLETED", run.state());
        var projection = loop.projection(OWNER, conversation);
        assertEquals("UNVERIFIED", projection.outcome());
        assertFalse(projection.goalVerified());
        record("CUA_SENT_UNVERIFIED_THEN_OBSERVED completed=true outcome=UNVERIFIED");
    }

    @Test void onlyTheFirstToolCanDeclareAnObjectiveAndTheAgentNeverReceivesIt() throws Exception {
        UUID id = clickedWithCua("win_00000000000000b1", "uia_00000000000000b1","text:Confirmed");
        UUID look=currentReq(id);
        runDispatcherTick();
        assertEquals("text:Confirmed",store.firstGoal(id,"obs1"));
        assertTrue(store.calls(id).stream().noneMatch(c->c.arguments().has("goal_check")));
        var observed=uiaSnap("win_00000000000000b2","uia_00000000000000b2","button","Close","u1");
        observed.putArray("texts").add("Confirmed");
        answer(look,observed);
        finalClaim();
        loop.process(id);
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        assertEquals("VERIFIED",loop.projection(OWNER,conversation).outcome());
        assertTrue(loop.projection(OWNER,conversation).goalVerified());
        record("CUA_SENT_UNVERIFIED_THEN_EXACT_GOAL completed=true outcome=VERIFIED");
    }

    @Test
    void anUnverifiedClickWithNoObservationAfterItStillEndsUnverified() throws Exception {
        UUID id = clickedWithCua("win_00000000000000e7", "uia_00000000000000e7");
        UUID look = currentReq(id);
        runDispatcherTick();
        answer(look, json.readTree("{\"status\":\"NOT_FOUND\",\"reason\":\"WINDOW_NOT_FOUND\",\"app\":\"\",\"title\":\"\",\"bindingId\":\"\",\"snapshotId\":\"\",\"truncated\":false,\"refs\":[],\"candidates\":[]}"));
        finalClaim();
        loop.process(id);
        var run = store.find(id).orElseThrow();
        assertEquals("FAILED", run.state());
        assertEquals("NATIVE_RESULT_UNVERIFIED", jdbc.sql("SELECT error_code FROM ai_requests WHERE id=?").param(id).query(String.class).single());
        record("CUA_SENT_UNVERIFIED_NOT_OBSERVED completed=false");
    }

    @Test void numericGoalStaysOnServerAcrossDispatchAndAutoReadAndCannotVerifyTheUserTask() throws Exception {
        String bid="win_00000000000000a1",sid="uia_00000000000000a1";
        var first=uiaSnap(bid,sid,"button","Advance","u1");
        first.putArray("sliders").addObject().put("name","Position").put("min",0).put("max",600).put("value",30);
        UUID id=observedRun(first);
        replyChain(clickArgs(bid,sid,"u1").put("adjust_to","seconds:1=90"));
        loop.process(id);
        UUID click=currentReq(id);
        runDispatcherTick();
        var args=history.get(OWNER,click).arguments();
        assertFalse(args.has("adjust_to"));
        assertEquals("seconds:1=90",store.adjustment(id,"step1"));
        assertNull(store.adjustment(id,"obs1"));
        assertNull(store.adjustment(UUID.randomUUID(),"step1"));
        assertTrue(store.calls(id).stream().noneMatch(c->c.arguments().has("adjust_to")));
        answer(click,clickSentUnverified(args).put("targetState","TRACKED").put("transition","UNKNOWN"));
        UUID read=awaitAutoRead(id);
        runDispatcherTick();
        var next=uiaSnap("win_00000000000000a2","uia_00000000000000a2","button","Advance","u2");
        next.putArray("sliders").addObject().put("name","Position").put("min",0).put("max",600).put("value",84);
        next.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
        answer(read,next);
        var calls=store.calls(id);
        var action=calls.stream().filter(c->"step1".equals(c.id())).findFirst().orElseThrow();
        assertEquals(30,action.result().at("/adjustment/before").asInt(-1));
        var out=calls.getLast().result();
        assertEquals(6,out.at("/measurement/remaining").asInt(-1));
        assertTrue(out.at("/measurement/requestedDirection").asBoolean());
        assertFalse(out.at("/measurement/inTolerance").asBoolean(true));
        assertTrue(out.path("rangeReadEndMs").asLong()>0);
        assertEquals("EXPECTED",out.path("transition").asText());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
    }


    @Test void theFocusClickLivesInsideTheRoutineTypingPermitAndCannotBeForged() throws Exception {
        String bid="win_000000000000e001",sid="uia_000000000000e001";
        var initial=uiaSnap(bid,sid,"edit","Draft","u1");
        ((ObjectNode)initial.at("/refs/0")).remove("f");
        var run=observedRun(initial);
        var type=clickArgs(bid,sid,"u1").put("action","type").put("text","synthetic");
        replyChain(type);
        loop.process(run);
        UUID step=currentReq(run);
        var payload=(ObjectNode)history.get(OWNER,step).arguments();
        assertEquals("FOCUS",payload.path("editor_guard").asText());
        assertEquals("DRIVE",payload.path("execution_mode").asText());
        assertEquals("ROUTINE",payload.path("input_policy").asText());
        assertTrue(loop.allows(step,OWNER,device,"window_input_action",payload));
        var tampered=payload.deepCopy(); tampered.remove("editor_guard");
        assertFalse(loop.allows(step,OWNER,device,"window_input_action",tampered));
        assertFalse(loop.allows(step,OWNER,device,"window_input_action",payload.deepCopy().put("ref","u2")));
        runDispatcherTick();
        assertEquals(1,dispatched(step).size());
        assertEquals(1,store.calls(run).stream().filter(c->"window_input_action".equals(c.code())).count());
        answer(step,clickVerified(payload).put("action","type"));
        assertFalse(loop.allows(step,OWNER,device,"window_input_action",payload));
    }

    @Test void refusedQueryRequiresASeparateSelectAllPermitForTheSameEditor() throws Exception {
        String bid="win_000000000000e101",sid="uia_000000000000e101";
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        var initial=uiaSnap(bid,sid,"combo","Find","u1").put("pageHostHash",host)
                .put("pageHost","example.org").put("webSafety","HTTPS").put("focus","MATCHED");
        ((ObjectNode)initial.at("/refs/0")).put("inDocument",true).putArray("p").add("value");
        UUID run=observedRun(initial);
        var query=clickArgs(bid,sid,"u1").put("action","type_and_submit").put("text","new query");
        replyChain(query);
        loop.process(run);
        UUID first=currentReq(run);
        runDispatcherTick();
        var payload=history.get(OWNER,first).arguments();
        assertEquals("FOCUS",payload.path("editor_guard").asText());
        answer(first,clickVerified(payload).put("action","type_and_submit").put("status","TARGET_MISMATCH")
                .put("effectOccurred","false").put("verification","NONE").put("reason","ENTRY_NOT_SELECTED")
                .put("typedStatus","NOT_SENT").put("submitStatus","NOT_SENT").put("transition","UNKNOWN"));
        assertTrue(NativeFeedback.latest(store.calls(run)).needsRead());
        var args=json.createObjectNode().put("app","any-app");
        var read=new NativeToolCall("lookAgain","uia_snapshot",args.toString(),args,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Inspect",List.of(read),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(run);
        var check=currentReq(run);
        runDispatcherTick();
        String freshBid="win_000000000000e102", freshSid="uia_000000000000e102";
        var fresh=initial.deepCopy().put("bindingId",freshBid).put("snapshotId",freshSid);
        ((ObjectNode)fresh.at("/refs/0")).put("r","u3").put("f",true);
        fresh.putArray("texts").add("Suggestions");
        fresh.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",sid)
                .put("editorRef","u3").put("editorChange","SELECTION_REQUIRED");
        answer(check,fresh);
        var feedback=NativeFeedback.latest(store.calls(run));
        assertTrue(feedback.selectionOnly());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        var select=clickArgs(freshBid,freshSid,"u3").put("action","hotkey").put("text","ctrl+a");
        var call=new NativeToolCall("selectOnly","window_input_action",select.toString(),select,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Select",List.of(call),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(run);
        UUID next=currentReq(run);
        var bound=(ObjectNode)history.get(OWNER,next).arguments();
        assertNotEquals(payload.path("permit_id"),bound.path("permit_id"));
        assertTrue(loop.allows(next,OWNER,device,"window_input_action",bound));
        assertFalse(loop.allows(next,OWNER,device,"window_input_action",bound.deepCopy().put("ref","u1")));
        assertFalse(loop.allows(next,OWNER,device,"window_input_action",bound.deepCopy().put("text","Enter")));
        runDispatcherTick();
        assertEquals(1,dispatched(first).size());
        assertEquals(1,dispatched(next).size());
        answer(next,clickSentUnverified(bound).put("action","hotkey"));
        loop.cancel(run);
    }
}
