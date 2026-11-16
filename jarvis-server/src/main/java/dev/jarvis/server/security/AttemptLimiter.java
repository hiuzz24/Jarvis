package dev.jarvis.server.security;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

final class AttemptLimiter {

    private final int limit;
    private final long window;
    private final LongSupplier clock;
    private final Deque<Long> attempts = new ArrayDeque<>();

    AttemptLimiter(int limit, Duration window, LongSupplier clock) {
        this.limit = limit;
        this.window = window.toNanos();
        this.clock = clock;
    }

    synchronized boolean acquire() {
        long now = clock.getAsLong();
        while (!attempts.isEmpty() && now - attempts.getFirst() >= window) {
            attempts.removeFirst();
        }
        if (attempts.size() == limit) {
            return false;
        }
        attempts.addLast(now);
        return true;
    }
}
