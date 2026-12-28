package dev.jarvis.agent.tools;

import com.sun.jna.Pointer;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import java.awt.image.DataBufferInt;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** No activation, input, screenshot or capability. Only the most recent permitted point can be shown. */
final class NativePointerOverlay implements AutoCloseable {
    record Event(int x, int y, boolean held) {}
    private record Frame(Event event, long at, long pressedAt) {}
    private static final class Session {
        final BooleanSupplier permit;
        volatile Frame frame;
        Session(BooleanSupplier permit) { this.permit = permit; }
        boolean active() {
            try { return permit.getAsBoolean(); }
            catch (RuntimeException unavailable) { return false; }
        }
    }
    interface DisplayApi extends StdCallLibrary {
        DisplayApi INSTANCE = Native.load("user32", DisplayApi.class, W32APIOptions.DEFAULT_OPTIONS);
        Pointer SetThreadDpiAwarenessContext(Pointer context);
        boolean EnableWindow(HWND hwnd, boolean enabled);
    }
    interface DpiApi extends StdCallLibrary {
        DpiApi INSTANCE = Native.load("shcore", DpiApi.class, W32APIOptions.DEFAULT_OPTIONS);
        int GetDpiForMonitor(WinUser.HMONITOR monitor, int type, IntByReference x, IntByReference y);
    }
    private final AtomicLong painted = new AtomicLong(), published = new AtomicLong(), failures = new AtomicLong(),
            stage = new AtomicLong(), nativeError = new AtomicLong(), showAttempts = new AtomicLong();
    private volatile Session session;
    private volatile HWND window;
    private volatile boolean closed, presenting;
    private volatile Thread thread;
    private volatile Object trajectory = new Object();

    synchronized Consumer<Event> begin(BooleanSupplier allowed) {
        if (closed) return e -> {};
        var fresh = new Session(allowed);
        session = fresh;
        if (thread == null) thread = Thread.ofPlatform().daemon().name("nexa-pointer-feedback").start(this::run);
        return e -> {
            if (e == null || closed || session != fresh || !fresh.active()) return;
            long now = System.nanoTime();
            Frame previous = fresh.frame;
            fresh.frame = new Frame(e, now, e.held ? now : previous == null ? 0 : previous.pressedAt);
            published.incrementAndGet();
        };
    }

    void clear() {
        session = null;
        trajectory = new Object();
    }

    boolean hideAndAwait() {
        clear();
        long end = System.nanoTime() + 300_000_000L;
        while (System.nanoTime() < end) {
            HWND h = window;
            if (!presenting && (h == null || !User32.INSTANCE.IsWindowVisible(h))) return true;
            try { Thread.sleep(5); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    long hwnd() {
        HWND h = window;
        return h == null ? 0 : Pointer.nativeValue(h.getPointer());
    }

    Map<String, Long> diagnostics() {
        return Map.of("published", published.get(), "painted", painted.get(), "failures", failures.get(),
                "hwnd", hwnd(), "stage", stage.get(), "win32Error", nativeError.get(), "showAttempts", showAttempts.get());
    }

    private static PointerSprite.Display display(Event e) {
        var p = new POINT.ByValue();
        p.x = e.x;
        p.y = e.y;
        var monitor = User32.INSTANCE.MonitorFromPoint(p, 0);
        var info = new WinUser.MONITORINFO();
        if (monitor == null || !User32.INSTANCE.GetMonitorInfo(monitor, info).booleanValue()) return null;
        int dpi = 96;
        try {
            var x = new IntByReference();
            if (DpiApi.INSTANCE.GetDpiForMonitor(monitor, 0, x, new IntByReference()) == 0) dpi = x.getValue();
        } catch (LinkageError unavailable) { /* native pixels */ }
        RECT b = info.rcMonitor;
        return new PointerSprite.Display(b.left, b.top, b.right, b.bottom, dpi);
    }

    /** Reuse one top-down, premultiplied DIB. There is no desktop DC or screen copy. */
    private static final class Layer implements AutoCloseable {
        final HDC dc = GDI32.INSTANCE.CreateCompatibleDC(null);
        private HBITMAP bitmap;
        private HANDLE saved;
        private Pointer pixels;
        private PointerSprite.Artwork last;
        private int width, height;

        void allocate(int w, int h) {
            if (bitmap != null && w == width && h == height) return;
            release();
            var info = new WinGDI.BITMAPINFO();
            var header = info.bmiHeader;
            header.biSize = header.size();
            header.biWidth = w;
            header.biHeight = -h;
            header.biBitCount = 32;
            header.biPlanes = 1;
            var bits = new PointerByReference();
            if (dc == null) throw new IllegalStateException("POINTER_NO_DC");
            bitmap = GDI32.INSTANCE.CreateDIBSection(dc, info, 0, bits, null, 0);
            pixels = bits.getValue();
            if (bitmap == null || pixels == null) throw new IllegalStateException("POINTER_NO_BITMAP");
            saved = GDI32.INSTANCE.SelectObject(dc, bitmap);
            if (saved == null) throw new IllegalStateException("POINTER_NO_SURFACE");
            width = w;
            height = h;
        }

        boolean update(HWND h, PointerSprite.Layout layout, PointerSprite.Artwork art, int alpha) {
            allocate(layout.width(), layout.height());
            if (!art.equals(last)) {
                var image = PointerSprite.render(layout, art);
                int[] rgba = ((DataBufferInt)image.getRaster().getDataBuffer()).getData();
                pixels.write(0, rgba, 0, rgba.length);
                last = art;
            }
            var blend = new WinUser.BLENDFUNCTION();
            blend.AlphaFormat = 1;
            blend.SourceConstantAlpha = (byte)alpha;
            return User32.INSTANCE.UpdateLayeredWindow(h, null, new POINT(layout.left(),layout.top()),
                    new WinUser.SIZE(width, height), dc, new POINT(0,0), 0, blend, 2);
        }

        private void release() {
            if (saved != null) GDI32.INSTANCE.SelectObject(dc, saved);
            if (bitmap != null) GDI32.INSTANCE.DeleteObject(bitmap);
            bitmap = null;
            saved = null;
            last = null;
        }

        @Override public void close() {
            release();
            if (dc != null) GDI32.INSTANCE.DeleteDC(dc);
        }
    }

    private boolean valid(Session s, Frame frame, long now) {
        return !closed && s != null && frame != null && s == session && frame == s.frame
                && PointerSprite.opacity(now - frame.at) > 0 && s.active();
    }

    private void present(Layer layer) throws InterruptedException {
        var api = User32.INSTANCE;
        var msg = new WinUser.MSG();
        var topmost = new HWND(Pointer.createConstant(-1L));
        PointerSprite.Display screen = null;
        Event from = null, to = null;
        Frame observed = null;
        Object path = null;
        long started = 0, lastDraw = 0;
        PointerSprite.Artwork lastArt = null;
        PointerSprite.Layout lastPosition = null;
        while (!closed) {
            while (api.PeekMessage(msg, null, 0, 0, 1)) {
                api.TranslateMessage(msg);
                api.DispatchMessage(msg);
            }
            Session s = session;
            Frame frame = s == null ? null : s.frame;
            long now = System.nanoTime();
            if (!valid(s, frame, now)) {
                if (api.IsWindowVisible(window)) api.ShowWindow(window, 0);
                lastArt = null;
                if (path != trajectory || now - lastDraw > PointerSprite.LIFETIME_NS) {
                    to = from = null;
                    observed = null;
                }
            } else {
                if (observed != frame) {
                    var target = frame.event;
                    if (path != trajectory || to == null || to.x != target.x || to.y != target.y) {
                        screen = display(target);
                        // If a new destination arrives mid-flight, start at the last visible pixel.
                        // Never interpolate across a gap between monitors or a revoked trajectory.
                        from = target;
                        if (path == trajectory && lastPosition != null && screen != null && lastArt != null) {
                            int x = lastPosition.left() + lastPosition.hotX();
                            int y = lastPosition.top() + lastPosition.hotY();
                            if (screen.contains(x, y)) from = new Event(x, y, target.held);
                        }
                        started = now;
                        to = target;
                        path = trajectory;
                    }
                    observed = frame;
                }
                presenting = true;
                try {
                    if (screen != null && screen.contains(to.x, to.y) && valid(s,frame,System.nanoTime())) {
                        int x = PointerSprite.interpolate(from.x, to.x, now - started);
                        int y = PointerSprite.interpolate(from.y, to.y, now - started);
                        var layout = PointerSprite.place(x,y,screen);
                        long delay = from.x == to.x && from.y == to.y ? 0 : PointerSprite.MOVE_NS;
                        long clickAge = frame.pressedAt == 0 ? -1 : now - Math.max(started + delay, frame.pressedAt);
                        var art = PointerSprite.artwork(layout, frame.event.held, clickAge);
                        int alpha = PointerSprite.opacity(now - frame.at);
                        // A stationary cursor needs no per-frame repaint. Still check the permit every tick.
                        if (!art.equals(lastArt) || !layout.equals(lastPosition) || alpha != 255
                                || now - lastDraw >= 200_000_000L || !api.IsWindowVisible(window)) {
                            showAttempts.incrementAndGet();
                            boolean rendered = layer.update(window, layout, art, alpha);
                            if (!rendered) {
                                nativeError.set(Kernel32.INSTANCE.GetLastError());
                                failures.incrementAndGet();
                            } else if (valid(s,frame,System.nanoTime())) {
                                if (api.SetWindowPos(window, topmost, 0,0,0,0, 0x0010 | 0x0040 | 0x0003)) {
                                    lastDraw = now;
                                    lastArt = art;
                                    lastPosition = layout;
                                    painted.incrementAndGet();
                                } else {
                                    nativeError.set(Kernel32.INSTANCE.GetLastError());
                                    failures.incrementAndGet();
                                }
                            }
                        }
                    }
                    if ((screen == null || !valid(s,frame,System.nanoTime())) && api.IsWindowVisible(window))
                        api.ShowWindow(window, 0);
                } finally {
                    presenting = false;
                }
            }
            Thread.sleep(16);
        }
    }

    private void run() {
        var api = User32.INSTANCE;
        String name = "NexaPointer_" + UUID.randomUUID().toString().replace("-", "");
        HINSTANCE instance = new HINSTANCE();
        instance.setPointer(Kernel32.INSTANCE.GetModuleHandle(null).getPointer());
        WinUser.WindowProc callback = (h,msg,w,l) -> msg == 0x0084
                ? new LRESULT(-1) : api.DefWindowProc(h,msg,w,l);
        Pointer dpi = null;
        try {
            dpi = DisplayApi.INSTANCE.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
            stage.set(1);
            var wc = new WinUser.WNDCLASSEX();
            wc.cbSize = wc.size();
            wc.hInstance = instance;
            wc.lpszClassName = name;
            wc.lpfnWndProc = callback;
            if (api.RegisterClassEx(wc).intValue() == 0) throw new IllegalStateException("POINTER_CLASS_UNAVAILABLE");
            stage.set(2);
            window = api.CreateWindowEx(0x08000000 | 0x00080000 | 0x00000020 | 0x00000080, name,
                    "NEXA pointer feedback", 0x80000000, 0, 0, 1, 1, null, null, instance, null);
            if (window == null) throw new IllegalStateException("POINTER_WINDOW_UNAVAILABLE");
            stage.set(3);
            DisplayApi.INSTANCE.EnableWindow(window, false);
            try (var layer = new Layer()) {
                stage.set(4);
                present(layer);
            }
        } catch (Exception | LinkageError unavailable) {
            failures.incrementAndGet();
            nativeError.set(Kernel32.INSTANCE.GetLastError());
        } finally {
            HWND h = window;
            if (h != null) {
                api.ShowWindow(h,0);
                api.DestroyWindow(h);
            }
            window = null;
            api.UnregisterClass(name, instance);
            if (dpi != null) DisplayApi.INSTANCE.SetThreadDpiAwarenessContext(dpi);
            java.lang.ref.Reference.reachabilityFence(callback);
        }
    }

    @Override public void close() {
        closed = true;
        clear();
        Thread t = thread;
        if (t != null) {
            try { t.join(1500); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }
    }
}
