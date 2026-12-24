
package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GeminiProviderTest {
    final ObjectMapper json=AgentProtocol.mapper();
    final GeminiSettings settings=new GeminiSettings("fixture_gemini_key_not_real","test-project",5,5,"low",true,4096);
    final Instant now=Instant.parse("2026-11-17T02:00:00Z");
    final HttpHeaders headers=HttpHeaders.of(Map.of(),(a,b)->true);
    GeminiPreferences.Config config(boolean temporary){
        return new GeminiPreferences.Config(true,true,"gemini",GeminiModels.IDS.getFirst(),GeminiModels.IDS.getFirst(),true,temporary,GeminiModels.IDS,GeminiModels.IDS);
    }
    @Test void classifiesQuotaMetadataWithoutTreatingAll429AsDaily()throws Exception{
        for(String metric:List.of("GenerateRequestsPerDayPerProjectPerModel-FreeTier","generate_requests_per_day")){
            var body=json.readTree("{\"error\":{\"details\":[{\"violations\":[{\"quotaId\":\""+metric+"\",\"quotaValue\":\"0\"}]}]}}");
            var e=GeminiErrors.classify(429,body,headers,now);
            assertEquals(GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED,e.kind());assertTrue(e.zeroQuota());
            assertEquals(GeminiErrors.nextReset(now),e.retryAt());
        }
        assertEquals(GeminiErrors.Kind.RPM_LIMIT_EXCEEDED,GeminiErrors.classify(429,json.readTree("{\"quotaMetric\":\"GenerateRequestsPerMinutePerProject\"}"),headers,now).kind());
        assertEquals(GeminiErrors.Kind.TPM_LIMIT_EXCEEDED,GeminiErrors.classify(429,json.readTree("{\"quotaMetric\":\"GenerateTokensPerMinutePerProject\"}"),headers,now).kind());
        assertEquals(GeminiErrors.Kind.RATE_LIMIT_UNKNOWN,GeminiErrors.classify(429,json.readTree("{\"error\":{\"message\":\"daily quota exhausted\"}}"),headers,now).kind());
        assertEquals(GeminiErrors.Kind.AUTHENTICATION_FAILED,GeminiErrors.classify(403,json.createObjectNode(),headers,now).kind());
        assertEquals(GeminiErrors.Kind.MODEL_UNAVAILABLE,GeminiErrors.classify(404,json.createObjectNode(),headers,now).kind());
        assertEquals(GeminiErrors.Kind.FREE_TIER_UNAVAILABLE,GeminiErrors.classify(402,json.createObjectNode(),headers,now).kind());
        assertEquals(GeminiErrors.Kind.INVALID_SCHEMA,GeminiErrors.classify(400,json.createObjectNode(),headers,now).kind());
        assertEquals(GeminiErrors.Kind.PROVIDER_OVERLOADED,GeminiErrors.classify(503,json.createObjectNode(),headers,now).kind());
    }
    @Test void resetAndRetryRespectDstAndProviderMetadata()throws Exception{
        assertEquals(Instant.parse("2026-07-02T07:00:00Z"),GeminiErrors.nextReset(Instant.parse("2026-07-01T08:00:00Z")));
        assertEquals(Instant.parse("2026-12-02T08:00:00Z"),GeminiErrors.nextReset(Instant.parse("2026-12-01T09:00:00Z")));
        assertEquals(Instant.parse("2026-03-09T07:00:00Z"),GeminiErrors.nextReset(Instant.parse("2026-03-08T08:01:00Z")));
        var e=GeminiErrors.classify(429,json.readTree("{\"error\":{\"details\":[{\"retryDelay\":\"2.5s\"}]}}"),headers,now);
        assertEquals(now.plusMillis(2500),e.retryAt());
        e=GeminiErrors.classify(503,json.createObjectNode(),HttpHeaders.of(Map.of("Retry-After",List.of("7")),(a,b)->true),now);
        assertEquals(now.plusSeconds(7),e.retryAt());
    }
    @Test void nativeAndStructuredSchemasUseRealRegistryAndNeverAutoExecute()throws Exception{
        var catalogEntries=json.createArrayNode();
        for(String name:List.of("get_battery_information")){
            var entry=catalogEntries.addObject().put("tool",name);
            entry.set("args",dev.jarvis.shared.protocol.ToolCatalog.get(name).inputSchema());
        }
        String catalog=catalogEntries.toString();
        var transport=new GeminiTransport(settings,json,new GeminiPlanSchema(json));
        var nativeRequest=transport.request("gemini-4-hydrogen","{\"request\":\"fixture\"}",catalog,true,4096);
        assertFalse(nativeRequest.path("store").asBoolean(true));assertFalse(nativeRequest.has("previous_interaction_id"));
        assertEquals("submit_plan",nativeRequest.path("tools").get(0).path("name").asText());
        assertTrue(nativeRequest.path("tools").toString().contains("get_battery_information"));
        assertFalse(nativeRequest.path("tools").toString().contains("applicationId"));
        var structured=transport.request("gemini-3.8-flash","{}",catalog,false,4096);
        assertEquals("application/json",structured.path("response_format").path("mime_type").asText());
        assertThrows(AiProvider.Failure.class,()->transport.request("gemini-4-carbon","{}",catalog,true,4096));
        assertFalse(settings.toString().contains(settings.apiKey()));
    }
    @Test void parsesFunctionAndTextButRejectsWrongToolsMixedOutputAndTruncation()throws Exception{
        var t=new GeminiTransport(settings,json,new GeminiPlanSchema(json));
        String plan="{\"version\":2,\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":[{\"tool\":\"get_battery_information\",\"arguments\":{}}]}";
        var root=json.createObjectNode().put("model","gemini-4-hydrogen").put("status","requires_action");
        root.putArray("steps").addObject().put("type","function_call").put("name","submit_plan").set("arguments",json.readTree(plan));
        root.putObject("usage").put("total_input_tokens",100).put("total_output_tokens",20).put("total_thought_tokens",30).put("total_tokens",150);
        var r=t.parse("gemini-4-hydrogen",json.writeValueAsBytes(root));
        assertEquals(new AiProvider.Usage(100,50),r.usage());assertEquals(30,r.thoughtTokens());
        root.put("status","incomplete");assertThrows(AiProvider.Failure.class,()->t.parse("gemini-4-hydrogen",json.writeValueAsBytes(root)));
        root.put("status","requires_action");((com.fasterxml.jackson.databind.node.ObjectNode)root.path("steps").get(0)).put("name","shell");
        assertThrows(AiProvider.Failure.class,()->t.parse("gemini-4-hydrogen",json.writeValueAsBytes(root)));
        root.putArray("steps").addObject().put("type","model_output").putArray("content").addObject().put("type","text").put("text",plan);
        assertNotNull(t.parse("gemini-4-hydrogen",json.writeValueAsBytes(root)).text());
        assertThrows(AiProvider.Failure.class,()->t.parse("gemini-3.8-flash",json.writeValueAsBytes(root)));
    }
    @Test void dailyFallbackUsesSameTurnContextAndStopsOnFirstSuccess()throws Exception{
        var transport=mock(GeminiTransport.class);var quota=mock(GeminiQuotaStore.class);var prefs=mock(GeminiPreferences.class);
        when(prefs.get()).thenReturn(config(false));
        when(quota.admit(any(),any(),anyString(),anyInt(),any())).thenAnswer(c->new GeminiQuotaStore.Ticket(UUID.randomUUID(),null,null));
        when(transport.call(eq(GeminiModels.IDS.get(0)),anyString(),anyString(),any(),anyInt()))
            .thenThrow(new GeminiTransport.Fault(new GeminiErrors.Error(GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED,now.plusSeconds(20000),false)));
        when(transport.call(eq(GeminiModels.IDS.get(1)),anyString(),anyString(),any(),anyInt()))
            .thenReturn(new GeminiTransport.Result("decision",new AiProvider.Usage(5,3),0,GeminiModels.IDS.get(1)));
        UUID turn=UUID.randomUUID();String context="{\"verifiedEvidence\":[{\"position\":0,\"status\":\"SUCCEEDED\"}]}";
        var result=new GeminiModelRouter(transport,quota,prefs,settings).interpret(turn,new GeminiPreferences.Scope(GeminiModels.IDS,false),context,"[]");
        assertEquals(GeminiModels.IDS.get(1),result.model());
        verify(transport).call(eq(GeminiModels.IDS.get(1)),eq(context),eq("[]"),any(),anyInt());
        verify(quota,times(2)).admit(any(),eq(turn),anyString(),anyInt(),any());
        verify(transport,never()).call(eq(GeminiModels.IDS.get(2)),anyString(),anyString(),any(),anyInt());
    }
    @Test void authSchemaTimeoutAndAmbiguous429NeverBecomeDailyFallback()throws Exception{
        for(var kind:List.of(GeminiErrors.Kind.AUTHENTICATION_FAILED,GeminiErrors.Kind.INVALID_SCHEMA,
            GeminiErrors.Kind.PROVIDER_TIMEOUT,GeminiErrors.Kind.RATE_LIMIT_UNKNOWN,GeminiErrors.Kind.RPM_LIMIT_EXCEEDED,
            GeminiErrors.Kind.TPM_LIMIT_EXCEEDED,GeminiErrors.Kind.PROVIDER_OVERLOADED)){
            var t=mock(GeminiTransport.class);var q=mock(GeminiQuotaStore.class);var p=mock(GeminiPreferences.class);
            when(p.get()).thenReturn(config(false));when(q.admit(any(),any(),anyString(),anyInt(),any())).thenReturn(new GeminiQuotaStore.Ticket(UUID.randomUUID(),null,null));
            when(t.call(anyString(),anyString(),anyString(),any(),anyInt())).thenThrow(new GeminiTransport.Fault(new GeminiErrors.Error(kind,Instant.now().plusSeconds(30),false)));
            assertThrows(AiProvider.Failure.class,()->new GeminiModelRouter(t,q,p,settings).interpret(UUID.randomUUID(),new GeminiPreferences.Scope(GeminiModels.IDS,false),"{}","[]"));
            verify(t,times(1)).call(eq(GeminiModels.IDS.getFirst()),anyString(),anyString(),any(),anyInt());
        }
    }
    @Test void confirmedDailyExhaustionTellsOwnerExactVietnamReset(){
        var q=mock(GeminiQuotaStore.class);var p=mock(GeminiPreferences.class);var t=mock(GeminiTransport.class);
        when(q.state(anyString())).thenReturn(new GeminiQuotaStore.State("DAILY_QUOTA_EXHAUSTED",Instant.parse("2030-01-01T08:00:00Z")));
        var router=new GeminiModelRouter(t,q,p,settings);
        assertTrue(router.recoveryMessage(new GeminiPreferences.Scope(GeminiModels.IDS,false)).contains("15:00 01/01/2030"));
        when(q.state(GeminiModels.IDS.getFirst())).thenReturn(null);
        assertFalse(router.recoveryMessage(new GeminiPreferences.Scope(GeminiModels.IDS,false)).contains("Google đã xác nhận"));
    }
    @Test void transportCancelsPendingHttpRequestWithoutRetry()throws Exception{
        var http=mock(java.net.http.HttpClient.class);
        var pending=new java.util.concurrent.CompletableFuture<java.net.http.HttpResponse<java.io.InputStream>>();
        when(http.sendAsync(any(java.net.http.HttpRequest.class),org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<java.io.InputStream>>any())).thenReturn(pending);
        var transport=new GeminiTransport(settings,json,new GeminiPlanSchema(json),http);
        var done=new java.util.concurrent.CountDownLatch(1);
        Thread worker=Thread.ofVirtual().start(()->{
            try{transport.call(GeminiModels.IDS.getFirst(),"{}","[]",Duration.ofSeconds(5),4096);}
            catch(InterruptedException expected){done.countDown();}
        });
        Thread.sleep(100);worker.interrupt();
        assertTrue(done.await(2,java.util.concurrent.TimeUnit.SECONDS));assertTrue(pending.isCancelled());
        verify(http,times(1)).sendAsync(any(java.net.http.HttpRequest.class),org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<java.io.InputStream>>any());
    }
    @Test void allModelsExhaustedAndCancellationAreBounded()throws Exception{
        var t=mock(GeminiTransport.class);var q=mock(GeminiQuotaStore.class);var p=mock(GeminiPreferences.class);
        when(p.get()).thenReturn(config(false));when(q.admit(any(),any(),anyString(),anyInt(),any())).thenReturn(new GeminiQuotaStore.Ticket(UUID.randomUUID(),null,null));
        when(t.call(anyString(),anyString(),anyString(),any(),anyInt())).thenThrow(new GeminiTransport.Fault(
            new GeminiErrors.Error(GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED,Instant.now().plusSeconds(10000),false)));
        var router=new GeminiModelRouter(t,q,p,settings);
        assertEquals("GEMINI_ALL_MODELS_UNAVAILABLE",assertThrows(AiProvider.Failure.class,()->router.interpret(UUID.randomUUID(),new GeminiPreferences.Scope(GeminiModels.IDS,false),"{}","[]")).code());
        verify(t,times(5)).call(anyString(),anyString(),anyString(),any(),anyInt());
        reset(t);when(t.call(anyString(),anyString(),anyString(),any(),anyInt())).thenThrow(new InterruptedException());
        assertThrows(InterruptedException.class,()->router.interpret(UUID.randomUUID(),new GeminiPreferences.Scope(GeminiModels.IDS,false),"{}","[]"));
        verify(q).interrupted(any());
    }
}
