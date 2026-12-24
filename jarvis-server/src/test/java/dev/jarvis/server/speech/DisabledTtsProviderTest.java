package dev.jarvis.server.speech;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import dev.jarvis.server.devices.AgentConnections;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class DisabledTtsProviderTest {
 @Test void noSpeechProviderOrVoiceConfigurationIsAdvertised() {
  var provider=new DisabledTtsProvider();assertFalse(provider.available());
  assertThrows(TtsProvider.Failure.class,()->provider.synthesize("synthetic text","disabled",1));
  var jdbc=mock(JdbcClient.class);var agents=mock(AgentConnections.class);var service=new SpeechService(jdbc,agents,provider);
  var catalog=service.catalog();assertEquals(false,catalog.get("configured"));assertEquals("none",catalog.get("model"));verifyNoInteractions(jdbc,agents);
 }
}
