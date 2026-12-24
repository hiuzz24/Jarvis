package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The real Agent hello (all tools + markers) must always be accepted; 1043 failed here with 36 > 32. */
class AgentHelloCapabilitiesTest {
    @Test
    void theAgentsOwnCapabilityListIsAcceptedWithRoomToGrow() {
        List<String> capabilities = ToolCatalog.capabilities();
        var hello = new AgentProtocol.Hello("0.0.1", "Windows", capabilities);
        assertEquals(capabilities.size(), hello.capabilities().size());
        assertTrue(capabilities.size() >= 36, "tools and markers: " + capabilities.size());
        assertTrue(capabilities.size() + 8 <= AgentProtocol.MAX_CAPABILITIES,
                "add headroom before the limit is reached: " + capabilities.size());
    }

    @Test
    void stillRejectsAbsurdOrMalformedHellos() {
        var tooMany = new ArrayList<String>();
        for (int i = 0; i <= AgentProtocol.MAX_CAPABILITIES; i++) tooMany.add("tool_" + i);
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", tooMany));
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", List.of("Bad Capability")));
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", List.of("x".repeat(33))));
    }
}
