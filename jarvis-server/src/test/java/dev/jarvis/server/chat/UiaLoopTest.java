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

class UiaLoopTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    @Test void linkRequestMustQuoteThisTurnAndCannotChangeLaunchProvenance() {
        var args = json.createObjectNode().put("app","Viewer").put("citation_for","hai link");
        assertTrue(LocalPageCitations.fromOwner("Cho mình hai link.",args));
        assertFalse(LocalPageCitations.fromOwner("Đọc nội dung bài.",args));
        assertFalse(LocalPageCitations.fromOwner("Chai link",args));
        assertFalse(LocalPageCitations.fromOwner("hai links",args));
        assertFalse(LocalPageCitations.fromOwner(null,args));
        assertNull(NativeToolSchema.validationError("uia_snapshot",args));
        assertNull(NativeToolSchema.validationError("uia_snapshot",args.deepCopy().putNull("citation_for")));
        assertNotNull(NativeToolSchema.validationError("uia_snapshot",args.deepCopy().put("citation_for","")));
        assertNotNull(NativeToolSchema.validationError("uia_snapshot",args.deepCopy().put("citation_for","a".repeat(97))));
        assertNotNull(NativeToolSchema.validationError("uia_snapshot",args.deepCopy().put("app","DESKTOP_SHELL")));
        assertNull(OwnerWebLaunch.source("Cho mình hai link.",json.createObjectNode().put("url","https://example.org/article"),false));
    }

    @Test void detailReferencesUseOnlyVerifiedSameRunReceiptsAndPreserveMixedCase() {
        UUID owner=UUID.randomUUID(), device=UUID.randomUUID();
        var history=mock(ToolHistory.class);
        var calls=new ArrayList<LoopStore.Call>();
        var args=json.createObjectNode().put("app","Viewer").put("citation_for","link");
        for (String id : List.of("a","b")) {
            var out=json.createObjectNode().put("status","verified");
            var data=out.putObject("data").put("status","OK").put("snapshotId","uia_"+id.repeat(16))
                    .put("bindingId","win_"+id.repeat(16))
                    .put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org"));
            out.put("sourceRef",LocalPageCitations.reference(data));
            var request=UUID.randomUUID();
            calls.add(new LoopStore.Call(id,calls.size(),"uia_snapshot",args,"test","device","FINAL",request,out));
            when(history.source(owner,device,request,data)).thenReturn("https://example.org/"+id+"?v=-7rurBIgjgw");
        }
        String a="[P-aaaaaaaaaaaaaaaa]", b="[P-bbbbbbbbbbbbbbbb]";
        String result=LocalPageCitations.display("First "+b+" second "+a+" again "+b,owner,device,calls,history);
        assertEquals("First [1] second [2] again [1]",LocalPageCitations.forModel(result));
        assertTrue(result.endsWith("[1] https://example.org/b?v=-7rurBIgjgw\n[2] https://example.org/a?v=-7rurBIgjgw"));
        assertFalse(result.contains("-7rurBlgjgw"));
        assertFalse(LocalPageCitations.display(a,owner,UUID.randomUUID(),calls,history).contains("https://"));
        assertFalse(LocalPageCitations.display(a,owner,device,List.of(),history).contains("https://"));
        assertFalse(LocalPageCitations.display("https://example.org/a?v=-7rurBlgjgw",owner,device,calls,history).contains("https://"));
        ((ObjectNode)calls.getFirst().result()).put("status","unknown");
        assertFalse(LocalPageCitations.display(a,owner,device,calls,history).contains("https://"));
        assertFalse(LocalPageCitations.brief("Xem "+b,calls).contains("[P-"));
        assertFalse(LocalPageCitations.brief("https://example.org/a?v=-7rurBlgjgw",calls).contains("https://"));
        assertEquals("No links",LocalPageCitations.display("No links",owner,device,List.of(),history));
    }

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("uia_snapshot", "uia_invoke", "system_info");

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
                var newRepairs = new HashSet<>(r.repairs());
                newRepairs.add(inv.getArgument(1));
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), newRepairs, r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId()));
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

            coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
        }

        void completeLastTool(JsonNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    ToolState.SUCCEEDED, null, prev.createdAt(), now, null, exec, true, null));
        }
    }

    @Test
    void uiaSnapshotThenVerifiedUiaInvokeCompletesRun() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.verifiedClick();
    }

    @Test
    void uiaInvokeWithoutPriorSnapshotIsRejectedAsRepairableStaleBinding() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.staleRefs(false);
    }

    @Test
    void uiaPrivateOrUacTriggersWaitingUserHandoff() throws Exception {
        var h = new Harness("Kiểm tra cửa sổ Vault");
        var snapArgs = json.createObjectNode().put("app", "Vault");
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply(null, List.of(new NativeToolCall("c1", "uia_snapshot", snapArgs.toString(), snapArgs, null)),
                        new AiProvider.Usage(10, 5), "tool_calls"));
        h.coordinator.process(h.runId);

        ObjectNode privOut = json.createObjectNode()
                .put("status", "PRIVATE")
                .put("bindingId", "")
                .put("snapshotId", "")
                .put("app", "vault")
                .put("title", "Vault Login")
                .put("truncated", false)
                .put("reason", "PASSWORD_FIELD_VISIBLE");
        privOut.putArray("refs");
        privOut.putArray("candidates");
        h.completeLastTool(privOut);
        h.coordinator.reconcile();

        assertEquals("WAITING_USER", h.runRef.get().state());
        assertEquals("PRIVATE", h.runRef.get().handoffReason());
    }
}
