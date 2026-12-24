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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Offline multi-turn verification of web_search and Java citation gates in LoopCoordinator. */
class WebSearchLoopTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = Set.of("web_search", "system_info");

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
        final AtomicReference<String> lastFailureCode = new AtomicReference<>();
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        Harness() {
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            var initialRun = new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION);
            runRef.set(initialRun);
            messages.add(NativeMessage.user("Java 21 có tính năng gì mới?"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Java 21 có tính năng gì mới?", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());
            doAnswer(inv -> {
                if (inv.getArgument(1) == ChatStore.State.FAILED) lastFailureCode.set(inv.getArgument(2));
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

        void completeActiveTool(ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    ToolState.SUCCEEDED, null, prev.createdAt(), now, null, exec, true, null));
        }

        ObjectNode searchOutput(String query, List<String[]> items) {
            ObjectNode out = json.createObjectNode();
            out.put("query", query);
            out.put("retrievedAt", Instant.now().toString());
            out.put("provider", "public_json");
            var arr = out.putArray("results");
            for (int i = 0; i < items.size(); i++) {
                arr.addObject()
                        .put("sourceId", "S" + (i + 1))
                        .put("url", items.get(i)[0])
                        .put("title", items.get(i)[1])
                        .put("snippet", items.get(i)[2]);
            }
            out.put("truncated", false);
            return out;
        }
    }

    @Test
    void verifiedWebSearchCitationsCompleteAndAppendVerifiedUrls() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.citationPositive();
    }

    @Test
    void inventedSourceIdOrUnretrievedUrlIsRejectedFailClosed() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.citationForgery();
    }

    @Test
    void emptyResultsAllowHonestLimitationAndBlockFakeCitations() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.citationEmpty();
    }

    @Test
    void conflictingSourcesAndOversizedOutputAreHandledCorrectly() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.conflictsAndOversize();
    }

    @Test
    void policyAndCatalogRejectCredentialsInQueryAndVerifyResultContract() {
        var validArgs = json.createObjectNode().put("query", "thời tiết Hà Nội").put("limit", 3);
        assertTrue(ToolCatalog.interactiveOnly("web_search"));
        assertNotNull(ToolCatalog.arguments("web_search", validArgs));
        assertNull(ToolCatalog.arguments("web_search", json.createObjectNode().put("query", "api_key=sk-1234567890abcdef").put("limit", 3)));
        assertNull(ToolCatalog.arguments("web_search", json.createObjectNode().put("query", "otp=123456").put("limit", 3)));
    }
}
