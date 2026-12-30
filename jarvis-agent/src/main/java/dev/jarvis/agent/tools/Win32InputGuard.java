package dev.jarvis.agent.tools;

import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.LRESULT;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.HHOOK;
import com.sun.jna.platform.win32.WinUser.HOOKPROC;
import com.sun.jna.platform.win32.WinUser.KBDLLHOOKSTRUCT;
import com.sun.jna.platform.win32.WinUser.LowLevelKeyboardProc;
import com.sun.jna.platform.win32.WinUser.MSG;
import dev.jarvis.agent.tools.EmergencyStopArbiter.MouseKind;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Listen-only Win32 low-level keyboard (WH_KEYBOARD_LL) and mouse (WH_MOUSE_LL) guard for
 * double-Esc Emergency Stop and Owner intervention yield in DRIVE mode.
 * Never blocks, swallows, or modifies any OS event (always delegates immediately to CallNextHookEx).
 */
final class Win32InputGuard implements AutoCloseable {
    private static final int WM_KEYDOWN = 0x0100;
    private static final int WM_KEYUP = 0x0101;
    private static final int WM_SYSKEYDOWN = 0x0104;
    private static final int WM_SYSKEYUP = 0x0105;
    private static final int WM_MOUSEMOVE = 0x0200;
    private static final int WM_LBUTTONDOWN = 0x0201;
    private static final int WM_LBUTTONUP = 0x0202;
    private static final int WM_RBUTTONDOWN = 0x0204;
    private static final int WM_RBUTTONUP = 0x0205;
    private static final int WM_MBUTTONDOWN = 0x0207;
    private static final int WM_MBUTTONUP = 0x0208;
    private static final int WM_MOUSEWHEEL = 0x020A;
    private static final int WM_XBUTTONDOWN = 0x020B;
    private static final int WM_XBUTTONUP = 0x020C;
    private static final int WM_MOUSEHWHEEL = 0x020E;
    private static final int WM_QUIT = 0x0012;
    private static final int LLKHF_INJECTED = 0x00000010;
    private static final int LLMHF_INJECTED = 0x00000001;

    @Structure.FieldOrder({"pt", "mouseData", "flags", "time", "dwExtraInfo"})
    public static class MSLLHOOKSTRUCT extends Structure {
        public POINT pt;
        public int mouseData;
        public int flags;
        public int time;
        public BaseTSD.ULONG_PTR dwExtraInfo;
    }

    public interface LowLevelMouseProc extends HOOKPROC {
        LRESULT callback(int nCode, WPARAM wParam, MSLLHOOKSTRUCT info);
    }

    private final EmergencyStopArbiter arbiter;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Thread hookThread;
    private volatile int hookThreadId;
    private volatile HHOOK kbdHook;
    private volatile HHOOK mouseHook;
    // Keep strong references to JNA callbacks for the lifetime of the hooks.
    private volatile LowLevelKeyboardProc kbdProc;
    private volatile LowLevelMouseProc mouseProc;

    private final SdkEmission.Signals emissions;

    Win32InputGuard(EmergencyStopArbiter arbiter) {
        this(arbiter,null);
    }

    Win32InputGuard(EmergencyStopArbiter arbiter, SdkEmission.Signals emissions) {
        this.arbiter = arbiter;
        this.emissions = emissions;
    }

    static MouseKind mouseKind(int message) {
        return switch (message) {
            case WM_MOUSEMOVE -> MouseKind.MOVE;
            case WM_LBUTTONDOWN, WM_RBUTTONDOWN, WM_MBUTTONDOWN, WM_XBUTTONDOWN -> MouseKind.BUTTON_DOWN;
            case WM_LBUTTONUP, WM_RBUTTONUP, WM_MBUTTONUP, WM_XBUTTONUP -> MouseKind.BUTTON_UP;
            case WM_MOUSEWHEEL, WM_MOUSEHWHEEL -> MouseKind.WHEEL;
            default -> null;
        };
    }

    static java.awt.Point currentCursor() {
        POINT pt = new POINT();
        return User32.INSTANCE.GetCursorPos(pt) ? new java.awt.Point(pt.x,pt.y) : null;
    }

    boolean isActive() {
        return running.get() && kbdHook != null && mouseHook != null;
    }

    boolean start() {
        if (!running.compareAndSet(false, true)) return isActive();
        var ready = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            hookThreadId = Kernel32.INSTANCE.GetCurrentThreadId();
            kbdProc = (int nCode, WPARAM wParam, KBDLLHOOKSTRUCT info) -> {
                if (nCode >= 0 && info != null) {
                    int msg = wParam.intValue();
                    boolean down = (msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN);
                    boolean up = (msg == WM_KEYUP || msg == WM_SYSKEYUP);
                    if (down || up) {
                        long extra = info.dwExtraInfo == null ? 0L : info.dwExtraInfo.longValue();
                        boolean injected = (info.flags & LLKHF_INJECTED) != 0;
                        if (injected && emissions!=null && info.vkCode==0xe7) emissions.packet(down); // VK_PACKET
                        arbiter.onKeyEvent(info.vkCode, down, extra, injected, System.currentTimeMillis());
                    }
                }
                return User32.INSTANCE.CallNextHookEx(kbdHook, nCode, wParam,
                        new LPARAM(info == null ? 0L : Pointer.nativeValue(info.getPointer())));
            };
            mouseProc = (int nCode, WPARAM wParam, MSLLHOOKSTRUCT info) -> {
                if (nCode >= 0 && info != null) {
                    MouseKind kind = mouseKind(wParam.intValue());
                    if (kind != null) {
                        long extra = info.dwExtraInfo == null ? 0L : info.dwExtraInfo.longValue();
                        boolean injected = (info.flags & LLMHF_INJECTED) != 0;
                        int x = info.pt == null ? 0 : info.pt.x;
                        int y = info.pt == null ? 0 : info.pt.y;
                        if (injected && emissions!=null && (wParam.intValue()==WM_LBUTTONDOWN || wParam.intValue()==WM_LBUTTONUP))
                            emissions.left(wParam.intValue()==WM_LBUTTONDOWN);
                        arbiter.onMouseEvent(kind, x, y, extra, injected, System.currentTimeMillis(),
                                Integer.toUnsignedLong(info.time));
                    }
                }
                return User32.INSTANCE.CallNextHookEx(mouseHook, nCode, wParam,
                        new LPARAM(info == null ? 0L : Pointer.nativeValue(info.getPointer())));
            };

            var hMod = Kernel32.INSTANCE.GetModuleHandle(null);
            kbdHook = User32.INSTANCE.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, kbdProc, hMod, 0);
            mouseHook = User32.INSTANCE.SetWindowsHookEx(WinUser.WH_MOUSE_LL, mouseProc, hMod, 0);
            ready.countDown();
            if (kbdHook == null || mouseHook == null) {
                unhookAll();
                running.set(false);
                return;
            }
            try {
                MSG msg = new MSG();
                while (running.get() && User32.INSTANCE.GetMessage(msg, null, 0, 0) > 0) {
                    User32.INSTANCE.TranslateMessage(msg);
                    User32.INSTANCE.DispatchMessage(msg);
                }
            } finally {
                unhookAll();
                running.set(false);
            }
        }, "nexa-input-guard");
        t.setDaemon(true);
        hookThread = t;
        t.start();
        try {
            ready.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return isActive();
    }

    private void unhookAll() {
        HHOOK kh = kbdHook;
        kbdHook = null;
        if (kh != null) {
            User32.INSTANCE.UnhookWindowsHookEx(kh);
        }
        HHOOK mh = mouseHook;
        mouseHook = null;
        if (mh != null) {
            User32.INSTANCE.UnhookWindowsHookEx(mh);
        }
        kbdProc = null;
        mouseProc = null;
    }

    @Override
    public void close() {
        running.set(false);
        int tid = hookThreadId;
        if (tid != 0) {
            User32.INSTANCE.PostThreadMessage(tid, WM_QUIT, new WPARAM(0), new LPARAM(0));
        }
        Thread t = hookThread;
        if (t != null) {
            try {
                t.join(800);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        unhookAll();
    }
}
