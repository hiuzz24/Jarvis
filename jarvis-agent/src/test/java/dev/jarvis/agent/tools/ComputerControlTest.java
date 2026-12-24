package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ComputerControlTest {
    @Test void rejectsForeignAppsAndUnapprovedActionsBeforeStartingAutomation() {
        for (var name : java.util.List.of("brave","msedge","powershell","cmd","chrome","nexa","NotepadHelper"))
            assertFalse(ComputerControl.acceptsApp(name));
        assertTrue(ComputerControl.matches("WINWORD","Word"));
        assertFalse(ComputerControl.matches("explorer","Explorer"));
        assertFalse(ComputerControl.matches("notepad","Word"));
        var window = new BrowserWindowActivator.WindowInfo(1,2,true,false,false,false,"Notepad.exe");
        assertThrows(ToolFailure.class, () -> ComputerControl.apply(window,"type",()->fail("unexpected")));
        assertThrows(SecurityException.class, () -> ComputerControl.apply(window,"scroll_up",()->{throw new SecurityException();}));
    }
}
