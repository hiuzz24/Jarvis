package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.*;
import dev.jarvis.server.tools.ToolRegistry;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PersonalTabTest {
    @Test void noUnboundOrArbitraryCommands() {
        assertTrue(ToolCatalog.interactiveOnly("personal_tab"));
        assertTrue(ToolCatalog.valid("personal_tab",Map.of("browser","edge","action","focus","query","Music")));
        for (var cmd : List.of(Map.of("browser","chrome","action","close"), Map.of("browser","firefox","action","pause"),
                Map.of("browser","brave","action","pause","query","abc"),Map.of("action","pause"),
                Map.of("browser","brave","action","click"),Map.of("browser","brave","action","resume","tabId","1")))
            assertFalse(ToolCatalog.valid("personal_tab",cmd));
        assertTrue(ToolCatalog.valid("media_control",Map.of("action","resume")));
        assertFalse(ToolCatalog.validOutput("personal_tab",AgentProtocol.mapper().createObjectNode()
                .put("action","pause").put("browser","brave").put("state","PRIVATE TEXT")));
    }
}
