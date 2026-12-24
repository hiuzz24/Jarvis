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

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Offline deterministic logic, wire-contract, permission, and reply-classification regression tests
 * for {@code media_now_playing}.
 *
 * <p>Important distinction: these tests use synthetic provider replies to verify Java server logic,
 * prompt/schema assembly, permission enforcement, result validation, and summary formatting.
 * They do NOT measure live LLM tool-selection accuracy on DeepSeek.
 */
class MediaNowPlayingLoopTest {
    private final ObjectMapper json = AgentProtocol.mapper();

    @Test
    void grantedMediaNowPlayingExecutesReadOnlyAndReportsWindowsSessionTruthfully() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.mediaTitle();
    }

    @Test
    void ungrantedDeniedOrFailedMediaNowPlayingFailsClosedWithoutFabricatingData() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.permissionsDeniedAndFailure();
    }

    @Test
    void emptyPausedMissingTitleAndMultiSourceClarificationAreHandledTruthfully() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.missingMediaAndAmbiguity();
    }

    @Test
    void howToAndGeneralKnowledgeQuestionsDoNotCallMediaTool() throws Exception {
        // 1. Explicit how-to question -> GUIDED_HELP, 0 tool calls
        var hHowTo = new Harness("làm sao xem video đang phát trên Windows?");
        when(hHowTo.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Hướng dẫn tổng quát:\n1. Nhấn tổ hợp Windows + A để mở Quick Settings.\n2. Xem thẻ media ở phía trên thanh âm lượng.",
                        List.of(), new AiProvider.Usage(20, 18), "stop"));
        hHowTo.coordinator.process(hHowTo.runId);
        assertEquals("GUIDED_HELP", hHowTo.runRef.get().state());
        assertEquals(0, hHowTo.calls.size());

        // 2. Ordinary general-knowledge question -> COMPLETED (CHAT), 0 tool calls
        var hFact = new Harness("YouTube được thành lập vào năm nào?");
        when(hFact.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("YouTube được thành lập vào tháng 2 năm 2005.",
                        List.of(), new AiProvider.Usage(18, 12), "stop"));
        hFact.coordinator.process(hFact.runId);
        assertEquals("COMPLETED", hFact.runRef.get().state());
        assertEquals(0, hFact.calls.size());
    }

    @Test
    void pageContentAndBrowserHistoryRequestsDoNotExposeUnauthorizedReadingTools() throws Exception {
        // Managed public-page reading is available only through the authorized tool projection and a verified tab id.
        assertFalse(NativeToolSchema.tools(Set.of("media_now_playing")).findValuesAsText("name").contains("browser_read_page"));
        var readProperties = NativeToolSchema.function("browser_read_page").at("/function/parameters/properties");
        assertEquals(1, readProperties.size());
        assertTrue(readProperties.has("tabId"));
        assertFalse(readProperties.has("url"));
        assertFalse(readProperties.has("browser"));
        assertNotNull(NativeToolSchema.validationError("browser_read_page", json.createObjectNode().put("tabId", "personal-tab")));
        assertFalse(NativeToolSchema.PILOT.contains("tab_titles"));

        var hPrivacy = new Harness("đọc toàn bộ nội dung trang web và lịch sử trình duyệt của tôi");
        when(hPrivacy.provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("NEXA không hỗ trợ đọc lịch sử trình duyệt hoặc nội dung trang web khi chưa có công cụ và quyền phù hợp.",
                        List.of(), new AiProvider.Usage(20, 16), "stop"));
        hPrivacy.coordinator.process(hPrivacy.runId);
        assertEquals("COMPLETED", hPrivacy.runRef.get().state());
        assertEquals(0, hPrivacy.calls.size());
    }

    @Test
    void phrasingVariantsKeepSystemPrefixAndToolsByteIdenticalWithZeroJavaKeywordRouting() {
        var realProvider = new DeepSeekCloudProvider(new DeepSeekSettings("fixture_key_not_real"),
                new AiSettings(new AiSettings.Limits(20, 8000, 4096, 5, 8, 0)), json, mock(HttpClient.class));
        var authorized = Set.of("media_now_playing", "system_info", "list_open_windows");
        var variants = List.of(
                "bạn biết tab youtube đang mở đang phát video gì không",
                "đang bật bài gì thế",
                "máy đang phát nhạc hay video nào vậy",
                "tên video đang chạy trên máy là gì",
                "cho mình biết bài hát hiện tại đang phát");
        ObjectNode baseline = null;
        for (String phrasing : variants) {
            var req = realProvider.buildNativeRequest(List.of(NativeMessage.user(phrasing)), authorized);
            assertEquals(NativePrompt.SYSTEM, req.at("/messages/0/content").asText());
            assertEquals(phrasing, req.at("/messages/1/content").asText());
            assertFalse(NativePrompt.SYSTEM.contains(phrasing));
            if (baseline == null) {
                baseline = req;
            } else {
                assertEquals(baseline.at("/messages/0"), req.at("/messages/0"));
                assertEquals(baseline.get("tools"), req.get("tools"));
            }
        }
    }

    @Test
    void verifiedStopAndResumeCompleteWithoutAskingOwnerToConfirmAgain() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.mediaTransitions();
    }

    @Test
    void pausedMetadataKeepsTitleAndReportsActualState() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.pausedTitle();
    }

    @Test
    void audioScopeInstructionsNeverSubstituteGlobalMuteForYoutubeMute() {
        assertTrue(NativePrompt.SYSTEM.contains("target, exclusions"));
        assertTrue(NativePrompt.SYSTEM.contains("currently observed user-interface controls"));
        assertTrue(NativeToolSchema.tools(Set.of("set_system_mute","browser_media","media_control")).isEmpty());
        assertFalse(NativeToolSchema.tools(Set.of("set_system_mute")).toString().contains("browser_click"));
    }

    private static final class Harness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools = NativeToolSchema.PILOT;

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
                    DeepSeekCloudProvider.MODEL, chatState.get(), null, null,
                    input, replies.isEmpty() ? null : replies.getLast(), null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null)));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());
            doAnswer(inv -> { chatState.set(inv.getArgument(1)); return null; }).when(chats).state(any(), any(), any(), any());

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
                        var v = new ToolHistory.View(reqId, device, "Desktop", code, args, "LOW",
                                ToolState.QUEUED, null, now, now, null, null, true, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });
            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history, provider, usage, settings, json, tm, true);
        }

        void completeLastTool(ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(), ToolState.SUCCEEDED, null,
                    prev.createdAt(), now, null, exec, true, null));
        }

        void failLastTool(String errorCode) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(), ToolState.FAILED, errorCode,
                    prev.createdAt(), now, null, null, true, null));
        }
    }
}
