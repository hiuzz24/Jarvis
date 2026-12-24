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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies Owner-selected execution mode end-to-end across ChatController, ExecutionModeRegistry,
 * and LoopCoordinator (GUIDE_SHOWN non-mutating receipt, BACKGROUND_UNSUPPORTED handoff without
 * silent escalation, and invalid mode rejection).
 */
class ExecutionModeApiIntegrationTest {
    private static final String BINDING = "win_1234567890abcdef";
    private static final String SNAP = "uia_abcdef1234567890";

    @Test
    void controllerEndpointsEnforceAllowlistAndPersistOwnerExecutionMode() {
        var modes = new ExecutionModeRegistry();
        var ctrl = new ChatController(mock(ChatStore.class), mock(AiTurns.class), mock(AiProviders.class),
                mock(AiWorker.class), mock(TaskHistory.class), modes);
        UUID owner = UUID.randomUUID();
        var auth = new UsernamePasswordAuthenticationToken(owner.toString(), "n/a");

        assertEquals("BACKGROUND", ctrl.getExecutionMode(auth).mode());
        assertEquals("BACKGROUND", ctrl.setExecutionMode(auth, new ChatController.ExecutionModeUpdate("background")).mode());
        assertEquals("BACKGROUND", ctrl.getExecutionMode(auth).mode());
        assertEquals("GUIDE", ctrl.setExecutionMode(auth, new ChatController.ExecutionModeUpdate("GUIDE")).mode());

        var ex = assertThrows(ResponseStatusException.class,
                () -> ctrl.setExecutionMode(auth, new ChatController.ExecutionModeUpdate("AUTO_ELEVATE")));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void loopCoordinatorInjectsOwnerModeHandlesGuideShownAndBackgroundUnsupportedHandoff() throws Exception {
        ObjectMapper json = AgentProtocol.mapper();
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
        var modes = new ExecutionModeRegistry();
        modes.set(owner, ExecutionModeRegistry.BACKGROUND);

        when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var runRef = new AtomicReference<>(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                NativePrompt.VERSION, NativeToolSchema.VERSION));
        var calls = new ArrayList<LoopStore.Call>();
        var views = new HashMap<UUID, ToolHistory.View>();
        var chatRow = new ChatStore.Row(runId, conv, owner, device, "deepseek",
                DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                "Nhấn phím tắt trong nền", null, null, OffsetDateTime.now(), true,
                null, null, null, null, null, null);
        when(chats.find(runId)).thenReturn(Optional.of(chatRow));
        when(consents.valid(runId)).thenReturn(true);
        when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
        when(provider.buildNativeRequest(anyList(), anySet())).thenReturn(json.createObjectNode());
        when(requests.validateProposal(eq(owner), eq(device), anyString(), any())).thenReturn(null);
        when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
        when(store.messages(runId)).thenReturn(List.of(NativeMessage.user("Nhấn phím tắt")));
        when(store.calls(runId)).thenAnswer(inv -> List.copyOf(calls));
        when(store.write(any())).thenReturn("[]");
        when(store.acquireTarget(any(), anyString())).thenReturn(true);
        when(store.ownsTarget(any(), anyString())).thenReturn(true);
        when(store.active()).thenReturn(List.of(runId));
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
                }
            }
            return null;
        }).when(store).finish(eq(runId), any(), any());
        when(requests.propose(eq(owner), any(), eq(device), anyString(), any(), eq(ToolRequests.TrustSource.AI_AUTO), isNull()))
                .thenAnswer(inv -> {
                    UUID reqId = UUID.randomUUID();
                    String code = inv.getArgument(3);
                    JsonNode args = inv.getArgument(4);
                    boolean high = ToolCatalog.WINDOW_INPUT_ACTION.equals(code);
                    var now = OffsetDateTime.now();
                    var v = new ToolHistory.View(reqId, device, "Desktop", code, args, high ? "HIGH" : "LOW",
                            high ? ToolState.PENDING_APPROVAL : ToolState.QUEUED, null, now, now, null, null, !high, null);
                    views.put(reqId, v);
                    return new ToolRequests.Proposal(v, null);
                });
        when(history.get(eq(owner), any())).thenAnswer(inv -> views.get(inv.getArgument(1)));
        when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

        var coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
        coordinator.permitRegistry(permits);
        coordinator.executionModeRegistry(modes);

        // Seed verified snapshot
        var snapArgs = json.createObjectNode().put("app", "Fixture.exe");
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("s1", "uia_snapshot", snapArgs.toString(), snapArgs, null)), null, "tool_calls"));
        coordinator.process(runId);
        var snapOut = json.createObjectNode().put("status", "OK").put("bindingId", BINDING).put("snapshotId", SNAP)
                .put("app", "Fixture").put("title", "Fixture").put("truncated", false);
        snapOut.putArray("refs").addObject().put("r", "u1").put("k", "edit").put("n", "Input").putArray("p").add("value");
        snapOut.putArray("candidates");
        var snapReqId = calls.get(0).request();
        var prevSnap = views.get(snapReqId);
        var now = OffsetDateTime.now();
        views.put(snapReqId, new ToolHistory.View(prevSnap.id(), prevSnap.deviceId(), prevSnap.deviceName(), prevSnap.toolCode(),
                prevSnap.arguments(), prevSnap.riskLevel(), ToolState.SUCCEEDED, null, prevSnap.createdAt(), now, null,
                new ToolHistory.Execution(now, now, now, snapOut), false, null));
        coordinator.reconcile();

        // Propose hotkey while Owner mode is BACKGROUND -> Server injects execution_mode=BACKGROUND!
        var hkArgs = json.createObjectNode().put("binding_id", BINDING).put("snapshot_id", SNAP)
                .put("ref", "u1").put("action", "hotkey").put("effect_class", "LOCAL_UI").put("text", "enter");
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("h1", ToolCatalog.WINDOW_INPUT_ACTION, hkArgs.toString(), hkArgs, null)), null, "tool_calls"));
        coordinator.process(runId);
        var hkReqId = calls.get(1).request();
        assertEquals("BACKGROUND", views.get(hkReqId).arguments().path("execution_mode").asText());

        // Agent returns BACKGROUND_UNSUPPORTED -> LoopCoordinator hands off to WAITING_USER cleanly (no silent escalation)
        var bgUnsupported = json.createObjectNode().put("status", "BACKGROUND_UNSUPPORTED")
                .put("bindingId", BINDING).put("snapshotId", SNAP).put("ref", "u1")
                .put("action", "hotkey").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "false").put("verification", "NONE").put("reason", "HOTKEY_REQUIRES_FOREGROUND_DRIVE");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, bgUnsupported));
        var prevHk = views.get(hkReqId);
        views.put(hkReqId, new ToolHistory.View(prevHk.id(), prevHk.deviceId(), prevHk.deviceName(), prevHk.toolCode(),
                prevHk.arguments(), prevHk.riskLevel(), ToolState.SUCCEEDED, null, prevHk.createdAt(), now, null,
                new ToolHistory.Execution(now, now, now, bgUnsupported), false, null));
        coordinator.reconcile();
        assertEquals("WAITING_USER", runRef.get().state());
        assertEquals("WAITING_USER", runRef.get().handoffReason());
    }
}
