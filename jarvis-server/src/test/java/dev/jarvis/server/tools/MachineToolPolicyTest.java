package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineToolPolicyTest {
    @Test void machineToolsRequireAnInteractiveDecision() {
        var empty = AgentProtocol.mapper().createObjectNode();
        for (String code : ToolCatalog.MACHINE_COMMANDS) {
            assertTrue(ToolCatalog.interactiveOnly(code));
            assertFalse(AiAutoApproval.allows(code, null));
            assertFalse(AutomaticScope.matches(code, empty, empty));
        }
    }
}
