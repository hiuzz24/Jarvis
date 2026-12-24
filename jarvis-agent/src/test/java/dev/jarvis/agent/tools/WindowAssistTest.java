package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class WindowAssistTest {
    @Test void acceptsOnlyNamedWindowsAndFixedCommands() {
        for (var action:java.util.List.of("inspect","focus_editor")) {
            assertTrue(ToolCatalog.valid("window_assist",Map.of("action",action,"query","Notepad")));
            assertFalse(ToolCatalog.valid("window_assist",Map.of("action",action,"query","Brave")));
            assertFalse(ToolCatalog.valid("window_assist",Map.of("action",action,"query","Word","text","test")));
        }
        assertFalse(ToolCatalog.valid("window_assist",Map.of("action","click","query","Word")));
        assertTrue(ToolCatalog.interactiveOnly("window_assist"));
    }

    @Test void surfaceIsReadOnlyAndExact() {
        for (String browser : java.util.List.of("Brave.EXE", "C:/Apps/Chrome.exe", "msEDGE.exe", "FireFox.EXE"))
            assertTrue(ComputerControl.requiresTab(browser));
        assertFalse(ComputerControl.requiresTab("notepad.exe"));
        assertTrue(ComputerControl.surface("msedge","Edge"));
        assertFalse(ComputerControl.surface("msedgehelper","Edge"));
        assertFalse(ComputerControl.surface("cmd","Explorer"));
        assertFalse(ComputerControl.surface("firefox","Chrome"));
        for(String app:java.util.List.of("Brave","Chrome","Edge","Firefox","Explorer","Calculator")){
            assertTrue(ToolCatalog.valid("window_assist",Map.of("action","inspect_surface","query",app)));
            assertFalse(ToolCatalog.valid("window_assist",Map.of("action","focus_editor","query",app)));
        }
        assertFalse(ToolCatalog.valid("window_assist",Map.of("action","inspect_surface","query","Word")));
    }

    @Test void rejectsPrivateOrInconsistentReceipts() {
        var result=ComputerControl.summary("4,2,1,3,1","focus_editor");
        assertTrue(ToolCatalog.validOutput("window_assist",result));
        assertFalse(ToolCatalog.validOutput("window_assist",result.deepCopy().put("documents",2)));
        assertFalse(ToolCatalog.validOutput("window_assist",result.deepCopy().put("name","title")));
        for (var raw:java.util.List.of("4,2,1,3,0","4,2,2,3,1","4,2,1,3,1,text","not a receipt"))
            assertThrows(ToolFailure.class,()->ComputerControl.summary(raw,"focus_editor"));
    }
}
