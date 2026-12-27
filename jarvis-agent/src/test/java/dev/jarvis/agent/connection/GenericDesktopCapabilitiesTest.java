package dev.jarvis.agent.connection;
import dev.jarvis.shared.protocol.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GenericDesktopCapabilitiesTest {
 @Test void handshakeAdvertisesOnlyGenericComputerActionsAndExistingSessionChannels(){
  var expected=new HashSet<>(DesktopInteractionPolicy.TOOLS);
  expected.addAll(List.of(ApplicationProtocol.CAPABILITY,ApplicationProtocol.BROWSER_CAPABILITY,ToolCatalog.BROWSER_NAVIGATION,ToolCatalog.BROWSER_MODES));expected.add(VoiceProtocol.CAPABILITY);expected.add(VoiceAudio.CAPABILITY);expected.add(ToolProtocol.TASK_SCOPE_CAPABILITY);
  expected.add(ToolProtocol.WINDOW_SCOPE_CAPABILITY);
  assertEquals(expected,new HashSet<>(AgentConnection.desktopCapabilities("Windows")));
  assertTrue(AgentConnection.desktopCapabilities("Linux").isEmpty());
  assertFalse(AgentConnection.desktopCapabilities("Windows").contains("open_file"));
  assertFalse(AgentConnection.desktopCapabilities("Windows").contains("browser_click"));
  assertEquals(AgentConnection.desktopCapabilities("Windows"),AgentConnection.desktopCapabilities("Windows"));
 }
}
