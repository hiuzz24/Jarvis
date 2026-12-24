package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopControlPolicyTest {
    @Test
    void desktopControlsCannotReceiveAutomaticApprovalOrTrustedScopes() {
        var scope = AgentProtocol.mapper().createObjectNode();
        for (String code : ToolCatalog.DESKTOP_CONTROLS) {
            assertFalse(AiAutoApproval.allows(code, null), code);
            assertFalse(AutomaticScope.valid(code, scope), code);
            assertFalse(AutomaticScope.matches(code, scope, scope), code);
            assertFalse(ToolCatalog.WINDOW_TOOLS.contains(code), code);
        }
    }
}
