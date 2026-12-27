package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The real Agent hello (all tools + markers) must always be accepted; 1043 failed here with 36 > 32. */
class AgentHelloCapabilitiesTest {
    @Test void strictWindowScopeCannotDowngradeOnAnOlderConnection() throws Exception {
        var json = AgentProtocol.mapper();
        var start = "2026-12-27T01:00:00Z";
        var id = UUID.randomUUID();
        var ordinary = new ToolProtocol.Execute(id, "uia_snapshot", Map.of("app","reader"), start,
                new ToolProtocol.ExecutionTask(id,start));
        assertFalse(json.writeValueAsString(ordinary).contains("windowAnchor"));
        assertNull(AgentConnections.forCapabilities(ordinary,Set.of()).task());
        assertSame(ordinary,AgentConnections.forCapabilities(ordinary,Set.of(ToolProtocol.TASK_SCOPE_CAPABILITY)));
        for (String anchor : List.of(ToolProtocol.ACQUIRE_WINDOW,"win_1234567890abcdef")) {
            var command = new ToolProtocol.Execute(id,"uia_snapshot",ordinary.arguments(),start,
                    new ToolProtocol.ExecutionTask(id,start,anchor));
            assertNull(AgentConnections.forCapabilities(command,Set.of()));
            assertNull(AgentConnections.forCapabilities(command,Set.of(ToolProtocol.TASK_SCOPE_CAPABILITY)));
            assertNull(AgentConnections.forCapabilities(command,Set.of(ToolProtocol.WINDOW_SCOPE_CAPABILITY)));
            var sent = AgentConnections.forCapabilities(command,Set.of(
                    ToolProtocol.TASK_SCOPE_CAPABILITY,ToolProtocol.WINDOW_SCOPE_CAPABILITY));
            assertEquals(command,json.readValue(json.writeValueAsString(sent),AgentProtocol.Message.class));
        }
        assertThrows(IllegalArgumentException.class,()->new ToolProtocol.ExecutionTask(id,start,"arbitrary"));
    }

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
