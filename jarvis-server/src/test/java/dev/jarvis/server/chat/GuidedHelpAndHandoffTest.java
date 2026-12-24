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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Offline verification of Phase 5: Guided Help, bounded clarification cap,
 * PRIVATE / UAC_SECURE_DESKTOP handoff, resume with fresh observation, and cancel/pivot safety.
 */
class GuidedHelpAndHandoffTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("system_info", "web_search", "browser_snapshot", "browser_click", "browser_type");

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
        final List<String> taskSummaries = new ArrayList<>();
        final AtomicReference<String> decisionType = new AtomicReference<>();
        final AtomicReference<String> lastErrorCode = new AtomicReference<>();
        final AtomicReference<ChatStore.State> chatState = new AtomicReference<>(ChatStore.State.QUEUED);
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Harness(String input, String handoffReason, int clarificationCount, UUID resumedFromId) {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            var initialRun = new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION, handoffReason, clarificationCount, resumedFromId);
            runRef.set(initialRun);
            messages.add(NativeMessage.user(input));

            when(chats.find(runId)).thenAnswer(inv -> Optional.of(new ChatStore.Row(
                    runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, chatState.get(), lastErrorCode.get(), null,
                    input, replies.isEmpty() ? null : replies.getLast(), null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null)));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());
            doAnswer(inv -> { taskSummaries.add(inv.getArgument(2)); return null; }).when(chats).taskSummary(eq(runId), eq(conversation), anyString());
            doAnswer(inv -> { decisionType.set(inv.getArgument(1)); return null; }).when(chats).decision(eq(runId), anyString());
            doAnswer(inv -> {
                chatState.set(inv.getArgument(1));
                lastErrorCode.set(inv.getArgument(2));
                return null;
            }).when(chats).state(any(), any(), any(), any());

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
            when(store.findWaitingUserInConversation(any(), any())).thenReturn(Optional.empty());

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests() + 1, r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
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
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
                return null;
            }).when(store).stop(runId);

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), "CANCELLED", r.revision() + 1, r.epoch() + 1,
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
                return null;
            }).when(store).cancel(any());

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
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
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

            when(requests.propose(eq(owner), any(), eq(device), anyString(), any(), eq(ToolRequests.TrustSource.AI_AUTO), isNull()))
                    .thenAnswer(inv -> {
                        UUID reqId = UUID.randomUUID();
                        String code = inv.getArgument(3);
                        JsonNode args = inv.getArgument(4);
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "PC", code, args, "LOW",
                                ToolState.QUEUED, null, now, now, null, null, true, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });

            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history,
                    provider, usage, settings, json, tm, true);
        }

        NativeToolCall tc(String id, String name, ObjectNode args) {
            return new NativeToolCall(id, name, args.toString(), args, null);
        }

        void finishActiveTool(ToolState state, String errorCode, ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = output == null ? null : new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    state, errorCode, prev.createdAt(), now, null, exec, true, null));
        }
    }

    @Test
    void ordinaryQuestionCompletesAsChatAndIsNeverLostToNoAction() throws Exception {
        var h = new Harness("2 + 2 bằng mấy?", null, 0, null);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("2 + 2 bằng 4.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);

        assertEquals("COMPLETED", h.runRef.get().state());
        assertEquals("CHAT", h.decisionType.get());
        assertEquals(ChatStore.State.SUCCEEDED, h.chatState.get());
        assertEquals("2 + 2 bằng 4.", h.replies.getLast());
    }

    @Test
    void guidedHelpIsNeverMarkedCompletedAndWorksWithWebSearchEvidence() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.guidedHelp();
    }

    @Test
    void clarificationIncrementsCountAndStopsInfiniteLoopAtLimit() throws Exception {
        // Round 1 -> WAITING_USER (clarificationCount = 1)
        var r1 = new Harness("Mở giúp tôi video kia", null, 0, null);
        when(r1.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Bạn muốn mở video nào và trên trình duyệt nào?", List.of(), null, "stop"));
        r1.coordinator.process(r1.runId);
        assertEquals("WAITING_USER", r1.runRef.get().state());
        assertEquals("CLARIFICATION", r1.runRef.get().handoffReason());
        assertEquals(1, r1.runRef.get().clarificationCount());
        assertEquals("CLARIFICATION", r1.decisionType.get());

        // Round 2 -> WAITING_USER (clarificationCount = 2)
        var r2 = new Harness("Trên Brave", "CLARIFICATION", 1, r1.runId);
        when(r2.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Bạn muốn mở tiêu đề video cụ thể nào?", List.of(), null, "stop"));
        r2.coordinator.process(r2.runId);
        assertEquals("WAITING_USER", r2.runRef.get().state());
        assertEquals(2, r2.runRef.get().clarificationCount());

        // Round 3 -> anti-infinite-clarification gate -> GUIDED_HELP + CLARIFICATION_LIMIT
        var r3 = new Harness("Video hôm qua", "CLARIFICATION", 2, r2.runId);
        when(r3.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Bạn nhớ tên kênh không?", List.of(), null, "stop"));
        r3.coordinator.process(r3.runId);
        assertEquals("GUIDED_HELP", r3.runRef.get().state());
        assertEquals("CLARIFICATION_LIMIT", r3.lastErrorCode.get());
        assertTrue(r3.replies.getLast().contains("dừng hỏi thêm"));
    }

    @Test
    void privateAndUacHandoffPauseRunCancelRemainingBatchAndRequireFreshObservationOnResume() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.privacyAndResume();
    }

    @Test
    void approvalDenialStopsBatchWithoutBypassCall() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.denialStopsBatch();
    }
}
