package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.agent.voice.WindowsDesktop;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Best-effort Win32 foreground activation for approved browser launches and navigations. */
final class BrowserWindowActivator {
    static final String PROPERTY_ENABLED = "jarvis.browser.foreground";
    static final String ENV_ENABLED = "JARVIS_BROWSER_FOREGROUND";
    private static final long POLL_TIMEOUT_MS = 2400L;
    private static final long POLL_INTERVAL_MS = 80L;
    private static final long RELAY_EXIT_GRACE_MS = 320L;
    private static final long VERIFY_WAIT_MS = 25L;

    static final BrowserWindowActivator INSTANCE = new BrowserWindowActivator(
            new Win32NativeWindows(),
            WindowsDesktop::unlocked,
            BrowserWindowActivator::isConfiguredEnabled,
            POLL_TIMEOUT_MS,
            POLL_INTERVAL_MS,
            RELAY_EXIT_GRACE_MS,
            VERIFY_WAIT_MS,
            pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));

    record WindowInfo(long hwnd, int pid, boolean visible, boolean toolWindow, boolean owned, boolean iconic,
                      String exePath, String title) {
        WindowInfo(long hwnd, int pid, boolean visible, boolean toolWindow, boolean owned, boolean iconic, String exePath) {
            this(hwnd, pid, visible, toolWindow, owned, iconic, exePath, "");
        }
    }

    interface NativeWindows {
        default boolean hung(long hwnd) { return false; }
        /** Posts WM_CLOSE (same as the X button); the app decides, e.g. it may ask to save. */
        default boolean closeWindow(long hwnd) { return false; }
        /** Sends one virtual media key (down+up). */
        default boolean mediaKey(int virtualKey) { return false; }
        default boolean lockWorkstation() { return false; }
        List<WindowInfo> listTopLevelWindows();
        /** Bound handles are revalidated directly; omission from one enumeration is not closure. */
        default Optional<WindowInfo> windowInfo(long hwnd){return listTopLevelWindows().stream().filter(w->w.hwnd()==hwnd).findFirst();}
        long foregroundWindow();
        int windowThreadId(long hwnd);
        int currentThreadId();
        void showRestore(long hwnd);
        void allowSetForeground(int pid);
        boolean attachThreadInput(int attach, int attachTo, boolean attachFlag);
        boolean setForegroundWindow(long hwnd);
        void bringWindowToTop(long hwnd);
        void pulseAltKey();
        void flashWindowTray(long hwnd);
    }

    @FunctionalInterface
    interface ProcessAliveCheck {
        boolean isAlive(long pid);
    }

    private final NativeWindows nativeWindows;
    private final BooleanSupplier unlockedSupplier;
    private final BooleanSupplier enabledSupplier;
    private final long pollTimeoutMs;
    private final long pollIntervalMs;
    private final long relayExitGraceMs;
    private final long verifyWaitMs;
    private final ProcessAliveCheck processAlive;

    BrowserWindowActivator(
            NativeWindows nativeWindows,
            BooleanSupplier unlockedSupplier,
            BooleanSupplier enabledSupplier,
            long pollTimeoutMs,
            long pollIntervalMs,
            long relayExitGraceMs,
            long verifyWaitMs,
            ProcessAliveCheck processAlive) {
        this.nativeWindows = nativeWindows;
        this.unlockedSupplier = unlockedSupplier;
        this.enabledSupplier = enabledSupplier;
        this.pollTimeoutMs = pollTimeoutMs;
        this.pollIntervalMs = pollIntervalMs;
        this.relayExitGraceMs = relayExitGraceMs;
        this.verifyWaitMs = verifyWaitMs;
        this.processAlive = processAlive;
    }

    static boolean isConfiguredEnabled() {
        String prop = System.getProperty(PROPERTY_ENABLED);
        if (prop != null && !prop.isBlank()) return parseEnabledFlag(prop);
        return parseEnabledFlag(System.getenv(ENV_ENABLED));
    }

    static boolean parseEnabledFlag(String raw) {
        if (raw == null || raw.isBlank()) return true;
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        return !("false".equals(normalized) || "0".equals(normalized) || "no".equals(normalized) || "off".equals(normalized));
    }

    Set<Long> snapshotHandles() {
        if (!enabledSupplier.getAsBoolean() || !unlockedSupplier.getAsBoolean()) return Set.of();
        try {
            var handles = new HashSet<Long>();
            for (WindowInfo win : nativeWindows.listTopLevelWindows()) {
                if (win.visible() && !win.toolWindow() && !win.owned()) handles.add(win.hwnd());
            }
            return Set.copyOf(handles);
        } catch (RuntimeException | LinkageError failed) {
            return Set.of();
        }
    }

    boolean bringToFront(Path executable, long launchedPid, Set<Long> beforeHandles, BooleanSupplier permit) {
        if (executable == null) return false;
        if (!enabledSupplier.getAsBoolean() || !unlockedSupplier.getAsBoolean()) return false;
        if (permit != null && !permit.getAsBoolean()) return false;
        Set<Long> baseline = beforeHandles == null ? Set.of() : beforeHandles;
        try {
            Optional<WindowInfo> target = findTargetWindow(executable, launchedPid, baseline, permit);
            if (target.isEmpty()) return false;
            return activate(target.get(), permit);
        } catch (RuntimeException | LinkageError failed) {
            System.err.println("JARVIS browser foreground skipped error=" + failed.getClass().getSimpleName());
            return false;
        }
    }

    private Optional<WindowInfo> findTargetWindow(
            Path executable,
            long launchedPid,
            Set<Long> baseline,
            BooleanSupplier permit) {
        long deadline = System.nanoTime() + Math.max(0L, pollTimeoutMs) * 1_000_000L;
        long started = System.nanoTime();
        Optional<WindowInfo> fallback = Optional.empty();
        while (true) {
            if (!unlockedSupplier.getAsBoolean() || (permit != null && !permit.getAsBoolean())) return Optional.empty();
            List<WindowInfo> windows = nativeWindows.listTopLevelWindows();
            Optional<WindowInfo> candidate = selectTargetWindow(windows, executable, launchedPid, baseline);
            if (candidate.isPresent()) {
                WindowInfo win = candidate.get();
                boolean isFreshOrExact = launchedPid <= 0
                        || win.pid() == launchedPid
                        || (!baseline.isEmpty() && !baseline.contains(win.hwnd()));
                if (isFreshOrExact) return candidate;
                fallback = candidate;
                long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
                if (elapsedMs >= relayExitGraceMs && !processAlive.isAlive(launchedPid)) {
                    return candidate;
                }
            } else if (launchedPid > 0) {
                long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
                if (elapsedMs >= relayExitGraceMs && !processAlive.isAlive(launchedPid)) {
                    return fallback;
                }
            }
            if (System.nanoTime() >= deadline) return candidate.isPresent() ? candidate : fallback;
            if (!sleepStep(pollIntervalMs)) return fallback;
        }
    }

    static Optional<WindowInfo> selectTargetWindow(
            List<WindowInfo> windows,
            Path targetExe,
            long launchedPid,
            Set<Long> beforeHandles) {
        if (windows == null || windows.isEmpty() || targetExe == null) return Optional.empty();
        Set<Long> baseline = beforeHandles == null ? Set.of() : beforeHandles;
        var eligible = new ArrayList<WindowInfo>();
        for (WindowInfo win : windows) {
            if (win == null || !win.visible() || win.toolWindow() || win.owned()) continue;
            if (!sameExecutable(win.exePath(), targetExe)) continue;
            eligible.add(win);
        }
        if (eligible.isEmpty()) return Optional.empty();
        if (launchedPid > 0) {
            for (WindowInfo win : eligible) {
                if (win.pid() == launchedPid && !baseline.contains(win.hwnd())) return Optional.of(win);
            }
        }
        if (!baseline.isEmpty()) {
            for (WindowInfo win : eligible) {
                if (!baseline.contains(win.hwnd())) return Optional.of(win);
            }
        }
        if (launchedPid > 0) {
            for (WindowInfo win : eligible) {
                if (win.pid() == launchedPid) return Optional.of(win);
            }
        }
        return Optional.of(eligible.getFirst());
    }

    static boolean sameExecutable(String windowExePath, Path targetExe) {
        if (windowExePath == null || windowExePath.isBlank() || targetExe == null) return false;
        String actual = normalizeExecutablePath(windowExePath);
        String expected = normalizeExecutablePath(targetExe.toAbsolutePath().normalize().toString());
        return !actual.isEmpty() && actual.equals(expected);
    }

    private static String normalizeExecutablePath(String raw) {
        String normalized = raw.strip().replace('/', '\\');
        if (normalized.startsWith("\\\\?\\")) normalized = normalized.substring(4);
        return normalized.toLowerCase(Locale.ROOT);
    }

    boolean activateBoundWindow(WindowInfo target, BooleanSupplier permit) {
        if (target == null || target.hwnd() == 0L) return false;
        if (!unlockedSupplier.getAsBoolean() || (permit != null && !permit.getAsBoolean())) return false;
        long hwnd = target.hwnd();
        boolean iconic = target.iconic();
        if (!iconic && nativeWindows instanceof Win32NativeWindows) {
            try {
                iconic = WindowLayout.UserLayout.INSTANCE.IsIconic(new WinDef.HWND(Pointer.createConstant(hwnd)));
            } catch (RuntimeException | LinkageError ignored) {
                // Keep target.iconic() value if query fails.
            }
        }
        if (iconic) {
            nativeWindows.showRestore(hwnd);
        }
        if (verifyForeground(hwnd, 1)) return true;

        nativeWindows.allowSetForeground(target.pid());
        attemptAttachedForeground(hwnd);
        if (verifyForeground(hwnd, 3)) return true;

        if (!unlockedSupplier.getAsBoolean() || (permit != null && !permit.getAsBoolean())) return false;
        nativeWindows.pulseAltKey();
        attemptAttachedForeground(hwnd);
        return verifyForeground(hwnd, 3);
    }

    boolean activate(WindowInfo target, BooleanSupplier permit) {
        if (!unlockedSupplier.getAsBoolean() || (permit != null && !permit.getAsBoolean())) return false;
        long hwnd = target.hwnd();
        if (target.iconic()) {
            nativeWindows.showRestore(hwnd);
        }
        if (verifyForeground(hwnd, 1)) return true;

        nativeWindows.allowSetForeground(target.pid());
        attemptAttachedForeground(hwnd);
        if (verifyForeground(hwnd, 3)) return true;

        if (!unlockedSupplier.getAsBoolean() || (permit != null && !permit.getAsBoolean())) return false;
        nativeWindows.pulseAltKey();
        attemptAttachedForeground(hwnd);
        if (verifyForeground(hwnd, 3)) return true;

        nativeWindows.flashWindowTray(hwnd);
        System.err.println("JARVIS browser foreground fallback=flash");
        return false;
    }

    private void attemptAttachedForeground(long hwnd) {
        long currentFg = nativeWindows.foregroundWindow();
        int fgTid = currentFg != 0 ? nativeWindows.windowThreadId(currentFg) : 0;
        int curTid = nativeWindows.currentThreadId();
        boolean attached = false;
        try {
            if (fgTid != 0 && fgTid != curTid) {
                attached = nativeWindows.attachThreadInput(curTid, fgTid, true);
            }
            nativeWindows.bringWindowToTop(hwnd);
            nativeWindows.setForegroundWindow(hwnd);
        } finally {
            if (attached) {
                nativeWindows.attachThreadInput(curTid, fgTid, false);
            }
        }
    }

    private boolean verifyForeground(long hwnd, int checks) {
        for (int i = 0; i < checks; i++) {
            if (nativeWindows.foregroundWindow() == hwnd) return true;
            if (i + 1 < checks && !sleepStep(verifyWaitMs)) return nativeWindows.foregroundWindow() == hwnd;
        }
        return false;
    }

    private static boolean sleepStep(long millis) {
        if (millis <= 0L) return true;
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    interface User32Ext extends StdCallLibrary {
        User32Ext INSTANCE = Native.load("user32", User32Ext.class, W32APIOptions.UNICODE_OPTIONS);
        boolean IsIconic(WinDef.HWND hWnd);
        boolean IsHungAppWindow(WinDef.HWND hwnd);
        boolean AllowSetForegroundWindow(int dwProcessId);
        void keybd_event(byte bVk, byte bScan, int dwFlags, BaseTSD.ULONG_PTR dwExtraInfo);
    }

    static final class Win32NativeWindows implements NativeWindows {
        private static final int WS_EX_TOOLWINDOW = 0x00000080;
        private static final int KEYEVENTF_KEYUP = 0x0002;
        private static final int KEYEVENTF_EXTENDEDKEY = 0x0001;
        private static final int ASFW_ANY = -1;

        @Override
        public List<WindowInfo> listTopLevelWindows() {
            var windows = new ArrayList<WindowInfo>();
            User32.INSTANCE.EnumWindows((hwnd, data) -> {
                var info=readWindowInfo(hwnd);if(info!=null)windows.add(info);
                return true;
            }, null);
            return withUnlisted(windows,readWindowInfo(User32.INSTANCE.GetForegroundWindow()),
                    readWindowInfo(WindowsUiaInspector.Win32WindowSource.activeTaskbar()));
        }

        /** While Start/Search is open, EnumWindows omits both that surface and the Taskbar; both stay reachable directly. */
        static List<WindowInfo> withUnlisted(List<WindowInfo> listed,WindowInfo... reachable){
            var all=new ArrayList<>(listed);
            for(var extra:reachable)if(extra!=null&&all.stream().noneMatch(w->w.hwnd()==extra.hwnd()))all.add(extra);
            return all;
        }

        @Override public Optional<WindowInfo> windowInfo(long hwnd){
            return hwnd==0?Optional.empty():Optional.ofNullable(readWindowInfo(toHwnd(hwnd)));
        }
        private static WindowInfo readWindowInfo(WinDef.HWND hwnd){
            if(hwnd==null||!User32.INSTANCE.IsWindow(hwnd))return null;
            long handle=Pointer.nativeValue(hwnd.getPointer());
            var root=User32.INSTANCE.GetAncestor(hwnd,WinUser.GA_ROOT);
            if(root==null||Pointer.nativeValue(root.getPointer())!=handle)return null;
            boolean visible=User32.INSTANCE.IsWindowVisible(hwnd);
            boolean toolWindow=(User32.INSTANCE.GetWindowLong(hwnd,WinUser.GWL_EXSTYLE)&WS_EX_TOOLWINDOW)!=0;
            var owner=User32.INSTANCE.GetWindow(hwnd,new WinDef.DWORD(WinUser.GW_OWNER));
            boolean owned=owner!=null&&Pointer.nativeValue(owner.getPointer())!=0;
            var pidRef=new IntByReference();if(User32.INSTANCE.GetWindowThreadProcessId(hwnd,pidRef)==0||pidRef.getValue()<=0)return null;
            int pid=pidRef.getValue();boolean iconic=visible&&!toolWindow&&!owned&&User32Ext.INSTANCE.IsIconic(hwnd);
            String path=visible?queryExePath(pid):"",title=visible?windowTitle(hwnd):"";
            var after=new IntByReference();if(!User32.INSTANCE.IsWindow(hwnd)||User32.INSTANCE.GetWindowThreadProcessId(hwnd,after)==0||after.getValue()!=pid)return null;
            return new WindowInfo(handle,pid,visible,toolWindow,owned,iconic,path,title);
        }

        private static String windowTitle(WinDef.HWND hwnd) {
            int length = Math.min(User32.INSTANCE.GetWindowTextLength(hwnd), 512);
            if (length <= 0) return "";
            char[] buffer = new char[length + 1];
            int read = User32.INSTANCE.GetWindowText(hwnd, buffer, buffer.length);
            return read <= 0 ? "" : new String(buffer, 0, read);
        }

        @Override
        public boolean closeWindow(long hwnd) {
            var result = new WinDef.DWORDByReference();
            // SMTO_ABORTIFHUNG returns instead of waiting on a frozen app; WM_CLOSE never force-kills.
            return User32.INSTANCE.SendMessageTimeout(toHwnd(hwnd), WinUser.WM_CLOSE, new WinDef.WPARAM(0),
                    new WinDef.LPARAM(0), WinUser.SMTO_ABORTIFHUNG, 2000, result) != null;
        }

        @Override
        public boolean mediaKey(int virtualKey) {
            try {
                User32Ext.INSTANCE.keybd_event((byte) virtualKey, (byte) 0, KEYEVENTF_EXTENDEDKEY, new BaseTSD.ULONG_PTR(0));
            } finally {
                User32Ext.INSTANCE.keybd_event((byte) virtualKey, (byte) 0, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP,
                        new BaseTSD.ULONG_PTR(0));
            }
            return true;
        }

        @Override
        public boolean lockWorkstation() {
            return User32.INSTANCE.LockWorkStation().booleanValue();
        }

        private static String queryExePath(int pid) {
            if (pid <= 0) return "";
            WinNT.HANDLE process = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid);
            if (process == null) return "";
            try {
                char[] buffer = new char[1024];
                IntByReference size = new IntByReference(buffer.length);
                if (Kernel32.INSTANCE.QueryFullProcessImageName(process, 0, buffer, size) && size.getValue() > 0) {
                    return new String(buffer, 0, size.getValue());
                }
                return "";
            } finally {
                Kernel32.INSTANCE.CloseHandle(process);
            }
        }

        @Override
        public boolean hung(long hwnd) {
            return User32Ext.INSTANCE.IsHungAppWindow(toHwnd(hwnd));
        }

        @Override
        public long foregroundWindow() {
            WinDef.HWND fg = User32.INSTANCE.GetForegroundWindow();
            return fg == null ? 0L : Pointer.nativeValue(fg.getPointer());
        }

        @Override
        public int windowThreadId(long hwnd) {
            return User32.INSTANCE.GetWindowThreadProcessId(toHwnd(hwnd), new IntByReference());
        }

        @Override
        public int currentThreadId() {
            return Kernel32.INSTANCE.GetCurrentThreadId();
        }

        @Override
        public void showRestore(long hwnd) {
            User32.INSTANCE.ShowWindow(toHwnd(hwnd), WinUser.SW_RESTORE);
        }

        @Override
        public void allowSetForeground(int pid) {
            int target = pid > 0 ? pid : ASFW_ANY;
            if (!User32Ext.INSTANCE.AllowSetForegroundWindow(target)) {
                User32Ext.INSTANCE.AllowSetForegroundWindow(ASFW_ANY);
            }
        }

        @Override
        public boolean attachThreadInput(int attach, int attachTo, boolean attachFlag) {
            return User32.INSTANCE.AttachThreadInput(new WinDef.DWORD(attach), new WinDef.DWORD(attachTo), attachFlag);
        }

        @Override
        public boolean setForegroundWindow(long hwnd) {
            return User32.INSTANCE.SetForegroundWindow(toHwnd(hwnd));
        }

        @Override
        public void bringWindowToTop(long hwnd) {
            User32.INSTANCE.BringWindowToTop(toHwnd(hwnd));
        }

        @Override
        public void pulseAltKey() {
            try {
                User32Ext.INSTANCE.keybd_event((byte) WinUser.VK_MENU, (byte) 0, 0, new BaseTSD.ULONG_PTR(0));
            } finally {
                User32Ext.INSTANCE.keybd_event((byte) WinUser.VK_MENU, (byte) 0, KEYEVENTF_KEYUP, new BaseTSD.ULONG_PTR(0));
            }
        }

        @Override
        public void flashWindowTray(long hwnd) {
            WinUser.FLASHWINFO info = new WinUser.FLASHWINFO();
            info.cbSize = info.size();
            info.hWnd = toHwnd(hwnd);
            info.dwFlags = WinUser.FLASHW_TRAY | WinUser.FLASHW_TIMERNOFG;
            info.uCount = 3;
            info.dwTimeout = 0;
            User32.INSTANCE.FlashWindowEx(info);
        }

        private static WinDef.HWND toHwnd(long hwnd) {
            return new WinDef.HWND(Pointer.createConstant(hwnd));
        }
    }
}
