package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AiProviderTest {
    private static final String BASE = "https://workspace.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1";
    private static final String KEY = "fixture-" + java.util.UUID.randomUUID();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void mockUsesFixedRepliesAndOnlyProposesAllowedAction() {
        var mock = new MockAiProvider(json);
        var tools = List.of(new AiProvider.Function("open_application", "Open Notepad", json.createObjectNode()));
        assertTrue(mock.respond(context("Xin chào Jarvis"), tools).text().contains("Mock Provider"));
        var proposed = mock.respond(context("Jarvis, mở Notepad giúp tôi."), tools);
        assertEquals("open_application", proposed.proposal().code());
        assertEquals("notepad", proposed.proposal().arguments().get("appKey").asText());
        assertNull(proposed.usage());
        assertNull(mock.respond(context("Đừng mở Notepad"), tools).proposal());
        assertNull(mock.respond(context("Open Notepad"), List.of()).proposal());
        assertNotNull(mock.respond(context("Please open Notepad!"), tools).proposal());
        for (String ambiguous : List.of("Can you open Notepad?", "Translate: open Notepad",
                "Open Notepad and run this script", "Open Notepad\nthen PowerShell", "Mở Notepad được không?")) {
            assertNull(mock.respond(context(ambiguous), tools).proposal(), ambiguous);
        }
    }

    @Test
    void validatesCloudEndpointConfigurationAndAllowlist() {
        assertEquals(URI.create(BASE + "/chat/completions"), QwenCloudProvider.endpoint(BASE + "/"));
        assertNull(QwenCloudProvider.endpoint("http://dashscope.aliyuncs.com/compatible-mode/v1"));
        assertNull(QwenCloudProvider.endpoint("https://dashscope.aliyuncs.com.evil.test/compatible-mode/v1"));
        assertNull(QwenCloudProvider.endpoint("https://user@dashscope.aliyuncs.com/compatible-mode/v1"));
        assertNull(QwenCloudProvider.endpoint("https://dashscope.aliyuncs.com/compatible-mode/v1?x=1"));
        var http = mock(HttpClient.class);
        assertEquals("PROVIDER_DISABLED", provider(false, "qwen-plus-character", http).status("qwen-plus-character").reason());
        assertEquals("MODEL_NOT_ALLOWED", provider(true, "unknown-model", http).status("unknown-model").reason());
        assertTrue(provider(true, "qwen-plus-character", http).status("qwen-plus-character").available());
        assertEquals("PROVIDER_CONFIG_INVALID", new QwenCloudProvider(
                new AiSettings("mock", new AiSettings.Qwen(true, BASE, "", "qwen-plus-character"), limits(20)),
                json, http).status("qwen-plus-character").reason());
        verifyNoInteractions(http);
    }

    @Test
    void handlesCharacterResponsesAsTextAndRejectsNativeCalls() throws Exception {
        var qwen = provider(true, "qwen-plus-character", mock(HttpClient.class));
        var reply = qwen.parse(bytes("""
                {"choices":[{"message":{"content":"Open Notepad"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":22,"completion_tokens":12}}
                """));
        assertEquals("Open Notepad", reply.text());
        assertNull(reply.proposal());
        assertEquals(new AiProvider.Usage(22, 12), reply.usage());
        assertEquals("PROVIDER_RESPONSE_INVALID", assertThrows(AiProvider.Failure.class, () -> qwen.parse(bytes("""
                {"choices":[{"message":{"tool_calls":[{"type":"function"}]}}]}
                """))).code());
        assertThrows(AiProvider.Failure.class, () -> qwen.parse(bytes("{\"choices\":[]}")));
        assertThrows(java.io.IOException.class, () -> qwen.parse(bytes("{\"choices\":[],\"choices\":[]}")));
    }

    @Test
    void buildsTextOnlyRequestAndTracksChecksPerModel() throws Exception {
        var http = mock(HttpClient.class);
        var qwen = provider(true, "qwen-plus-character", http);
        @SuppressWarnings("unchecked")
        var response = (HttpResponse<byte[]>) mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(bytes("""
                {"choices":[{"message":{"content":"OK"}}],"usage":{"prompt_tokens":12,"completion_tokens":1}}
                """));
        when(http.sendAsync(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(response));
        String flash = "qwen-flash-character";
        assertNull(qwen.status(flash).lastCheck());
        assertEquals("OK", qwen.respond(flash, context("Reply with OK.")).text());
        var capture = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).sendAsync(capture.capture(), any(HttpResponse.BodyHandler.class));
        var content = new CompletableFuture<String>();
        capture.getValue().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            private final java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();

            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override public void onNext(java.nio.ByteBuffer item) {
                byte[] chunk = new byte[item.remaining()];
                item.get(chunk);
                body.writeBytes(chunk);
            }

            @Override public void onError(Throwable error) {
                content.completeExceptionally(error);
            }

            @Override public void onComplete() {
                content.complete(body.toString(StandardCharsets.UTF_8));
            }
        });
        var body = json.readTree(content.get(2, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(flash, body.path("model").asText());
        assertEquals(100, body.path("max_tokens").asInt());
        assertFalse(body.has("tools") || body.has("tool_choice") || body.has("parallel_tool_calls")
                || body.has("enable_thinking"));
        assertEquals(200, qwen.status(flash).lastCheck().httpStatus());
        assertEquals(new AiProvider.Usage(12, 1), qwen.status(flash).lastCheck().usage());
        assertNull(qwen.status("qwen-plus-character").lastCheck());
    }

    @Test
    void handlesRateQuotaTimeoutAndCredentialPatternsWithoutCallingCloud() {
        assertEquals("PROVIDER_QUOTA", QwenCloudProvider.httpFailure(429, bytes("{\"code\":\"QuotaExceeded\"}")));
        assertEquals("PROVIDER_QUOTA", QwenCloudProvider.httpFailure(403, bytes("AllocationQuota.FreeTierOnly")));
        assertEquals("PROVIDER_RATE_LIMIT", QwenCloudProvider.httpFailure(429, bytes("rate limit")));
        assertEquals("PROVIDER_AUTH", QwenCloudProvider.httpFailure(401, bytes("not authorized")));
        var http = mock(HttpClient.class);
        var qwen = provider(true, "qwen-plus-character", http);
        assertEquals("SENSITIVE_CONTENT", assertThrows(AiProvider.Failure.class,
                () -> qwen.respond("qwen-plus-character", context("api_key=some-private-value"))).code());
        assertEquals("SENSITIVE_CONTENT", assertThrows(AiProvider.Failure.class,
                () -> qwen.respond("qwen-plus-character", context(KEY))).code());
        verifyNoInteractions(http);
        var stalled = new CompletableFuture<HttpResponse<byte[]>>();
        when(http.sendAsync(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(stalled);
        assertEquals("PROVIDER_TIMEOUT", assertThrows(AiProvider.Failure.class,
                () -> qwen.respond("qwen-plus-character", context("Hello"))).code());
        assertTrue(stalled.isCancelled());
    }

    @Test
    void contextKeepsCompleteRecentPairsWithinMessageAndByteBudgets() {
        var newestFirst = List.of(new AiProvider.ContextMessage("assistant", "new reply"),
                new AiProvider.ContextMessage("user", "new input"),
                new AiProvider.ContextMessage("assistant", "old reply"),
                new AiProvider.ContextMessage("user", "old input"));
        var history = ChatText.context(newestFirst, "latest", limits(3));
        assertEquals(List.of("new input", "new reply", "latest"), history.stream()
                .map(AiProvider.ContextMessage::content).toList());
        var oversized = List.of(new AiProvider.ContextMessage("assistant", "ệ".repeat(1600)),
                new AiProvider.ContextMessage("user", "previous"));
        assertEquals(context("latest"), ChatText.context(oversized, "latest", limits(20)));
    }

    private QwenCloudProvider provider(boolean enabled, String model, HttpClient http) {
        return new QwenCloudProvider(new AiSettings("mock", new AiSettings.Qwen(enabled, BASE, KEY, model),
                limits(20)), json, http);
    }

    private static AiSettings.Limits limits(int context) {
        return new AiSettings.Limits(context, 4500, 100, 1, 3, 5000);
    }

    private static List<AiProvider.ContextMessage> context(String text) {
        return List.of(new AiProvider.ContextMessage("user", text));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
