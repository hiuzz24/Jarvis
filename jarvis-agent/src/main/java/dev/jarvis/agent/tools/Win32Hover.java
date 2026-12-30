package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import dev.jarvis.agent.voice.WindowsDesktop;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.agent.tools.HoverPointer.Motion;
import dev.jarvis.agent.tools.HoverPointer.Visibility;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.RevealTarget;

import java.awt.Point;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** No button, capture, activation, or SDK overlay commands on either motion path. */
final class Win32Hover implements HoverPointer.Port {
    private interface Mouse extends StdCallLibrary {
        Mouse API = Native.load("user32",Mouse.class);
        WinDef.HWND WindowFromPoint(WinDef.POINT.ByValue point);
        boolean ScreenToClient(WinDef.HWND window, WinDef.POINT point);
    }
    private final WindowsUiaInspector.WindowSource windows;
    private final WindowsUiaInspector.PowerShellUiaBackend reader = new WindowsUiaInspector.PowerShellUiaBackend();

    Win32Hover(WindowsUiaInspector.WindowSource windows) { this.windows = windows; }

    @Override public boolean clear(WindowCandidate target, Point point) {
        if (!WindowsDesktop.unlocked() || windows.foregroundHwnd() != target.hwnd()) return false;
        var live = windows.findWindow(target.hwnd()).orElse(null);
        return live != null && live.pid() == target.pid() && live.processStartEpochMs() == target.processStartEpochMs()
                && live.visible() && !live.elevated() && !live.iconic()
                && !PrivateSurfacePolicy.isPrivate(live.exePath(),live.title())
                && windows.windowAtPoint(point.x,point.y) == live.hwnd();
    }

    @Override public boolean released() {
        for (int vk : new int[]{1,2,4,5,6}) if ((User32.INSTANCE.GetAsyncKeyState(vk) & 0x8000) != 0) return false;
        return true;
    }

    @Override public Point cursor() { return Win32InputGuard.currentCursor(); }

    @Override public Visibility read(WindowCandidate target, Map<String,String> args, RevealTarget wanted,
                                     BooleanSupplier live) throws Exception {
        if (!live.getAsBoolean()) return Visibility.UNREADABLE;
        var view = reader.readSnapshot(target, live);
        return visibility(view,args,wanted);
    }

    static Visibility visibility(WindowsUiaInspector.SnapshotResult view, Map<String,String> args, RevealTarget wanted) {
        if (view == null || view.state() == WindowsUiaInspector.SnapshotState.STALE) return Visibility.UNREADABLE;
        if (view.state() == WindowsUiaInspector.SnapshotState.PRIVATE) return Visibility.PRIVATE;
        if (view.state() == WindowsUiaInspector.SnapshotState.ELEVATED) return Visibility.SECURE;
        if (view.state() != WindowsUiaInspector.SnapshotState.OK || DocumentSafety.denial(args,view.page()) != null
                || args.containsKey("expected_host_hash") && WindowsUiaInspector.domainRefusal(args,view) != null)
            return Visibility.UNREADABLE;
        boolean found = wanted.slider() ? view.sliders().stream().anyMatch(s -> wanted.matches(s.name()))
                : view.refs().stream().anyMatch(r -> "button".equals(r.kind()) && !r.noBounds() && wanted.matches(r.name()));
        if (found) return Visibility.VISIBLE;
        if (wanted.slider() ? view.sliders().size() >= 8 : view.truncated()) return Visibility.UNREADABLE;
        return Visibility.HIDDEN;
    }

    private static WinDef.HWND client(WindowCandidate window, Point point) {
        var at = new WinDef.POINT.ByValue();
        at.x = point.x;
        at.y = point.y;
        var hit = Mouse.API.WindowFromPoint(at);
        if (hit == null) return null;
        var root = User32.INSTANCE.GetAncestor(hit, WinUser.GA_ROOT);
        var pid = new IntByReference();
        if (root == null || Pointer.nativeValue(root.getPointer()) != window.hwnd()
                || User32.INSTANCE.GetWindowThreadProcessId(hit,pid) == 0 || pid.getValue() != window.pid()) return null;
        return hit;
    }

    private static Long coordinates(WinDef.HWND hit, Point point) {
        var local = new WinDef.POINT(point.x,point.y);
        var rect = new WinDef.RECT();
        if (!Mouse.API.ScreenToClient(hit,local) || !User32.INSTANCE.GetClientRect(hit,rect)
                || local.x < rect.left || local.y < rect.top || local.x >= rect.right || local.y >= rect.bottom
                || local.x > Short.MAX_VALUE || local.y > Short.MAX_VALUE) return null;
        return ((long)local.y << 16) | (local.x & 0xffffL);
    }

    @Override public Motion virtualMove(WindowCandidate window, Point point, BooleanSupplier live) {
        var hit = client(window,point);
        if (hit == null) return Motion.UNAVAILABLE;
        Long location = coordinates(hit,point);
        if (location == null || !hit.equals(client(window,point)) || !location.equals(coordinates(hit,point))
                || !live.getAsBoolean()) return Motion.UNAVAILABLE;
        // Send only WM_MOUSEMOVE with no button/modifier bits, synchronously and bounded.
        var result = User32.INSTANCE.SendMessageTimeout(hit,0x0200,new WinDef.WPARAM(0),
                new WinDef.LPARAM(location),WinUser.SMTO_ABORTIFHUNG | 1 | 0x20,100,new WinDef.DWORDByReference());
        return result != null && result.longValue() != 0 ? Motion.DELIVERED : Motion.UNCONFIRMED;
    }

    @Override public Motion systemMove(Point point, BooleanSupplier live) {
        return WindowInputController.Win32InputSender.moveOnly(point.x,point.y,live)
                ? Motion.DELIVERED : Motion.UNAVAILABLE;
    }
}
