package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.AiAutoApproval;
import dev.jarvis.server.tools.InputPermitRegistry;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Offline Phase 11 regression suite: ToolCatalog validation, NativeToolSchema strictness,
 * AiAutoApproval denial, InputPermitRegistry single-use/epoch/revocation, and LoopCoordinator
 * approval/cancel/unknown/handoff semantics.
 */
class WindowInputLoopTest {
    private final ObjectMapper json = AgentProtocol.mapper();
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_fedcba9876543210";

    @Test
    void catalogAndSchemaEnforceStrictInputAndOutputInvariants() {
        assertTrue(NativeToolSchema.PILOT.contains(ToolCatalog.WINDOW_INPUT_ACTION));
        assertTrue(NativeToolSchema.PILOT.size() <= NativeToolSchema.INTERNAL_FUNCTION_LIMIT);
        assertTrue(ToolCatalog.interactiveOnly(ToolCatalog.WINDOW_INPUT_ACTION));
        assertFalse(AiAutoApproval.allows(ToolCatalog.WINDOW_INPUT_ACTION, null));

        // Schema hides permit_id from model
        var fn = NativeToolSchema.function(ToolCatalog.WINDOW_INPUT_ACTION);
        assertFalse(fn.at("/function/parameters/properties").has("permit_id"));

        // Valid click (empty text), type, generic keyboard chord
        var click = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION, click));
        assertNotNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION, click));

        var typeOk = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u2").put("action", "type").put("effect_class", "SUBMIT_OR_WRITE").put("text", "Bao cao Q4");
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION, typeOk));

        var hotkeyOk = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u2").put("action", "hotkey").put("effect_class", "LOCAL_UI").put("text", "enter");
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION, hotkeyOk));

        // Rejects non-empty text on click
        var clickBad = click.deepCopy();
        ((ObjectNode) clickBad).put("text", "extra");
        assertNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION, clickBad));

        // Literal content is not proof of a credential field; actual password surfaces are checked by Agent.
        for (String secret : List.of("password: secret123", "OTP 482910", "4111 1111 1111 1111", "sk-1234567890abcdef")) {
            var badType = typeOk.deepCopy();
            ((ObjectNode) badType).put("text", secret);
            assertNotNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION, badType), "Literal text must remain encodable: " + secret);
        }

        // Syntax support is distinct from consequence-based authorization.
        for (String chord : List.of("alt+f4", "ctrl+v", "win+r", "ctrl+alt+del", "win+s")) {
            var encoded = hotkeyOk.deepCopy();
            ((ObjectNode) encoded).put("text", chord);
            assertNotNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION, encoded));
            assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad", "edit", "hotkey", "LOCAL_UI", chord));
        }
        for (String badKey : List.of("ctrl++a", "a+b", "ctrl+unknown", "win;calc")) {
            var badHk = hotkeyOk.deepCopy();
            ((ObjectNode) badHk).put("text", badKey);
            assertNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION, badHk), "Malformed chord: " + badKey);
        }

        // Output validation invariants
        var verifiedOk = json.createObjectNode().put("status", "VERIFIED").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "true").put("verification", "UIA_STATE_CHANGED");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, verifiedOk));

        // Rejects VERIFIED without UIA_STATE_CHANGED (no pixel-only proof!)
        var pixelOnly = verifiedOk.deepCopy();
        ((ObjectNode) pixelOnly).put("verification", "PIXEL_DIFF");
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, pixelOnly));

        // Rejects SENT_UNVERIFIED claiming effectOccurred=true
        var sentClaimingTrue = json.createObjectNode().put("status", "SENT_UNVERIFIED").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "true").put("verification", "UNVERIFIED");
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, sentClaimingTrue));
    }

    @Test
    void permitRegistryEnforcesSingleUseEpochAndRunRevocation() {
        var reg = new InputPermitRegistry();
        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), runId = UUID.randomUUID();
        var p = reg.issue(owner, device, runId, "c1", device + ":uia", BINDING, SNAP, "u1", "click", "LOCAL_UI", 2L, Instant.now().plusSeconds(60));
        assertTrue(p.permitId().matches("^inp_[0-9a-f]{32}$"));
        assertTrue(reg.isActiveFor(p.permitId(), owner, device, runId, "c1", device + ":uia", 2L));
        // Wrong epoch rejected
        assertFalse(reg.isActiveFor(p.permitId(), owner, device, runId, "c1", device + ":uia", 3L));
        // Consume makes it inactive
        assertTrue(reg.consume(p.permitId()));
        assertFalse(reg.isActiveFor(p.permitId(), owner, device, runId, "c1", device + ":uia", 2L));

        // Revoke for run clears remaining permits
        var p2 = reg.issue(owner, device, runId, "c2", device + ":uia", BINDING, SNAP, "u1", "click", "LOCAL_UI", 2L, Instant.now().plusSeconds(60));
        reg.revokeForRun(runId);
        assertFalse(reg.isActiveFor(p2.permitId(), owner, device, runId, "c2", device + ":uia", 2L));
    }

    @Test
    void fingerprintIsInvariantToJsonbKeyReordering() {
        UUID device = UUID.randomUUID();
        var modelOrder = json.createObjectNode()
                .put("binding_id", BINDING).put("snapshot_id", SNAP).put("ref", "u1")
                .put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        var jsonbOrder = json.createObjectNode()
                .put("ref", "u1").put("text", "").put("action", "click")
                .put("binding_id", BINDING).put("snapshot_id", SNAP).put("effect_class", "LOCAL_UI");
        assertEquals(
                LoopCoordinator.fingerprint(ToolCatalog.WINDOW_INPUT_ACTION, modelOrder, device),
                LoopCoordinator.fingerprint(ToolCatalog.WINDOW_INPUT_ACTION, jsonbOrder, device));
    }

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("uia_snapshot", ToolCatalog.WINDOW_INPUT_ACTION);

        final LoopStore store = mock(LoopStore.class);
        final ChatStore chats = mock(ChatStore.class);
        final CloudConsents consents = mock(CloudConsents.class);
        final ToolRequests requests = mock(ToolRequests.class);
        final ToolHistory history = mock(ToolHistory.class);
        final DeepSeekCloudProvider provider = mock(DeepSeekCloudProvider.class);
        final AiUsage usage = mock(AiUsage.class);
        final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        final AiSettings settings = new AiSettings(new AiSettings.Limits(20, 14000, 4096, 30, 60, 0));
        final InputPermitRegistry permits = new InputPermitRegistry();

        final List<NativeMessage> messages = new ArrayList<>();
        final List<LoopStore.Call> calls = new ArrayList<>();
        final Map<UUID, ToolHistory.View> toolViews = new HashMap<>();
        final List<String> replies = new ArrayList<>();
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Harness() {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            runRef.set(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION));
            messages.add(NativeMessage.user("Bấm nút +1 trên Counter Fixture"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Bấm nút +1 trên Counter Fixture", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());

            when(consents.valid(runId)).thenReturn(true);
            when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
            when(provider.buildNativeRequest(anyList(), anySet())).thenAnswer(inv -> json.createObjectNode().set("messages", json.valueToTree(inv.getArgument(0))));
            when(requests.validateProposal(eq(owner), eq(device), anyString(), any())).thenReturn(null);

            when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
            when(store.runForTool(any())).thenAnswer(inv -> {
                UUID reqId = inv.getArgument(0);
                return calls.stream().anyMatch(c -> reqId.equals(c.request())) ? Optional.of(runId) : Optional.empty();
            });
            when(store.messages(runId)).thenAnswer(inv -> List.copyOf(messages));
            when(store.calls(runId)).thenAnswer(inv -> List.copyOf(calls));
            when(store.write(any())).thenAnswer(inv -> json.writeValueAsString(inv.getArgument(0)));
            when(store.acquireTarget(any(), anyString())).thenReturn(true);
            when(store.ownsTarget(any(), anyString())).thenReturn(true);
            when(store.active()).thenAnswer(inv -> List.of(runId));

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests() + 1, r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
                return null;
            }).when(store).reserve(any());

            when(store.transition(any(), anyString())).thenAnswer(inv -> {
                var r = runRef.get();
                var next = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
                runRef.set(next);
                return next;
            });
            when(store.transition(any(), anyString(), any(), anyInt())).thenAnswer(inv -> {
                var r = runRef.get();
                var next = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), inv.getArgument(2), inv.getArgument(3), r.resumedFromId());
                runRef.set(next);
                return next;
            });
            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), "CANCELLED", r.revision() + 1, r.epoch() + 1,
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
                return null;
            }).when(store).cancel(any());
            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), true,
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
                return null;
            }).when(store).stop(runId);
            doAnswer(inv -> {
                String role = inv.getArgument(1), content = inv.getArgument(2), callId = inv.getArgument(4);
                JsonNode tcNode = inv.getArgument(3);
                List<NativeToolCall> tcs = tcNode == null ? List.of() : List.of(json.treeToValue(tcNode, NativeToolCall[].class));
                messages.add(new NativeMessage(role, content, tcs, callId));
                return null;
            }).when(store).append(eq(runId), anyString(), any(), any(), any());
            doAnswer(inv -> {
                NativeToolCall c = inv.getArgument(1);
                calls.add(new LoopStore.Call(c.id(), inv.getArgument(2), c.name(), c.arguments(), inv.getArgument(3), inv.getArgument(4), "PENDING", null, null));
                return null;
            }).when(store).add(eq(runId), any(), anyInt(), anyString(), anyString());
            doAnswer(inv -> {
                LoopStore.Call c = inv.getArgument(1);
                ToolHistory.View v = inv.getArgument(2);
                for (int i = 0; i < calls.size(); i++) {
                    if (calls.get(i).id().equals(c.id())) {
                        calls.set(i, new LoopStore.Call(c.id(), c.ordinal(), c.code(), c.arguments(), c.fingerprint(), c.target(),
                                v.status() == ToolState.PENDING_APPROVAL ? "WAITING_APPROVAL" : "EXECUTING", v.id(), null));
                    }
                }
                return null;
            }).when(store).link(eq(runId), any(), any());
            doAnswer(inv -> {
                LoopStore.Call c = inv.getArgument(1);
                JsonNode res = inv.getArgument(2);
                for (int i = 0; i < calls.size(); i++) {
                    if (calls.get(i).id().equals(c.id()) && !"FINAL".equals(calls.get(i).state())) {
                        var prev = calls.get(i);
                        calls.set(i, new LoopStore.Call(prev.id(), prev.ordinal(), prev.code(), prev.arguments(),
                                prev.fingerprint(), prev.target(), "FINAL", prev.request(), res));
                        messages.add(NativeMessage.tool(c.id(), res.toString()));
                    }
                }
                return null;
            }).when(store).finish(eq(runId), any(), any());

            when(requests.propose(eq(owner), any(), eq(device), anyString(), any(), eq(ToolRequests.TrustSource.AI_AUTO), isNull()))
                    .thenAnswer(inv -> {
                        UUID reqId = UUID.randomUUID();
                        String code = inv.getArgument(3);
                        JsonNode args = inv.getArgument(4);
                        boolean highApproval = ToolCatalog.WINDOW_INPUT_ACTION.equals(code);
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "Desktop", code, args, highApproval ? "HIGH" : "LOW",
                                highApproval ? ToolState.PENDING_APPROVAL : ToolState.QUEUED,
                                null, now, now, null, null, !highApproval, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });
            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
            this.coordinator.permitRegistry(permits);
        }

        NativeToolCall tc(String id, String name, ObjectNode args) {
            return new NativeToolCall(id, name, args.toString(), args, NativeToolSchema.validationError(name, args));
        }

        void completeActive(ToolState state, ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = state == ToolState.SUCCEEDED ? new ToolHistory.Execution(now, now, now, output) : null;
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(), state, null, prev.createdAt(), now, null, exec, false, null));
        }

        void runVerifiedUiaSnapshot() throws Exception {
            when(provider.requestNative(anyList(), anySet())).thenReturn(
                    new NativeReply(null, List.of(tc("s1", "uia_snapshot", json.createObjectNode().put("app", "Counter"))), null, "tool_calls"));
            coordinator.process(runId);
            var snapOut = json.createObjectNode().put("status", "OK").put("bindingId", BINDING).put("snapshotId", SNAP)
                    .put("app", "Counter").put("title", "Counter Fixture").put("truncated", false);
            snapOut.putArray("refs").addObject().put("r", "u1").put("k", "button").put("n", "+1").putArray("p").add("invoke");
            snapOut.putArray("candidates");
            completeActive(ToolState.SUCCEEDED, snapOut);
            coordinator.reconcile();
            assertEquals("QUEUED", runRef.get().state());
        }
    }

    @Test
    void approvalAllowDispatchesWithPermitAndCompletesVerified() throws Exception {
        var h = new Harness();
        h.runVerifiedUiaSnapshot();

        var inputArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        // Must pause in WAITING_APPROVAL with server-minted permit_id
        assertEquals("WAITING_APPROVAL", h.runRef.get().state());
        var activeCall = h.calls.get(1);
        var dispatchedView = h.toolViews.get(activeCall.request());
        String permitId = dispatchedView.arguments().path("permit_id").asText();
        assertTrue(permitId.matches("^inp_[0-9a-f]{32}$"));
        assertTrue(h.coordinator.allows(activeCall.request(), h.owner, h.device, ToolCatalog.WINDOW_INPUT_ACTION, dispatchedView.arguments()));

        // Complete verified
        var verifiedOut = json.createObjectNode().put("status", "VERIFIED").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "true").put("verification", "UIA_STATE_CHANGED");
        h.completeActive(ToolState.SUCCEEDED, verifiedOut);
        h.coordinator.reconcile();
        assertEquals("QUEUED", h.runRef.get().state());
        // Permit consumed after result
        assertFalse(h.permits.isActiveFor(permitId, h.owner, h.device, h.runId, "i1", h.device + ":uia", 0L));

        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Bộ đếm đã tăng thêm 1 theo xác minh UIA.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
    }

    @Test
    void cancelDuringApprovalRevokesPermitAndBlocksDispatch() throws Exception {
        var h = new Harness();
        h.runVerifiedUiaSnapshot();

        var inputArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);
        var activeCall = h.calls.get(1);
        var dispatchedView = h.toolViews.get(activeCall.request());

        h.coordinator.cancel(h.runId);
        assertEquals("CANCELLED", h.runRef.get().state());
        assertFalse(h.coordinator.allows(activeCall.request(), h.owner, h.device, ToolCatalog.WINDOW_INPUT_ACTION, dispatchedView.arguments()));
    }

    @Test
    void sentUnverifiedStopsBatchWithoutRetryAndUserIntervenedHandsOff() throws Exception {
        // SENT_UNVERIFIED -> stops batch with unknown effect, never retries
        var h1 = new Harness();
        h1.runVerifiedUiaSnapshot();
        var inputArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        when(h1.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h1.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
        h1.coordinator.process(h1.runId);
        var sentOut = json.createObjectNode().put("status", "SENT_UNVERIFIED").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "unknown").put("verification", "UNVERIFIED").put("reason", "NO_UIA_STATE_CHANGE");
        h1.completeActive(ToolState.SUCCEEDED, sentOut);
        h1.coordinator.reconcile();
        assertEquals("uia_snapshot", h1.calls.getLast().code(), "only a read follows");
        long end = System.nanoTime() + 5_000_000_000L;
        while (h1.calls.getLast().request() == null && System.nanoTime() < end) { Thread.sleep(50); h1.coordinator.reconcile(); }
        h1.completeActive(ToolState.SUCCEEDED, (ObjectNode) json.readTree("{\"status\":\"NOT_FOUND\",\"reason\":\"WINDOW_NOT_FOUND\",\"app\":\"\",\"title\":\"\",\"bindingId\":\"\",\"snapshotId\":\"\",\"truncated\":false,\"refs\":[],\"candidates\":[]}"));
        h1.coordinator.reconcile();
        assertEquals("QUEUED", h1.runRef.get().state());
        assertFalse(h1.runRef.get().stop());
        assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(h1.calls));
        assertEquals("unknown", h1.calls.get(1).result().path("effectOccurred").asText());
        int sentCount=h1.toolViews.size();
        when(h1.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(h1.tc("replay",ToolCatalog.WINDOW_INPUT_ACTION,inputArgs)),null,"tool_calls"));h1.coordinator.process(h1.runId);
        assertEquals(sentCount,h1.toolViews.size(),"No second request may replay the consumed observation");

        // USER_INTERVENED -> WAITING_USER handoff (valid DB CHECK value)
        var h2 = new Harness();
        h2.runVerifiedUiaSnapshot();
        when(h2.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h2.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
        h2.coordinator.process(h2.runId);
        var userOut = json.createObjectNode().put("status", "USER_INTERVENED").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "false").put("verification", "NONE").put("reason", "USER_INPUT_DETECTED");
        h2.completeActive(ToolState.SUCCEEDED, userOut);
        h2.coordinator.reconcile();
        assertEquals("WAITING_USER", h2.runRef.get().state());
        assertEquals("WAITING_USER", h2.runRef.get().handoffReason());
    }
    @Test void dragUsesOnlyFreshRefSyntaxAndNeverRoutineApproval(){
        var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP).put("ref","u1").put("action","drag").put("effect_class","LOCAL_UI").put("text","u2");
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args));
        assertNotNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args.deepCopy().put("text","u1")));
        assertNotNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args.deepCopy().put("text","500,300")));
        assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("Lab.exe","button","drag","LOCAL_UI","u2"));
    }
    @Test void onlyTheServerMayBindOneEditorClickAndTheSamePermitMustContainIt() throws Exception {
        for (boolean focused : List.of(false,true)) {
            var h=new Harness(); h.runVerifiedUiaSnapshot();
            var ref=(ObjectNode)h.calls.getFirst().result().at("/data/refs/0");
            ref.put("k","edit"); if(focused)ref.put("f",true);
            var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP)
                    .put("ref","u1").put("action","type").put("effect_class","LOCAL_UI").put("text","NEXA TEST");
            assertNotNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,
                    args.deepCopy().put("editor_guard","FOCUS")));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(
                    new NativeReply(null,List.of(h.tc("typing",ToolCatalog.WINDOW_INPUT_ACTION,args)),null,"tool_calls"));
            h.coordinator.process(h.runId);
            var call=h.calls.getLast();
            assertNotNull(call.request());
            assertEquals("WAITING_APPROVAL",h.runRef.get().state()); // intentionally manual in this harness
            var bound=(ObjectNode)h.toolViews.get(call.request()).arguments();
            assertEquals(focused ? "" : "FOCUS",bound.path("editor_guard").asText(""));
            assertTrue(LoopCoordinator.sameCallArguments(h.calls,call,bound,"gõ bản nháp"));
            var changed=bound.deepCopy();
            if(focused) changed.put("editor_guard","FOCUS"); else changed.remove("editor_guard");
            assertFalse(LoopCoordinator.sameCallArguments(h.calls,call,changed,"gõ bản nháp"));
            assertEquals(2,h.calls.size()); // one read + one guarded type, never a separate click
            verify(h.provider,times(2)).requestNative(anyList(),anySet());
        }
    }

    @Test void explicitNullCoordinatesOnAnObservedEditorTakeTheSameFocusPermitAsOmittedCoordinates() throws Exception {
        for (String action : List.of("type","type_and_submit")) {
            var h=new Harness();
            h.runVerifiedUiaSnapshot();
            var refs=(com.fasterxml.jackson.databind.node.ArrayNode)h.calls.getFirst().result().at("/data/refs");
            var ref=(ObjectNode)refs.get(0);
            ref.put("k","type".equals(action) ? "edit" : "combo").remove("f");
            var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP)
                    .put("ref","u1").put("action",action).put("effect_class","LOCAL_UI").put("text","find a public document")
                    .putNull("x").putNull("y").putNull("x2").putNull("y2").putNull("steps").putNull("consequence")
                    .putNull("action_label").putNull("adjust_to").putNull("link_kind");
            assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args));
            var noPoint=args.deepCopy();
            noPoint.remove(List.of("x","y","x2","y2"));
            assertFalse(LoopCoordinator.observedFocusMissing(h.calls,noPoint));
            assertFalse(LoopCoordinator.observedFocusMissing(h.calls,args));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,
                    List.of(h.tc("edit",ToolCatalog.WINDOW_INPUT_ACTION,args)),null,"tool_calls"));
            h.coordinator.process(h.runId);
            var accepted=h.calls.getLast();
            assertNotNull(accepted.request());
            var bound=(ObjectNode)h.toolViews.get(accepted.request()).arguments();
            assertEquals("FOCUS",bound.path("editor_guard").asText());
            assertTrue(LoopCoordinator.sameCallArguments(h.calls,accepted,bound,"find a public document"));
            assertFalse(LoopCoordinator.sameCallArguments(h.calls,accepted,bound.deepCopy().without("editor_guard"),"find a public document"));
            assertEquals("WAITING_APPROVAL",h.runRef.get().state());
            assertEquals(2,h.calls.size());
        }
    }

    @Test void nullCoordinatesDoNotExemptAnEditorFromIdentityBoundsOrRetryChecks() throws Exception {
        var h=new Harness();
        h.runVerifiedUiaSnapshot();
        var data=h.calls.getFirst().result().path("data");
        var editor=(ObjectNode)data.at("/refs/0");
        editor.put("k","edit").remove("f");
        var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP)
                .put("ref","u1").put("action","type_and_submit").put("effect_class","LOCAL_UI").put("text","search")
                .putNull("x").putNull("y");
        for (String field:List.of("x","y","x2","y2"))
            assertFalse(WebReadback.clickEditor(data,args.deepCopy().put(field,0)));
        assertFalse(WebReadback.clickEditor(data,args.deepCopy().put("x",0).put("y",0)));
        assertFalse(WebReadback.clickEditor(data,args.deepCopy().put("retry_of","past")));
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("ref","u7")));
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("snapshot_id","uia_0000000000000000")));
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("binding_id","win_0000000000000000")));
        editor.put("noBounds",true);
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args));
        editor.remove("noBounds");
        editor.put("k","button");
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args));
        editor.put("k","edit");
        ((com.fasterxml.jackson.databind.node.ArrayNode)data.get("refs")).add(editor.deepCopy());
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args));
        assertNotNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args.deepCopy().put("editor_guard","FOCUS")));
    }

    @Test void anUnboundOrUntargetableFieldStillRequiresRepairBeforeAPermit() throws Exception {
        var h=new Harness();h.runVerifiedUiaSnapshot();
        var ref=(ObjectNode)h.calls.getFirst().result().at("/data/refs/0");
        ref.put("k","edit").put("noBounds",true);
        var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP)
                .put("ref","u1").put("action","type").put("effect_class","LOCAL_UI").put("text","draft");
        when(h.provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply(null,List.of(h.tc("typing",ToolCatalog.WINDOW_INPUT_ACTION,args)),null,"tool_calls"));
        h.coordinator.process(h.runId);
        var call=h.calls.getLast();
        assertNull(call.request());
        assertEquals("INVALID_ARGUMENTS",call.result().path("code").asText());
        assertEquals("$.ref:editor_or_focus_required",call.result().path("path").asText());
        assertFalse(call.result().path("effectOccurred").asBoolean());
        assertTrue(call.result().path("retryable").asBoolean());
        assertEquals("QUEUED",h.runRef.get().state());
    }
    @Test void keyboardRequiresFocusedRefOnLatestUnconsumedSnapshot() throws Exception {
        var h=new Harness();h.runVerifiedUiaSnapshot();
        var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP).put("ref","u1").put("action","type");
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args));
        assertFalse(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("action","hotkey").put("text","win+s")));
        ((ObjectNode)h.calls.getFirst().result().path("data").path("refs").get(0)).put("f",true);
        assertFalse(LoopCoordinator.observedFocusMissing(h.calls,args));
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("ref","u99")));
        assertTrue(LoopCoordinator.observedFocusMissing(h.calls,args.deepCopy().put("snapshot_id","uia_0000000000000000")));
    }

    @Test void distinctArgumentErrorsCanRecoverWithinTheSharedTaskBudget()throws Exception{
        var h=new Harness();
        for(int i=0;i<2;i++){
            var bad=i==0?json.createObjectNode():json.createObjectNode().put("app",123);
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(h.tc("bad"+i,"uia_snapshot",bad)),null,"tool_calls"));
            h.coordinator.process(h.runId);assertEquals("QUEUED",h.runRef.get().state());assertTrue(h.toolViews.isEmpty());
        }
        h.runVerifiedUiaSnapshot();assertEquals(3,h.runRef.get().requests());assertEquals(1,h.toolViews.size());assertEquals("verified",h.calls.getLast().result().path("status").asText());
    }
    @Test void visualCoordinatesAreOptionalAndDoNotRequireUiaRefs(){
        var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP).put("ref","u1").put("action","right_click").put("effect_class","LOCAL_UI").put("text","").put("x",12).put("y",20);
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args));assertNotNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION,args));
        assertNull(NativeToolSchema.validationError(ToolCatalog.WINDOW_INPUT_ACTION,args.deepCopy().putNull("steps").putNull("consequence")));
        var missing=args.deepCopy();missing.remove("y");assertNull(ToolCatalog.arguments(ToolCatalog.WINDOW_INPUT_ACTION,missing));
        assertFalse(LoopCoordinator.observedFocusMissing(List.of(),args.deepCopy().put("action","hotkey").put("text","win+s")));
    }

    @Test void transientInputFailuresReturnRetryableErrorAndRecoverWithinBudget() throws Exception {
        for (String[] tc : List.of(
                new String[]{"TARGET_MISMATCH", "TARGET_OBSCURED", "TARGET_OBSCURED"},
                new String[]{"STALE_TARGET", "CONTROL_NOT_FOUND", "STALE_TARGET"},
                new String[]{"FOCUS_CHANGED", "FOREGROUND_CHANGED", "FOCUS_CHANGED"},
                new String[]{"FOCUS_CHANGED", "FOREGROUND_ACTIVATION_FAILED", "FOCUS_CHANGED"},
                new String[]{"TARGET_MISMATCH", "CONTROL_NOT_FOCUSED", "TARGET_MISMATCH"})) {
            var h = new Harness();
            h.runVerifiedUiaSnapshot();
            var inputArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                    .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
            when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                    new NativeReply(null, List.of(h.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
            h.coordinator.process(h.runId);
            var errOut = json.createObjectNode().put("status", tc[0]).put("bindingId", BINDING).put("snapshotId", SNAP)
                    .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                    .put("effectOccurred", "false").put("verification", "NONE").put("reason", tc[1]);
            if ("TARGET_OBSCURED".equals(tc[1])) {
                errOut.put("topHwnd", 103L).put("topPid", 4242).put("topTitle", "Independent Popup");
            }
            h.completeActive(ToolState.SUCCEEDED, errOut);
            h.coordinator.reconcile();
            assertEquals("QUEUED", h.runRef.get().state(), tc[0] + "/" + tc[1]);
            assertFalse(h.runRef.get().stop(), tc[0] + "/" + tc[1]);
            var res = h.calls.get(1).result();
            assertEquals("failed", res.path("status").asText());
            assertEquals(tc[2], res.path("code").asText());
            assertTrue(res.path("retryable").asBoolean());
            assertFalse(res.path("effectOccurred").asBoolean());
            assertEquals("uia_snapshot", res.path("nextObservation").asText());
            if ("TARGET_OBSCURED".equals(tc[1])) {
                assertEquals(103L, res.at("/data/topHwnd").asLong());
                assertEquals(4242, res.at("/data/topPid").asInt());
                assertEquals("Independent Popup", res.at("/data/topTitle").asText());
            }
        }

        // Non-recoverable consequence mismatch still terminates the run
        var hHard = new Harness();
        hHard.runVerifiedUiaSnapshot();
        var inputArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        when(hHard.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(hHard.tc("i1", ToolCatalog.WINDOW_INPUT_ACTION, inputArgs)), null, "tool_calls"));
        hHard.coordinator.process(hHard.runId);
        var hardOut = json.createObjectNode().put("status", "TARGET_MISMATCH").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "false").put("verification", "NONE").put("reason", "CONSEQUENCE_REQUIRES_REVIEW");
        hHard.completeActive(ToolState.SUCCEEDED, hardOut);
        hHard.coordinator.reconcile();
        assertEquals("FAILED", hHard.runRef.get().state());
        assertTrue(hHard.runRef.get().stop());
        assertFalse(hHard.calls.get(1).result().path("retryable").asBoolean());
    }

    @Test void typeAndSubmitLocalUiIsRoutineWhileHighRiskConsequencesRequireReview() {
        var snap = json.createObjectNode().put("status", "OK").put("bindingId", BINDING).put("snapshotId", SNAP);
        snap.putArray("refs").addObject().put("r", "u1").put("k", "edit").put("f", true);
        var routine = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "type_and_submit").put("effect_class", "LOCAL_UI").put("text", "calculator");
        assertEquals(dev.jarvis.shared.protocol.WindowInputSafety.Tier.ROUTINE,
                dev.jarvis.shared.protocol.WindowInputSafety.classify(snap, routine));
        for (String c : List.of("DESTRUCTIVE", "FINANCIAL", "EXTERNAL_DISCLOSURE", "DANGEROUS_SYSTEM")) {
            assertEquals(dev.jarvis.shared.protocol.WindowInputSafety.Tier.REVIEW,
                    dev.jarvis.shared.protocol.WindowInputSafety.classify(snap, routine.deepCopy().put("consequence", c)));
        }
    }


    @Test void countProviderRequestsUpToTheTypingPermitForSeparateVersusCombinedFocus() throws Exception {
        for (boolean separate : List.of(true,false)) {
            var h=new Harness();
            h.runVerifiedUiaSnapshot();
            ((ObjectNode)h.calls.getFirst().result().at("/data/refs/0")).put("k","edit");
            var args=json.createObjectNode().put("binding_id",BINDING).put("snapshot_id",SNAP)
                    .put("ref","u1").put("action","click").put("effect_class","LOCAL_UI").put("text","");
            if (separate) {
                when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
                        h.tc("focus",ToolCatalog.WINDOW_INPUT_ACTION,args.deepCopy())),null,"tool_calls"));
                h.coordinator.process(h.runId);
                h.completeActive(ToolState.SUCCEEDED,json.createObjectNode().put("status","VERIFIED").put("bindingId",BINDING)
                        .put("snapshotId",SNAP).put("ref","u1").put("action","click").put("effectClass","LOCAL_UI")
                        .put("effectOccurred","true").put("verification","UIA_STATE_CHANGED"));
                h.coordinator.reconcile();
                when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
                        h.tc("focusRead","uia_snapshot",json.createObjectNode().put("app","Counter"))),null,"tool_calls"));
                h.coordinator.process(h.runId);
                var data=(ObjectNode)h.calls.getFirst().result().path("data").deepCopy();
                data.put("snapshotId","uia_1111222233334444");
                ((ObjectNode)data.at("/refs/0")).put("f",true);
                h.completeActive(ToolState.SUCCEEDED,data);
                h.coordinator.reconcile();
                args.put("snapshot_id",data.path("snapshotId").asText());
            }
            args.put("action","type").put("text","draft");
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
                    h.tc("write",ToolCatalog.WINDOW_INPUT_ACTION,args)),null,"tool_calls"));
            h.coordinator.process(h.runId);
            var call=h.calls.getLast();
            assertEquals("type",call.arguments().path("action").asText());
            assertNotNull(call.request(),String.valueOf(call.result()));
            var dispatched=h.toolViews.get(call.request()).arguments();
            assertEquals(!separate,dispatched.has("editor_guard"));
            verify(h.provider,times(separate ? 4 : 2)).requestNative(anyList(),anySet());
            assertEquals(separate ? 4 : 2,h.runRef.get().requests());
        }
    }
}
