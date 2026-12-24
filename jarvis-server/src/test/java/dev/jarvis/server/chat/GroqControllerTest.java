package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.RowMapper;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class GroqControllerTest {
 @Test void settingsExposeOnlyPublicConfigurationAndSerializableQuotaSnapshots() throws Exception {
  var preferences=mock(GroqPreferences.class);var router=mock(GroqModelRouter.class);var transport=mock(GroqTransport.class);
  when(preferences.get()).thenReturn(new GroqPreferences.Config(false,false,true,GroqPreferences.MODELS));when(router.states()).thenReturn(List.of(new GroqModelRouter.State(GroqPreferences.MODELS.getFirst(),"PROVIDER_RATE_LIMIT",Instant.now().plusSeconds(60))));
  when(transport.limits()).thenReturn(Map.of(GroqPreferences.MODELS.getFirst(),new GroqTransport.Limits(0,123,"1h","1m",Instant.now())));
  String key="fixture_groq_credential_not_real";var controller=new GroqController(preferences,new GroqSettings(key,5,4096),router,transport);
  var view=controller.get(new UsernamePasswordAuthenticationToken("fixture-owner","fixture"));
  String serialized=Jackson2ObjectMapperBuilder.json().build().writeValueAsString(view);assertFalse(serialized.contains(key));assertFalse(serialized.contains("apiKey"));assertTrue(serialized.contains("remainingRequests"));assertTrue(serialized.contains("observedAt"));
 }
 @Test void unauthenticatedSettingsRequestsCannotReadOrWriteConfiguration() {
  var preferences=mock(GroqPreferences.class);var controller=new GroqController(preferences,new GroqSettings("",5,4096),mock(GroqModelRouter.class),mock(GroqTransport.class));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.get(null));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.save(null,new GroqPreferences.Config(false,false,true,GroqPreferences.MODELS)));verifyNoInteractions(preferences);
 }
 @Test void retiredConsentCannotAuthorizeDeepSeekOrGroqSpeech() {
  var owner=UUID.randomUUID();var jdbc=mock(JdbcClient.class,RETURNS_DEEP_STUBS);var consents=new CloudConsents(jdbc);
  assertEquals(CloudConsents.Mode.ASK,consents.get(owner,"deepseek").mode());
  for(var id:List.of("qwen","gemini","openrouter","groq")) assertThrows(org.springframework.web.server.ResponseStatusException.class,()->consents.get(owner,id));
  assertEquals(Set.of("deepseek"),consents.list(owner).stream().map(CloudConsents.View::provider).collect(java.util.stream.Collectors.toSet()));
 }
}
