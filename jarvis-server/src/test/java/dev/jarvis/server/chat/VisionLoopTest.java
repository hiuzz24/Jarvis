package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.AiAutoApproval;
import dev.jarvis.server.tools.LargePayloadStore;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VisionLoopTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    @TempDir
    Path stagingDir;

    private static byte[] tinyValidJpeg() throws Exception {
        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.DARK_GRAY);
        g.fillRect(0, 0, 32, 24);
        g.dispose();
        var baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpg", baos));
        return baos.toByteArray();
    }

    private final class Harness {
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("uia_snapshot", "window_vision_read");

        final LargePayloadStore payloadStore = new LargePayloadStore(stagingDir.toString());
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
        final AtomicReference<String> lastErrorCode = new AtomicReference<>();
        final AtomicReference<ChatStore.State> chatState = new AtomicReference<>(ChatStore.State.QUEUED);
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final AtomicReference<JsonNode> lastProposedArgs = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Harness(String input) {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            runRef.set(new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION, null, 0, null));
            messages.add(NativeMessage.user(input));

            when(chats.find(runId)).thenAnswer(inv -> Optional.of(new ChatStore.Row(
                    runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, chatState.get(), lastErrorCode.get(), null,
                    input, replies.isEmpty() ? null : replies.getLast(), null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null)));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());
            doAnswer(inv -> {
                chatState.set(inv.getArgument(1));
                lastErrorCode.set(inv.getArgument(2));
                return null;
            }).when(chats).state(any(), any(), any(), any());

            when(consents.valid(runId)).thenReturn(true);
            when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
            when(usage.reserveImage(eq(owner), anyInt())).thenReturn(UUID.randomUUID());
            when(provider.buildNativeRequest(anyList(), anySet())).thenAnswer(inv -> json.createObjectNode().set("messages", json.valueToTree(inv.getArgument(0))));
            when(provider.containsConfiguredKey(anyString())).thenReturn(false);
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
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
                runRef.set(updated);
                return updated;
            });

            when(store.transition(any(), anyString(), any(), anyInt())).thenAnswer(inv -> {
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), inv.getArgument(1), r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), inv.getArgument(2), inv.getArgument(3), r.resumedFromId());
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
                calls.add(new LoopStore.Call(c.id(), inv.getArgument(2), c.name(), c.arguments(),
                        inv.getArgument(3), inv.getArgument(4), "PENDING", null, null));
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
                        lastProposedArgs.set(args);
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "PC", code, args, "HIGH",
                                ToolState.PENDING_APPROVAL, null, now, now, null, null, false, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });

            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
            coordinator.payloadStore(payloadStore);
        }

        void completeLastTool(JsonNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    ToolState.SUCCEEDED, null, prev.createdAt(), now, null, exec, false, null));
        }
    }

    @Test
    void revocationAfterPayloadReadPreventsCloudImageSend() throws Exception {
        assertFalse(AiAutoApproval.allows("window_vision_read", null));

        var h = new Harness("Thanh trạng thái ở Blender ghi gì?");
        var args = json.createObjectNode().put("app", "Blender").put("question", "Thanh trạng thái ghi gì?").put("observe_ms",0);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("v1", "window_vision_read", args.toString(), args, null)),
                        new AiProvider.Usage(20, 8), "tool_calls"));
        h.coordinator.process(h.runId);

        // Must pause in WAITING_APPROVAL with server-allocated payload_ref
        assertEquals("WAITING_APPROVAL", h.runRef.get().state());
        String ref = h.lastProposedArgs.get().path("payload_ref").asText();
        assertTrue(LargePayloadProtocol.validRef(ref));

        // Agent uploads JPEG bytes through LargePayloadStore
        byte[] jpeg = tinyValidJpeg();
        String sha = LargePayloadProtocol.sha256Hex(jpeg);
        var desc = h.payloadStore.receive(h.device, h.owner, ref, "image/jpeg", sha, jpeg.length, new ByteArrayInputStream(jpeg), () -> false);
        assertEquals(ref, desc.ref());

        // Agent sends compact metadata receipt (no pixels over WebSocket)
        ObjectNode receipt = json.createObjectNode()
                .put("status", "CAPTURED").put("bindingId","win_1122334455667788").put("snapshotId","uia_1122334455667788").put("ref","u1").put("coordinateSpace","IMAGE_PIXELS")
                .put("payloadRef", ref)
                .put("sha256", sha)
                .put("sizeBytes", jpeg.length)
                .put("width", 32)
                .put("height", 24)
                .put("app", "blender")
                .put("title", "scene.blend");
        receipt.putArray("candidates");
        h.completeLastTool(receipt);

        when(h.usage.reserveImage(eq(h.owner), anyInt())).thenAnswer(inv -> {
            when(h.consents.valid(h.runId)).thenReturn(false);
            return UUID.randomUUID();
        });
        h.coordinator.reconcile();
        verify(h.provider, never()).describeImage(anyString(), any());
    }

    @Test
    void windowVisionReadRequiresApprovalUploadsViaLargePayloadDescribesAndNeverPersistsPixels() throws Exception {
        assertFalse(AiAutoApproval.allows("window_vision_read", null));

        var h = new Harness("Thanh trạng thái ở Blender ghi gì?");
        var args = json.createObjectNode().put("app", "Blender").put("question", "Thanh trạng thái ghi gì?").put("observe_ms",0);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("v1", "window_vision_read", args.toString(), args, null)),
                        new AiProvider.Usage(20, 8), "tool_calls"));
        h.coordinator.process(h.runId);

        // Must pause in WAITING_APPROVAL with server-allocated payload_ref
        assertEquals("WAITING_APPROVAL", h.runRef.get().state());
        String ref = h.lastProposedArgs.get().path("payload_ref").asText();
        assertTrue(LargePayloadProtocol.validRef(ref));

        // Agent uploads JPEG bytes through LargePayloadStore
        byte[] jpeg = tinyValidJpeg();
        String sha = LargePayloadProtocol.sha256Hex(jpeg);
        var desc = h.payloadStore.receive(h.device, h.owner, ref, "image/jpeg", sha, jpeg.length, new ByteArrayInputStream(jpeg), () -> false);
        assertEquals(ref, desc.ref());

        // Agent sends compact metadata receipt (no pixels over WebSocket)
        ObjectNode receipt = json.createObjectNode()
                .put("status", "CAPTURED").put("bindingId","win_1122334455667788").put("snapshotId","uia_1122334455667788").put("ref","u1").put("coordinateSpace","IMAGE_PIXELS")
                .put("payloadRef", ref)
                .put("sha256", sha)
                .put("sizeBytes", jpeg.length)
                .put("width", 32)
                .put("height", 24)
                .put("app", "blender")
                .put("title", "scene.blend");
        receipt.putArray("candidates");
        h.completeLastTool(receipt);

        when(h.provider.describeImage(eq("Thanh trạng thái ghi gì?"), any(byte[].class)))
                .thenReturn(new DeepSeekCloudProvider.Description("Thanh trạng thái hiển thị: Verts: 1,240 | Mem: 42 MB.", new AiProvider.Usage(120, 18)));

        h.coordinator.reconcile();
        assertEquals("QUEUED", h.runRef.get().state());
        assertEquals("verified", h.calls.getFirst().result().path("status").asText());
        var visual=LoopCoordinator.latestVerifiedUiaSnapshot(h.calls);assertNotNull(visual);assertTrue(visual.matches("win_1122334455667788","uia_1122334455667788"));
        assertFalse(h.calls.getFirst().result().path("effectOccurred").asBoolean());
        assertTrue(h.calls.getFirst().result().at("/data/description").asText().contains("Verts: 1,240"));

        // Payload ref must be revoked immediately after single-use consumption
        assertFalse(h.payloadStore.isAllocatedFor(ref, h.owner, h.device, h.runId, "v1", h.device + ":vision"));

        // No base64 JPEG pixels may appear in loop_messages
        for (var msg : h.messages) {
            assertFalse(Objects.toString(msg.content(), "").contains("data:image/jpeg"));
        }

        // Model produces final Vietnamese answer
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Thanh trạng thái Blender đang hiển thị Verts: 1,240 và Mem: 42 MB.", List.of(), new AiProvider.Usage(40, 15), "stop"));
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
    }

    @Test
    void windowVisionPrivateTriggersWaitingUserHandoffAndRevokesPayload() throws Exception {
        var h = new Harness("Đọc cửa sổ KeePass");
        var args = json.createObjectNode().put("app", "KeePassXC").put("question", "Có gì trên màn hình?").put("observe_ms",0);
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("v1", "window_vision_read", args.toString(), args, null)),
                        new AiProvider.Usage(20, 8), "tool_calls"));
        h.coordinator.process(h.runId);
        String ref = h.lastProposedArgs.get().path("payload_ref").asText();

        ObjectNode priv = json.createObjectNode()
                .put("status", "PRIVATE")
                .put("payloadRef", "")
                .put("sha256", "")
                .put("sizeBytes", 0)
                .put("width", 0)
                .put("height", 0)
                .put("app", "keepassxc")
                .put("title", "Vault")
                .put("reason", "SENSITIVE_WINDOW_BLOCKED");
        priv.putArray("candidates");
        h.completeLastTool(priv);
        h.coordinator.reconcile();

        assertEquals("WAITING_USER", h.runRef.get().state());
        assertEquals("PRIVATE", h.runRef.get().handoffReason());
        assertFalse(h.payloadStore.isAllocatedFor(ref, h.owner, h.device, h.runId, "v1", h.device + ":vision"));
        verify(h.provider, never()).describeImage(anyString(), any());
    }
}
