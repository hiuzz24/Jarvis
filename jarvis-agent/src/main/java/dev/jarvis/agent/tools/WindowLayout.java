package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinUser.HMONITOR;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class WindowLayout {
    private static final int MINIMIZE = 6, MAXIMIZE = 3, RESTORE = 9;
    private static final int NO_ZORDER = 0x0004, NO_ACTIVATE = 0x0010, ASYNC = 0x4000;

    private WindowLayout() {}

    interface UserLayout extends StdCallLibrary {
        UserLayout INSTANCE = Native.load("user32", UserLayout.class, W32APIOptions.DEFAULT_OPTIONS);
        boolean ShowWindowAsync(HWND hwnd, int command);
        boolean IsIconic(HWND hwnd);
        boolean IsZoomed(HWND hwnd);
    }

    record Bounds(int left, int top, int width, int height) {
        static Bounds of(RECT rect) {
            return new Bounds(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top);
        }
    }

    static boolean apply(WindowInfo window, String action, Runnable checkAccess) throws InterruptedException {
        HWND hwnd = new HWND(Pointer.createConstant(window.hwnd()));
        checkIdentity(hwnd, window, checkAccess);
        var state = UserLayout.INSTANCE;
        int show = switch (action) {
            case "minimize" -> MINIMIZE;
            case "maximize" -> MAXIMIZE;
            case "restore" -> RESTORE;
            default -> 0;
        };
        if (show != 0) {
            boolean already = hasState(state, hwnd, show);
            if (!already && !state.ShowWindowAsync(hwnd, show)) return false;
            return waitFor(hwnd, window, checkAccess, () -> hasState(state, hwnd, show));
        }
        var source = User32.INSTANCE.MonitorFromWindow(hwnd, 2); // MONITOR_DEFAULTTONEAREST
        var work = monitor(source);
        var destination = "move_monitor".equals(action) ? nextMonitor(monitors(), work) : null;
        if (state.IsIconic(hwnd) || state.IsZoomed(hwnd)) {
            checkIdentity(hwnd, window, checkAccess);
            if (!state.ShowWindowAsync(hwnd, RESTORE)
                    || !waitFor(hwnd, window, checkAccess, () -> hasState(state, hwnd, RESTORE))) return false;
        }
        var previous = new RECT();
        if (!User32.INSTANCE.GetWindowRect(hwnd, previous)) return false;
        Bounds target = destination == null ? placement(work, action) : transfer(work, Bounds.of(previous), destination);
        checkIdentity(hwnd, window, checkAccess);
        if (!User32.INSTANCE.SetWindowPos(hwnd, null, target.left(), target.top(), target.width(), target.height(),
                NO_ZORDER | NO_ACTIVATE | ASYNC)) return false;
        return waitFor(hwnd, window, checkAccess, () -> {
            var actual = new RECT();
            return User32.INSTANCE.GetWindowRect(hwnd, actual) && target.equals(Bounds.of(actual));
        });
    }

    private static boolean hasState(UserLayout state, HWND hwnd, int show) {
        return switch (show) {
            case MINIMIZE -> state.IsIconic(hwnd);
            case MAXIMIZE -> state.IsZoomed(hwnd);
            default -> !state.IsIconic(hwnd) && !state.IsZoomed(hwnd);
        };
    }

    private static boolean waitFor(HWND hwnd, WindowInfo window, Runnable checkAccess,
                                   java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 400_000_000L;
        do {
            checkIdentity(hwnd, window, checkAccess);
            if (condition.getAsBoolean()) return true;
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        return false;
    }

    private static void checkIdentity(HWND hwnd, WindowInfo window, Runnable checkAccess) {
        checkAccess.run();
        var pid = new IntByReference();
        if (User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid) == 0 || window.pid() != pid.getValue()) {
            throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        }
    }

    private static Bounds monitor(HMONITOR handle) {
        var info = new MONITORINFO();
        if (handle == null || !User32.INSTANCE.GetMonitorInfo(handle, info).booleanValue()) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
        return Bounds.of(info.rcWork);
    }

    private static List<Bounds> monitors() {
        var areas = new ArrayList<Bounds>();
        User32.INSTANCE.EnumDisplayMonitors(null, null, (handle, dc, rect, data) -> {
            var info = new MONITORINFO();
            if (User32.INSTANCE.GetMonitorInfo(handle, info).booleanValue()) {
                areas.add(Bounds.of(info.rcWork));
            }
            return 1;
        }, null);
        return areas;
    }

    private static Bounds nextMonitor(List<Bounds> areas, Bounds source) {
        var sorted = areas.stream().sorted(Comparator.comparingInt(Bounds::left).thenComparingInt(Bounds::top)).toList();
        int index = sorted.indexOf(source);
        if (sorted.size() < 2 || index < 0) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
        return sorted.get((index + 1) % sorted.size());
    }

    static Bounds transfer(List<Bounds> areas, Bounds source, Bounds previous) {
        return transfer(source, previous, nextMonitor(areas, source));
    }

    private static Bounds transfer(Bounds source, Bounds previous, Bounds destination) {
        int width = Math.min(previous.width(), destination.width());
        int height = Math.min(previous.height(), destination.height());
        int x = Math.clamp(previous.left() - source.left(), 0, destination.width() - width);
        int y = Math.clamp(previous.top() - source.top(), 0, destination.height() - height);
        return new Bounds(destination.left() + x, destination.top() + y, width, height);
    }

    static Bounds placement(Bounds work, String action) {
        int halfWidth = work.width() / 2, halfHeight = work.height() / 2;
        return switch (action) {
            case "snap_left" -> new Bounds(work.left(), work.top(), halfWidth, work.height());
            case "snap_right" -> new Bounds(work.left() + halfWidth, work.top(), work.width() - halfWidth, work.height());
            case "corner_top_left" -> new Bounds(work.left(), work.top(), halfWidth, halfHeight);
            case "corner_top_right" -> new Bounds(work.left() + halfWidth, work.top(), work.width() - halfWidth, halfHeight);
            case "corner_bottom_left" -> new Bounds(work.left(), work.top() + halfHeight, halfWidth, work.height() - halfHeight);
            case "corner_bottom_right" -> new Bounds(work.left() + halfWidth, work.top() + halfHeight,
                    work.width() - halfWidth, work.height() - halfHeight);
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        };
    }
}
