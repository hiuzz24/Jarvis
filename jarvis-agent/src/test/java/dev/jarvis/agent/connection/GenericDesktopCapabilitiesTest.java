package dev.jarvis.agent.connection;
import dev.jarvis.shared.protocol.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GenericDesktopCapabilitiesTest {
 @Test void handshakeAdvertisesOnlyGenericComputerActionsAndExistingSessionChannels(){
  var expected=new HashSet<>(DesktopInteractionPolicy.TOOLS);
  expected.add(VoiceProtocol.CAPABILITY);expected.add(VoiceAudio.CAPABILITY);expected.add(ToolProtocol.TASK_SCOPE_CAPABILITY);
  assertEquals(expected,new HashSet<>(AgentConnection.desktopCapabilities("Windows")));
  assertTrue(AgentConnection.desktopCapabilities("Linux").isEmpty());
  assertFalse(AgentConnection.desktopCapabilities("Windows").contains("open_application"));
  assertFalse(AgentConnection.desktopCapabilities("Windows").contains("browser_click"));
  assertEquals(AgentConnection.desktopCapabilities("Windows"),AgentConnection.desktopCapabilities("Windows"));
 }
}
