package dev.jarvis.server.chat;

import java.util.Map;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopControlsPlanTest {
    @Test
    void patternActionsRequireNamedTargetAndInteractiveReview() {
        assertTrue(ToolCatalog.interactiveOnly("window_control"));
        for (String action : java.util.List.of("scroll_up","scroll_down","tab_previous","tab_next")) {
            assertTrue(ToolCatalog.valid("window_control", Map.of("action",action,"query","Notepad")));
            assertTrue(ToolCatalog.valid("window_control", Map.of("action",action,"query","Word")));
            assertFalse(ToolCatalog.valid("window_control", Map.of("action",action,"query","Brave")));
            assertFalse(ToolCatalog.valid("window_control", Map.of("action",action)));
            assertFalse(ToolCatalog.valid("window_control", Map.of("action",action,"query","Notepad","key","Enter")));
        }
    }

    @Test
    void boundsEachControlToItsOwnActionAndArguments() {
        assertTrue(ToolCatalog.valid("window_control", Map.of("action", "snap_left", "query", "Notepad")));
        assertFalse(ToolCatalog.valid("window_control", Map.of("action", "minimize_all", "query", "Notepad")));
        assertFalse(ToolCatalog.valid("window_control", Map.of("action", "close")));
        assertTrue(ToolCatalog.valid("audio_control", Map.of("action", "app_volume", "query", "brave", "percent", "45")));
        assertFalse(ToolCatalog.valid("audio_control", Map.of("action", "app_volume", "percent", "45")));
        assertFalse(ToolCatalog.valid("audio_control", Map.of("action", "list")));
        assertFalse(ToolCatalog.valid("audio_control", Map.of("action", "list_devices", "percent", "45")));
        assertTrue(ToolCatalog.valid("display_control", Map.of("action", "brightness", "delta", "-10")));
        assertFalse(ToolCatalog.valid("display_control", Map.of("action", "brightness", "delta", "0")));
        assertFalse(ToolCatalog.valid("display_control", Map.of("action", "open_settings", "url", "ms-settings:privacy")));
    }
}
