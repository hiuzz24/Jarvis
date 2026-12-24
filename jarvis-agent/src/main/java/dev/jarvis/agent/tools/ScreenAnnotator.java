package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveStatus;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowResolveResult;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.AgentProtocol;

import java.awt.Point;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Click-through, non-activating Windows screen annotation overlay bound to verified UIA targets.
 * Separates per-request execution permit from visible overlay lease authorization, continuously
 * monitors target/window/desktop/session validity while visible, fails closed on any drift or
 * missing evidence, and never re-attaches to another window or control.
 */
final class ScreenAnnotator implements AutoCloseable {
    private static final int EDGE_PADDING_PX = 8;
    private static final int BADGE_GAP_PX = 12;
    private static final int ARROW_GAP_PX = 34;
    private static final int BADGE_HEIGHT_PX = 36;
    private static final int GLOW_MARGIN_PX = 28;
    private static final int DEFAULT_ARROW_LEN_PX = 56;
    private static final int MAX_DRIFT_PX = 2;
    private static final long DEFAULT_MONITOR_INTERVAL_MS = 200L;
    private static final int DEFAULT_UIA_RECHECK_TICKS = 4;

    record TargetBox(Bounds physicalBox, boolean passwordSurface) {}

    record Placement(Bounds badgeRect, Point arrowFrom, Point arrowTo, Bounds overlayWindowBounds) {}

    record CursorCue(String mode, String state, Point pointerTip) {}

    record OverlaySpec(
            Bounds targetBox,
            Bounds overlayWindowBounds,
            Bounds badgeRect,
            Point arrowFrom,
            Point arrowTo,
            String style,
            String color,
            String label,
            int step,
            int durationSeconds,
            CursorCue cursorCue) {
        OverlaySpec(
                Bounds targetBox,
                Bounds overlayWindowBounds,
                Bounds badgeRect,
                Point arrowFrom,
                Point arrowTo,
                String style,
                String color,
                String label,
                int step,
                int durationSeconds) {
            this(targetBox, overlayWindowBounds, badgeRect, arrowFrom, arrowTo,
                    style, color, label, step, durationSeconds, null);
        }
    }

    interface TargetResolver {
        ResolveResult resolveControl(String bindingId, String snapshotId, String ref);
        WindowResolveResult resolveWindow(String bindingId, String snapshotId);
        void invalidate(String bindingId);
    }

    interface SurfaceProbe {
        boolean desktopUnlocked();
        Bounds virtualDesktopBounds();
        Optional<Bounds> windowBounds(long hwnd);
        Optional<TargetBox> inspectControlBox(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception;
        Optional<TargetBox> inspectWindowBox(WindowCandidate target, BooleanSupplier permit) throws Exception;
    }

    interface OverlayBackend {
        boolean show(OverlaySpec spec, BooleanSupplier permit) throws Exception;
        default boolean isVisible() { return true; }
        void clear();
        void close();
    }

    private static final class OverlaySession {
        final long sessionId;
        final UUID requestId;
        final String bindingId;
        final String snapshotId;
        final String ref;
        final String expectedRuntimeId;
        final long expectedHwnd;
        final Bounds initialWindowBounds;
        final Bounds initialTargetBox;
        final Instant expiresAt;
        final BooleanSupplier sessionAuthorized;
        final AtomicLong tickCount = new AtomicLong();
        volatile ScheduledFuture<?> monitorFuture;

        OverlaySession(
                long sessionId,
                UUID requestId,
                String bindingId,
                String snapshotId,
                String ref,
                String expectedRuntimeId,
                long expectedHwnd,
                Bounds initialWindowBounds,
                Bounds initialTargetBox,
                Instant expiresAt,
                BooleanSupplier sessionAuthorized) {
            this.sessionId = sessionId;
            this.requestId = requestId;
            this.bindingId = bindingId;
            this.snapshotId = snapshotId;
            this.ref = ref;
            this.expectedRuntimeId = expectedRuntimeId;
            this.expectedHwnd = expectedHwnd;
            this.initialWindowBounds = initialWindowBounds;
            this.initialTargetBox = initialTargetBox;
            this.expiresAt = expiresAt;
            this.sessionAuthorized = sessionAuthorized;
        }
    }

    private final TargetResolver resolver;
    private final SurfaceProbe probe;
    private final OverlayBackend backend;
    private final Clock clock;
    private final long monitorIntervalMs;
    private final int uiaRecheckEveryTicks;
    private final ScheduledExecutorService monitorExecutor;
    private final Object sessionLock = new Object();
    private final AtomicLong sessionSeq = new AtomicLong();
    private volatile OverlaySession activeSession;
    private volatile String lastDismissReason;
    private volatile boolean closed;

    ScreenAnnotator(WindowsUiaInspector uia) {
        this(new TargetResolver() {
            @Override
            public ResolveResult resolveControl(String bindingId, String snapshotId, String ref) {
                return uia.resolveForInput(bindingId, snapshotId, ref);
            }

            @Override
            public WindowResolveResult resolveWindow(String bindingId, String snapshotId) {
                return uia.resolveWindowForAnnotate(bindingId, snapshotId);
            }

            @Override
            public void invalidate(String bindingId) {
                uia.invalidateBinding(bindingId);
            }
        }, new Win32SurfaceProbe(), TauriOverlayBridgeBackend.fromEnvironment(new WpfOverlayBackend()), Clock.systemUTC(), DEFAULT_MONITOR_INTERVAL_MS, DEFAULT_UIA_RECHECK_TICKS);
    }

    ScreenAnnotator(TargetResolver resolver, SurfaceProbe probe, OverlayBackend backend) {
        this(resolver, probe, backend, Clock.systemUTC(), DEFAULT_MONITOR_INTERVAL_MS, DEFAULT_UIA_RECHECK_TICKS);
    }

    ScreenAnnotator(
            TargetResolver resolver,
            SurfaceProbe probe,
            OverlayBackend backend,
            Clock clock,
            long monitorIntervalMs,
            int uiaRecheckEveryTicks) {
        this.resolver = resolver;
        this.probe = probe;
        this.backend = backend;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.monitorIntervalMs = Math.max(10L, monitorIntervalMs);
        this.uiaRecheckEveryTicks = Math.max(1, uiaRecheckEveryTicks);
        this.monitorExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "nexa-overlay-monitor");
            t.setDaemon(true);
            return t;
        });
    }

    JsonNode execute(Map<String, String> args, BooleanSupplier requestPermit) throws Exception {
        return execute(args, requestPermit, null, () -> true);
    }

    JsonNode execute(
            Map<String, String> args,
            BooleanSupplier requestPermit,
            UUID requestId,
            BooleanSupplier sessionAuthorized) throws Exception {
        String action = args.getOrDefault("action", "");
        String bindingId = args.getOrDefault("binding_id", "");
        String snapshotId = args.getOrDefault("snapshot_id", "");
        String ref = args.getOrDefault("ref", "");
        String style = args.getOrDefault("style", "box");
        String color = args.getOrDefault("color", "cyan");
        String label = args.getOrDefault("label", "").strip();
        int step = parseInt(args.get("step"), 0, 0, 9);
        int durationSeconds = parseInt(args.get("duration_seconds"), 8, 2, 30);
        BooleanSupplier auth = sessionAuthorized == null ? () -> true : sessionAuthorized;

        if ("clear".equals(action)) {
            clear("EXPLICIT_CLEAR");
            return result("CLEARED", "clear", "", "", "", style, color, step, durationSeconds, false, null);
        }
        if (!"show".equals(action)) {
            return result("STALE_TARGET", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "UNSUPPORTED_ACTION");
        }
        if (closed || !requestPermit.getAsBoolean()) {
            return result("CANCELLED", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "CANCELLED");
        }
        if (!auth.getAsBoolean()) {
            return result("CANCELLED", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "SESSION_UNAUTHORIZED");
        }
        if (!probe.desktopUnlocked()) {
            return result("UAC_SECURE_DESKTOP", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "DESKTOP_LOCKED_OR_UAC");
        }

        WindowCandidate targetWindow;
        String runtimeId = "";
        Optional<TargetBox> boxOpt;
        if ("window".equals(ref)) {
            WindowResolveResult resolved = resolver.resolveWindow(bindingId, snapshotId);
            if (resolved == null || resolved.status() == ResolveStatus.STALE_TARGET) {
                return result("STALE_TARGET", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false,
                        resolved == null ? "BINDING_EXPIRED_OR_STALE" : resolved.reason());
            }
            if (resolved.status() == ResolveStatus.UAC_SECURE_DESKTOP) {
                return result("UAC_SECURE_DESKTOP", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, resolved.reason());
            }
            targetWindow = resolved.window();
            boxOpt = probe.inspectWindowBox(targetWindow, requestPermit);
        } else {
            ResolveResult resolved = resolver.resolveControl(bindingId, snapshotId, ref);
            if (resolved == null || resolved.status() == ResolveStatus.STALE_TARGET) {
                return result("STALE_TARGET", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false,
                        resolved == null ? "BINDING_EXPIRED_OR_STALE" : resolved.reason());
            }
            if (resolved.status() == ResolveStatus.UAC_SECURE_DESKTOP) {
                return result("UAC_SECURE_DESKTOP", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, resolved.reason());
            }
            ResolvedControl control = resolved.control();
            targetWindow = control.window();
            runtimeId = control.runtimeId();
            boxOpt = probe.inspectControlBox(targetWindow, runtimeId, requestPermit);
        }

        if (closed || !requestPermit.getAsBoolean() || !auth.getAsBoolean()) {
            return result("CANCELLED", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "CANCELLED");
        }
        if (boxOpt.isEmpty()) {
            resolver.invalidate(bindingId);
            return result("STALE_TARGET", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "CONTROL_NOT_FOUND");
        }
        TargetBox targetBox = boxOpt.get();
        if (targetBox.passwordSurface()) {
            return result("PRIVATE", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "PASSWORD_FIELD_VISIBLE");
        }

        Bounds initialWindowBounds = probe.windowBounds(targetWindow.hwnd()).orElse(null);
        if (initialWindowBounds == null) {
            resolver.invalidate(bindingId);
            return result("STALE_TARGET", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "WINDOW_BOUNDS_UNAVAILABLE");
        }

        Bounds virtualScreen = probe.virtualDesktopBounds();
        Bounds clipped = clipToVirtualScreen(targetBox.physicalBox(), virtualScreen);
        if (clipped == null) {
            return result("TARGET_OFFSCREEN", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "TARGET_OFFSCREEN");
        }

        Placement placement = computePlacement(clipped, virtualScreen, style, label, step);
        CursorCue cursorCue = null;
        String cursorMode = args.getOrDefault("cursor_mode", "").strip();
        String cursorState = args.getOrDefault("cursor_state", "").strip();
        if (!cursorMode.isEmpty()) {
            Point tip = new Point(clipped.left() + clipped.width() / 2, clipped.top() + clipped.height() / 2);
            cursorCue = new CursorCue(cursorMode, cursorState.isEmpty() ? "POINTING" : cursorState, tip);
        }
        OverlaySpec spec = new OverlaySpec(
                clipped,
                placement.overlayWindowBounds(),
                placement.badgeRect(),
                placement.arrowFrom(),
                placement.arrowTo(),
                style,
                color,
                label,
                step,
                durationSeconds,
                cursorCue);

        if (closed || !requestPermit.getAsBoolean() || !auth.getAsBoolean()) {
            return result("CANCELLED", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "CANCELLED");
        }

        // Dismiss any prior overlay session cleanly before starting a new one.
        dismissSession(-1L, "REPLACED");

        boolean shown = backend.show(spec, requestPermit);
        if (!shown) {
            return result("OVERLAY_UNAVAILABLE", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "OVERLAY_START_FAILED");
        }

        // Bind visible overlay to its own lease (decoupled from requestPermit) and start lifecycle monitoring.
        synchronized (sessionLock) {
            if (closed || !auth.getAsBoolean() || !probe.desktopUnlocked()) {
                backend.clear();
                lastDismissReason = closed ? "SHUTDOWN" : !auth.getAsBoolean() ? "SESSION_REVOKED" : "UAC_SECURE_DESKTOP";
                return result("CANCELLED", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, false, "CANCELLED");
            }
            long sid = sessionSeq.incrementAndGet();
            OverlaySession session = new OverlaySession(
                    sid,
                    requestId,
                    bindingId,
                    snapshotId,
                    ref,
                    runtimeId,
                    targetWindow.hwnd(),
                    initialWindowBounds,
                    targetBox.physicalBox(),
                    clock.instant().plusSeconds(durationSeconds),
                    auth);
            activeSession = session;
            session.monitorFuture = monitorExecutor.scheduleWithFixedDelay(
                    () -> monitorTick(sid),
                    monitorIntervalMs,
                    monitorIntervalMs,
                    TimeUnit.MILLISECONDS);
        }
        return result("SHOWN", action, bindingId, snapshotId, ref, style, color, step, durationSeconds, true, null);
    }

    private void monitorTick(long sessionId) {
        OverlaySession s = activeSession;
        if (s == null || s.sessionId != sessionId) {
            return;
        }
        try {
            if (closed) {
                dismissSession(sessionId, "SHUTDOWN");
                return;
            }
            if (!clock.instant().isBefore(s.expiresAt)) {
                dismissSession(sessionId, "TTL_EXPIRED");
                return;
            }
            if (!backend.isVisible()) {
                dismissSession(sessionId, "OVERLAY_EXITED");
                return;
            }
            if (!s.sessionAuthorized.getAsBoolean()) {
                dismissSession(sessionId, "SESSION_REVOKED");
                return;
            }
            if (!probe.desktopUnlocked()) {
                dismissSession(sessionId, "UAC_SECURE_DESKTOP");
                return;
            }

            WindowCandidate liveWindow;
            if ("window".equals(s.ref)) {
                WindowResolveResult res = resolver.resolveWindow(s.bindingId, s.snapshotId);
                if (res == null || res.status() != ResolveStatus.OK || res.window() == null
                        || res.window().hwnd() != s.expectedHwnd) {
                    dismissSession(sessionId, res != null && res.status() == ResolveStatus.UAC_SECURE_DESKTOP
                            ? "UAC_SECURE_DESKTOP" : "TARGET_INVALIDATED");
                    return;
                }
                liveWindow = res.window();
            } else {
                ResolveResult res = resolver.resolveControl(s.bindingId, s.snapshotId, s.ref);
                if (res == null || res.status() != ResolveStatus.OK || res.control() == null
                        || res.control().window().hwnd() != s.expectedHwnd) {
                    dismissSession(sessionId, res != null && res.status() == ResolveStatus.UAC_SECURE_DESKTOP
                            ? "UAC_SECURE_DESKTOP" : "TARGET_INVALIDATED");
                    return;
                }
                if (!Objects.equals(res.control().runtimeId(), s.expectedRuntimeId)) {
                    dismissSession(sessionId, "CONTROL_CHANGED");
                    return;
                }
                liveWindow = res.control().window();
            }

            Optional<Bounds> liveWinBounds = probe.windowBounds(s.expectedHwnd);
            if (liveWinBounds.isEmpty()) {
                dismissSession(sessionId, "TARGET_CLOSED");
                return;
            }
            if (boundsDrifted(s.initialWindowBounds, liveWinBounds.get(), MAX_DRIFT_PX)) {
                dismissSession(sessionId, "TARGET_MOVED_OR_RESIZED");
                return;
            }

            long tick = s.tickCount.incrementAndGet();
            if (tick % uiaRecheckEveryTicks == 0) {
                BooleanSupplier alive = () -> !closed && activeSession == s && s.sessionAuthorized.getAsBoolean();
                Optional<TargetBox> liveBox = "window".equals(s.ref)
                        ? probe.inspectWindowBox(liveWindow, alive)
                        : probe.inspectControlBox(liveWindow, s.expectedRuntimeId, alive);
                if (liveBox.isEmpty()) {
                    dismissSession(sessionId, "EVIDENCE_LOST");
                    return;
                }
                if (liveBox.get().passwordSurface()) {
                    dismissSession(sessionId, "PRIVATE");
                    return;
                }
                if (boundsDrifted(s.initialTargetBox, liveBox.get().physicalBox(), MAX_DRIFT_PX)) {
                    dismissSession(sessionId, "TARGET_MOVED_OR_RESIZED");
                }
            }
        } catch (Throwable failure) {
            // Fail closed whenever monitoring cannot verify target integrity.
            dismissSession(sessionId, "MONITOR_ERROR");
        }
    }

    private void dismissSession(long expectedSessionId, String reason) {
        boolean clearedSession = false;
        synchronized (sessionLock) {
            OverlaySession current = activeSession;
            if (current != null && (expectedSessionId == -1L || current.sessionId == expectedSessionId)) {
                activeSession = null;
                ScheduledFuture<?> future = current.monitorFuture;
                if (future != null) {
                    future.cancel(false);
                }
                lastDismissReason = reason;
                clearedSession = true;
            }
        }
        if (clearedSession || expectedSessionId == -1L) {
            try {
                backend.clear();
            } catch (RuntimeException ignored) {
                // Best-effort dismissal must never throw on repeated/late clears.
            }
        }
    }

    void clear() {
        clear("CLEAR");
    }

    void clear(String reason) {
        dismissSession(-1L, reason == null ? "CLEAR" : reason);
    }

    void cancelRequest(UUID requestId) {
        if (requestId == null) return;
        OverlaySession current = activeSession;
        if (current != null && requestId.equals(current.requestId)) {
            dismissSession(current.sessionId, "CANCELLED");
        }
    }

    void revokePermission() {
        dismissSession(-1L, "PERMISSION_REVOKED");
    }

    boolean isMonitoring() {
        OverlaySession current = activeSession;
        if (current == null) return false;
        ScheduledFuture<?> future = current.monitorFuture;
        return future != null && !future.isCancelled() && !future.isDone();
    }

    String lastDismissReason() {
        return lastDismissReason;
    }

    @Override
    public void close() {
        closed = true;
        dismissSession(-1L, "SHUTDOWN");
        monitorExecutor.shutdownNow();
        try {
            backend.close();
        } catch (RuntimeException ignored) {
            // Shutdown cleanup must never throw.
        }
    }

    static boolean boundsDrifted(Bounds initial, Bounds current, int tolerancePx) {
        if (initial == null || current == null) return true;
        return Math.abs(initial.left() - current.left()) > tolerancePx
                || Math.abs(initial.top() - current.top()) > tolerancePx
                || Math.abs(initial.width() - current.width()) > tolerancePx
                || Math.abs(initial.height() - current.height()) > tolerancePx;
    }

    static Bounds clipToVirtualScreen(Bounds raw, Bounds virtualScreen) {
        if (raw == null || virtualScreen == null || raw.width() <= 0 || raw.height() <= 0
                || virtualScreen.width() <= 0 || virtualScreen.height() <= 0) {
            return null;
        }
        int left = Math.max(raw.left(), virtualScreen.left());
        int top = Math.max(raw.top(), virtualScreen.top());
        int right = Math.min(raw.left() + raw.width(), virtualScreen.left() + virtualScreen.width());
        int bottom = Math.min(raw.top() + raw.height(), virtualScreen.top() + virtualScreen.height());
        int w = right - left;
        int h = bottom - top;
        return (w >= 4 && h >= 4) ? new Bounds(left, top, w, h) : null;
    }

    static Placement computePlacement(Bounds target, Bounds virtualScreen, String style, String label, int step) {
        int vsLeft = virtualScreen.left();
        int vsTop = virtualScreen.top();
        int vsRight = vsLeft + virtualScreen.width();
        int vsBottom = vsTop + virtualScreen.height();

        boolean hasBadge = (label != null && !label.isBlank()) || step > 0;
        Bounds badgeRect = null;
        boolean badgeAbove = true;

        if (hasBadge) {
            int gap = "arrow".equals(style) ? ARROW_GAP_PX : BADGE_GAP_PX;
            int textLen = label == null ? 0 : label.length();
            int badgeW = Math.max(120, Math.min(360, 74 + (step > 0 ? 28 : 0) + textLen * 8));
            int badgeH = textLen>30 || "comment".equals(style) ? 116 : BADGE_HEIGHT_PX;
            int badgeTop = target.top() - badgeH - gap;
            if (badgeTop < vsTop + EDGE_PADDING_PX) {
                badgeAbove = false;
                badgeTop = target.top() + target.height() + gap;
                if (badgeTop + badgeH > vsBottom - EDGE_PADDING_PX) {
                    badgeTop = Math.max(vsTop + EDGE_PADDING_PX, vsBottom - EDGE_PADDING_PX - badgeH);
                }
            }
            int idealLeft = target.left() + (target.width() - badgeW) / 2;
            int minLeft = vsLeft + EDGE_PADDING_PX;
            int maxLeft = Math.max(minLeft, vsRight - EDGE_PADDING_PX - badgeW);
            int badgeLeft = Math.max(minLeft, Math.min(maxLeft, idealLeft));
            badgeRect = new Bounds(badgeLeft, badgeTop, badgeW, badgeH);
        }

        Point arrowFrom = null;
        Point arrowTo = null;
        if ("arrow".equals(style)) {
            int targetMidX = target.left() + target.width() / 2;
            if (badgeRect != null) {
                int badgeMidX = badgeRect.left() + badgeRect.width() / 2;
                if (badgeAbove) {
                    arrowFrom = new Point(badgeMidX, badgeRect.top() + badgeRect.height());
                    arrowTo = new Point(targetMidX, target.top());
                } else {
                    arrowFrom = new Point(badgeMidX, badgeRect.top());
                    arrowTo = new Point(targetMidX, target.top() + target.height());
                }
            } else {
                int toX = targetMidX;
                int toY = target.top();
                int fromX = Math.max(vsLeft + EDGE_PADDING_PX, toX - DEFAULT_ARROW_LEN_PX);
                int fromY = toY - DEFAULT_ARROW_LEN_PX;
                if (fromY < vsTop + EDGE_PADDING_PX) {
                    toY = target.top() + target.height();
                    fromY = Math.min(vsBottom - EDGE_PADDING_PX, toY + DEFAULT_ARROW_LEN_PX);
                }
                arrowFrom = new Point(fromX, fromY);
                arrowTo = new Point(toX, toY);
            }
        }

        int minX = target.left();
        int minY = target.top();
        int maxX = target.left() + target.width();
        int maxY = target.top() + target.height();
        if (badgeRect != null) {
            minX = Math.min(minX, badgeRect.left());
            minY = Math.min(minY, badgeRect.top());
            maxX = Math.max(maxX, badgeRect.left() + badgeRect.width());
            maxY = Math.max(maxY, badgeRect.top() + badgeRect.height());
        }
        if (arrowFrom != null && arrowTo != null) {
            minX = Math.min(minX, Math.min(arrowFrom.x, arrowTo.x));
            minY = Math.min(minY, Math.min(arrowFrom.y, arrowTo.y));
            maxX = Math.max(maxX, Math.max(arrowFrom.x, arrowTo.x));
            maxY = Math.max(maxY, Math.max(arrowFrom.y, arrowTo.y));
        }

        int winL = Math.max(vsLeft, minX - GLOW_MARGIN_PX);
        int winT = Math.max(vsTop, minY - GLOW_MARGIN_PX);
        int winR = Math.min(vsRight, maxX + GLOW_MARGIN_PX);
        int winB = Math.min(vsBottom, maxY + GLOW_MARGIN_PX);
        Bounds overlayBounds = new Bounds(winL, winT, Math.max(16, winR - winL), Math.max(16, winB - winT));
        return new Placement(badgeRect, arrowFrom, arrowTo, overlayBounds);
    }

    private static int parseInt(String raw, int fallback, int min, int max) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            int val = Integer.parseInt(raw.strip());
            return Math.max(min, Math.min(max, val));
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static ObjectNode result(
            String status, String action, String bindingId, String snapshotId, String ref,
            String style, String color, int step, int durationSeconds, boolean visible, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("action", action);
        out.put("bindingId", bindingId);
        out.put("snapshotId", snapshotId);
        out.put("ref", ref);
        out.put("style", style);
        out.put("color", color);
        out.put("step", step);
        out.put("durationSeconds", durationSeconds);
        out.put("visible", visible);
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private static final class Win32SurfaceProbe implements SurfaceProbe {
        private static final int SM_XVIRTUALSCREEN = 76;
        private static final int SM_YVIRTUALSCREEN = 77;
        private static final int SM_CXVIRTUALSCREEN = 78;
        private static final int SM_CYVIRTUALSCREEN = 79;

        @Override
        public boolean desktopUnlocked() {
            return WindowsDesktop.unlocked();
        }

        @Override
        public Bounds virtualDesktopBounds() {
            int x = User32.INSTANCE.GetSystemMetrics(SM_XVIRTUALSCREEN);
            int y = User32.INSTANCE.GetSystemMetrics(SM_YVIRTUALSCREEN);
            int w = User32.INSTANCE.GetSystemMetrics(SM_CXVIRTUALSCREEN);
            int h = User32.INSTANCE.GetSystemMetrics(SM_CYVIRTUALSCREEN);
            return (w > 0 && h > 0) ? new Bounds(x, y, w, h) : new Bounds(0, 0, 1920, 1080);
        }

        @Override
        public Optional<Bounds> windowBounds(long hwnd) {
            if (hwnd == 0L) return Optional.empty();
            HWND h = new HWND(Pointer.createConstant(hwnd));
            if (!User32.INSTANCE.IsWindow(h) || !User32.INSTANCE.IsWindowVisible(h)) {
                return Optional.empty();
            }
            RECT rect = new RECT();
            if (!User32.INSTANCE.GetWindowRect(h, rect)) {
                return Optional.empty();
            }
            int w = rect.right - rect.left;
            int hPx = rect.bottom - rect.top;
            if (w <= 0 || hPx <= 0) return Optional.empty();
            return Optional.of(new Bounds(rect.left, rect.top, w, hPx));
        }

        @Override
        public Optional<TargetBox> inspectControlBox(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception {
            return probeUia(target, runtimeId, permit);
        }

        @Override
        public Optional<TargetBox> inspectWindowBox(WindowCandidate target, BooleanSupplier permit) throws Exception {
            return probeUia(target, "", permit);
        }

        private Optional<TargetBox> probeUia(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception {
            var res = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                    target, "probe_box", runtimeId == null ? "" : runtimeId, null, null, null, permit, 5);
            if (res.exitCode() != 0 || res.stdout().isBlank()) return Optional.empty();
            String out = res.stdout();
            if ("PRIVATE".equals(out)) {
                return Optional.of(new TargetBox(new Bounds(0, 0, 0, 0), true));
            }
            try {
                JsonNode node = AgentProtocol.mapper().readTree(out);
                Bounds box = new Bounds(node.path("l").asInt(), node.path("t").asInt(), node.path("w").asInt(), node.path("h").asInt());
                return Optional.of(new TargetBox(box, false));
            } catch (IOException io) {
                return Optional.empty();
            }
        }
    }

    private static final class WpfOverlayBackend implements OverlayBackend {
        private static final long STARTUP_TIMEOUT_MS = 4500L;
        private final AtomicReference<Process> active = new AtomicReference<>();

        @Override
        public synchronized boolean show(OverlaySpec spec, BooleanSupplier permit) throws Exception {
            clear();
            if (!permit.getAsBoolean()) return false;
            String script = buildWpfScript();
            var shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            var pb = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-STA", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE)));
            cleanEnv(pb, shell);
            var env = pb.environment();
            env.put("NEXA_OV_WIN_L", Integer.toString(spec.overlayWindowBounds().left()));
            env.put("NEXA_OV_WIN_T", Integer.toString(spec.overlayWindowBounds().top()));
            env.put("NEXA_OV_WIN_W", Integer.toString(spec.overlayWindowBounds().width()));
            env.put("NEXA_OV_WIN_H", Integer.toString(spec.overlayWindowBounds().height()));
            env.put("NEXA_OV_TGT_L", Integer.toString(spec.targetBox().left()));
            env.put("NEXA_OV_TGT_T", Integer.toString(spec.targetBox().top()));
            env.put("NEXA_OV_TGT_W", Integer.toString(spec.targetBox().width()));
            env.put("NEXA_OV_TGT_H", Integer.toString(spec.targetBox().height()));
            if (spec.badgeRect() != null) {
                env.put("NEXA_OV_BDG_L", Integer.toString(spec.badgeRect().left()));
                env.put("NEXA_OV_BDG_T", Integer.toString(spec.badgeRect().top()));
                env.put("NEXA_OV_BDG_W", Integer.toString(spec.badgeRect().width()));
                env.put("NEXA_OV_BDG_H", Integer.toString(spec.badgeRect().height()));
            } else {
                env.put("NEXA_OV_BDG_W", "0");
            }
            if (spec.arrowFrom() != null && spec.arrowTo() != null) {
                env.put("NEXA_OV_AX1", Integer.toString(spec.arrowFrom().x));
                env.put("NEXA_OV_AY1", Integer.toString(spec.arrowFrom().y));
                env.put("NEXA_OV_AX2", Integer.toString(spec.arrowTo().x));
                env.put("NEXA_OV_AY2", Integer.toString(spec.arrowTo().y));
                env.put("NEXA_OV_HAS_ARROW", "1");
            } else {
                env.put("NEXA_OV_HAS_ARROW", "0");
            }
            env.put("NEXA_OV_STYLE", spec.style());
            env.put("NEXA_OV_COLOR", spec.color());
            env.put("NEXA_OV_LABEL_B64", Base64.getEncoder().encodeToString((spec.label() == null ? "" : spec.label()).getBytes(StandardCharsets.UTF_8)));
            env.put("NEXA_OV_STEP", Integer.toString(spec.step()));
            env.put("NEXA_OV_TTL_MS", Integer.toString(spec.durationSeconds() * 1000));
            if (spec.cursorCue() != null) {
                env.put("NEXA_OV_CURSOR_MODE", spec.cursorCue().mode());
                env.put("NEXA_OV_CURSOR_STATE", spec.cursorCue().state());
                env.put("NEXA_OV_CURSOR_X", Integer.toString(spec.cursorCue().pointerTip().x));
                env.put("NEXA_OV_CURSOR_Y", Integer.toString(spec.cursorCue().pointerTip().y));
            } else {
                env.put("NEXA_OV_CURSOR_MODE", "");
            }

            Process proc = pb.redirectErrorStream(true).start();
            var reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
            long deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS;
            boolean shown = false;
            try {
                while (System.currentTimeMillis() < deadline) {
                    if (!permit.getAsBoolean()) {
                        killTree(proc);
                        return false;
                    }
                    if (reader.ready()) {
                        String line = reader.readLine();
                        if (line == null) break;
                        if ("OVERLAY_SHOWN".equals(line.strip())) {
                            shown = true;
                            break;
                        }
                    } else if (!proc.isAlive()) {
                        break;
                    } else {
                        Thread.sleep(25);
                    }
                }
            } catch (InterruptedException interrupted) {
                killTree(proc);
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            if (!shown) {
                killTree(proc);
                return false;
            }
            active.set(proc);
            Thread drainer = new Thread(() -> {
                try (reader) {
                    while (reader.readLine() != null) {
                        // Drain stdout/stderr until TTL auto-exit or clear().
                    }
                } catch (IOException ignored) {
                }
            }, "nexa-overlay-drain");
            drainer.setDaemon(true);
            drainer.start();
            return true;
        }

        @Override
        public boolean isVisible() {
            Process current = active.get();
            return current != null && current.isAlive();
        }

        @Override
        public synchronized void clear() {
            Process prev = active.getAndSet(null);
            if (prev != null) {
                killTree(prev);
            }
        }

        @Override
        public void close() {
            clear();
        }

        private static void killTree(Process proc) {
            try {
                proc.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            } catch (RuntimeException ignored) {
            }
            if (proc.isAlive()) {
                proc.destroyForcibly();
            }
        }

        private static String buildWpfScript() {
            return """
                    Add-Type -AssemblyName PresentationFramework, PresentationCore, WindowsBase
                    Add-Type @"
                    using System;
                    using System.Runtime.InteropServices;
                    public static class NexaOverlayWin32 {
                        [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr value);
                        [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
                        [DllImport("user32.dll")] public static extern int GetWindowLong(IntPtr hWnd, int nIndex);
                        [DllImport("user32.dll")] public static extern int SetWindowLong(IntPtr hWnd, int nIndex, int dwNewLong);
                        [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter, int X, int Y, int cx, int cy, uint uFlags);
                    }
                    "@
                    try { [void][NexaOverlayWin32]::SetProcessDpiAwarenessContext([IntPtr](-4)) } catch { try { [void][NexaOverlayWin32]::SetProcessDPIAware() } catch {} }

                    $winL = [int]$env:NEXA_OV_WIN_L; $winT = [int]$env:NEXA_OV_WIN_T; $winW = [int]$env:NEXA_OV_WIN_W; $winH = [int]$env:NEXA_OV_WIN_H
                    $tgtL = [int]$env:NEXA_OV_TGT_L; $tgtT = [int]$env:NEXA_OV_TGT_T; $tgtW = [int]$env:NEXA_OV_TGT_W; $tgtH = [int]$env:NEXA_OV_TGT_H
                    $bdgW = [int]$env:NEXA_OV_BDG_W
                    $hasArrow = ($env:NEXA_OV_HAS_ARROW -eq '1')
                    $style = $env:NEXA_OV_STYLE
                    $colorKey = $env:NEXA_OV_COLOR
                    $stepNum = [int]$env:NEXA_OV_STEP
                    $ttlMs = [int]$env:NEXA_OV_TTL_MS
                    $labelText = ''
                    if (-not [string]::IsNullOrEmpty($env:NEXA_OV_LABEL_B64)) {
                        $labelText = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($env:NEXA_OV_LABEL_B64))
                    }

                    $palette = @{
                        cyan    = @{ stroke = '#FF22D3EE'; fill = '#2222D3EE'; glow = '#AA22D3EE'; pillBg = '#EB0F172A'; text = '#FFF8FAFC' }
                        amber   = @{ stroke = '#FFF59E0B'; fill = '#22F59E0B'; glow = '#AAF59E0B'; pillBg = '#EB1C1917'; text = '#FFFFFBEB' }
                        emerald = @{ stroke = '#FF10B981'; fill = '#2210B981'; glow = '#AA10B981'; pillBg = '#EB052E16'; text = '#FFECFDF5' }
                        rose    = @{ stroke = '#FFF43F5E'; fill = '#22F43F5E'; glow = '#AAF43F5E'; pillBg = '#EB270E18'; text = '#FFFFF1F2' }
                    }
                    $pal = $palette[$colorKey]
                    if ($null -eq $pal) { $pal = $palette['cyan'] }
                    $bc = New-Object System.Windows.Media.BrushConverter
                    $strokeBrush = $bc.ConvertFromString($pal.stroke)
                    $fillBrush = $bc.ConvertFromString($pal.fill)
                    $pillBgBrush = $bc.ConvertFromString($pal.pillBg)
                    $textBrush = $bc.ConvertFromString($pal.text)
                    $glowColor = [System.Windows.Media.ColorConverter]::ConvertFromString($pal.glow)

                    $win = New-Object System.Windows.Window
                    $win.Title = 'NEXA Screen Overlay'
                    $win.WindowStyle = 'None'
                    $win.AllowsTransparency = $true
                    $win.Background = [System.Windows.Media.Brushes]::Transparent
                    $win.Topmost = $true
                    $win.ShowInTaskbar = $false
                    $win.ShowActivated = $false
                    $win.Focusable = $false
                    $win.IsHitTestVisible = $false
                    $win.ResizeMode = 'NoResize'
                    $win.Left = -32000; $win.Top = -32000; $win.Width = 10; $win.Height = 10

                    $canvas = New-Object System.Windows.Controls.Canvas
                    $canvas.IsHitTestVisible = $false
                    $win.Content = $canvas

                    $win.Add_SourceInitialized({
                        $hwnd = (New-Object System.Windows.Interop.WindowInteropHelper($win)).Handle
                        $exStyle = [NexaOverlayWin32]::GetWindowLong($hwnd, -20)
                        $exStyle = $exStyle -bor 0x080800A8
                        [void][NexaOverlayWin32]::SetWindowLong($hwnd, -20, $exStyle)
                        [void][NexaOverlayWin32]::SetWindowPos($hwnd, [IntPtr](-1), $winL, $winT, $winW, $winH, 0x0010)
                        $src = [System.Windows.Interop.HwndSource]::FromHwnd($hwnd)
                        if ($null -ne $src) {
                            $src.AddHook([System.Windows.Interop.HwndSourceHook]{
                                param($h, $msg, $wParam, $lParam, [ref]$handled)
                                if ($msg -eq 0x0021) { $handled.Value = $true; return [IntPtr]3 }
                                return [IntPtr]::Zero
                            })
                        }
                    })

                    $win.Add_Loaded({
                        $ps = [System.Windows.PresentationSource]::FromVisual($win)
                        $sx = 1.0; $sy = 1.0
                        if ($null -ne $ps -and $null -ne $ps.CompositionTarget) {
                            $m = $ps.CompositionTarget.TransformFromDevice
                            $sx = $m.M11; $sy = $m.M22
                        }
                        $glow = New-Object System.Windows.Media.Effects.DropShadowEffect
                        $glow.Color = $glowColor; $glow.BlurRadius = 14; $glow.ShadowDepth = 0; $glow.Opacity = 0.85

                        $rect = New-Object System.Windows.Shapes.Rectangle
                        $rect.Width = [Math]::Max(4, $tgtW * $sx)
                        $rect.Height = [Math]::Max(4, $tgtH * $sy)
                        $rect.RadiusX = 8; $rect.RadiusY = 8
                        $rect.Stroke = $strokeBrush
                        $rect.StrokeThickness = 3
                        $rect.Fill = $fillBrush
                        if ($style -eq 'circle') {
                            $rect.RadiusX = $rect.Width / 2; $rect.RadiusY = $rect.Height / 2
                        }
                        if ($style -eq 'underline') {
                            $rect.Height = 3
                            $rect.Fill = $strokeBrush
                            $rect.StrokeThickness = 0
                        }
                        if ($style -eq 'comment') { $rect.Visibility = 'Hidden' }
                        $rect.Effect = $glow
                        [System.Windows.Controls.Canvas]::SetLeft($rect, ($tgtL - $winL) * $sx)
                        $rectY = ($tgtT - $winT) * $sy
                        if ($style -eq 'underline') { $rectY += $tgtH * $sy - 3 }
                        [System.Windows.Controls.Canvas]::SetTop($rect, $rectY)
                        $canvas.Children.Add($rect) | Out-Null

                        $pulse = New-Object System.Windows.Media.Animation.DoubleAnimation
                        $pulse.From = 1.0; $pulse.To = 0.72
                        $pulse.Duration = [System.Windows.Duration]::new([TimeSpan]::FromMilliseconds(850))
                        $pulse.AutoReverse = $true
                        $pulse.RepeatBehavior = [System.Windows.Media.Animation.RepeatBehavior]::Forever
                        $rect.BeginAnimation([System.Windows.UIElement]::OpacityProperty, $pulse)

                        if ($hasArrow) {
                            $ax1 = ([int]$env:NEXA_OV_AX1 - $winL) * $sx
                            $ay1 = ([int]$env:NEXA_OV_AY1 - $winT) * $sy
                            $ax2 = ([int]$env:NEXA_OV_AX2 - $winL) * $sx
                            $ay2 = ([int]$env:NEXA_OV_AY2 - $winT) * $sy
                            $line = New-Object System.Windows.Shapes.Line
                            $line.X1 = $ax1; $line.Y1 = $ay1; $line.X2 = $ax2; $line.Y2 = $ay2
                            $line.Stroke = $strokeBrush; $line.StrokeThickness = 3.2
                            $line.StrokeStartLineCap = 'Round'; $line.StrokeEndLineCap = 'Round'
                            $line.Effect = $glow
                            $canvas.Children.Add($line) | Out-Null

                            $dx = $ax2 - $ax1; $dy = $ay2 - $ay1
                            $len = [Math]::Sqrt($dx * $dx + $dy * $dy)
                            if ($len -gt 1) {
                                $ux = $dx / $len; $uy = $dy / $len
                                $px = -$uy; $py = $ux
                                $headLen = 12; $headW = 6
                                $p1 = New-Object System.Windows.Point($ax2, $ay2)
                                $p2 = New-Object System.Windows.Point(($ax2 - $ux * $headLen + $px * $headW), ($ay2 - $uy * $headLen + $py * $headW))
                                $p3 = New-Object System.Windows.Point(($ax2 - $ux * $headLen - $px * $headW), ($ay2 - $uy * $headLen - $py * $headW))
                                $poly = New-Object System.Windows.Shapes.Polygon
                                $poly.Points = New-Object System.Windows.Media.PointCollection(@($p1, $p2, $p3))
                                $poly.Fill = $strokeBrush; $poly.Effect = $glow
                                $canvas.Children.Add($poly) | Out-Null
                            }
                        }

                        if ($bdgW -gt 0) {
                            $bdgL = ([int]$env:NEXA_OV_BDG_L - $winL) * $sx
                            $bdgT = ([int]$env:NEXA_OV_BDG_T - $winT) * $sy
                            $border = New-Object System.Windows.Controls.Border
                            $border.Background = $pillBgBrush
                            $border.BorderBrush = $strokeBrush
                            $border.BorderThickness = New-Object System.Windows.Thickness(1.5)
                            $border.CornerRadius = New-Object System.Windows.CornerRadius(14)
                            $border.Padding = New-Object System.Windows.Thickness(10, 5, 12, 5)
                            $border.MaxWidth = 360 * $sx
                            $border.Effect = $glow

                            $stack = New-Object System.Windows.Controls.StackPanel
                            $stack.Orientation = 'Horizontal'
                            $stack.VerticalAlignment = 'Center'

                            if ($stepNum -gt 0) {
                                $stepBadge = New-Object System.Windows.Controls.Border
                                $stepBadge.Width = 20; $stepBadge.Height = 20
                                $stepBadge.CornerRadius = New-Object System.Windows.CornerRadius(10)
                                $stepBadge.Background = $strokeBrush
                                $stepBadge.Margin = New-Object System.Windows.Thickness(0, 0, 7, 0)
                                $stepText = New-Object System.Windows.Controls.TextBlock
                                $stepText.Text = [string]$stepNum
                                $stepText.Foreground = $pillBgBrush
                                $stepText.FontFamily = 'Segoe UI'; $stepText.FontSize = 11.5; $stepText.FontWeight = 'Bold'
                                $stepText.HorizontalAlignment = 'Center'; $stepText.VerticalAlignment = 'Center'
                                $stepBadge.Child = $stepText
                                $stack.Children.Add($stepBadge) | Out-Null
                            }

                            $brand = New-Object System.Windows.Controls.TextBlock
                            $brand.Text = 'NEXA'
                            $brand.Foreground = $strokeBrush
                            $brand.FontFamily = 'Segoe UI'; $brand.FontSize = 11; $brand.FontWeight = 'Bold'
                            $brand.VerticalAlignment = 'Center'
                            $brand.Margin = New-Object System.Windows.Thickness(0, 0, 7, 0)
                            $stack.Children.Add($brand) | Out-Null

                            if (-not [string]::IsNullOrEmpty($labelText)) {
                                $cap = New-Object System.Windows.Controls.TextBlock
                                $cap.Text = $labelText
                                $cap.Foreground = $textBrush
                                $cap.FontFamily = 'Segoe UI'; $cap.FontSize = 12.5; $cap.FontWeight = 'SemiBold'
                                $cap.VerticalAlignment = 'Center'
                                $cap.TextWrapping = 'Wrap'
                                $cap.MaxWidth = 280 * $sx
                                $stack.Children.Add($cap) | Out-Null
                            }

                            $border.Child = $stack
                            [System.Windows.Controls.Canvas]::SetLeft($border, $bdgL)
                            [System.Windows.Controls.Canvas]::SetTop($border, $bdgT)
                            $canvas.Children.Add($border) | Out-Null
                        }

                        $cursorMode = $env:NEXA_OV_CURSOR_MODE
                        if (-not [string]::IsNullOrEmpty($cursorMode)) {
                            $cx = ([int]$env:NEXA_OV_CURSOR_X - $winL) * $sx
                            $cy = ([int]$env:NEXA_OV_CURSOR_Y - $winT) * $sy
                            $ring = New-Object System.Windows.Shapes.Ellipse
                            $ring.Width = 22; $ring.Height = 22
                            $ring.Stroke = $strokeBrush; $ring.StrokeThickness = 2.2
                            $ring.Fill = $fillBrush; $ring.Effect = $glow
                            [System.Windows.Controls.Canvas]::SetLeft($ring, $cx - 11)
                            [System.Windows.Controls.Canvas]::SetTop($ring, $cy - 11)
                            $canvas.Children.Add($ring) | Out-Null
                            if ($env:NEXA_OV_CURSOR_STATE -eq 'ACTING') {
                                $pulse = New-Object System.Windows.Media.Animation.DoubleAnimation
                                $pulse.From = 0.25; $pulse.To = 0.9
                                $pulse.Duration = New-Object System.Windows.Duration([TimeSpan]::FromMilliseconds(650))
                                $pulse.AutoReverse = $true
                                $pulse.RepeatBehavior = [System.Windows.Media.Animation.RepeatBehavior]::Forever
                                $ring.BeginAnimation([System.Windows.UIElement]::OpacityProperty, $pulse)
                            }

                            $ptr = New-Object System.Windows.Shapes.Path
                            $ptr.Data = [System.Windows.Media.Geometry]::Parse('M4,3 Q1,2 2,7 L7,26 Q8,30 11,27 L16,19 L24,16 Q28,14 24,12 Z')
                            $ptr.Fill = [System.Windows.Media.Brushes]::DarkSlateGray
                            $ptr.Stroke = [System.Windows.Media.Brushes]::WhiteSmoke
                            $ptr.StrokeThickness = 2.1
                            $ptr.StrokeLineJoin = 'Round'
                            [System.Windows.Controls.Canvas]::SetLeft($ptr, $cx - 2)
                            [System.Windows.Controls.Canvas]::SetTop($ptr, $cy - 3)
                            $canvas.Children.Add($ptr) | Out-Null
                        }
                    })

                    $win.Add_ContentRendered({
                        [Console]::WriteLine('OVERLAY_SHOWN')
                        [Console]::Out.Flush()
                    })

                    $timer = New-Object System.Windows.Threading.DispatcherTimer
                    $timer.Interval = [TimeSpan]::FromMilliseconds([Math]::Max(1500, $ttlMs))
                    $timer.Add_Tick({
                        $timer.Stop()
                        $win.Close()
                    })
                    $timer.Start()

                    $app = New-Object System.Windows.Application
                    $app.ShutdownMode = 'OnMainWindowClose'
                    $app.MainWindow = $win
                    $win.Show()
                    [void]$app.Run()
                    """;
        }
    }

    private static void cleanEnv(ProcessBuilder pb, Path shell) {
        var env = pb.environment();
        env.keySet().removeIf(k -> !Set.of("systemroot", "windir", "temp", "tmp", "userprofile", "localappdata", "appdata", "path")
                .contains(k.toLowerCase(Locale.ROOT)));
        env.put("PSModulePath", shell.getParent().resolve("Modules").toString());
    }
}
