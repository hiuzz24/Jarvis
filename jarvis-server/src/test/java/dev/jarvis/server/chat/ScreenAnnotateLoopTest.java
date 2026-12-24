package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

class ScreenAnnotateLoopTest {
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_0123456789abcdef";

    @Test void policyAndSchemaParity() {
        var json = AgentProtocol.mapper();
        assertTrue(NativeToolSchema.PILOT.contains(ToolCatalog.SCREEN_ANNOTATE));
        assertTrue(ToolCatalog.interactiveOnly(ToolCatalog.SCREEN_ANNOTATE));
        var showArgs = json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "callout").put("color", "cyan")
                .put("label", "Bấm nút này").put("step", 1).put("duration_seconds", 8);
        assertNull(NativeToolSchema.validationError(ToolCatalog.SCREEN_ANNOTATE, showArgs));
        assertNotNull(ToolCatalog.arguments(ToolCatalog.SCREEN_ANNOTATE, showArgs));
    }

    @Test void uiaSnapshotThenShowAnnotateCompletesVerified() throws Exception {
        var h = new Harness();
        h.runVerifiedUiaSnapshot();

        var showArgs = h.json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "callout").put("color", "cyan")
                .put("label", "Bấm vào nút +1").put("step", 1).put("duration_seconds", 8);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("a1", ToolCatalog.SCREEN_ANNOTATE, showArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var shownOut = h.json.createObjectNode()
                .put("status", "SHOWN").put("action", "show")
                .put("bindingId", BINDING).put("snapshotId", SNAP).put("ref", "u1")
                .put("style", "callout").put("color", "cyan")
                .put("step", 1).put("durationSeconds", 8).put("visible", true);
        h.completeActive(ToolState.SUCCEEDED, shownOut);
        h.coordinator.reconcile();

        var annotateCall = h.calls.stream().filter(c -> "a1".equals(c.id())).findFirst().orElseThrow();
        assertEquals("FINAL", annotateCall.state());
        assertEquals("verified", annotateCall.result().path("status").asText());
        assertEquals("OVERLAY_SHOWN", annotateCall.result().path("code").asText());
        assertFalse(annotateCall.result().path("effectOccurred").asBoolean());
        assertEquals("QUEUED", h.runRef.get().state());
    }

    @Test void staleSnapshotOnShowRejectedFailClosedWithoutDispatch() throws Exception {
        var h = new Harness();
        var showArgs = h.json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "box").put("color", "cyan")
                .put("label", "").put("step", 0).put("duration_seconds", 8);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("a1", ToolCatalog.SCREEN_ANNOTATE, showArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        assertEquals(0, h.toolViews.size(), "Stale screen_annotate(show) must never create a tool request");
        var call = h.calls.getFirst();
        assertEquals("failed", call.result().path("status").asText());
        assertEquals("$.binding_id:stale_or_missing", call.result().path("path").asText());
    }

    @Test void privateResponseTriggersWaitingUserHandoff() throws Exception {
        var h = new Harness();
        h.runVerifiedUiaSnapshot();

        var showArgs = h.json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "box").put("color", "cyan")
                .put("label", "").put("step", 0).put("duration_seconds", 8);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("a1", ToolCatalog.SCREEN_ANNOTATE, showArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var privOut = h.json.createObjectNode()
                .put("status", "PRIVATE").put("action", "show")
                .put("bindingId", BINDING).put("snapshotId", SNAP).put("ref", "u1")
                .put("style", "box").put("color", "cyan")
                .put("step", 0).put("durationSeconds", 8).put("visible", false)
                .put("reason", "PASSWORD_FIELD_VISIBLE");
        h.completeActive(ToolState.SUCCEEDED, privOut);
        h.coordinator.reconcile();

        assertEquals("WAITING_USER", h.runRef.get().state());
        assertEquals("PRIVATE", h.runRef.get().handoffReason());
    }

    @Test void clearActionSucceedsWithoutPriorUiaSnapshot() throws Exception {
        var h = new Harness();
        var clearArgs = h.json.createObjectNode()
                .put("action", "clear").put("binding_id", "").put("snapshot_id", "")
                .put("ref", "").put("style", "box").put("color", "cyan")
                .put("label", "").put("step", 0).put("duration_seconds", 8);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("c1", ToolCatalog.SCREEN_ANNOTATE, clearArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var clearOut = h.json.createObjectNode()
                .put("status", "CLEARED").put("action", "clear")
                .put("bindingId", "").put("snapshotId", "").put("ref", "")
                .put("style", "box").put("color", "cyan")
                .put("step", 0).put("durationSeconds", 8).put("visible", false);
        h.completeActive(ToolState.SUCCEEDED, clearOut);
        h.coordinator.reconcile();

        var call = h.calls.getFirst();
        assertEquals("verified", call.result().path("status").asText());
        assertEquals("OVERLAY_CLEARED", call.result().path("code").asText());
    }

    @Test void cancellingRunAfterShowDispatchesOverlayCancelToAgent() throws Exception {
        var h = new Harness();
        h.runVerifiedUiaSnapshot();

        var showArgs = h.json.createObjectNode()
                .put("action", "show").put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("style", "callout").put("color", "cyan")
                .put("label", "Bấm nút +1").put("step", 1).put("duration_seconds", 10);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("a1", ToolCatalog.SCREEN_ANNOTATE, showArgs)), null, "tool_calls"));
        h.coordinator.process(h.runId);

        UUID showReqId = h.calls.stream().filter(c -> "a1".equals(c.id())).findFirst().orElseThrow().request();
        var shownOut = h.json.createObjectNode()
                .put("status", "SHOWN").put("action", "show")
                .put("bindingId", BINDING).put("snapshotId", SNAP).put("ref", "u1")
                .put("style", "callout").put("color", "cyan")
                .put("step", 1).put("durationSeconds", 10).put("visible", true);
        h.completeActive(ToolState.SUCCEEDED, shownOut);
        h.coordinator.reconcile();

        // Now user cancels the run while overlay from completed show call is still visible.
        h.coordinator.cancel(h.runId);
        verify(h.requests).cancelOverlay(h.device, showReqId);
    }

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("uia_snapshot", ToolCatalog.SCREEN_ANNOTATE);

        final LoopStore store = mock(LoopStore.class);
        final ChatStore chats = mock(ChatStore.class);
        final CloudConsents consents = mock(CloudConsents.class);
        final ToolRequests requests = mock(ToolRequests.class);
        final ToolHistory history = mock(ToolHistory.class);
        final DeepSeekCloudProvider provider = mock(DeepSeekCloudProvider.class);
        final AiUsage usage = mock(AiUsage.class);
        final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        final AiSettings settings = new AiSettings(new AiSettings.Limits(20, 14000, 4096, 30, 60, 0));

        final List<NativeMessage> messages = new ArrayList<>();
        final List<LoopStore.Call> calls = new ArrayList<>();
        final Map<UUID, ToolHistory.View> toolViews = new HashMap<>();
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Harness() {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            runRef.set(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION));
            messages.add(NativeMessage.user("Chỉ giúp nút +1 trên Counter Fixture"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Chỉ giúp nút +1 trên Counter Fixture", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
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
                                "EXECUTING", v.id(), null));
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
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "Desktop", code, args, "LOW",
                                ToolState.QUEUED, null, now, now, null, null, true, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });
            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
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
}
