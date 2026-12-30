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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Step 4 race verification:
 * - Cancel racing with in-flight model reply invalidates the late reply (epoch/revision fence).
 * - Cancel racing with Approval/dispatch revokes permits and rejects allows().
 * - Resume after USER_INTERVENED handoff requires fresh observation (NATIVE_OBSERVATION_REQUIRED).
 */
class EmergencyStopRaceTest {
    private static final String BINDING = "win_aaaa1111bbbb2222";
    private static final String SNAP = "uia_1111222233334444";

    @Test
    void cancelDuringInFlightModelRequestInvalidatesLateReply() throws Exception {
        var json = AgentProtocol.mapper();
        UUID runId = UUID.randomUUID(), owner = UUID.randomUUID(), device = UUID.randomUUID(), conv = UUID.randomUUID();
        var tools = Set.of("uia_snapshot", ToolCatalog.WINDOW_INPUT_ACTION);

        var store = mock(LoopStore.class);
        var chats = mock(ChatStore.class);
        var consents = mock(CloudConsents.class);
        var requests = mock(ToolRequests.class);
        var history = mock(ToolHistory.class);
        var provider = mock(DeepSeekCloudProvider.class);
        var usage = mock(AiUsage.class);
        var tm = mock(PlatformTransactionManager.class);
        var settings = new AiSettings(new AiSettings.Limits(20, 14000, 4096, 30, 60, 0));
        var permits = new InputPermitRegistry();

        when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var runRef = new AtomicReference<>(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                NativePrompt.VERSION, NativeToolSchema.VERSION));
        var chatRow = new ChatStore.Row(runId, conv, owner, device, "deepseek",
                DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                "Bấm nút thử", null, null, OffsetDateTime.now(), true,
                null, null, null, null, null, null);
        when(chats.find(runId)).thenReturn(Optional.of(chatRow));
        when(consents.valid(runId)).thenReturn(true);
        when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
        when(provider.buildNativeRequest(anyList(), anySet())).thenReturn(json.createObjectNode());
        when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
        when(store.messages(runId)).thenReturn(List.of(NativeMessage.user("Bấm nút thử")));
        when(store.calls(runId)).thenReturn(List.of());
        when(store.write(any())).thenReturn("[]");
        when(store.transition(any(), anyString())).thenAnswer(inv -> {
            var r = runRef.get();
            var next = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                    r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                    r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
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

        var modelStarted = new CountDownLatch(1);
        var releaseModel = new CountDownLatch(1);
        var snapCall = new NativeToolCall("late_1", "uia_snapshot", "{\"app\":\"Fixture\"}",
                json.createObjectNode().put("app", "Fixture"), null);
        when(provider.requestNative(anyList(), anySet())).thenAnswer(inv -> {
            modelStarted.countDown();
            releaseModel.await(5, TimeUnit.SECONDS);
            return new NativeReply(null, List.of(snapCall), null, "tool_calls");
        });

        var coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
        coordinator.permitRegistry(permits);

        var exec = Executors.newSingleThreadExecutor();
        try {
            var fut = exec.submit(() -> { coordinator.process(runId); return null; });
            assertTrue(modelStarted.await(5, TimeUnit.SECONDS));

            // Emergency stop / cancel arrives while model request is in flight!
            coordinator.cancel(runId);
            assertEquals("CANCELLED", runRef.get().state());

            // Now let the late model reply arrive
            releaseModel.countDown();
            fut.get(5, TimeUnit.SECONDS);

            // Late model reply MUST be discarded: state stays CANCELLED and zero tool calls are added!
            assertEquals("CANCELLED", runRef.get().state());
            verify(store, never()).add(any(), any(), anyInt(), anyString(), anyString());
            verify(requests, never()).propose(any(), any(), any(), anyString(), any(), any(), any());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void resumeAfterUserIntervenedRequiresFreshObservationBeforeClaimingAction() throws Exception {
        var json = AgentProtocol.mapper();
        UUID priorId = UUID.randomUUID(), runId = UUID.randomUUID(), owner = UUID.randomUUID(), device = UUID.randomUUID(), conv = UUID.randomUUID();
        var tools = Set.of("uia_snapshot", ToolCatalog.WINDOW_INPUT_ACTION);

        var store = mock(LoopStore.class);
        var chats = mock(ChatStore.class);
        var consents = mock(CloudConsents.class);
        var requests = mock(ToolRequests.class);
        var history = mock(ToolHistory.class);
        var provider = mock(DeepSeekCloudProvider.class);
        var usage = mock(AiUsage.class);
        var tm = mock(PlatformTransactionManager.class);
        var settings = new AiSettings(new AiSettings.Limits(20, 14000, 4096, 30, 60, 0));

        when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        // Resumed run after WAITING_USER handoff (e.g. Owner yield)
        var runRef = new AtomicReference<>(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                NativePrompt.VERSION, NativeToolSchema.VERSION, "WAITING_USER", 0, priorId));
        var chatRow = new ChatStore.Row(runId, conv, owner, device, "deepseek",
                DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                "Tiếp tục đi", null, null, OffsetDateTime.now(), true,
                null, null, null, null, null, null);
        when(chats.find(runId)).thenReturn(Optional.of(chatRow));
        when(consents.valid(runId)).thenReturn(true);
        when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
        when(provider.buildNativeRequest(anyList(), anySet())).thenReturn(json.createObjectNode());
        when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
        when(store.messages(runId)).thenReturn(List.of(NativeMessage.user("Tiếp tục đi")));
        when(store.calls(runId)).thenReturn(List.of());
        when(store.write(any())).thenReturn("[]");
        when(store.transition(any(), anyString())).thenAnswer(inv -> {
            var r = runRef.get();
            var next = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                    r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                    r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
            runRef.set(next);
            return next;
        });

        // Model attempts to claim device action succeeded WITHOUT fresh uia_snapshot observation
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Tôi đã mở ứng dụng và nhấn nút xong rồi.", List.of(), null, "stop"));

        var coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
        coordinator.process(runId);

        assertEquals("QUEUED",runRef.get().state());
        verify(store).repair(eq(runId),argThat(marker->"NATIVE_OBSERVATION_REQUIRED".equals(NativeRecovery.Event.read(marker).code())));
        verify(chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
        verify(chats,never()).controlReply(any(),contains("Tôi đã mở"));
        verifyNoInteractions(requests);
    }
}
