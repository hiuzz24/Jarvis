package dev.jarvis.agent.tools;

import static org.junit.jupiter.api.Assertions.*;

import dev.jarvis.agent.tools.BrowserWindowActivator.NativeWindows;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

class BrowserWindowActivatorTest {
    private static final Path BRAVE_EXE = Path.of("C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe");

    @Test
    void selectTargetWindowFiltersByExactExePathVisibilityToolAndOwnerInZOrder() {
        List<WindowInfo> windows = List.of(
                new WindowInfo(10L, 100, true, false, false, false, "C:\\Users\\dev\\AppData\\Local\\Programs\\Microsoft VS Code\\Code.exe"),
                new WindowInfo(11L, 101, true, false, false, false, "C:\\Windows\\explorer.exe"),
                new WindowInfo(12L, 102, true, false, false, false, "C:\\Temp\\brave.exe"),
                new WindowInfo(13L, 103, false, false, false, false, BRAVE_EXE.toString()),
                new WindowInfo(14L, 104, true, true, false, false, BRAVE_EXE.toString()),
                new WindowInfo(15L, 105, true, false, true, false, BRAVE_EXE.toString()),
                new WindowInfo(16L, 106, true, false, false, false, "c:/program files/bravesoftware/brave-browser/application/BRAVE.EXE"),
                new WindowInfo(17L, 107, true, false, false, false, BRAVE_EXE.toString())
        );

        var selected = BrowserWindowActivator.selectTargetWindow(windows, BRAVE_EXE, 0L, Set.of());
        assertTrue(selected.isPresent());
        assertEquals(16L, selected.get().hwnd());
    }

    @Test
    void selectTargetWindowPrefersNewHandleAndLaunchedPidElseReusesTopmostMatching() {
        List<WindowInfo> windows = List.of(
                new WindowInfo(20L, 200, true, false, false, false, BRAVE_EXE.toString()),
                new WindowInfo(21L, 201, true, false, false, false, BRAVE_EXE.toString()),
                new WindowInfo(22L, 202, true, false, false, false, BRAVE_EXE.toString())
        );

        var byPidNew = BrowserWindowActivator.selectTargetWindow(windows, BRAVE_EXE, 202L, Set.of(20L, 21L));
        assertEquals(22L, byPidNew.orElseThrow().hwnd());

        var byNewHandle = BrowserWindowActivator.selectTargetWindow(windows, BRAVE_EXE, 999L, Set.of(20L, 22L));
        assertEquals(21L, byNewHandle.orElseThrow().hwnd());

        var reused = BrowserWindowActivator.selectTargetWindow(windows, BRAVE_EXE, 999L, Set.of(20L, 21L, 22L));
        assertEquals(20L, reused.orElseThrow().hwnd());
    }

    @Test
    void restoresMinimizedAttachesAndDetachesThreadInputAndActivatesWindow() {
        var fake = new FakeNativeWindows(
                List.of(new WindowInfo(30L, 300, true, false, false, true, BRAVE_EXE.toString())),
                99L,
                1);
        var activator = fastActivator(fake, () -> true, () -> true);

        boolean ok = activator.bringToFront(BRAVE_EXE, 300L, Set.of(), () -> true);
        assertTrue(ok);
        assertEquals(List.of(
                "showRestore:30",
                "allowSetForeground:300",
                "attach:1->500:true",
                "bringToTop:30",
                "setForeground:30",
                "attach:1->500:false"
        ), fake.calls);
        assertEquals(0, fake.flashed.size());
    }

    @Test
    void detachesThreadInputEvenWhenSetForegroundThrows() {
        var fake = new FakeNativeWindows(
                List.of(new WindowInfo(31L, 301, true, false, false, false, BRAVE_EXE.toString())),
                99L,
                0);
        fake.throwOnSetForeground = true;
        var activator = fastActivator(fake, () -> true, () -> true);

        boolean ok = activator.bringToFront(BRAVE_EXE, 301L, Set.of(), () -> true);
        assertFalse(ok);
        assertTrue(fake.calls.contains("attach:1->500:true"));
        assertTrue(fake.calls.contains("attach:1->500:false"));
    }

    @Test
    void usesAltPulseFallbackAndFlashesTaskbarWhenStillBlocked() {
        // Alt succeeds on second attempt -> returns true without flashing
        var altFake = new FakeNativeWindows(
                List.of(new WindowInfo(40L, 400, true, false, false, false, BRAVE_EXE.toString())),
                99L,
                2);
        assertTrue(fastActivator(altFake, () -> true, () -> true).bringToFront(BRAVE_EXE, 400L, Set.of(), () -> true));
        assertEquals(1, altFake.altPulses);
        assertTrue(altFake.flashed.isEmpty());

        // Never becomes foreground -> pulses Alt once, falls back to FlashWindowEx, returns false
        var flashFake = new FakeNativeWindows(
                List.of(new WindowInfo(41L, 401, true, false, false, false, BRAVE_EXE.toString())),
                99L,
                99);
        assertFalse(fastActivator(flashFake, () -> true, () -> true).bringToFront(BRAVE_EXE, 401L, Set.of(), () -> true));
        assertEquals(1, flashFake.altPulses);
        assertEquals(List.of(41L), flashFake.flashed);
    }

    @Test
    void respectsLockedScreenGuardKillSwitchAndFlagParser() {
        var lockedFake = new FakeNativeWindows(
                List.of(new WindowInfo(50L, 500, true, false, false, false, BRAVE_EXE.toString())),
                99L,
                1);
        assertFalse(fastActivator(lockedFake, () -> false, () -> true).bringToFront(BRAVE_EXE, 500L, Set.of(), () -> true));
        assertTrue(lockedFake.calls.isEmpty());
        assertEquals(0, lockedFake.listCount);

        var disabledFake = new FakeNativeWindows(
                List.of(new WindowInfo(51L, 501, true, false, false, false, BRAVE_EXE.toString())),
                99L,
                1);
        assertFalse(fastActivator(disabledFake, () -> true, () -> false).bringToFront(BRAVE_EXE, 501L, Set.of(), () -> true));
        assertTrue(disabledFake.calls.isEmpty());
        assertEquals(0, disabledFake.listCount);

        assertTrue(BrowserWindowActivator.parseEnabledFlag(null));
        assertTrue(BrowserWindowActivator.parseEnabledFlag(""));
        assertTrue(BrowserWindowActivator.parseEnabledFlag("true"));
        assertTrue(BrowserWindowActivator.parseEnabledFlag("1"));
        assertFalse(BrowserWindowActivator.parseEnabledFlag("false"));
        assertFalse(BrowserWindowActivator.parseEnabledFlag(" FALSE "));
        assertFalse(BrowserWindowActivator.parseEnabledFlag("0"));
        assertFalse(BrowserWindowActivator.parseEnabledFlag("no"));
        assertFalse(BrowserWindowActivator.parseEnabledFlag("off"));
    }

    private static BrowserWindowActivator fastActivator(
            NativeWindows fake,
            BooleanSupplier unlocked,
            BooleanSupplier enabled) {
        return new BrowserWindowActivator(fake, unlocked, enabled, 0L, 0L, 0L, 0L, pid -> false);
    }

    private static final class FakeNativeWindows implements NativeWindows {
        private final List<WindowInfo> windows;
        private final List<String> calls = new ArrayList<>();
        private final List<Long> flashed = new ArrayList<>();
        private final int foregroundOnSetAttempt;
        private long fgHwnd;
        private int setAttempts;
        private int altPulses;
        private int listCount;
        private boolean throwOnSetForeground;

        FakeNativeWindows(List<WindowInfo> windows, long initialFgHwnd, int foregroundOnSetAttempt) {
            this.windows = windows;
            this.fgHwnd = initialFgHwnd;
            this.foregroundOnSetAttempt = foregroundOnSetAttempt;
        }

        @Override
        public List<WindowInfo> listTopLevelWindows() {
            listCount++;
            return windows;
        }

        @Override
        public long foregroundWindow() {
            return fgHwnd;
        }

        @Override
        public int windowThreadId(long hwnd) {
            return 500;
        }

        @Override
        public int currentThreadId() {
            return 1;
        }

        @Override
        public void showRestore(long hwnd) {
            calls.add("showRestore:" + hwnd);
        }

        @Override
        public void allowSetForeground(int pid) {
            calls.add("allowSetForeground:" + pid);
        }

        @Override
        public boolean attachThreadInput(int attach, int attachTo, boolean attachFlag) {
            calls.add("attach:" + attach + "->" + attachTo + ":" + attachFlag);
            return true;
        }

        @Override
        public boolean setForegroundWindow(long hwnd) {
            calls.add("setForeground:" + hwnd);
            if (throwOnSetForeground) throw new IllegalStateException("simulated native failure");
            setAttempts++;
            if (setAttempts >= foregroundOnSetAttempt && foregroundOnSetAttempt > 0) {
                fgHwnd = hwnd;
            }
            return true;
        }

        @Override
        public void bringWindowToTop(long hwnd) {
            calls.add("bringToTop:" + hwnd);
        }

        @Override
        public void pulseAltKey() {
            altPulses++;
            calls.add("pulseAlt");
        }

        @Override
        public void flashWindowTray(long hwnd) {
            flashed.add(hwnd);
            calls.add("flash:" + hwnd);
        }
    }
}
