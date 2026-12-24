package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OpenRouterQuotaTest {
    final ObjectMapper json=AgentProtocol.mapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final OpenRouterSettings settings=new OpenRouterSettings("fixture_openrouter_key_not_real",5,4096);
    final Instant now=Instant.parse("2026-12-10T00:00:00Z");
    final String id="meta/muse-ember-1.1:free";
    final List<OpenRouterPreferences.Model> models=List.of(new OpenRouterPreferences.Model(id,OpenRouterPreferences.Format.JSON_SCHEMA,true));
    byte[] bytes(String value){return value.getBytes(StandardCharsets.UTF_8);}
    OpenRouterQuota quota(HttpClient http,Clock clock){return new OpenRouterQuota(settings,json,http,clock);}
    @SuppressWarnings("unchecked") HttpResponse<byte[]> response(int status,String body) {
        var response=(HttpResponse<byte[]>)mock(HttpResponse.class);when(response.statusCode()).thenReturn(status);when(response.body()).thenReturn(bytes(body));return response;
    }
    void reply(HttpClient http,HttpResponse<byte[]> response) {
        when(http.sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenReturn(CompletableFuture.completedFuture(response));
    }
    @Test void parsesOnlyReportedSharedQuotaAndNeverLeaksKeyMetadata()throws Exception {
        var q=quota(mock(HttpClient.class),Clock.fixed(now,ZoneOffset.UTC));
        var s=q.parse(bytes("{\"data\":{\"label\":\"sensitive-label-fixture\",\"organization_id\":\"private-org-fixture\",\"free_model_daily_requests\":{\"limit\":50,\"used\":2,\"remaining\":48}}}"),now);
        assertEquals(50L,s.dailyLimit());assertEquals(2L,s.dailyUsed());assertEquals(48L,s.dailyRemaining());assertNull(s.errorCode());
        String text=json.writeValueAsString(s);assertFalse(text.contains("sensitive-label"));assertFalse(text.contains("private-org"));assertFalse(text.contains(settings.apiKey()));
    }
    @Test void absentQuotaIsUnknownNotZeroAndDoesNotInferLimitFromTier()throws Exception {
        var q=quota(mock(HttpClient.class),Clock.fixed(now,ZoneOffset.UTC));
        var missing=q.parse(bytes("{\"data\":{\"is_free_tier\":true,\"rate_limit\":{\"requests\":1000}}}"),now);
        assertNull(missing.dailyRemaining());assertNull(missing.dailyLimit());assertEquals("QUOTA_NOT_REPORTED",missing.errorCode());
        var zero=q.parse(bytes("{\"data\":{\"free_model_daily_requests\":{\"limit\":50,\"used\":50,\"remaining\":0}}}"),now);assertEquals(0L,zero.dailyRemaining());
        var derived=q.parse(bytes("{\"data\":{\"free_model_daily_requests\":{\"limit\":50,\"used\":2}}}"),now);assertEquals(48L,derived.dailyRemaining());
        var malformed=q.parse(bytes("{\"data\":{\"free_model_daily_requests\":{\"limit\":50,\"remaining\":100}}}"),now);assertEquals("QUOTA_RESPONSE_INVALID",malformed.errorCode());assertNull(malformed.dailyRemaining());
    }
    @Test void explicitRefreshUsesFixedGetCachesForThirtySecondsAndMarksSnapshotStale()throws Exception {
        var http=mock(HttpClient.class);var clock=mock(Clock.class);when(clock.instant()).thenReturn(now);var q=quota(http,clock);
        assertEquals("QUOTA_NOT_CHECKED",q.snapshot().errorCode());verifyNoInteractions(http);
        reply(http,response(200,"{\"data\":{\"free_model_daily_requests\":{\"limit\":50,\"used\":2,\"remaining\":48}}}"));
        assertEquals(48L,q.refresh().dailyRemaining());assertFalse(q.snapshot().stale());
        q.observe(id,new AiProvider.Usage(10,5),null);assertTrue(q.snapshot().stale());
        assertEquals(48L,q.refresh().dailyRemaining());
        verify(http,times(1)).sendAsync(argThat(request->request.method().equals("GET")&&request.uri().equals(OpenRouterQuota.ENDPOINT)),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
        when(clock.instant()).thenReturn(now.plusSeconds(31));
        reply(http,response(200,"{\"data\":{\"free_model_daily_requests\":{\"limit\":50,\"used\":3,\"remaining\":47}}}"));
        assertEquals(47L,q.refresh().dailyRemaining());assertFalse(q.snapshot().stale());
        verify(http,times(2)).sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
    }
    @Test void invalidCredentialNeverShowsFalseZeroBalanceAndMissingKeyMakesNoRequest() {
        var http=mock(HttpClient.class);reply(http,response(401,"{\"error\":\"private fixture text\"}"));
        var result=quota(http,Clock.fixed(now,ZoneOffset.UTC)).refresh();assertEquals("PROVIDER_AUTH",result.errorCode());assertNull(result.dailyRemaining());
        var none=mock(HttpClient.class);var q=new OpenRouterQuota(new OpenRouterSettings("",5,4096),json,none,Clock.fixed(now,ZoneOffset.UTC));
        assertEquals("PROVIDER_CONFIG_INVALID",q.refresh().errorCode());verifyNoInteractions(none);
    }
    @Test void observationsCountApiAttemptsAndKnownTokensWithoutPretendingTheyAreQuota() {
        var q=quota(mock(HttpClient.class),Clock.fixed(now,ZoneOffset.UTC));
        q.observe(id,new AiProvider.Usage(10,2),null);q.observe(id,null,"OPENROUTER_MODEL_RATE_LIMIT");q.observe(id,null,null);
        var m=q.models(models).getFirst();assertEquals(3,m.attempts());assertEquals(2,m.succeeded());assertEquals(1,m.failed());
        assertEquals(10,m.inputTokens());assertEquals(2,m.outputTokens());assertEquals(2,m.unreportedUsage());assertNull(m.quotaRemaining());
        assertNull(q.snapshot().dailyRemaining());
    }
    @Test void getSettingsHasNoOutboundRequestAndRefreshStillRequiresAuthenticatedOwner() {
        var prefs=mock(OpenRouterPreferences.class);var q=mock(OpenRouterQuota.class);var r=mock(OpenRouterModelRouter.class);
        when(prefs.get()).thenReturn(new OpenRouterPreferences.Config(false,false,true,models));
        var controller=new OpenRouterController(prefs,settings,r,q);var owner=mock(Authentication.class);
        controller.get(owner);verify(q,never()).refresh();controller.refresh(owner);verify(q).refresh();
        assertThrows(ResponseStatusException.class,()->controller.refresh(null));
    }
    @Test void interruptedQuotaReadCancelsFutureAndRestoresInterrupt()throws Exception {
        var http=mock(HttpClient.class);var pending=new CompletableFuture<HttpResponse<byte[]>>();var called=new CountDownLatch(1);
        when(http.sendAsync(any(HttpRequest.class),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenAnswer(call->{called.countDown();return pending;});
        var q=quota(http,Clock.fixed(now,ZoneOffset.UTC));var interrupted=new java.util.concurrent.atomic.AtomicBoolean();
        var thread=Thread.ofVirtual().start(()->{q.refresh();interrupted.set(Thread.currentThread().isInterrupted());});
        assertTrue(called.await(1,TimeUnit.SECONDS));thread.interrupt();thread.join(1000);
        assertFalse(thread.isAlive());assertTrue(pending.isCancelled());assertTrue(interrupted.get());assertEquals("QUOTA_REFRESH_INTERRUPTED",q.snapshot().errorCode());
    }
}
