package dev.jarvis.agent.tools;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

/**
 * Bounded in-memory latest-wins observation event buffer with explicit backpressure
 * and health signaling. Drops oldest stale frames instead of growing unboundedly,
 * zeroizes evicted/invalidated pixel arrays, and never writes images/video to disk
 * or initiates network uploads.
 */
final class ObservationEventBuffer {

    static final int DEFAULT_CAPACITY = 2;

    enum Health {
        READY,
        CAPTURE_LOST,
        DESKTOP_LOCKED,
        UAC_SECURE_DESKTOP,
        DPI_OR_BOUNDS_CHANGED,
        TARGET_GONE
    }

    static final class Frame implements AutoCloseable {
        final long sequence;
        final ObservationFrameGate.TargetKey target;
        final Instant capturedAt;
        private byte[] pixels;
        final int width;
        final int height;
        volatile boolean cleared;

        Frame(long sequence, ObservationFrameGate.TargetKey target, Instant capturedAt,
              byte[] pixels, int width, int height) {
            this.sequence = sequence;
            this.target = target;
            this.capturedAt = Objects.requireNonNull(capturedAt);
            this.pixels = pixels == null ? new byte[0] : pixels.clone();
            this.width = width;
            this.height = height;
        }

        byte[] copyPixels() {
            return cleared ? new byte[0] : pixels.clone();
        }

        int sizeBytes() {
            return cleared ? 0 : pixels.length;
        }

        @Override
        public void close() {
            if (!cleared) {
                cleared = true;
                Arrays.fill(pixels, (byte) 0);
            }
        }
    }

    private final int capacity;
    private final Frame[] ring;
    private int head;
    private int count;
    private long nextSequence = 1L;
    private long droppedStaleFrames;
    private Health health = Health.READY;

    ObservationEventBuffer() {
        this(DEFAULT_CAPACITY);
    }

    ObservationEventBuffer(int capacity) {
        if (capacity < 1 || capacity > 8) {
            throw new IllegalArgumentException("Bounded observation buffer capacity must be 1..8");
        }
        this.capacity = capacity;
        this.ring = new Frame[capacity];
    }

    synchronized Frame offer(ObservationFrameGate.TargetKey target, Instant capturedAt,
                             byte[] pixels, int width, int height) {
        if (count == capacity) {
            Frame evicted = ring[head];
            ring[head] = null;
            if (evicted != null) evicted.close();
            head = (head + 1) % capacity;
            count--;
            droppedStaleFrames++;
        }
        Frame frame = new Frame(nextSequence++, target, capturedAt, pixels, width, height);
        int tail = (head + count) % capacity;
        ring[tail] = frame;
        count++;
        health = Health.READY;
        return frame;
    }

    synchronized Frame pollLatest() {
        if (count == 0) return null;
        int latestIdx = (head + count - 1) % capacity;
        Frame latest = ring[latestIdx];
        for (int i = 0; i < count; i++) {
            int idx = (head + i) % capacity;
            if (idx != latestIdx && ring[idx] != null) {
                ring[idx].close();
                droppedStaleFrames++;
            }
            ring[idx] = null;
        }
        head = 0;
        count = 0;
        return latest;
    }

    synchronized void invalidate(Health reason) {
        for (int i = 0; i < ring.length; i++) {
            if (ring[i] != null) {
                ring[i].close();
                ring[i] = null;
            }
        }
        head = 0;
        count = 0;
        health = reason == null ? Health.CAPTURE_LOST : reason;
    }

    synchronized void clear() {
        invalidate(Health.READY);
    }

    synchronized int size() {
        return count;
    }

    synchronized int capacity() {
        return capacity;
    }

    synchronized long droppedStaleFrames() {
        return droppedStaleFrames;
    }

    synchronized Health health() {
        return health;
    }
}
