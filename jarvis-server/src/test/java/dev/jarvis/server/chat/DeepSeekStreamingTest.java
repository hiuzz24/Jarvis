package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Offline streaming contract verification for DeepSeekCloudProvider.parseNativeStream + ActionStreamEvaluator.
 * Zero live API calls.
 */
class DeepSeekStreamingTest {
    private static DeepSeekCloudProvider provider() {
        var mapper = AgentProtocol.mapper();
        var limits = new AiSettings.Limits(20, 14000, 4096, 30, 60, 0);
        var dsSettings = new DeepSeekSettings("sk-test-placeholder-never-used");
        return new DeepSeekCloudProvider(dsSettings, new AiSettings(limits), mapper, null);
    }

    @Test
    void buildNativeStreamRequestSetsStreamAndIncludeUsageWithDisabledThinking() {
        var p = provider();
        var body = p.buildNativeStreamRequest(List.of(NativeMessage.user("Kiểm tra cửa sổ")), Set.of("uia_snapshot"));
        assertTrue(body.path("stream").asBoolean());
        assertTrue(body.at("/stream_options/include_usage").asBoolean());
        assertEquals("disabled", body.at("/thinking/type").asText());
    }

    @Test
    void parseNativeStreamAssemblesMultiChunkToolCallsAndUsage() throws Exception {
        var p = provider();
        var lines = Stream.of(
                "data: {\"id\":\"cmpl_1\",\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"uia_snapshot\",\"arguments\":\"{\\\"app\\\":\"}}]},\"finish_reason\":null}]}",
                "data: {\"id\":\"cmpl_1\",\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"Fixture.exe\\\"}\"}}]},\"finish_reason\":null}]}",
                "data: {\"id\":\"cmpl_1\",\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}]}",
                "data: {\"id\":\"cmpl_1\",\"model\":\"deepseek-flash\",\"choices\":[],\"usage\":{\"prompt_tokens\":320,\"completion_tokens\":24,\"prompt_cache_hit_tokens\":256,\"prompt_cache_miss_tokens\":64}}",
                "data: [DONE]"
        );

        NativeReply reply = p.parseNativeStream(lines, Set.of("uia_snapshot"), () -> true);
        assertEquals("tool_calls", reply.finishReason());
        assertEquals(1, reply.toolCalls().size());
        assertEquals("call_1", reply.toolCalls().getFirst().id());
        assertEquals("uia_snapshot", reply.toolCalls().getFirst().name());
        assertEquals("Fixture.exe", reply.toolCalls().getFirst().arguments().path("app").asText());
        assertNotNull(reply.usage());
        assertEquals(320, reply.usage().inputTokens());
        assertEquals(24, reply.usage().outputTokens());
        assertEquals(256, reply.usage().cacheHitTokens());
        assertEquals(64, reply.usage().cacheMissTokens());
    }

    @Test
    void parseNativeStreamRejectsTruncatedStreamMalformedJsonAndMidStreamCancellation() {
        var p = provider();

        // 1. Truncated stream (missing [DONE])
        var eof = Stream.of(
                "data: {\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"uia_snapshot\",\"arguments\":\"{\\\"app\\\":\\\"Fix\"}}]},\"finish_reason\":null}]}"
        );
        var eofEx = assertThrows(AiProvider.Failure.class, () -> p.parseNativeStream(eof, Set.of("uia_snapshot"), () -> true));
        assertEquals("PROVIDER_RESPONSE_TRUNCATED", eofEx.code());

        // 2. Malformed JSON arguments
        var badJson = Stream.of(
                "data: {\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"uia_snapshot\",\"arguments\":\"{bad json\"}}]},\"finish_reason\":\"tool_calls\"}]}",
                "data: [DONE]"
        );
        var badEx = assertThrows(AiProvider.Failure.class, () -> p.parseNativeStream(badJson, Set.of("uia_snapshot"), () -> true));
        assertEquals("PROVIDER_RESPONSE_INVALID", badEx.code());

        // 3. Mid-stream cancellation / consent withdrawal aborts immediately
        var keep = new AtomicBoolean(true);
        var seen = new AtomicInteger();
        var cancelStream = Stream.of(
                "data: {\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Xin \"},\"finish_reason\":null}]}",
                "data: {\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"chào\"},\"finish_reason\":\"stop\"}]}",
                "data: [DONE]"
        ).peek(l -> { if (seen.incrementAndGet() >= 2) keep.set(false); });
        var cancelEx = assertThrows(AiProvider.Failure.class,
                () -> p.parseNativeStream(cancelStream, Set.of(ToolCatalog.WINDOW_INPUT_ACTION), keep::get));
        assertEquals("STREAM_CANCELLED", cancelEx.code());
    }
}
