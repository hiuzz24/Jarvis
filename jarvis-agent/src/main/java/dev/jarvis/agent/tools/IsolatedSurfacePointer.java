package dev.jarvis.agent.tools;

import com.microsoft.playwright.Page;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Candidate input engine for a caller-authorized, owned browser surface. Not a Windows mouse.
 * No SendInput, SetCursorPos, foreground activation or fallback to another surface.
 * ManagedSurfaceTools supplies surface authorization, bound refs and one-use server permits.
 * The caller supplies a fresh epoch and authorization check; dispatch is never verification.
 * All Page operations must run on the owning Playwright thread; stop() alone is cross-thread safe.
 */
final class IsolatedSurfacePointer implements AutoCloseable {
    record Point(double x, double y) {}
    record Observation(java.util.UUID surface, long epoch, long document, String url, int width, int height, long atNanos) {}
    enum Status { DISPATCHED_UNVERIFIED, CANCELLED, STALE_SURFACE, INVALID_PATH, INPUT_UNKNOWN }
    record Receipt(Status status, int moves, boolean pressed, boolean released) {}
    private final java.util.UUID surface = java.util.UUID.randomUUID();
    record Cursor(double x,double y,boolean held,String state) {}
    private java.util.function.Consumer<Cursor> projection = c -> {};
    private double cursorX,cursorY;
    IsolatedSurfacePointer project(java.util.function.Consumer<Cursor> projection) { this.projection=Objects.requireNonNull(projection);return this; }
    private void publish(boolean held,String state) { try { projection.accept(new Cursor(cursorX,cursorY,held,state)); } catch(RuntimeException ignored) { /* Display is not the input receipt. */ } }
    private final Page page;
    private final LongSupplier epoch;
    private final BooleanSupplier authorized;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicLong document = new AtomicLong();
    private final long maxAgeNanos;
    private final java.util.function.Consumer<com.microsoft.playwright.Frame> navigation;

    IsolatedSurfacePointer(Page page, LongSupplier epoch, BooleanSupplier authorized) {
        this(page, epoch, authorized, java.time.Duration.ofSeconds(5).toNanos());
    }
    IsolatedSurfacePointer(Page page, LongSupplier epoch, BooleanSupplier authorized, long maxAgeNanos) {
        this.page = Objects.requireNonNull(page);
        this.epoch = Objects.requireNonNull(epoch);
        this.authorized = Objects.requireNonNull(authorized);
        if (maxAgeNanos <= 0) throw new IllegalArgumentException("Positive observation lease required");
        this.maxAgeNanos = maxAgeNanos;
        navigation=frame -> { if (frame == page.mainFrame()) document.incrementAndGet(); };
        page.onFrameNavigated(navigation);
    }
    void stop() { stopped.set(true); }
    @Override public void close(){stop();page.offFrameNavigated(navigation);}
    Observation observe() {
        if (stopped.get() || !authorized.getAsBoolean() || page.isClosed()) throw new IllegalStateException("Surface unavailable");
        var size = page.viewportSize();
        if (size == null) throw new IllegalStateException("Explicit surface viewport required");
        return new Observation(surface, epoch.getAsLong(), document.get(), page.url(), size.width, size.height, System.nanoTime());
    }
    Receipt click(Observation observation, Point point) { return point == null ? new Receipt(Status.INVALID_PATH, 0, false, false) : execute(observation, List.of(point)); }
    Receipt drag(Observation observation, List<Point> points) {
        if (points == null || points.size() < 2) return new Receipt(Status.INVALID_PATH, 0, false, false);
        return execute(observation, points);
    }
    private Receipt execute(Observation observation, List<Point> supplied) {
        if (observation == null || supplied == null || supplied.isEmpty() || supplied.size() > 64
                || supplied.stream().anyMatch(p -> p == null || !Double.isFinite(p.x) || !Double.isFinite(p.y)
                || p.x < 0 || p.y < 0 || p.x >= observation.width || p.y >= observation.height))
            return new Receipt(Status.INVALID_PATH, 0, false, false);
        // Bound path before input; another thread cannot modify a drag midway.
        var points = List.copyOf(supplied);
        int moves = 0; boolean pressed = false, held = false, released = false;
        Status status = Status.INPUT_UNKNOWN;
        try {
            status = check(observation);
            if (status != null) return new Receipt(status, 0, false, false);
            var first = points.getFirst();
            page.mouse().move(first.x, first.y); moves++; cursorX=first.x;cursorY=first.y;publish(false,"MOVING");
            status = check(observation);
            if (status != null) return new Receipt(status, moves, false, false);
            // Treat even a throwing mouseDown as possibly delivered; always attempt release.
            held = true; pressed = true;
            page.mouse().down();publish(true,"HELD");
            for (int i = 1; i < points.size(); i++) {
                status = check(observation);
                if (status != null) break;
                var point = points.get(i);
                page.mouse().move(point.x, point.y); moves++;cursorX=point.x;cursorY=point.y;publish(true,"DRAGGING");
            }
            if (status == null) status = check(observation);
            if (status == null) status = Status.DISPATCHED_UNVERIFIED;
        } catch (RuntimeException failure) {
            status = Status.INPUT_UNKNOWN;
        } finally {
            if (held) {
                try { page.mouse().up(); released = true;publish(false,status==null?"RELEASED":status.name()); }
                catch (RuntimeException releaseFailure) { status = Status.INPUT_UNKNOWN; }
            }
        }
        return new Receipt(status, moves, pressed, released);
    }
    private Status check(Observation observation) {
        if (stopped.get() || !authorized.getAsBoolean() || stopped.get()) return Status.CANCELLED;
        if (!surface.equals(observation.surface) || page.isClosed() || epoch.getAsLong() != observation.epoch || document.get() != observation.document
                || !page.url().equals(observation.url) || System.nanoTime() - observation.atNanos > maxAgeNanos)
            return Status.STALE_SURFACE;
        var size = page.viewportSize();
        return size == null || size.width != observation.width || size.height != observation.height
                ? Status.STALE_SURFACE : null;
    }
}
