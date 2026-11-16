package dev.jarvis.server.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttemptLimiterTest {

    @Test
    void retainsAttemptsUntilTheyAgeOutOfTheSlidingWindow() {
        var now = new AtomicLong();
        var limiter = new AttemptLimiter(2, Duration.ofNanos(10), now::get);

        assertTrue(limiter.acquire());
        now.set(4);
        assertTrue(limiter.acquire());
        now.set(9);
        assertFalse(limiter.acquire());
        now.set(10);
        assertTrue(limiter.acquire());
        assertFalse(limiter.acquire());
        now.set(14);
        assertTrue(limiter.acquire());
    }

    @Test
    void concurrentRequestsCannotExceedTheBudget() {
        var limiter = new AttemptLimiter(8, Duration.ofMinutes(1), () -> 0);
        assertEquals(8, IntStream.range(0, 64).parallel().filter(index -> limiter.acquire()).count());
    }
}
