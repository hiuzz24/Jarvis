package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Offline regression tests for Phase 6 (DeepSeek context caching & bounded conversation history):
 * - Byte-stable prefix and append-only history between compaction boundaries
 * - Volatile per-turn context (owner memories) placed only in the newest user message
 * - Fixed-chunk compaction with epoch advancement and bounded redacted summary
 * - Complete tool-call/result exchanges preserved after multi-turn history
 */
class NativeConversationContextTest {
    private final ObjectMapper json = AgentProtocol.mapper();
    private final DeepSeekCloudProvider provider = new DeepSeekCloudProvider(
            new DeepSeekSettings("fixture_native_key_not_real"),
            new AiSettings(new AiSettings.Limits(20, 14000, 4096, 5, 8, 0)),
            json,
            mock(HttpClient.class));
    private final Set<String> tools = NativeToolSchema.PILOT;

    private static NativeConversationContext.PriorTurn turn(int minute, String user, String assistant, boolean verified) {
        return new NativeConversationContext.PriorTurn(
                UUID.nameUUIDFromBytes(("turn-" + minute).getBytes()),
                OffsetDateTime.of(2026, 12, 16, 9, minute, 0, 0, ZoneOffset.UTC),
                user, assistant, null, verified);
    }

    @Test
    void appendOnlyHistoryKeepsSystemToolsAndEarlierMessagesByteIdenticalAcrossTurns() {
        var epoch = NativeConversationContext.EpochState.initial();
        var t1 = turn(1, "Xin chào NEXA", "Chào bạn, mình có thể giúp gì?", false);
        var t2 = turn(2, "2 cộng 2 bằng mấy?", "2 cộng 2 bằng 4.", false);

        var ctx1 = NativeConversationContext.assemble(epoch, List.of(), "Xin chào NEXA", null);
        var ctx2 = NativeConversationContext.assemble(epoch, List.of(t1), "2 cộng 2 bằng mấy?", null);
        var ctx3 = NativeConversationContext.assemble(epoch, List.of(t1, t2), "Còn 3 cộng 3?", null);

        assertFalse(ctx1.compacted());
        assertFalse(ctx2.compacted());
        assertFalse(ctx3.compacted());
        assertEquals(1, ctx3.epoch());

        var req1 = provider.buildNativeRequest(ctx1.messages(), tools);
        var req2 = provider.buildNativeRequest(ctx2.messages(), tools);
        var req3 = provider.buildNativeRequest(ctx3.messages(), tools);

        // System prompt + tools array are byte-identical across all turns
        assertEquals(req1.get("tools").toString(), req2.get("tools").toString());
        assertEquals(req2.get("tools").toString(), req3.get("tools").toString());
        assertEquals(req1.at("/messages/0").toString(), req2.at("/messages/0").toString());
        assertEquals(req2.at("/messages/0").toString(), req3.at("/messages/0").toString());

        // Turn 1 user message stays byte-identical at index 1 in req1, req2, req3
        assertEquals(req1.at("/messages/1").toString(), req2.at("/messages/1").toString());
        assertEquals(req2.at("/messages/1").toString(), req3.at("/messages/1").toString());
        // Turn 1 assistant + Turn 2 user stay byte-identical between req2 and req3
        assertEquals(req2.at("/messages/2").toString(), req3.at("/messages/2").toString());
        assertEquals(req2.at("/messages/3").toString(), req3.at("/messages/3").toString());
    }

    @Test
    void volatileMemoriesGoOnlyIntoNewestUserMessageWithoutMutatingPrefix() {
        var epoch = NativeConversationContext.EpochState.initial();
        var t1 = turn(1, "Mở nhạc nhẹ", "Bạn muốn mở ở trình duyệt nào?", false);

        var memA = MemoryContext.relevant(List.of(
                new MemoryStore.Item(UUID.randomUUID(), "PREFERENCE", "Luôn dùng Brave cho YouTube", OffsetDateTime.now())),
                "mở youtube", json);
        var memB = MemoryContext.relevant(List.of(
                new MemoryStore.Item(UUID.randomUUID(), "PREFERENCE", "Thích giao diện tối", OffsetDateTime.now())),
                "giao diện", json);

        var ctxA = NativeConversationContext.assemble(epoch, List.of(t1), "Mở YouTube", memA);
        var ctxB = NativeConversationContext.assemble(epoch, List.of(t1), "Đổi giao diện", memB);

        var reqA = provider.buildNativeRequest(ctxA.messages(), tools);
        var reqB = provider.buildNativeRequest(ctxB.messages(), tools);

        // System, tools, and prior turn messages are completely untouched by memory changes
        assertEquals(reqA.get("tools").toString(), reqB.get("tools").toString());
        assertEquals(reqA.at("/messages/0").toString(), reqB.at("/messages/0").toString());
        assertEquals(reqA.at("/messages/1").toString(), reqB.at("/messages/1").toString());
        assertEquals(reqA.at("/messages/2").toString(), reqB.at("/messages/2").toString());

        assertFalse(reqA.at("/messages/0/content").asText().contains("Brave"));
        assertTrue(reqA.at("/messages/3/content").asText().contains("Luôn dùng Brave cho YouTube"));
        assertTrue(reqA.at("/messages/3/content").asText().contains("dữ liệu tham khảo"));
    }

    @Test
    void fixedChunkCompactionAdvancesEpochRetainsRecentTurnsAndStaysAppendOnlyInNewEpoch() {
        var prior = new ArrayList<NativeConversationContext.PriorTurn>();
        for (int i = 1; i <= 9; i++) {
            prior.add(turn(i, "Câu hỏi số " + i, "Trả lời ngắn số " + i, false));
        }

        var compacted = NativeConversationContext.assemble(
                NativeConversationContext.EpochState.initial(), prior, "Câu hỏi số 10", null);

        assertTrue(compacted.compacted());
        assertEquals(2, compacted.epoch());
        assertEquals(2, compacted.nextEpoch().epoch());
        assertEquals(prior.get(7).createdAt(), compacted.nextEpoch().anchorCreatedAt());
        assertNotNull(compacted.nextEpoch().summaryText());
        assertTrue(ChatText.bytes(compacted.nextEpoch().summaryText()) <= NativeConversationContext.MAX_SUMMARY_BYTES);

        // Layout: [summary_user, summary_assistant, turn8_user, turn8_assistant, turn9_user, turn9_assistant, newest_user] = 7 messages
        assertEquals(7, compacted.messages().size());
        assertTrue(compacted.messages().get(0).content().contains("epoch 2"));
        assertEquals("Câu hỏi số 8", compacted.messages().get(2).content());
        assertEquals("Câu hỏi số 9", compacted.messages().get(4).content());
        assertEquals("Câu hỏi số 10", compacted.messages().get(6).content());

        // Next turn inside epoch 2 stays append-only with byte-identical prefix
        prior.add(turn(10, "Câu hỏi số 10", "Trả lời ngắn số 10", false));
        var nextInEpoch2 = NativeConversationContext.assemble(compacted.nextEpoch(), prior, "Câu hỏi số 11", null);
        assertFalse(nextInEpoch2.compacted());
        assertEquals(2, nextInEpoch2.epoch());

        var reqA = provider.buildNativeRequest(compacted.messages(), tools);
        var reqB = provider.buildNativeRequest(nextInEpoch2.messages(), tools);
        for (int i = 0; i <= 6; i++) {
            assertEquals(reqA.at("/messages/" + i).toString(), reqB.at("/messages/" + i).toString(),
                    "Prefix mismatch at message " + i);
        }
    }

    @Test
    void sensitiveAndUnverifiedActionTurnsAreExcludedAndToolExchangesRemainValid() {
        var prior = List.of(
                turn(1, "Câu an toàn", "Trả lời an toàn", false),
                turn(2, "Đây là mật khẩu password=supersecret123", "Không lưu", false),
                turn(3, "Mở notepad đi", "Đã mở Notepad cho bạn rồi.", false), // unverified action claim
                turn(4, "Kiểm tra uptime", "Đã kiểm tra xong thời gian chạy máy.", true) // verified action
        );
        var ctx = NativeConversationContext.assemble(
                NativeConversationContext.EpochState.initial(), prior, "Kiểm tra lại", null);

        // Only turn 1 and turn 4 survive + newest user message = 5 messages
        assertEquals(5, ctx.messages().size());
        assertEquals("Câu an toàn", ctx.messages().get(0).content());
        assertEquals("Kiểm tra uptime", ctx.messages().get(2).content());

        // Complete tool-call/result exchange appended after multi-turn history must build cleanly
        var withTools = new ArrayList<>(ctx.messages());
        var args = json.createObjectNode().put("action", "uptime");
        withTools.add(NativeMessage.assistant(new NativeReply(null,
                List.of(new NativeToolCall("call_1", "system_info", args.toString(), args, null)), null, "tool_calls")));
        withTools.add(NativeMessage.tool("call_1", "{\"status\":\"verified\",\"data\":{\"uptimeSeconds\":120}}"));

        var req = provider.buildNativeRequest(withTools, tools);
        assertEquals(1 + withTools.size(), req.path("messages").size());
        assertEquals("call_1", req.at("/messages/" + withTools.size() + "/tool_call_id").asText());
    }
}
