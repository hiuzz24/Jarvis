package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class GroqProviderTest {
    final ObjectMapper json=AgentProtocol.mapper();final OpenRouterProviderTest f=new OpenRouterProviderTest();
    final GroqSettings settings=new GroqSettings("fixture_groq_key_not_real",5,4096);
    final GroqPlanSchema schemas=new GroqPlanSchema(new GeminiPlanSchema(json));
    final String primary=GroqPreferences.MODELS.getFirst(),secondary=GroqPreferences.MODELS.get(1);
    GroqTransport transport(HttpClient http){return new GroqTransport(settings,json,schemas,new QwenCloudProvider(f.qwenSettings(),json),http);}
    String response(String plan) throws Exception {return f.response(plan,"stop").replace("meta/muse-ember-1.1",primary);}
    @Test void allThreeModelsUseStrictSchemaWithNoProviderToolsOrWebExecution() throws Exception {
        var transport=transport(mock(HttpClient.class));
        for(String model:GroqPreferences.MODELS){
            var request=transport.request(model,"{}","[]");
            if(model.equals(primary))java.nio.file.Files.writeString(java.nio.file.Path.of("target/groq-request-profile.json"),transport.request(model,"{\"request\":\"Cho biết mức pin của máy thử nghiệm.\"}","[]").toPrettyString());
            assertEquals(model,request.path("model").asText());assertTrue(request.at("/response_format/json_schema/strict").asBoolean());
            assertStrict(request.at("/response_format/json_schema/schema"));assertFalse(request.has("tools"));assertFalse(request.has("models"));
            assertEquals(model.startsWith("qwen/")?"none":"low",request.path("reasoning_effort").asText());
        }
        assertThrows(AiProvider.Failure.class,()->transport.request("whisper-large-v3-turbo","{}","[]"));
        assertThrows(AiProvider.Failure.class,()->transport.request("unapproved/model","{}","[]"));
    }
    void assertStrict(JsonNode node){
        if(node.has("properties")){
            assertFalse(node.path("additionalProperties").asBoolean(true));var required=new HashSet<String>();node.path("required").forEach(n->required.add(n.asText()));
            var names=new HashSet<String>();node.path("properties").fieldNames().forEachRemaining(names::add);assertEquals(names,required);node.path("properties").forEach(this::assertStrict);
        }
        if(node.has("items"))assertStrict(node.path("items"));
    }
    @Test void optionalNullsAreOmittedButUnknownNullFieldsStillReachTheValidator() throws Exception {
        String chat="{\"version\":3,\"requestType\":\"CHAT\",\"message\":\"Xin chào\",\"steps\":[],\"goal\":null,\"continueAfterTools\":null}";
        var reply=transport(f.http(200,response(chat))).call(primary,"{}","[]",Duration.ofSeconds(1));
        var unknown=json.readTree(chat);((com.fasterxml.jackson.databind.node.ObjectNode)unknown).putNull("unknown");
        var cleaned=schemas.omitOptionalNulls(unknown,schemas.create("[]"));assertTrue(cleaned.has("unknown"));
        var mandatory=json.readTree("{\"version\":null}");assertTrue(schemas.omitOptionalNulls(mandatory,schemas.create("[]")).has("version"));
    }
    @Test void wrongModelTruncationAndForeignToolArgumentsAreRejected() throws Exception {
        assertEquals("MODEL_IDENTITY",assertThrows(AiProvider.Failure.class,()->transport(f.http(200,f.response(f.plan,"stop"))).call(primary,"{}","[]",Duration.ofSeconds(1))).diagnostic());
        assertEquals("PROVIDER_RESPONSE_TRUNCATED",assertThrows(AiProvider.Failure.class,()->transport(f.http(200,response(f.plan).replace("\"stop\"","\"length\""))).call(primary,"{}","[]",Duration.ofSeconds(1))).code());
        String foreign=f.plan.replace("\"arguments\":{}","\"arguments\":{\"path\":\"synthetic\"}");
        var reply=transport(f.http(200,response(foreign))).call(primary,"{}","[]",Duration.ofSeconds(1));
    }
    @Test void sensitiveContextAndTimeoutNeverSendOrRetry() throws Exception {
        var http=mock(HttpClient.class);assertThrows(AiProvider.Failure.class,()->transport(http).call(primary,"Bearer synthetic_credential_value","[]",Duration.ofSeconds(1)));verifyNoInteractions(http);
        CompletableFuture<HttpResponse<byte[]>> pending=new CompletableFuture<>();doReturn(pending).when(http).sendAsync(any(),any(HttpResponse.BodyHandler.class));
        assertEquals("PROVIDER_TIMEOUT",assertThrows(AiProvider.Failure.class,()->transport(http).call(primary,"{}","[]",Duration.ofMillis(20))).code());assertTrue(pending.isCancelled());
    }
    @Test void errorsPermitOnlyBoundedAvailabilityFallback() {
        var headers=HttpHeaders.of(Map.of("retry-after",List.of("999999")),(a,b)->true);var now=Instant.now();
        for(int status:List.of(400,401,402,403,413))assertFalse(GroqTransport.fault(status,headers,now).fallback);
        for(int status:List.of(404,429,502,503))assertTrue(GroqTransport.fault(status,headers,now).fallback);
        assertEquals(now.plusSeconds(86400),GroqTransport.fault(429,headers,now).retryAt);
    }
    @Test void quotaHeadersAreReportedWithTheirActualTimeWindows() throws Exception {
        var response=mock(HttpResponse.class);when(response.statusCode()).thenReturn(200);when(response.body()).thenReturn(response(f.plan).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("x-ratelimit-remaining-requests",List.of("40"),"x-ratelimit-remaining-tokens",List.of("100"),"x-ratelimit-reset-tokens",List.of("9.5s")),(a,b)->true));
        var http=mock(HttpClient.class);doReturn(CompletableFuture.completedFuture(response)).when(http).sendAsync(any(),any(HttpResponse.BodyHandler.class));
        var t=transport(http);t.call(primary,"{}","[]",Duration.ofSeconds(1));assertEquals(40,t.limits().get(primary).remainingRequests());assertEquals(100,t.limits().get(primary).remainingTokens());assertEquals("9.5s",t.limits().get(primary).resetTokens());
    }
    @Test void preferencesRequireAcknowledgementAndKeepASROutOfThePlanner() {
        assertThrows(Exception.class,()->GroqPreferences.validate(new GroqPreferences.Config(true,false,true,List.of(primary))));
        assertThrows(Exception.class,()->GroqPreferences.validate(new GroqPreferences.Config(true,true,true,List.of(primary,primary))));
        assertThrows(Exception.class,()->GroqPreferences.validate(new GroqPreferences.Config(true,true,true,List.of("whisper-large-v3-turbo"))));
        assertFalse(settings.toString().contains(settings.apiKey()));assertTrue(ChatText.containsCredential("gsk_"+"f".repeat(30)));
    }
    @Test void fallbackHonorsSnapshotAndRechecksConsentForEveryRecipient() throws Exception {
        var prefs=mock(GroqPreferences.class);when(prefs.get()).thenReturn(new GroqPreferences.Config(true,true,true,GroqPreferences.MODELS));
        var transport=mock(GroqTransport.class);var consents=mock(CloudConsents.class);var turn=UUID.randomUUID();
        when(transport.call(eq(primary),anyString(),anyString(),any())).thenThrow(new GroqTransport.Fault("PROVIDER_RATE_LIMIT",Instant.now().plusSeconds(60),true));
        var reply=new AiProvider.Reply(f.plan,null,null,"stop");when(transport.call(eq(secondary),anyString(),anyString(),any())).thenReturn(reply);
        var router=new GroqModelRouter(settings,prefs,transport,consents);
        assertEquals(secondary,router.interpret(turn,new GroqPreferences.Scope(List.of(primary,secondary)),"{}","[]").model());
        verify(consents,times(3)).requireValid(turn);verify(transport,never()).call(eq(GroqPreferences.MODELS.get(2)),anyString(),anyString(),any());assertEquals(1,router.states().size());
    }
    @Test void authRefusalInvalidPlanAndRevocationNeverTriggerAnotherModel() throws Exception {
        for(String code:List.of("PROVIDER_AUTH","PROVIDER_CONTENT_FILTER","PROVIDER_RESPONSE_INVALID")){
            var prefs=mock(GroqPreferences.class);when(prefs.get()).thenReturn(new GroqPreferences.Config(true,true,true,GroqPreferences.MODELS));
            var t=mock(GroqTransport.class);when(t.call(eq(primary),anyString(),anyString(),any())).thenThrow(new AiProvider.Failure(code));
            var router=new GroqModelRouter(settings,prefs,t,mock(CloudConsents.class));
            assertEquals(code,assertThrows(AiProvider.Failure.class,()->router.interpret(UUID.randomUUID(),new GroqPreferences.Scope(List.of(primary,secondary)),"{}","[]")).code());
            verify(t,never()).call(eq(secondary),anyString(),anyString(),any());
        }
        var prefs=mock(GroqPreferences.class);when(prefs.get()).thenReturn(new GroqPreferences.Config(true,true,true,GroqPreferences.MODELS));var t=mock(GroqTransport.class);var c=mock(CloudConsents.class);
        when(t.call(eq(primary),anyString(),anyString(),any())).thenThrow(new GroqTransport.Fault("PROVIDER_RATE_LIMIT",Instant.now().plusSeconds(60),true));
        doNothing().doThrow(new AiProvider.Failure("CLOUD_CONSENT_REVOKED")).when(c).requireValid(any());
        assertThrows(AiProvider.Failure.class,()->new GroqModelRouter(settings,prefs,t,c).interpret(UUID.randomUUID(),new GroqPreferences.Scope(List.of(primary,secondary)),"{}","[]"));verify(t,never()).call(eq(secondary),anyString(),anyString(),any());
    }
    @Test void disabledFallbackDoesNotExpandTheSavedTurnScope() throws Exception {
        var prefs=mock(GroqPreferences.class);when(prefs.get()).thenReturn(new GroqPreferences.Config(true,true,false,GroqPreferences.MODELS));var t=mock(GroqTransport.class);
        when(t.call(eq(primary),anyString(),anyString(),any())).thenThrow(new GroqTransport.Fault("PROVIDER_RATE_LIMIT",Instant.now().plusSeconds(60),true));
        assertThrows(AiProvider.Failure.class,()->new GroqModelRouter(settings,prefs,t,mock(CloudConsents.class)).interpret(UUID.randomUUID(),new GroqPreferences.Scope(List.of(primary,secondary)),"{}","[]"));verify(t,never()).call(eq(secondary),anyString(),anyString(),any());
    }

    @Test void strictGrammarPreservesTheMuteArgumentFromTheCatalog() throws Exception {
        var catalogEntries=json.createArrayNode();
        for(String name:List.of("set_system_mute","browser_open_in")){
            var entry=catalogEntries.addObject().put("tool",name);
            entry.set("args",NativeToolSchema.function(name).at("/function/parameters"));
        }
        String catalog=catalogEntries.toString();
        var tools=json.readTree(catalog);var mute=java.util.stream.StreamSupport.stream(tools.spliterator(),false).filter(t->t.path("tool").asText().equals("set_system_mute")).findFirst().orElseThrow();
        assertTrue(mute.at("/args/properties").has("mode"));
        assertTrue(schemas.create(catalog).at("/properties/steps/items/properties/arguments/properties").has("mode"));
        var browser=java.util.stream.StreamSupport.stream(tools.spliterator(),false).filter(t->t.path("tool").asText().equals("browser_open_in")).findFirst().orElseThrow();
        assertFalse(browser.at("/args/properties").has("mode"));
    }

    @Test void providerSchemaGenerationFailureIsNotReportedAsAnInvalidClientRequest() {
        String body="{\"error\":{\"code\":\"json_validate_failed\",\"message\":\"synthetic generation failed\"}}";
        var error=assertThrows(AiProvider.Failure.class,()->transport(f.http(400,body)).call(primary,"{}","[]",Duration.ofSeconds(1)));
        assertEquals("PROVIDER_RESPONSE_INVALID",error.code());assertEquals("JSON_SCHEMA_VALIDATION",error.diagnostic());
    }
}
