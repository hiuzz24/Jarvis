package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Offline multi-turn simulation of LoopCoordinator with browser primitives (no PostgreSQL or cloud). */
class LoopCoordinatorTest {
    @Test void verifiedCodeAndMediaCanShareOneBoundedTurn() {
        assertTrue(LoopStore.fitsToolBudget(9,6));
        assertTrue(LoopStore.fitsToolBudget(17,1));
        assertFalse(LoopStore.fitsToolBudget(17,2));
        assertFalse(LoopStore.fitsToolBudget(18,1));
        assertFalse(LoopStore.fitsToolBudget(1,Integer.MAX_VALUE));
        assertFalse(LoopStore.fitsToolBudget(-1,1));
        assertTrue(LoopStore.MAX_MODEL_REQUESTS>LoopStore.MAX_TOOL_CALLS);
    }
    private final ObjectMapper json = AgentProtocol.mapper();

    private static final class FakeLoopHarness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("browser_snapshot", "browser_click", "browser_type", "browser_scroll");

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
        final List<String> replies = new ArrayList<>();
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        FakeLoopHarness() {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            var initialRun = new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION);
            runRef.set(initialRun);
            messages.add(NativeMessage.user("Tìm Hà Nội trên Wikipedia ở Brave"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Tìm Hà Nội trên Wikipedia ở Brave", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());

            when(consents.valid(runId)).thenReturn(true);
            when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
            when(provider.buildNativeRequest(anyList(), anySet())).thenAnswer(inv -> json.createObjectNode().set("messages", json.valueToTree(inv.getArgument(0))));
            when(requests.validateProposal(eq(owner), eq(device), anyString(), any())).thenReturn(null);

            when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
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
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).reserve(any());

            when(store.transition(any(), anyString())).thenAnswer(inv -> {
                String next = inv.getArgument(1);
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), next, r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
                runRef.set(updated);
                return updated;
            });
            when(store.transition(any(), anyString(), any(), anyInt())).thenAnswer(inv -> {
                String next = inv.getArgument(1);
                String reason = inv.getArgument(2);
                int clarifications = inv.getArgument(3);
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), next, r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), reason, clarifications, r.resumedFromId());
                runRef.set(updated);
                return updated;
            });

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), true,
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).stop(runId);

            doAnswer(inv -> {
                String fp = inv.getArgument(1);
                var r = runRef.get();
                var repairs = new HashSet<>(r.repairs());
                repairs.add(fp);
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), repairs, r.stop(),
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).repair(eq(runId), anyString());

            doAnswer(inv -> {
                String role = inv.getArgument(1);
                String content = inv.getArgument(2);
                JsonNode tcNode = inv.getArgument(3);
                String callId = inv.getArgument(4);
                List<NativeToolCall> tcs = tcNode == null ? List.of() : List.of(json.treeToValue(tcNode, NativeToolCall[].class));
                messages.add(new NativeMessage(role, content, tcs, callId));
                return null;
            }).when(store).append(eq(runId), anyString(), any(), any(), any());

            doAnswer(inv -> {
                NativeToolCall c = inv.getArgument(1);
                int ordinal = inv.getArgument(2);
                String fp = inv.getArgument(3);
                String target = inv.getArgument(4);
                calls.add(new LoopStore.Call(c.id(), ordinal, c.name(), c.arguments(), fp, target, "PENDING", null, null));
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls() + 1, r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).add(eq(runId), any(), anyInt(), anyString(), anyString());

            doAnswer(inv -> {
                LoopStore.Call c = inv.getArgument(1);
                ToolHistory.View v = inv.getArgument(2);
                for (int i = 0; i < calls.size(); i++) {
                    if (calls.get(i).id().equals(c.id())) {
                        calls.set(i, new LoopStore.Call(c.id(), c.ordinal(), c.code(), c.arguments(),
                                c.fingerprint(), c.target(), "EXECUTING", v.id(), null));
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

            doAnswer(inv -> {
                String keepCallId = inv.getArgument(1);
                Set<String> snapIds = new HashSet<>();
                for (var c : calls) {
                    if ("browser_snapshot".equals(c.code()) && !c.id().equals(keepCallId)) snapIds.add(c.id());
                }
                for (int i = 0; i < messages.size(); i++) {
                    var m = messages.get(i);
                    if ("tool".equals(m.role()) && snapIds.contains(m.toolCallId())) {
                        var node = json.readTree(m.content());
                        var data = node.path("data");
                        if (data.isObject() && data.path("refs").isArray() && !data.path("refs").isEmpty()) {
                            var obj = (ObjectNode) data;
                            obj.putArray("refs");
                            obj.put("pruned", true);
                            messages.set(i, NativeMessage.tool(m.toolCallId(), node.toString()));
                        }
                    }
                }
                return null;
            }).when(store).pruneOldSnapshots(eq(runId), anyString());

            when(requests.propose(eq(owner), any(), eq(device), anyString(), any(), eq(ToolRequests.TrustSource.AI_AUTO), isNull()))
                    .thenAnswer(inv -> {
                        UUID reqId = UUID.randomUUID();
                        String code = inv.getArgument(3);
                        JsonNode args = inv.getArgument(4);
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "Brave PC", code, args, "LOW",
                                ToolState.QUEUED, null, now, now, null, null, true, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });

            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history,
                    provider, usage, settings, json, tm, true);
        }

        void completeActiveTool(ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    ToolState.SUCCEEDED, null, prev.createdAt(), now, null, exec, true, null));
        }

        NativeToolCall tc(String id, String name, ObjectNode args) {
            return new NativeToolCall(id, name, args.toString(), args, NativeToolSchema.validationError(name, args));
        }
    }

    @Test
    void multiTurnSnapshotTypeClickReSnapshotPrunesOldRefsAndCompletes() throws Exception {
        var h = new FakeLoopHarness();

        // Turn 1: browser_snapshot
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("c1", "browser_snapshot", json.createObjectNode().put("browser", "brave"))), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var snap1 = json.createObjectNode()
                .put("browser", "brave").put("status", "OK")
                .put("snapshotId", "snap_111111111111").put("documentId", "DOC_11111111")
                .put("urlHost", "vi.wikipedia.org").put("title", "Wikipedia").put("truncated", false);
        snap1.putArray("refs")
                .addObject().put("r", "e1").put("k", "input").put("n", "Tìm kiếm trên Wikipedia");
        ((com.fasterxml.jackson.databind.node.ArrayNode) snap1.get("refs"))
                .addObject().put("r", "e2").put("k", "btn").put("n", "Tìm kiếm");
        h.completeActiveTool(snap1);
        h.coordinator.reconcile();
        assertEquals("QUEUED", h.runRef.get().state());

        // Turn 2: batch browser_type + browser_click using snap_111111111111
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(
                        h.tc("c2", "browser_type", json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_111111111111").put("ref", "e1").put("text", "Hà Nội")),
                        h.tc("c3", "browser_click", json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_111111111111").put("ref", "e2"))
                ), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var typeOut = json.createObjectNode()
                .put("browser", "brave").put("status", "VERIFIED")
                .put("snapshotId", "snap_111111111111").put("documentId", "DOC_11111111")
                .put("ref", "e1").put("length", 6);
        h.completeActiveTool(typeOut);
        h.coordinator.reconcile();

        var clickOut = json.createObjectNode()
                .put("browser", "brave").put("status", "VERIFIED")
                .put("snapshotId", "snap_111111111111").put("documentId", "DOC_11111111")
                .put("ref", "e2").put("navigated", true);
        h.completeActiveTool(clickOut);
        h.coordinator.reconcile();
        assertEquals("QUEUED", h.runRef.get().state());

        // Turn 3: repeated browser_snapshot allowed after mutation; prunes snap1 refs
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("c4", "browser_snapshot", json.createObjectNode().put("browser", "brave"))), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var snap2 = json.createObjectNode()
                .put("browser", "brave").put("status", "OK")
                .put("snapshotId", "snap_222222222222").put("documentId", "DOC_22222222")
                .put("urlHost", "vi.wikipedia.org").put("title", "Hà Nội - Wikipedia").put("truncated", false);
        snap2.putArray("refs").addObject().put("r", "e1").put("k", "link").put("n", "Lịch sử Hà Nội");
        h.completeActiveTool(snap2);
        h.coordinator.reconcile();

        // Verify snap1 refs were pruned in loop_messages while snap2 refs remain intact
        var snap1Msg = h.messages.stream().filter(m -> "c1".equals(m.toolCallId())).findFirst().orElseThrow();
        var snap1Json = json.readTree(snap1Msg.content());
        assertTrue(snap1Json.at("/data/pruned").asBoolean());
        assertEquals(0, snap1Json.at("/data/refs").size());
        var snap2Msg = h.messages.stream().filter(m -> "c4".equals(m.toolCallId())).findFirst().orElseThrow();
        assertEquals(1, json.readTree(snap2Msg.content()).at("/data/refs").size());

        // Turn 4: final answer
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Trang hiện hiển thị bài viết Hà Nội trên Wikipedia.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
        assertEquals("Trang hiện hiển thị bài viết Hà Nội trên Wikipedia.", h.replies.getLast());
    }

    @Test
    void waitingUserStopsRemainingBatchWithoutAnotherModelCall() throws Exception {
        var h = new FakeLoopHarness();

        // Turn 1: snapshot
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("c1", "browser_snapshot", json.createObjectNode().put("browser", "brave"))), null, "tool_calls"));
        h.coordinator.process(h.runId);
        var snap = json.createObjectNode()
                .put("browser", "brave").put("status", "OK")
                .put("snapshotId", "snap_aaaaaaaaaaaa").put("documentId", "DOC_AAAAAAAA")
                .put("urlHost", "example.com").put("title", "Form").put("truncated", false);
        snap.putArray("refs").addObject().put("r", "e1").put("k", "input").put("n", "Mã xác nhận");
        h.completeActiveTool(snap);
        h.coordinator.reconcile();

        // Turn 2: type + click batch, type returns WAITING_USER
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(
                        h.tc("c2", "browser_type", json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_aaaaaaaaaaaa").put("ref", "e1").put("text", "test")),
                        h.tc("c3", "browser_click", json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_aaaaaaaaaaaa").put("ref", "e2"))
                ), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var waiting = json.createObjectNode()
                .put("browser", "brave").put("status", "WAITING_USER")
                .put("snapshotId", "snap_aaaaaaaaaaaa").put("documentId", "DOC_AAAAAAAA")
                .put("ref", "e1").put("length", 0).put("reason", "SENSITIVE_FIELD");
        h.completeActiveTool(waiting);
        h.coordinator.reconcile();

        assertEquals("WAITING_USER", h.runRef.get().state());
        assertEquals("WAITING_USER", h.runRef.get().handoffReason());
        assertTrue(h.runRef.get().stop());
        assertEquals("WAITING_USER", h.calls.get(1).result().path("code").asText());
        assertEquals("NOT_EXECUTED", h.calls.get(2).result().path("code").asText());
        assertNull(h.calls.get(2).request());
        assertTrue(h.replies.getLast().contains("nhạy cảm"));
        verify(h.provider, times(2)).requestNative(anyList(), anySet());
    }

    @Test
    void staleOrMissingSnapshotIdRejectsClickForRepair() throws Exception {
        var h = new FakeLoopHarness();
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(
                        h.tc("c1", "browser_click", json.createObjectNode().put("browser", "brave").put("snapshot_id", "snap_missing123").put("ref", "e1"))
                ), null, "tool_calls"));
        h.coordinator.process(h.runId);

        assertEquals("QUEUED", h.runRef.get().state());
        assertEquals("INVALID_ARGUMENTS", h.calls.getFirst().result().path("code").asText());
        assertEquals("$.snapshot_id:stale_or_missing", h.calls.getFirst().result().path("path").asText());
        assertNull(h.calls.getFirst().request());
    }

    @Test
    void verifiedUptimeFallbackClosesExchangeClearsHandoffAndShowsUptime() throws Exception {
        var h = new FakeLoopHarness();
        var prev = h.runRef.get();
        h.runRef.set(new LoopStore.Run(prev.id(), prev.owner(), prev.device(), "QUEUED", prev.revision(), prev.epoch(),
                0, 0, prev.deadline(), Set.of("system_info"), Set.of(), false,
                prev.promptVersion(), prev.schemaVersion(), "CLARIFICATION", 1, UUID.randomUUID()));

        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(h.tc("call_uptime_1", "system_info", json.createObjectNode().put("action", "uptime"))), null, "tool_calls"));
        h.coordinator.process(h.runId);

        var out = json.createObjectNode().put("action", "uptime").put("uptimeSeconds", 8519)
                .putNull("os").putNull("cpuModel").putNull("logicalProcessors")
                .putNull("totalBytes").putNull("cpuPercent").putNull("usedPercent")
                .putNull("diskFreeBytes").putNull("diskUsedPercent");
        out.putArray("cpuProcesses");
        h.completeActiveTool(out);
        h.coordinator.reconcile();
        assertEquals("QUEUED", h.runRef.get().state());

        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Máy Windows của bạn đã chạy được 2 giờ 21 phút.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state()); h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
        assertNull(h.runRef.get().handoffReason());
        assertEquals(0, h.runRef.get().clarificationCount());
        String reply = h.replies.getLast();
        assertTrue(reply.contains("Kết quả Agent đã xác minh: 1/1 bước."));
        assertTrue(reply.contains("2 giờ 21 phút"));
        assertFalse(ChatText.claimsDeviceAction(reply));
        assertEquals("assistant", h.messages.getLast().role());
        assertEquals(reply, h.messages.getLast().content());
        assertTrue(NativeConversationContext.completeExchange(h.messages));
    }
    @Test
    void verifiedClaimCanBeRewritten() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser. Apples contain fiber.", List.of(), null, "stop"), new NativeReply("Apples contain fiber.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        assertTrue(h.replies.isEmpty());
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
        assertTrue(h.replies.getLast().startsWith("Apples contain fiber."));
        assertTrue(h.replies.getLast().contains("1/1"));
        assertTrue(h.messages.stream().anyMatch(m -> m.content() != null && m.content().startsWith("[Unverified draft")));
        assertTrue(NativeConversationContext.completeExchange(h.messages));
    }
    @Test
    void unverifiedClaimDoesNotRewrite() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("failed", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "failed")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("FAILED", h.runRef.get().state());
        assertFalse(h.runRef.get().repairs().contains("FINAL_REPLY_REWRITE"));
        assertFalse(h.replies.getLast().contains("I have opened the browser"));
    }
    @Test
    void rewriteCannotDispatchToolCalls() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser.", List.of(), null, "stop"), new NativeReply(null, List.of(h.tc("blocked", "system_info", json.createObjectNode().put("action", "uptime"))), null, "tool_calls"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        h.coordinator.process(h.runId);
        assertEquals(1, h.calls.size());
        assertEquals("COMPLETED", h.runRef.get().state());
        assertTrue(NativeConversationContext.completeExchange(h.messages));

    }
    @Test
    void mixedReceiptsUseFallbackWithoutRewrite() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "a", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        h.calls.add(new LoopStore.Call("failed", 1, "system_info", json.createObjectNode(), "b", "target", "FINAL", null, json.createObjectNode().put("status", "failed")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser. Apples contain fiber.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertFalse(h.runRef.get().repairs().contains("FINAL_REPLY_REWRITE"));
        assertTrue(h.replies.getLast().contains("1/2"));
        assertFalse(h.replies.getLast().contains("I have opened the browser"));
        
    }
}
