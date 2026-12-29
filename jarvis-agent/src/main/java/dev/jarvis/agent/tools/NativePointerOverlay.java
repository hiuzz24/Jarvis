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
    static final long RUN_IDLE_CEILING_NS = 5L * 60_000_000_000L;
    // Request the non-activating top layer at creation. On the affected desktop
    // SetWindowPos(HWND_TOPMOST) returned success without granting WS_EX_TOPMOST.
    private static final int WS_EX_TOPMOST = 0x00000008;
    private static final int WS_EX_NOACTIVATE = 0x08000000, WS_EX_TOOLWINDOW = 0x00000080;
    static final int POINTER_STYLE = WS_EX_TOPMOST | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW
            | WinUser.WS_EX_LAYERED | WinUser.WS_EX_TRANSPARENT;

    static boolean hasPresentationStyles(int style) {
        return (style & POINTER_STYLE) == POINTER_STYLE;
    }

    record Event(int x, int y, boolean held) {}
    private record Frame(Event event, long at, long pressedAt) {}
    private static final class Session {
        final UUID taskId;
        final boolean persistent;
        volatile BooleanSupplier permit;
        volatile Frame frame;
        Session(BooleanSupplier permit) { this(null, permit, false); }
        Session(UUID taskId, BooleanSupplier permit, boolean persistent) {
            this.taskId = taskId;
            this.permit = permit;
            this.persistent = persistent;
        }
        boolean active() {
            try { return permit != null && permit.getAsBoolean(); }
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
    private final Object wake = new Object();
    private final AtomicLong painted = new AtomicLong(), published = new AtomicLong(), failures = new AtomicLong(),
            stage = new AtomicLong(), nativeError = new AtomicLong(), showAttempts = new AtomicLong();
    private volatile Session session;
    private volatile HWND window;
    private volatile boolean closed, presenting, captureHidden;
    private final boolean headless;
    private volatile Thread thread;
    private volatile Object trajectory = new Object();
    private volatile String lastLoggedFailure = "";

    NativePointerOverlay() { this(false); }
    NativePointerOverlay(boolean headless) { this.headless = headless; }

    private void wake() {
        synchronized (wake) {
            wake.notifyAll();
        }
    }

    private void logRenderFailure(String op, long currentStage, int err, Throwable cause) {
        String key = op + ":" + currentStage + ":" + err + ":" + (cause == null ? "" : cause.getClass().getSimpleName());
        if (key.equals(lastLoggedFailure)) return;
        lastLoggedFailure = key;
        System.err.println("NEXA pointer render failed op=" + op + " stage=" + currentStage + " win32Error=" + err
                + (cause == null ? "" : " error=" + cause.getClass().getSimpleName()));
    }

    synchronized Consumer<Event> begin(BooleanSupplier allowed) {
        if (closed) return e -> {};
        var fresh = new Session(allowed);
        session = fresh;
        captureHidden = false;
        if (!headless && thread == null) thread = Thread.ofPlatform().daemon().name("nexa-pointer-feedback").start(this::run);
        return e -> {
            if (e == null || closed || session != fresh || !fresh.active()) return;
            long now = System.nanoTime();
            Frame previous = fresh.frame;
            fresh.frame = new Frame(e, now, e.held ? now : previous == null ? 0 : previous.pressedAt);
            published.incrementAndGet();
            wake();
        };
    }

    synchronized Consumer<Event> beginRun(UUID taskId, BooleanSupplier runActive) {
        if (closed || taskId == null || runActive == null) return e -> {};
        Session current = session;
        final Session activeSession;
        if (current != null && current.persistent && taskId.equals(current.taskId)) {
            current.permit = runActive;
            activeSession = current;
        } else {
            activeSession = new Session(taskId, runActive, true);
            session = activeSession;
            captureHidden = false;
        }
        if (!headless && thread == null) thread = Thread.ofPlatform().daemon().name("nexa-pointer-feedback").start(this::run);
        return e -> {
            if (e == null || closed || session != activeSession || !activeSession.active()) return;
            long now = System.nanoTime();
            Frame previous = activeSession.frame;
            activeSession.frame = new Frame(e, now, e.held ? now : previous == null ? 0 : previous.pressedAt);
            published.incrementAndGet();
            wake();
        };
    }

    void clear() {
        session = null;
        captureHidden = false;
        trajectory = new Object();
        wake();
    }

    boolean hideAndAwait() {
        clear();
        return awaitHidden();
    }

    boolean hideForCaptureAndAwait() {
        captureHidden = true;
        boolean ready = false;
        try {
            wake();
            ready = awaitHidden();
            return ready;
        } finally {
            // A failed wait aborts before the caller owns the mask. Never rebuild a cleared session.
            if (!ready) resumeAfterCapture();
        }
    }

    void resumeAfterCapture() {
        captureHidden = false;
        wake();
    }

    private boolean awaitHidden() {
        long end = System.nanoTime() + 300_000_000L;
        while (System.nanoTime() < end) {
            HWND h = window;
            if (!presenting && (h == null || !User32.INSTANCE.IsWindowVisible(h))) return true;
            try { Thread.sleep(2); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    boolean isCaptureHidden() { return captureHidden; }
    boolean hasActiveSession() { return session != null; }
    Event lastPublishedEvent() {
        Session s = session;
        Frame f = s == null ? null : s.frame;
        return f == null ? null : f.event;
    }
    static boolean sessionValidForTest(boolean persistent, boolean captureHidden, boolean active, long ageNs) {
        if (captureHidden || !active) return false;
        return persistent ? ageNs >= 0 && ageNs < RUN_IDLE_CEILING_NS : PointerSprite.opacity(ageNs) > 0;
    }
    static int alphaForTest(boolean persistent, long ageNs) {
        return persistent ? (ageNs >= 0 && ageNs < RUN_IDLE_CEILING_NS ? 255 : 0) : PointerSprite.opacity(ageNs);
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

    enum PaintDecision { DRAW, KEEP, HIDE }

    /** A render pass takes one frame. Recheck its authority before publishing or hiding the layer. */
    final class PaintTick {
        private final Session owner = session;
        private final Frame frame = owner == null ? null : owner.frame;

        private boolean masked() {
            return closed || captureHidden || owner == null || owner != session;
        }

        PaintDecision decision() {
            if (frame == null || masked() || !owner.active()) return PaintDecision.HIDE;
            Frame latest = owner.frame;
            if (latest == null) return PaintDecision.HIDE;
            long age = System.nanoTime() - latest.at;
            boolean alive = owner.persistent ? age >= 0 && age < RUN_IDLE_CEILING_NS : PointerSprite.opacity(age) > 0;
            // Stop, takeover or capture can race the permission check itself.
            if (!alive || masked()) return PaintDecision.HIDE;
            if (frame == latest) return PaintDecision.DRAW;
            // A release or move replaced our frame during this pass. Do not paint the stale
            // frame or blank the last visible point while the same run has a fresh one.
            return owner.persistent ? PaintDecision.KEEP : PaintDecision.HIDE;
        }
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
            var tick = new PaintTick();
            Session s = tick.owner;
            Frame frame = tick.frame;
            long now = System.nanoTime();
            var decision = tick.decision();
            if (decision == PaintDecision.HIDE) {
                if (api.IsWindowVisible(window)) api.ShowWindow(window, 0);
                lastArt = null;
                if (!captureHidden && (path != trajectory || (s == null || !s.persistent) && now - lastDraw > PointerSprite.LIFETIME_NS)) {
                    to = from = null;
                    observed = null;
                }
            } else if (decision == PaintDecision.DRAW) {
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
                    if (screen != null && screen.contains(to.x, to.y) && tick.decision() == PaintDecision.DRAW) {
                        int x = PointerSprite.interpolate(from.x, to.x, now - started);
                        int y = PointerSprite.interpolate(from.y, to.y, now - started);
                        var layout = PointerSprite.place(x,y,screen);
                        long delay = from.x == to.x && from.y == to.y ? 0 : PointerSprite.MOVE_NS;
                        long clickAge = frame.pressedAt == 0 ? -1 : now - Math.max(started + delay, frame.pressedAt);
                        var art = PointerSprite.artwork(layout, frame.event.held, clickAge);
                        int alpha = s.persistent ? 255 : PointerSprite.opacity(now - frame.at);
                        // A stationary cursor needs no per-frame repaint. Still check the permit every tick.
                        if (!art.equals(lastArt) || !layout.equals(lastPosition) || alpha != 255
                                || now - lastDraw >= 200_000_000L || !api.IsWindowVisible(window)) {
                            showAttempts.incrementAndGet();
                            boolean rendered = layer.update(window, layout, art, alpha);
                            if (!rendered) {
                                int err = Kernel32.INSTANCE.GetLastError();
                                nativeError.set(err);
                                failures.incrementAndGet();
                                logRenderFailure("updateLayeredWindow", stage.get(), err, null);
                            } else if (tick.decision() == PaintDecision.DRAW) {
                                if (api.SetWindowPos(window, topmost, 0,0,0,0, WinUser.SWP_NOACTIVATE
                                        | WinUser.SWP_SHOWWINDOW | WinUser.SWP_NOMOVE | WinUser.SWP_NOSIZE)) {
                                    // Check our own layer once per appearance, including after a capture.
                                    // Do not take focus or change another window if Windows denies the layer.
                                    if (lastArt == null && !hasPresentationStyles(api.GetWindowLong(window, -20))) {
                                        failures.incrementAndGet();
                                        logRenderFailure("missingPresentationStyle", stage.get(), 0, null);
                                    }
                                    lastDraw = now;
                                    lastArt = art;
                                    lastPosition = layout;
                                    painted.incrementAndGet();
                                } else {
                                    int err = Kernel32.INSTANCE.GetLastError();
                                    nativeError.set(err);
                                    failures.incrementAndGet();
                                    logRenderFailure("setWindowPos", stage.get(), err, null);
                                }
                            }
                        }
                    }
                    if ((screen == null || tick.decision() == PaintDecision.HIDE) && api.IsWindowVisible(window))
                        api.ShowWindow(window, 0);
                } finally {
                    presenting = false;
                }
            }
            synchronized (wake) {
                if (!closed) wake.wait(16);
            }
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
            window = api.CreateWindowEx(POINTER_STYLE, name,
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
            int err = Kernel32.INSTANCE.GetLastError();
            nativeError.set(err);
            logRenderFailure("run", stage.get(), err, unavailable);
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
        wake();
        Thread t = thread;
        if (t != null) {
            try { t.join(1500); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }
    }
}
