package dev.jarvis.server.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;

@Component
public class RateLimits {

    private final AttemptLimiter login = new AttemptLimiter(8, Duration.ofMinutes(1), System::nanoTime);
    private final AttemptLimiter pairing = new AttemptLimiter(12, Duration.ofMinutes(1), System::nanoTime);
    private final AttemptLimiter handshake = new AttemptLimiter(30, Duration.ofMinutes(1), System::nanoTime);

    public void login() {
        if (!login.acquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many login attempts. Wait one minute.");
        }
    }

    public void pairing() {
        if (!pairing.acquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many pairing attempts. Wait one minute.");
        }
    }

    public boolean allowHandshake() {
        return handshake.acquire();
    }
}
