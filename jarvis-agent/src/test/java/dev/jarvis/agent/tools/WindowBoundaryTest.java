package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WindowBoundaryTest {
    private static WindowsUiaInspector.WindowCandidate window(int pid, long started, long hwnd) {
        return new WindowsUiaInspector.WindowCandidate(hwnd, pid, started, "app.exe", "same title",
                true, false, false, false, false);
    }

    @Test void absentIsUnchangedButCorruptCannotQuietlyRemoveTheLimit() {
        assertNull(WindowBoundary.parse(null));
        for (String bad : new String[]{"", "unlimited", "4:5", "4:0:5", "4:5:0", "4:5:7:8", "0:5:9",
                "4:5:-1", "9999999999:1:1", "1:9999999999999999999:1", " 4:5:7"})
            assertThrows(IllegalArgumentException.class, () -> WindowBoundary.parse(bad));
    }

    @Test void matchRequiresRootProcessAndEpochEvenWhenTitlesAreIdentical() {
        var scope = WindowBoundary.parse("511:513:515");
        assertTrue(scope.contains(window(511, 513, 515)));
        assertFalse(scope.contains(window(512, 513, 515)));
        assertFalse(scope.contains(window(511, 517, 515)));
        assertFalse(scope.contains(window(511, 513, 518)));
        assertFalse(scope.contains(null));
    }

    @Test void neverTurnsAnUnscopedTaskIntoAPermit() {
        var scope = WindowBoundary.parse("1:2:3");
        for (String tool : new String[]{"uia_snapshot", "window_input_action", "window_vision_read", "screen_annotate"}) {
            assertFalse(scope.permits(false, tool));
            assertTrue(scope.permits(true, tool));
        }
        for (String tool : new String[]{"open_application", "browser_open_in", "list_open_windows", "other"})
            assertFalse(scope.permits(true, tool));
    }
}
