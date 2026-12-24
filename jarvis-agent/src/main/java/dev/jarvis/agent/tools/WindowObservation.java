package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.awt.Rectangle;
import java.time.Instant;

/** Native evidence valid only during one approved inspection. Never returned in the tool receipt. */
record WindowObservation(long hwnd, int pid, Instant started, Bounds client, VisionMapping.Display display) {
    WindowObservation(long hwnd, int pid, Instant started, Bounds client) {
        this(hwnd, pid, started, client, null);
    }

    interface Coordinates extends StdCallLibrary {
        Coordinates INSTANCE = Native.load("user32", Coordinates.class, W32APIOptions.DEFAULT_OPTIONS);
        int GetDpiForWindow(HWND window);
        boolean ClientToScreen(HWND window, POINT point);
    }

    static WindowObservation read(WindowInfo window) {
        var api = User32.INSTANCE;
        var handle = new HWND(Pointer.createConstant(window.hwnd()));
        var pid = new IntByReference();
        var rect = new RECT();
        var origin = new POINT();
        if (!api.IsWindowVisible(handle) || WindowLayout.UserLayout.INSTANCE.IsIconic(handle)
                || api.GetWindowThreadProcessId(handle, pid) == 0 || pid.getValue() != window.pid()
                || !api.GetClientRect(handle, rect) || rect.right <= 0 || rect.bottom <= 0
                || !Coordinates.INSTANCE.ClientToScreen(handle, origin)) throw unavailable();
        Instant started = ProcessHandle.of(window.pid()).flatMap(p -> p.info().startInstant())
                .orElseThrow(WindowObservation::unavailable);
        var client = new Rectangle(origin.x, origin.y, rect.right, rect.bottom);
        // Include owned popups and tool windows, even though they are never candidates.
        var previous = new DWORD(WinUser.GW_HWNDPREV);
        var above = api.GetWindow(handle, previous);
        for (int count = 0; above != null; count++, above = api.GetWindow(above, previous)) {
            if (count >= 512) throw unavailable();
            if (api.IsWindowVisible(above) && !WindowLayout.UserLayout.INSTANCE.IsIconic(above)
                    && (!api.GetWindowRect(above, rect) || client.intersects(rect.toRectangle()))) throw unavailable();
        }
        var monitor = api.MonitorFromWindow(handle, 0);
        var info = new WinUser.MONITORINFO();
        int dpi = Coordinates.INSTANCE.GetDpiForWindow(handle);
        if (monitor == null || dpi <= 0 || !api.GetMonitorInfo(monitor, info).booleanValue()) throw unavailable();
        var display = new VisionMapping.Display(Long.toHexString(Pointer.nativeValue(monitor.getPointer())),
                Bounds.of(info.rcMonitor), dpi);
        var bounds = new Bounds(client.x, client.y, client.width, client.height);
        if (!VisionMapping.contains(display.screen(), bounds)) throw unavailable();
        return new WindowObservation(window.hwnd(), window.pid(), started, bounds, display);
    }

    private static ToolFailure unavailable() {
        return new ToolFailure(Error.WINDOW_NOT_FOUND);
    }
}
