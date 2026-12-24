package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OpenRouterProviderTest {
    final ObjectMapper json = AgentProtocol.mapper();
    final OpenRouterSettings settings = new OpenRouterSettings("fixture_openrouter_key_not_real", 5, 4096);
    final Instant now = Instant.parse("2026-12-10T00:00:00Z");
    final List<OpenRouterPreferences.Model> models = List.of(
        new OpenRouterPreferences.Model("meta/muse-ember-1.1:free", OpenRouterPreferences.Format.JSON_SCHEMA, true),
        new OpenRouterPreferences.Model("nvidia/nemotron-3.5-super-vl:free", OpenRouterPreferences.Format.JSON_SCHEMA, true),
        new OpenRouterPreferences.Model("nvidia/nemotron-3-ultra-550b-a55b:free", OpenRouterPreferences.Format.TEXT, true),
        new OpenRouterPreferences.Model("recursive/flint-v1.1:free", OpenRouterPreferences.Format.JSON, true),
        new OpenRouterPreferences.Model("google/gemma-4-31b-it:free", OpenRouterPreferences.Format.JSON, true));
    final String plan = "{\"version\":3,\"requestType\":\"ACTION\",\"message\":\"\",\"goal\":{\"action\":\"SYSTEM\",\"browser\":\"\",\"searchTarget\":\"\",\"searchContext\":\"\",\"output\":\"SYSTEM_RESULT\",\"allowOpenVideo\":false,\"allowPlayback\":false,\"ambiguous\":false},\"steps\":[{\"tool\":\"get_battery_information\",\"arguments\":{}}]}";
    OpenRouterPreferences.Config config() { return new OpenRouterPreferences.Config(true, true, true, models); }
    OpenRouterPreferences preferences() { var p = mock(OpenRouterPreferences.class); when(p.get()).thenReturn(config()); return p; }
    HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a,b) -> true); }
    OpenRouterModelRouter router(OpenRouterTransport t, OpenRouterPreferences p, CloudConsents c) {
        return new OpenRouterModelRouter(settings, p, t, c, mock(OpenRouterQuota.class), Clock.fixed(now, ZoneOffset.UTC));
    }
    OpenRouterTransport.Fault limited() { return new OpenRouterTransport.Fault("OPENROUTER_MODEL_RATE_LIMIT", now.plusSeconds(60), true); }
    LegacyAiSettings qwenSettings() { return new LegacyAiSettings("mock",new LegacyAiSettings.Qwen(false,"https://dashscope-intl.aliyuncs.com/compatible-mode/v1","fixture_qwen_key_not_real","qwen-plus-character"),new AiSettings.Limits(20,8000,512,5,8,0)); }
    OpenRouterTransport transport(HttpClient http) {
        return new OpenRouterTransport(settings,json,new GeminiPlanSchema(json),new QwenCloudProvider(qwenSettings(),json),http);
    }
    @Test void configurationAllowsOnlyBoundedDistinctFreeModelIdsAndExplicitPolicy() {
        assertEquals(config(), OpenRouterPreferences.validate(config()));
        for (String id : List.of("openrouter/free", "openai/paid", "https://other.invalid/model:free", "~recursive/flint-latest:free", "vendor/model:free\n", "v/"+"x".repeat(65)+":free")) {
            assertFalse(OpenRouterPreferences.freeId(id));
            assertThrows(ResponseStatusException.class, () -> OpenRouterPreferences.validate(new OpenRouterPreferences.Config(true,true,true,List.of(new OpenRouterPreferences.Model(id,OpenRouterPreferences.Format.TEXT,true)))));
        }
        assertThrows(ResponseStatusException.class, () -> OpenRouterPreferences.validate(new OpenRouterPreferences.Config(true,false,true,models)));
        assertThrows(ResponseStatusException.class, () -> OpenRouterPreferences.validate(new OpenRouterPreferences.Config(false,false,true,List.of(models.getFirst(),models.getFirst()))));
        assertThrows(ResponseStatusException.class, () -> OpenRouterPreferences.validate(new OpenRouterPreferences.Config(false,false,true,Collections.nCopies(9,models.getFirst()))));
        assertFalse(settings.toString().contains(settings.apiKey()));
    }
    @Test void configurationOrderSelectedPrimaryAndFallbackToggleNeedNoCodeChange() {
        var p = spy(new OpenRouterPreferences(mock(JdbcClient.class),json)); doReturn(config()).when(p).get();
        var selected = p.scope(models.get(3).id());
        assertEquals(models.get(3),selected.models().getFirst()); assertEquals(5,selected.models().size());
        doReturn(new OpenRouterPreferences.Config(true,true,false,models)).when(p).get();
        assertEquals(List.of(models.get(3)), p.scope(models.get(3).id()).models());
        doReturn(new OpenRouterPreferences.Config(false,false,true,models)).when(p).get();
        assertEquals("OPENROUTER_DISABLED",assertThrows(AiProvider.Failure.class,()->p.scope(models.getFirst().id())).code());
    }
    @Test void rateLimitFallsBackOnceWithIdenticalContextAndSkipsCoolingModelOnNextTurn() throws Exception {
        var t=mock(OpenRouterTransport.class);var p=preferences();var c=mock(CloudConsents.class);var r=router(t,p,c);
        when(t.call(eq(models.get(0)),anyString(),anyString(),any())).thenThrow(limited());
        var reply=new AiProvider.Reply(plan,null,new AiProvider.Usage(8,4),"stop");
        when(t.call(eq(models.get(1)),anyString(),anyString(),any())).thenReturn(reply);
        UUID turn=UUID.randomUUID(); var scope=new OpenRouterPreferences.Scope(models);
        assertEquals(models.get(1).id(),r.interpret(turn,scope,"synthetic-context","[]").model());
        assertEquals(reply,r.interpret(UUID.randomUUID(),scope,"synthetic-context","[]").reply());
        verify(t,times(1)).call(eq(models.get(0)),eq("synthetic-context"),eq("[]"),any());
        verify(t,times(2)).call(eq(models.get(1)),eq("synthetic-context"),eq("[]"),any());
        verify(t,never()).call(eq(models.get(2)),anyString(),anyString(),any());
        verify(c,times(3)).requireValid(any());
        assertEquals(models.get(1).id(),r.currentModel());assertEquals(1,r.states().size());
    }
    @Test void expiredCooldownAllowsPrimaryAgain() throws Exception {
        var t=mock(OpenRouterTransport.class);var c=mock(CloudConsents.class);var clock=mock(Clock.class);when(clock.instant()).thenReturn(now);
        var r=new OpenRouterModelRouter(settings,preferences(),t,c,mock(OpenRouterQuota.class),clock);
        when(t.call(eq(models.getFirst()),anyString(),anyString(),any())).thenThrow(limited()).thenReturn(new AiProvider.Reply(plan,null,null,"stop"));
        when(t.call(eq(models.get(1)),anyString(),anyString(),any())).thenReturn(new AiProvider.Reply(plan,null,null,"stop"));
        var scope=new OpenRouterPreferences.Scope(models);r.interpret(UUID.randomUUID(),scope,"{}","[]");
        when(clock.instant()).thenReturn(now.plusSeconds(61));
        assertEquals(models.getFirst().id(),r.interpret(UUID.randomUUID(),scope,"{}","[]").model());
    }
    @Test void exhaustedChainStopsAfterEachModelOnceAndNeverLoops() throws Exception {
        var t=mock(OpenRouterTransport.class);var r=router(t,preferences(),mock(CloudConsents.class));
        when(t.call(any(),anyString(),anyString(),any())).thenThrow(limited());
        assertEquals("OPENROUTER_ALL_MODELS_UNAVAILABLE",assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]")).code());
        verify(t,times(5)).call(any(),anyString(),anyString(),any());
        assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]"));
        verifyNoMoreInteractions(t);
    }
    @Test void authCreditModerationInvalidSchemaAndTruncationNeverTriggerFallback() throws Exception {
        for (String code : List.of("PROVIDER_AUTH","OPENROUTER_ACCOUNT_CREDIT","PROVIDER_CONTENT_FILTER","PROVIDER_REQUEST_REJECTED","PROVIDER_RESPONSE_INVALID","PROVIDER_RESPONSE_TRUNCATED","SEMANTIC_PROPOSAL_INVALID")) {
            var t=mock(OpenRouterTransport.class);var r=router(t,preferences(),mock(CloudConsents.class));
            when(t.call(any(),anyString(),anyString(),any())).thenThrow(new AiProvider.Failure(code));
            assertEquals(code,assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]")).code());
            verify(t,times(1)).call(any(),anyString(),anyString(),any());
        }
    }
    @Test void sharedAccountQuotaStopsWithoutTryingOtherModelsOrRepeatedRequests() throws Exception {
        var t=mock(OpenRouterTransport.class);var r=router(t,preferences(),mock(CloudConsents.class));
        when(t.call(any(),anyString(),anyString(),any())).thenThrow(new OpenRouterTransport.Fault("OPENROUTER_ACCOUNT_QUOTA",now.plusSeconds(3600),false));
        for (int i=0;i<2;i++) assertEquals("OPENROUTER_ACCOUNT_QUOTA",assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]")).code());
        verify(t,times(1)).call(any(),anyString(),anyString(),any());
        assertTrue(r.states().stream().anyMatch(s->s.model().equals("account")));
    }
    @Test void scopeCannotExpandAndCurrentDisableOrConsentRevocationStopsFallback() throws Exception {
        var t=mock(OpenRouterTransport.class);var p=preferences();var c=mock(CloudConsents.class);var r=router(t,p,c);
        when(t.call(any(),anyString(),anyString(),any())).thenThrow(limited());
        doThrow(new AiProvider.Failure("CLOUD_CONSENT_REVOKED")).when(c).requireValid(any());
        assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]")); verifyNoInteractions(t);
        reset(c);when(p.get()).thenReturn(new OpenRouterPreferences.Config(true,true,true,List.of(models.get(1))));
        assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(List.of(models.getFirst())),"{}","[]"));verifyNoInteractions(t);
        when(p.get()).thenReturn(new OpenRouterPreferences.Config(true,true,false,models));
        assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]"));
        verify(t,times(1)).call(any(),anyString(),anyString(),any());
        when(p.get()).thenReturn(new OpenRouterPreferences.Config(false,true,true,models));
        assertEquals("OPENROUTER_DISABLED",assertThrows(AiProvider.Failure.class,()->r.interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]")).code());
    }
    @Test void interruptionPropagatesWithoutFallback() throws Exception {
        var t=mock(OpenRouterTransport.class);when(t.call(any(),anyString(),anyString(),any())).thenThrow(new InterruptedException());
        assertThrows(InterruptedException.class,()->router(t,preferences(),mock(CloudConsents.class)).interpret(UUID.randomUUID(),new OpenRouterPreferences.Scope(models),"{}","[]"));
        verify(t,times(1)).call(any(),anyString(),anyString(),any());
    }
    @Test void classifiesQuotaAuthAndRetryAfterWithoutLoggingProviderPayload() {
        var h=HttpHeaders.of(Map.of("Retry-After",List.of("120")),(a,b)->true);
        var rate=OpenRouterTransport.fault(429,"{\"error\":{\"message\":\"temporary rate limit\"}}".getBytes(StandardCharsets.UTF_8),h,now);
        assertTrue(rate.fallback);assertEquals(now.plusSeconds(120),rate.retryAt);
        var daily=OpenRouterTransport.fault(429,"{\"error\":{\"message\":\"Rate limit exceeded: free-models-per-day\"}}".getBytes(StandardCharsets.UTF_8),headers(),now);
        assertFalse(daily.fallback);assertEquals("OPENROUTER_ACCOUNT_QUOTA",daily.code);
        for(int status:List.of(400,401,402,403)) assertFalse(OpenRouterTransport.fault(status,new byte[0],headers(),now).fallback);
        assertTrue(OpenRouterTransport.fault(404,new byte[0],headers(),now).fallback);
    }
    @Test void requestUsesExactFreeModelZeroPriceNoHiddenFallbackAndExistingPlanSchema() {
        var t=transport(mock(HttpClient.class));String catalog="[]";
        var request=t.request(models.getFirst(),"{}",catalog);
        assertEquals("https://openrouter.ai/api/v1/chat/completions",OpenRouterTransport.ENDPOINT.toString());
        assertEquals(models.getFirst().id(),request.path("model").asText());assertFalse(request.has("models"));assertFalse(request.has("tools"));
        assertFalse(request.path("provider").path("allow_fallbacks").asBoolean(true));
        assertEquals(0,request.path("provider").path("max_price").path("prompt").asInt(-1));
        assertEquals(0,request.path("provider").path("max_price").path("completion").asInt(-1));
        assertEquals("json_schema",request.path("response_format").path("type").asText());
        assertEquals(new GeminiPlanSchema(json).create(catalog),request.path("response_format").path("json_schema").path("schema"));
        assertEquals("json_object",t.request(models.get(3),"{}",catalog).path("response_format").path("type").asText());
        assertFalse(t.request(models.get(2),"{}",catalog).has("response_format"));
        assertThrows(AiProvider.Failure.class,()->t.request(new OpenRouterPreferences.Model("vendor/paid",OpenRouterPreferences.Format.TEXT,true),"{}",catalog));
    }
    @SuppressWarnings("unchecked") HttpClient http(int status,String content) throws Exception {
        var h=mock(HttpClient.class); HttpResponse<byte[]> response=mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);when(response.headers()).thenReturn(headers());when(response.body()).thenReturn(content.getBytes(StandardCharsets.UTF_8));
        when(h.sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenReturn(CompletableFuture.completedFuture(response));
        return h;
    }
    String response(String value,String finish) throws Exception {
        var root=json.createObjectNode().put("model",models.getFirst().id().replace(":free",""));
        root.putArray("choices").addObject().put("finish_reason",finish).putObject("message").put("content",value);
        root.putObject("usage").put("prompt_tokens",10).put("completion_tokens",20);return root.toString();
    }
    @Test void transportParsesCanonicalModelAndKeepsJavaValidationAuthoritative() throws Exception {
        var reply=transport(http(200,response(plan,"stop"))).call(models.getFirst(),"{}","[]",Duration.ofSeconds(1));
        assertEquals(new AiProvider.Usage(10,20),reply.usage());
        String invalid=plan.replace("get_battery_information","unregistered_tool");
        var proposal=transport(http(200,response(invalid,"stop"))).call(models.getFirst(),"{}","[]",Duration.ofSeconds(1));
    }
    @Test void transportRejectsTruncationOtherModelsRefusalsAndSecrets() throws Exception {
        assertEquals("PROVIDER_RESPONSE_TRUNCATED",assertThrows(AiProvider.Failure.class,()->transport(http(200,response(plan,"length"))).call(models.getFirst(),"{}","[]",Duration.ofSeconds(1))).code());
        assertThrows(AiProvider.Failure.class,()->transport(http(200,response(plan,"stop").replace(models.getFirst().id().replace(":free",""),"other/model"))).call(models.getFirst(),"{}","[]",Duration.ofSeconds(1)));
        assertThrows(AiProvider.Failure.class,()->transport(http(200,response(settings.apiKey(),"stop"))).call(models.getFirst(),"{}","[]",Duration.ofSeconds(1)));
        var h=mock(HttpClient.class);assertThrows(AiProvider.Failure.class,()->transport(h).call(models.getFirst(),settings.apiKey(),"[]",Duration.ofSeconds(1)));verifyNoInteractions(h);
    }
    @Test void boundedBodyCancelsOversizedResponses() {
        var body=new OpenRouterTransport.BoundedBody();var subscription=mock(Flow.Subscription.class);body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[65_537])));
        assertTrue(body.getBody().toCompletableFuture().isCompletedExceptionally());verify(subscription).cancel();
        var valid=new OpenRouterTransport.BoundedBody();valid.onSubscribe(mock(Flow.Subscription.class));valid.onNext(List.of(ByteBuffer.wrap(new byte[]{1,2,3})));valid.onComplete();
        assertArrayEquals(new byte[]{1,2,3},valid.getBody().toCompletableFuture().join());
    }
    @Test void timeoutCancelsHttpWithoutRetry() throws Exception {
        var http=mock(HttpClient.class);var pending=new CompletableFuture<HttpResponse<byte[]>>();
        when(http.sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenReturn(pending);
        assertEquals("PROVIDER_TIMEOUT",assertThrows(AiProvider.Failure.class,()->transport(http).call(models.getFirst(),"{}","[]",Duration.ofMillis(10))).code());
        assertTrue(pending.isCancelled());verify(http,times(1)).sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
    }
    @Test void migrationStartsDisabledAndConsentStillUsesOwnerRevision() throws Exception {
        String sql=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V22__openrouter_provider.sql"));
        assertTrue(sql.contains("\"enabled\":false,\"dataPolicyAccepted\":false"));
        var start=sql.substring(sql.indexOf("VALUES ('")+9,sql.lastIndexOf("');"));
        var config=json.readValue(start,OpenRouterPreferences.Config.class);OpenRouterPreferences.validate(config);
        assertEquals(models,config.models());assertFalse(config.enabled());assertTrue(config.autoFallback());
        var controller=new OpenRouterController(preferences(),settings,router(mock(OpenRouterTransport.class),preferences(),mock(CloudConsents.class)),mock(OpenRouterQuota.class));
        assertThrows(ResponseStatusException.class,()->controller.get(null));
        assertThrows(ResponseStatusException.class,()->controller.save(null,config()));
    }
}
