package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.RevealTarget;

import java.awt.Point;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One reveal attempt per fresh permit. A virtual miss is required before system motion. */
final class HoverPointer {
    enum Visibility { VISIBLE, HIDDEN, UNREADABLE, PRIVATE, SECURE }
    enum Motion { DELIVERED, UNAVAILABLE, UNCONFIRMED }
    interface Port {
        boolean clear(WindowCandidate target, Point point);
        boolean released();
        Point cursor();
        Visibility read(WindowCandidate target, Map<String,String> args, RevealTarget wanted,
                        BooleanSupplier live) throws Exception;
        Motion virtualMove(WindowCandidate target, Point point, BooleanSupplier live);
        Motion systemMove(Point point, BooleanSupplier live);
    }
    @FunctionalInterface interface Check { boolean valid() throws Exception; }

    private record Target(long hwnd, int pid, long start, RevealTarget goal) {}
    private record Attempt(int count, long epoch, long pointer, String snapshot, String page, boolean stillHidden) {}
    private record Parked(WindowCandidate window, Point from, Point to, long epoch, long pointer, long revision) {}
    private final Object flight = new Object();
    private final AtomicLong revision = new AtomicLong();
    private final Map<Target,Attempt> attempts = new HashMap<>();
    private final Port port;
    private final LongSupplier physicalEpoch, pointerEpoch;
    private final BooleanSupplier running;
    private Parked parked;
    private volatile Consumer<NativePointerOverlay.Event> observer;

    HoverPointer(Port port, LongSupplier physicalEpoch, LongSupplier pointerEpoch, BooleanSupplier running) {
        this.pointerEpoch = pointerEpoch;
        this.port = port;
        this.physicalEpoch = physicalEpoch;
        this.running = running;
    }

    void observe(Consumer<NativePointerOverlay.Event> observer) { this.observer = observer; }

    // Invalidate first. Drain only the bounded OS emission, never wait here for UIA.
    void interrupt() {
        revision.incrementAndGet();
        synchronized (flight) { parked = null; }
    }

    void reset() {
        interrupt();
        synchronized (flight) { attempts.clear(); }
    }

    static ObjectNode refused(Map<String,String> args, String code) {
        return receipt(args, "STALE_TARGET", false, code);
    }

    private static ObjectNode receipt(Map<String,String> args, String status, boolean dispatched, String reason) {
        return WindowInputController.result(status, args.get("binding_id"), args.get("snapshot_id"),
                args.getOrDefault("ref",""), "hover", args.get("effect_class"),
                dispatched ? "unknown" : "false", dispatched ? "UNVERIFIED" : "NONE", reason);
    }

    ObjectNode reveal(Map<String,String> args, WindowCandidate window, Point point,
                      BooleanSupplier allowed, Check finalPoint) {
        return reveal(args,window,point,allowed,()->true,finalPoint);
    }

    ObjectNode reveal(Map<String,String> args, WindowCandidate window, Point point,
                      BooleanSupplier allowed, BooleanSupplier matches, Check finalPoint) {
        var goal = RevealTarget.parse(args.get("text"));
        if (goal == null || point == null || window == null || window.processStartEpochMs() <= 0
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || !args.getOrDefault("permit_id","").matches("inp_[0-9a-f]{32}"))
            return refused(args, "HOVER_REQUIRES_BOUND_ROUTINE");
        var snapshot = args.get("snapshot_id");
        String page = args.getOrDefault("expected_host_hash","");
        var key = new Target(window.hwnd(), window.pid(), window.processStartEpochMs(), goal);
        long epoch = physicalEpoch.getAsLong(), pointer = pointerEpoch.getAsLong(), rev = revision.get();
        BooleanSupplier active = () -> rev == revision.get() && !Thread.currentThread().isInterrupted()
                && running.getAsBoolean() && allowed.getAsBoolean() && physicalEpoch.getAsLong() == epoch;
        BooleanSupplier clear = () -> active.getAsBoolean() && matches.getAsBoolean() && port.released() && port.clear(window,point)
                && active.getAsBoolean();
        boolean dispatched = false;
        boolean fallback = false;
        boolean keep = false;
        try {
            if (!clear.getAsBoolean()) return unavailable(args,active);
            var before = port.read(window,args,goal,active);
            if (!clear.getAsBoolean()) return unavailable(args,active);
            if (before != Visibility.HIDDEN) {
                return switch (before) {
                    case PRIVATE -> receipt(args,"PRIVATE",false,"PRIVATE_SURFACE");
                    case SECURE -> receipt(args,"UAC_SECURE_DESKTOP",false,"ELEVATED_WINDOW");
                    case VISIBLE -> refused(args,"HOVER_CONTROL_ALREADY_VISIBLE");
                    default -> refused(args,"HOVER_CONTROL_NOT_CHECKABLE");
                };
            }
            if (!finalPoint.valid()) return unavailable(args,active);
            int count;
            Motion motion;
            synchronized (flight) {
                if (!clear.getAsBoolean()) return unavailable(args,active);
                Attempt prior = attempts.get(key);
                if (prior != null && (prior.count >= 2 || prior.snapshot.equals(snapshot)))
                    return refused(args,"HOVER_LIMIT_CHANGE_METHOD");
                if (prior != null && (!prior.stillHidden || prior.epoch != epoch || prior.pointer != pointer
                        || !prior.page.equals(page)))
                    return refused(args,"HOVER_CHANGE_METHOD");
                fallback = prior != null;
                count = fallback ? 2 : 1;
                Point start = port.cursor();
                if (start == null || parked != null) return refused(args,"HOVER_CURSOR_UNAVAILABLE");
                attempts.put(key,new Attempt(count,epoch,pointer,snapshot,page,false));
                if (fallback) {
                    // Passive input does not cancel the job. It does veto borrowing
                    // or restoring the real pointer, even if it moved away and back.
                    motion = port.systemMove(point, () -> clear.getAsBoolean() && pointerEpoch.getAsLong() == pointer);
                    if (motion == Motion.DELIVERED && active.getAsBoolean() && pointerEpoch.getAsLong() == pointer)
                        parked = new Parked(window,start,new Point(point),epoch,pointer,rev);
                } else {
                    motion = port.virtualMove(window,point,clear);
                }
                dispatched = motion != Motion.UNAVAILABLE;
            }
            if (!active.getAsBoolean()) return interrupted(args, dispatched);
            if (motion == Motion.DELIVERED && observer != null) {
                try { observer.accept(new NativePointerOverlay.Event(point.x,point.y,false)); }
                catch (RuntimeException ignored) { /* Drawing is not evidence. */ }
            }
            // The same bound window must actually reveal this control; time, focus and cursor
            // changes never prove it. Do this read before returning to the model.
            var after = clear.getAsBoolean() ? port.read(window,args,goal,active) : Visibility.UNREADABLE;
            synchronized (flight) {
                if (!active.getAsBoolean()) return interrupted(args, dispatched);
                if (!clear.getAsBoolean()) after = Visibility.UNREADABLE;
                if (after == Visibility.HIDDEN && !fallback)
                    attempts.put(key,new Attempt(count,epoch,pointer,snapshot,page,true));
                keep = after == Visibility.VISIBLE && motion == Motion.DELIVERED;
            }
            String result = keep ? "REVEALED" : after == Visibility.HIDDEN
                    ? (fallback ? "CHANGE_METHOD" : "STILL_HIDDEN") : "UNCONFIRMED";
            String reason = (fallback ? "HOVER_WINDOWS_" : "HOVER_VIRTUAL_") + result;
            System.out.println("NEXA hover attempt=" + count + " motion=" + motion + " result=" + reason);
            return dispatched ? receipt(args,"SENT_UNVERIFIED",true,reason) : refused(args,reason);
        } catch (Exception | LinkageError unavailable) {
            if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            if (!active.getAsBoolean()) return interrupted(args, dispatched);
            return dispatched ? receipt(args,"SENT_UNVERIFIED",true,"HOVER_READ_UNAVAILABLE")
                    : refused(args,"HOVER_CHECK_UNAVAILABLE");
        } finally {
            if (fallback && !keep) restore(window,allowed);
        }
    }

    private static ObjectNode interrupted(Map<String,String> args, boolean sent) {
        return sent ? receipt(args,"UNKNOWN",true,"HOVER_INTERRUPTED")
                : receipt(args,"CANCELLED",false,"CANCELLED");
    }

    private static ObjectNode unavailable(Map<String,String> args, BooleanSupplier active) {
        return active.getAsBoolean() ? refused(args,"HOVER_FOREGROUND_OR_POINT_CHANGED") : interrupted(args,false);
    }

    boolean parked() { synchronized (flight) { return parked != null; } }

    void restore(WindowCandidate used, BooleanSupplier allowed) {
        synchronized (flight) {
            Parked p = parked;
            if (p == null) return;
            parked = null;
            if (used == null || used.hwnd() != p.window.hwnd() || used.pid() != p.window.pid()
                    || used.processStartEpochMs() != p.window.processStartEpochMs()) return;
            BooleanSupplier live = () -> p.revision == revision.get() && !Thread.currentThread().isInterrupted()
                    && running.getAsBoolean() && allowed.getAsBoolean() && physicalEpoch.getAsLong() == p.epoch
                    && port.released() && port.clear(used,p.to) && p.to.equals(port.cursor())
                    && physicalEpoch.getAsLong() == p.epoch && p.revision == revision.get()
                    && pointerEpoch.getAsLong() == p.pointer;
            try {
                if (live.getAsBoolean() && !p.from.equals(p.to)) port.systemMove(p.from,live);
            } catch (RuntimeException | LinkageError ignored) {
                // A failed cleanup never justifies replaying an action.
            }
        }
    }
}
