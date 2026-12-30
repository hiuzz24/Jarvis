package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.InputPermitRegistry;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Step 2 structured-proposal verification through LoopCoordinator + InputPermitRegistry:
 * covers Deny (no dispatch), Allow + single-use permit for click/type/hotkey,
 * expired/revoked permits, and UNKNOWN non-replay without spending DeepSeek quota.
 */
class Phase11RealPathVerificationTest {
    private static final String BINDING = "win_1111222233334444";
    private static final String SNAP = "uia_aaaabbbbccccdddd";

    static final class Scenario {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("uia_snapshot", ToolCatalog.WINDOW_INPUT_ACTION, ToolCatalog.SCREEN_ANNOTATE);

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
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Scenario() {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            runRef.set(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION));
            messages.add(NativeMessage.user("Kiểm thử fixture cục bộ"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Kiểm thử fixture cục bộ", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
            when(consents.valid(runId)).thenReturn(true);
            when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
            when(provider.buildNativeRequest(anyList(), anySet())).thenAnswer(inv ->
                    json.createObjectNode().set("messages", json.valueToTree(inv.getArgument(0))));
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
            doAnswer(inv->{
                var r=runRef.get();
                var repairs=new java.util.HashSet<>(r.repairs());
                repairs.add(inv.<String>getArgument(1));
                runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),
                        r.requests(),r.calls(),r.deadline(),r.tools(),repairs,r.stop(),r.promptVersion(),r.schemaVersion(),
                        r.handoffReason(),r.clarificationCount(),r.resumedFromId(),r.historyEpoch()));
                return null;
            }).when(store).repair(eq(runId),anyString());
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

        void finishActive(ToolState state, ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = state == ToolState.SUCCEEDED ? new ToolHistory.Execution(now, now, now, output) : null;
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(), state, null, prev.createdAt(), now, null, exec, false, null));
        }

        void snapshotFixture() throws Exception { snapshotFixture("s1"); }

        void snapshotFixture(String callId) throws Exception {
            when(provider.requestNative(anyList(), anySet())).thenReturn(
                    new NativeReply(null, List.of(tc(callId, "uia_snapshot", json.createObjectNode().put("app", "NexaContinuationFixture.exe"))), null, "tool_calls"));
            coordinator.process(runId);
            long readNumber=calls.stream().filter(c->"uia_snapshot".equals(c.code())).count();
            String observed=readNumber==1 ? SNAP : "uia_%016x".formatted(readNumber);
            var out = json.createObjectNode().put("status", "OK").put("bindingId", BINDING).put("snapshotId", observed)
                    .put("app", "NexaContinuationFixture").put("title", "NEXA Continuation Fixture").put("truncated", false);
            var refs = out.putArray("refs");
            refs.addObject().put("r", "u1").put("k", "button").put("n", "Count 0").putArray("p").add("invoke");
            refs.addObject().put("r", "u2").put("k", "edit").put("f",true).put("n", "Input Field").putArray("p").add("value");
            out.putArray("candidates");
            finishActive(ToolState.SUCCEEDED, out);
            coordinator.reconcile();
            assertEquals("QUEUED", runRef.get().state());
        }
    }

    private Scenario proposeHistoryKey(String command, String chord) throws Exception {
        var s = new Scenario();
        when(s.chats.find(s.runId)).thenReturn(Optional.of(new ChatStore.Row(s.runId,s.conversation,s.owner,s.device,
                "deepseek", DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null, command, null, null,
                OffsetDateTime.now(), true, null, null, null, null, null, null)));
        s.messages.set(0, NativeMessage.user(command));
        s.snapshotFixture();
        var keys = s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u2").put("action", "hotkey").put("effect_class", "LOCAL_UI").put("text", chord);
        when(s.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(s.tc("k1", ToolCatalog.WINDOW_INPUT_ACTION, keys)), null, "tool_calls"));
        s.coordinator.process(s.runId);
        return s;
    }

    @Test void unsolicitedUndoStopsBeforeAnyInputRequest() throws Exception {
        var s = proposeHistoryKey("Gõ mã kiểm thử vào tài liệu", "ctrl+z");
        assertEquals("QUEUED",s.runRef.get().state());
        assertEquals(EditHistoryIntent.BLOCKED,NativeRecovery.latest(s.runRef.get()).code());
        assertEquals(1,s.toolViews.size(),"only the read may be dispatched");
        assertEquals("uia_snapshot",s.calls.getFirst().code());
    }

    @Test void explicitlyRequestedUndoStillNeedsTheNormalPolicyAndPermit() throws Exception {
        var s = proposeHistoryKey("Hoàn tác thao tác vừa rồi", "ctrl+z");
        assertEquals("WAITING_APPROVAL",s.runRef.get().state());
        var input = s.toolViews.get(s.calls.getLast().request()).arguments();
        assertEquals("ctrl+z",input.path("text").asText());
        assertTrue(s.permits.isActiveFor(input.path("permit_id").asText(), s.owner, s.device, s.runId, "k1", s.device + ":uia", 0L));
    }

    @Test void historyNeedsAnExplicitInstructionForTheRightDirection() {
        var json = new ObjectMapper();
        var key = json.createObjectNode().put("action","hotkey").put("effect_class","LOCAL_UI");
        for (var z : List.of("ctrl+z","CONTROL + Z","lctrl+vk_0x5a","alt+backspace")) {
            key.put("text",z);
            for (var goal : List.of("Gõ chữ Ctrl+Z", "Đừng hoàn tác", "Undo là gì?", "Redo", "Mở tài liệu"))
                assertTrue(EditHistoryIntent.unrequested(goal,key,null),goal + " " + z);
            for (var goal : List.of("Hoàn tác", "Hãy hoàn tác thao tác vừa rồi.", "Bấm Ctrl+Z","Undo last edit"))
                assertFalse(EditHistoryIntent.unrequested(goal,key,null),goal);
        }
        for (var y : List.of("ctrl+y","ctrl+shift+z","SHIFT+RCTRL+Z","shift+alt+backspace")) {
            key.put("text",y);
            assertTrue(EditHistoryIntent.unrequested("Undo",key,null));
            assertTrue(EditHistoryIntent.unrequested("Gõ Redo",key,null));
            assertFalse(EditHistoryIntent.unrequested("Redo",key,null));
        }
        assertFalse(EditHistoryIntent.unrequested("Chọn văn bản",key.put("text","ctrl+a"),null));
        assertFalse(EditHistoryIntent.unrequested("Gõ ctrl+z",key.put("action","type").put("text","ctrl+z"),null));
        assertTrue(LoopCoordinator.summary(List.of(),EditHistoryIntent.BLOCKED).contains("đã dừng"));
    }

    @Test void historyButtonUsesTheBoundRefAndNeverTheModelLabel() {
        var json=new ObjectMapper();
        var click=json.createObjectNode().put("action","click").put("ref","u2").put("effect_class","LOCAL_UI")
                .put("binding_id",BINDING).put("snapshot_id",SNAP);
        var data=json.createObjectNode().put("bindingId",BINDING).put("snapshotId",SNAP);
        var refs=data.putArray("refs");
        refs.addObject().put("r","u1").put("k","button").put("n","Undo");
        var selected=refs.addObject().put("r","u2").put("k","button").put("n","Continue");
        assertFalse(EditHistoryIntent.unrequested("Tiếp tục",click,data));
        selected.put("n","Hoàn tác (Ctrl+Z)");
        assertTrue(EditHistoryIntent.unrequested("Tiếp tục",click,data));
        assertFalse(EditHistoryIntent.unrequested("Hoàn tác",click,data));
        selected.put("k","menuitem").put("n","Redo");
        assertTrue(EditHistoryIntent.unrequested("Undo",click,data));
    }

    @Test
    void approvalDenyStopsBatchRevokesPermitAndLeavesFixtureUntouched() throws Exception {
        var s = new Scenario();
        s.snapshotFixture();

        var clickArgs = s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
        when(s.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(s.tc("c1", ToolCatalog.WINDOW_INPUT_ACTION, clickArgs)), null, "tool_calls"));
        s.coordinator.process(s.runId);
        assertEquals("WAITING_APPROVAL", s.runRef.get().state());

        var activeCall = s.calls.get(1);
        String permitId = s.toolViews.get(activeCall.request()).arguments().path("permit_id").asText();
        assertTrue(s.permits.isActiveFor(permitId, s.owner, s.device, s.runId, "c1", s.device + ":uia", 0L));

        // Owner denies approval
        s.finishActive(ToolState.DENIED, null);
        s.coordinator.reconcile();
        assertEquals("FAILED", s.runRef.get().state());
        assertTrue(s.runRef.get().stop());
        assertEquals("APPROVAL_DENIED", s.calls.get(1).result().path("code").asText());
        assertFalse(s.calls.get(1).result().path("effectOccurred").asBoolean());
        assertFalse(s.permits.isActiveFor(permitId, s.owner, s.device, s.runId, "c1", s.device + ":uia", 0L));
    }

    @Test
    void allowSingleUsePermitsExecuteClickTypeAndSafeHotkeyAndNeverReplayUnknown() throws Exception {
        var s = new Scenario();
        s.snapshotFixture();

        // Click, Type, and safe Hotkey each mint a fresh single-use permit
        var steps = List.of(
                Map.entry("c_click", s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                        .put("ref", "u1").put("action", "click").put("effect_class", "LOCAL_UI").put("text", "")),
                Map.entry("c_type", s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                        .put("ref", "u2").put("action", "type").put("effect_class", "SUBMIT_OR_WRITE").put("text", "NEXA-demo")),
                Map.entry("c_hotkey", s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                        .put("ref", "u2").put("action", "hotkey").put("effect_class", "LOCAL_UI").put("text", "enter"))
        );

        var seenPermits = new HashSet<String>();
        var seenSnapshots = new HashSet<String>();
        for (var step : steps) {
            if (!seenPermits.isEmpty()) {
                assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(s.calls));
                s.snapshotFixture("observe_before_" + step.getKey());
            }
            String observed=s.calls.getLast().result().at("/data/snapshotId").asText();
            assertTrue(seenSnapshots.add(observed));
            step.getValue().put("snapshot_id",observed);
            when(s.provider.requestNative(anyList(), anySet())).thenReturn(
                    new NativeReply(null, List.of(s.tc(step.getKey(), ToolCatalog.WINDOW_INPUT_ACTION, step.getValue())), null, "tool_calls"));
            s.coordinator.process(s.runId);
            assertEquals("WAITING_APPROVAL", s.runRef.get().state());
            var call = s.calls.getLast();
            String pid = s.toolViews.get(call.request()).arguments().path("permit_id").asText();
            assertTrue(seenPermits.add(pid), "Each action must get a unique single-use permit");

            var okOut = s.json.createObjectNode()
                    .put("status", "VERIFIED").put("bindingId", BINDING).put("snapshotId", observed)
                    .put("ref", step.getValue().path("ref").asText())
                    .put("action", step.getValue().path("action").asText())
                    .put("effectClass", step.getValue().path("effect_class").asText())
                    .put("effectOccurred", "true").put("verification", "UIA_STATE_CHANGED");
            s.finishActive(ToolState.SUCCEEDED, okOut);
            s.coordinator.reconcile();
            assertEquals("QUEUED", s.runRef.get().state());
            assertFalse(s.permits.isActiveFor(pid, s.owner, s.device, s.runId, step.getKey(), s.device + ":uia", 0L));
        }

        // Enter can replace the focused control. Observe again before the
        // next single-use permit, without weakening the UNKNOWN stop oracle.
        assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(s.calls));
        s.snapshotFixture("s_after_enter");
        String current=s.calls.getLast().result().at("/data/snapshotId").asText();
        assertTrue(seenSnapshots.add(current));

        // Next action (distinct fingerprint) returns UNKNOWN -> stops batch permanently, never replays
        var unknownArgs = s.json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", current)
                .put("ref", "u2").put("action", "hotkey").put("effect_class", "LOCAL_UI").put("text", "ctrl+a");
        when(s.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(s.tc("c_unk", ToolCatalog.WINDOW_INPUT_ACTION, unknownArgs)), null, "tool_calls"));
        s.coordinator.process(s.runId);
        var unkOut = s.json.createObjectNode().put("status", "UNKNOWN").put("bindingId", BINDING).put("snapshotId", current)
                .put("ref", "u2").put("action", "hotkey").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "unknown").put("verification", "NONE").put("reason", "DISPATCH_INTERRUPTED");
        s.finishActive(ToolState.SUCCEEDED, unkOut);
        s.coordinator.reconcile();
        assertEquals("QUEUED",s.runRef.get().state());
        assertTrue(NativeRecovery.needsRead(s.calls));
        assertEquals("unknown", s.calls.getLast().result().path("effectOccurred").asText());
        int sent=s.toolViews.size();
        doAnswer(i->{
            Set<String> offered=i.getArgument(1);
            assertFalse(offered.contains(ToolCatalog.WINDOW_INPUT_ACTION));
            assertTrue(offered.contains("uia_snapshot"));
            return new NativeReply(null,List.of(s.tc("new_unknown",ToolCatalog.WINDOW_INPUT_ACTION,unknownArgs)),null,"tool_calls");
        }).when(s.provider).requestNative(anyList(),anySet());
        s.coordinator.process(s.runId);
        assertEquals(sent,s.toolViews.size());
        assertTrue(NativeRecovery.needsRead(s.calls));
    }
}
