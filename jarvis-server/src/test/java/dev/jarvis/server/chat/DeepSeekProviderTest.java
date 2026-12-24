package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DeepSeekProviderTest {
    final com.fasterxml.jackson.databind.ObjectMapper json = AgentProtocol.mapper();
    final AiSettings settings = new AiSettings(new AiSettings.Limits(20,8000,4096,5,8,0));
    final DeepSeekSettings secret = new DeepSeekSettings("fixture_deepseek_key_not_real");
    DeepSeekCloudProvider provider(HttpClient http) {
        return new DeepSeekCloudProvider(secret,settings,json,http);
    }
    String response(String content,String finish,String model) throws Exception {
        var root=json.createObjectNode().put("model",model);
        root.putObject("usage").put("prompt_tokens",21).put("completion_tokens",8);
        root.putArray("choices").addObject().put("finish_reason",finish).putObject("message").put("role","assistant").put("content",content);
        return root.toString();
    }
    String strict(String args) throws Exception {
        var root=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(response("","tool_calls","deepseek-flash"));
        var msg=(com.fasterxml.jackson.databind.node.ObjectNode)root.at("/choices/0/message");
        msg.putNull("content").putArray("tool_calls").addObject().put("id","call_1").put("type","function")
            .putObject("function").put("name","forbidden_from_vision").put("arguments",args);
        return root.toString();
    }
    void stub(HttpClient http,int status,String body) {
        var reply=mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(status);when(reply.body()).thenReturn(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        doReturn(CompletableFuture.completedFuture(reply)).when(http).sendAsync(any(),any(HttpResponse.BodyHandler.class));
    }
    @Test void responseBodyIsBoundedAndCancelled() {
        var body=new DeepSeekCloudProvider.BoundedBody();var subscription=mock(Flow.Subscription.class);body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[65537])));verify(subscription).cancel();
        assertTrue(body.getBody().toCompletableFuture().isCompletedExceptionally());
    }
    @Test void catalogOffersExactlyOneModelAndRejectsAllRetiredSelections() {
        var provider=provider(mock(HttpClient.class));var registry=new AiProviders(provider);var catalog=registry.catalog();
        assertEquals("deepseek",catalog.defaultProvider());assertEquals("deepseek-flash",catalog.defaultModel());assertEquals(1,catalog.providers().size());
        assertTrue(registry.select("deepseek","deepseek-flash").available());
        for(var id:List.of("mock","qwen","gemini","groq","openrouter"))assertThrows(org.springframework.web.server.ResponseStatusException.class,()->registry.select(id,null));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->registry.select("deepseek","other"));
        assertFalse(new DeepSeekCloudProvider(new DeepSeekSettings(""),settings,json,mock(HttpClient.class)).status("deepseek-flash").available());
    }
    @Test void acceptsKnownFlashRevisionsOnly(){
        for(String model:List.of("deepseek-v4.1-flash","deepseek-v4.1-flash-1017","deepseek-v4.1-flash-1214"))
            assertTrue(DeepSeekCloudProvider.acceptsModel(model));
        assertFalse(DeepSeekCloudProvider.acceptsModel("deepseek-v4.1-flash-1214-extra"));
    }
}
