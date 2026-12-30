package dev.jarvis.agent.tools;

import java.awt.Point;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deterministic Emergency Stop (double-Esc) and Owner Intervention Yield arbiter.
 * Clean-room Java design inspired by Freefall's InputTap + InjectedInput (commit 4ddb9ab5, MIT).
 *
 * Distinguishes Agent-injected Win32 SendInput events (tagged via dwExtraInfo == NEXA_INJECTED_TAG
 * plus active injection grace window) from genuine Owner keyboard/mouse input.
 */
final class EmergencyStopArbiter {
    /** ASCII "NEXA" marker written into Win32 MOUSEINPUT/KEYBDINPUT.dwExtraInfo. */
    static final long NEXA_INJECTED_TAG = 0x4E455841L;
    static final int VK_ESCAPE = 0x1B;
    static final long DOUBLE_ESC_WINDOW_MS = 600L;
    static final long INJECTED_GRACE_MS = 300L;
    static final int OWNER_POINTER_TOLERANCE_PX = 8;

    enum Decision { NONE, EMERGENCY_STOP, OWNER_YIELD }
    enum MouseKind { MOVE, BUTTON_DOWN, BUTTON_UP, WHEEL }

    @FunctionalInterface
    interface StopListener {
        void onTriggered(Decision decision, String reason);
    }

    private final long doubleEscWindowMs;
    private final long injectedGraceMs;
    private final int pointerTolerancePx;
    private final Object lock = new Object();
    // Invalidates work on key/button activity. Motion and wheel observations
    // must never reset a stop or invalidate a typing permit by themselves.
    private final java.util.concurrent.atomic.AtomicLong physicalEpoch = new java.util.concurrent.atomic.AtomicLong();
    long physicalInputEpoch() { return physicalEpoch.get(); }

    private ExecutionMode activeMode = null; // null = IDLE
    private int activeInjections = 0;
    private long lastInjectionEndMs = Long.MIN_VALUE;
    private long lastEscDownMs = Long.MIN_VALUE;
    private boolean escHeld = false;
    private Point driveAnchorCursor = null;
    private volatile boolean stopped = false;
    private volatile Decision lastDecision = Decision.NONE;
    private final AtomicReference<StopListener> listener = new AtomicReference<>();
    private StopListener asyncListener;
    private CompletableFuture<Void> signals = CompletableFuture.completedFuture(null);
    private boolean guardedDrive;

    /** The Windows hook never waits for the SDK. Publish the pending cancellation under the same lock
     * as the decision, so the worker cannot return first, or start a sibling before the fence exists. */
    void setAsyncListener(StopListener handler) {
        synchronized (lock) { asyncListener = handler; }
    }

    private void publishLocked(Decision decision, String reason) {
        if (decision == Decision.NONE || asyncListener == null) return;
        StopListener cb = asyncListener;
        var done = new CompletableFuture<Void>();
        signals = signals.isDone() && !signals.isCompletedExceptionally() ? done : CompletableFuture.allOf(signals, done);
        try {
            Thread.startVirtualThread(() -> {
                try {
                    cb.onTriggered(decision,reason);
                    done.complete(null);
                } catch (Throwable failure) {
                    done.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException failed) {
            done.completeExceptionally(failed);
        }
    }

    /** No reset here. In particular an Esc pair or a physical press racing GetCursorPos vetoes entry. */
    boolean beginGuardedDrive(Point initialCursor, long physicalBeforeProbe) {
        synchronized (lock) {
            if (initialCursor == null || stopped || activeMode != null || activeInjections != 0 || guardedDrive
                    || physicalBeforeProbe != physicalEpoch.get() || !signals.isDone() || signals.isCompletedExceptionally())
                return false;
            activeMode = ExecutionMode.DRIVE;
            driveAnchorCursor = new Point(initialCursor);
            guardedDrive = true;
            activeInjections++;
            return true;
        }
    }

    boolean endGuardedDrive() {
        CompletableFuture<Void> barrier;
        synchronized (lock) {
            if (!guardedDrive) return false;
            guardedDrive = false;
            endInjection(System.currentTimeMillis());
            endSession();
            barrier = signals;
        }
        try {
            barrier.get(12,TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failed) {
            return false;
        }
    }

    boolean readyForNewTask() {
        synchronized (lock) {
            return !guardedDrive && signals.isDone() && !signals.isCompletedExceptionally();
        }
    }

    EmergencyStopArbiter() {
        this(DOUBLE_ESC_WINDOW_MS, INJECTED_GRACE_MS, OWNER_POINTER_TOLERANCE_PX);
    }

    EmergencyStopArbiter(long doubleEscWindowMs, long injectedGraceMs, int pointerTolerancePx) {
        this.doubleEscWindowMs = Math.max(100L, doubleEscWindowMs);
        this.injectedGraceMs = Math.max(0L, injectedGraceMs);
        this.pointerTolerancePx = Math.max(1, pointerTolerancePx);
    }

    void setListener(StopListener listener) {
        this.listener.set(listener);
    }

    void beginSession(ExecutionMode mode, Point initialCursor) {
        synchronized (lock) {
            this.activeMode = mode;
            this.driveAnchorCursor = initialCursor == null ? null : new Point(initialCursor.x, initialCursor.y);
            this.stopped = false;
            this.lastDecision = Decision.NONE;
        }
    }

    void endSession() {
        synchronized (lock) {
            this.activeMode = null;
            this.driveAnchorCursor = null;
        }
    }

    void beginInjection() {
        synchronized (lock) {
            activeInjections++;
        }
    }

    void endInjection(long nowMs) {
        synchronized (lock) {
            activeInjections = Math.max(0, activeInjections - 1);
            lastInjectionEndMs = nowMs;
        }
    }

    boolean isStopped() {
        return stopped;
    }

    Decision lastDecision() {
        return lastDecision;
    }

    boolean reset() {
        synchronized (lock) {
            if (!readyForNewTask()) return false;
            activeMode = null;
            activeInjections = 0;
            lastInjectionEndMs = Long.MIN_VALUE;
            lastEscDownMs = Long.MIN_VALUE;
            escHeld = false;
            driveAnchorCursor = null;
            stopped = false;
            lastDecision = Decision.NONE;
            return true;
        }
    }

    /**
     * Pure keyboard event classifier. Returns EMERGENCY_STOP on two distinct Owner Esc presses
     * within doubleEscWindowMs, or OWNER_YIELD on real Owner typing during DRIVE mode.
     */
    private volatile long lastInjectedEventNanos;
    private final java.util.concurrent.atomic.AtomicLong injectedEvents = new java.util.concurrent.atomic.AtomicLong();

    long lastInjectedEventNanos() { return lastInjectedEventNanos; }
    long injectedEventCount() { return injectedEvents.get(); }

    private final long[] recentInjected = new long[32];
    private int recentInjectedNext;

    private void recordInjectedEvent() {
        recordInjectedEventAt(System.nanoTime());
    }

    void recordInjectedEventAt(long now) {
        injectedEvents.incrementAndGet();
        lastInjectedEventNanos = now;
        synchronized (recentInjected) {
            recentInjected[recentInjectedNext] = now;
            recentInjectedNext = (recentInjectedNext + 1) % recentInjected.length;
        }
    }

    /**
     * Largest gap (< 500 ms) between consecutive injected events of the last 2 s. A Stop must stay quiet
     * longer than this before its ACK, otherwise a pause between two typed keys reads as "input drained".
     */
    long recentInjectedCadenceNanos(long now) {
        long[] times;
        synchronized (recentInjected) {
            times = recentInjected.clone();
        }
        java.util.Arrays.sort(times);
        long window = java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        long burst = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500);
        long max = 0;
        for (int i = 1; i < times.length; i++) {
            if (times[i - 1] == 0 || now - times[i] > window) continue;
            long gap = times[i] - times[i - 1];
            if (gap < burst) max = Math.max(max, gap);
        }
        return max;
    }

    Decision onKeyEvent(int vkCode, boolean keyDown, long extraInfo, boolean injectedFlag, long nowMs) {
        if (injectedFlag) recordInjectedEvent();
        else physicalEpoch.incrementAndGet();
        if (isOurs(extraInfo, injectedFlag, nowMs)) {
            return Decision.NONE;
        }
        Decision decision = Decision.NONE;
        String reason = null;
        synchronized (lock) {
            if (vkCode == VK_ESCAPE) {
                if (!keyDown) {
                    escHeld = false;
                    return Decision.NONE;
                }
                if (escHeld) {
                    // Ignore OS key auto-repeat while Esc is held down.
                    return Decision.NONE;
                }
                escHeld = true;
                if (lastEscDownMs != Long.MIN_VALUE && (nowMs - lastEscDownMs) < doubleEscWindowMs && (nowMs - lastEscDownMs) >= 0) {
                    lastEscDownMs = Long.MIN_VALUE;
                    stopped = true;
                    lastDecision = escalate(lastDecision, Decision.EMERGENCY_STOP);
                    decision = Decision.EMERGENCY_STOP;
                    reason = "DOUBLE_ESCAPE_EMERGENCY_STOP";
                } else {
                    lastEscDownMs = nowMs;
                }
            } else if (keyDown && activeMode == ExecutionMode.DRIVE && !stopped) {
                stopped = true;
                lastDecision = escalate(lastDecision, Decision.OWNER_YIELD);
                decision = Decision.OWNER_YIELD;
                reason = "OWNER_KEYBOARD_INTERVENTION";
            }
            publishLocked(decision,reason);
        }
        notifyIfTriggered(decision, reason);
        return decision;
    }

    private final java.util.concurrent.atomic.AtomicLong injectedPointerEvents = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong physicalPointerEvents = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong scrollEpoch = new java.util.concurrent.atomic.AtomicLong();
    private volatile long passiveHookTick = -1;

    long pointerInputEpoch() { return physicalPointerEvents.get(); }
    long scrollEpoch() { return scrollEpoch.get(); }

    // Match GetLastInputInfo against the hook DWORD, never wall time or a
    // proximity window. In particular a press followed by motion still wins.
    boolean passiveSince(long pointerBefore, long pressesBefore, long tick) {
        return pointerBefore != pointerInputEpoch() && passiveHookTick == tick
                && pressesBefore == physicalInputEpoch() && !stopped;
    }

    java.util.Map<String,Long> pointerDiagnostics() {
        return java.util.Map.of("injected", injectedPointerEvents.get(), "physical", pointerInputEpoch());
    }

    Decision onMouseEvent(MouseKind kind, int x, int y, long extraInfo, boolean injectedFlag, long nowMs) {
        return onMouseEvent(kind,x,y,extraInfo,injectedFlag,nowMs,nowMs);
    }

    Decision onMouseEvent(MouseKind kind, int x, int y, long extraInfo, boolean injectedFlag,
                          long nowMs, long hookTick) {
        if (injectedFlag) {
            injectedPointerEvents.incrementAndGet();
            recordInjectedEvent();
        } else {
            if (kind == MouseKind.MOVE || kind == MouseKind.WHEEL) {
                if (kind == MouseKind.WHEEL) scrollEpoch.incrementAndGet();
                passiveHookTick = hookTick;
                physicalPointerEvents.incrementAndGet();
                return Decision.NONE;
            }
            physicalEpoch.incrementAndGet();
            physicalPointerEvents.incrementAndGet();
        }
        if (isOurs(extraInfo, injectedFlag, nowMs)) {
            return Decision.NONE;
        }
        Decision decision = Decision.NONE;
        String reason = null;
        synchronized (lock) {
            if (activeMode != ExecutionMode.DRIVE || stopped) {
                return Decision.NONE;
            }
            // Unattributed software injections still use the original interference checks.
            if (kind == MouseKind.BUTTON_DOWN || kind == MouseKind.WHEEL) {
                stopped = true;
                lastDecision = escalate(lastDecision, Decision.OWNER_YIELD);
                decision = Decision.OWNER_YIELD;
                reason = "OWNER_MOUSE_INTERVENTION";
            } else if (kind == MouseKind.MOVE) {
                if (driveAnchorCursor == null) {
                    driveAnchorCursor = new Point(x, y);
                } else {
                    long dx = (long) x - driveAnchorCursor.x;
                    long dy = (long) y - driveAnchorCursor.y;
                    if (dx * dx + dy * dy > (long) pointerTolerancePx * pointerTolerancePx) {
                        stopped = true;
                        lastDecision = escalate(lastDecision, Decision.OWNER_YIELD);
                        decision = Decision.OWNER_YIELD;
                        reason = "OWNER_POINTER_MOVED";
                    }
                }
            }
            publishLocked(decision,reason);
        }
        notifyIfTriggered(decision, reason);
        return decision;
    }

    boolean isOurs(long extraInfo, boolean injectedFlag, long nowMs) {
        if (extraInfo == NEXA_INJECTED_TAG) return true;
        if (!injectedFlag) return false;
        synchronized (lock) {
            return activeInjections > 0
                    || (lastInjectionEndMs != Long.MIN_VALUE && (nowMs - lastInjectionEndMs) <= injectedGraceMs);
        }
    }

    /** The shared priority table decides; a yield never replaces a Stop, a Stop always replaces a yield. */
    static Decision escalate(Decision current, Decision incoming) {
        var winner = dev.jarvis.shared.protocol.ControlPriority.resolve(signal(current), signal(incoming));
        return switch (winner) {
            case STOP -> Decision.EMERGENCY_STOP;
            case OWNER_TAKEOVER -> Decision.OWNER_YIELD;
            default -> Decision.NONE;
        };
    }

    private static dev.jarvis.shared.protocol.ControlPriority.Signal signal(Decision decision) {
        return switch (decision == null ? Decision.NONE : decision) {
            case EMERGENCY_STOP -> dev.jarvis.shared.protocol.ControlPriority.Signal.STOP;
            case OWNER_YIELD -> dev.jarvis.shared.protocol.ControlPriority.Signal.OWNER_TAKEOVER;
            case NONE -> dev.jarvis.shared.protocol.ControlPriority.Signal.NONE;
        };
    }

    private void notifyIfTriggered(Decision decision, String reason) {
        if (decision == Decision.NONE) return;
        StopListener cb = listener.get();
        if (cb != null) {
            try {
                cb.onTriggered(decision, reason);
            } catch (RuntimeException ignored) {
                // Emergency stop callback must never throw into input hook thread.
            }
        }
    }
}
