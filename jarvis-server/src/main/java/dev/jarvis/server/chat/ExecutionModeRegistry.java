package dev.jarvis.server.chat;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-trusted Owner-selected desktop execution mode registry (GUIDE / BACKGROUND / DRIVE).
 * Defaults to BACKGROUND; choices are durable per Owner. UI explicitly sets and syncs
 * the Owner's chosen mode over authenticated, CSRF-protected endpoints.
 */
@Component
public final class ExecutionModeRegistry {
    public static final String GUIDE = "GUIDE";
    public static final String BACKGROUND = "BACKGROUND";
    public static final String DRIVE = "DRIVE";
    public static final Set<String> ALLOWED = Set.of(GUIDE, BACKGROUND, DRIVE);

    private final ConcurrentHashMap<UUID, String> modes = new ConcurrentHashMap<>();
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    public ExecutionModeRegistry(){this.jdbc=null;}
    @org.springframework.beans.factory.annotation.Autowired
    public ExecutionModeRegistry(org.springframework.jdbc.core.simple.JdbcClient jdbc){this.jdbc=java.util.Objects.requireNonNull(jdbc);}

    public String get(UUID ownerId) {
        if (ownerId == null) return BACKGROUND;
        if(jdbc!=null)return jdbc.sql("SELECT mode FROM owner_desktop_preferences WHERE owner_id=?")
                .param(ownerId).query(String.class).optional().map(ExecutionModeRegistry::normalizeOrThrow).orElse(BACKGROUND);
        return modes.getOrDefault(ownerId, BACKGROUND);
    }

    public String set(UUID ownerId, String rawMode) {
        if (ownerId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Owner required.");
        String normalized = normalizeOrThrow(rawMode);
        if(jdbc!=null)jdbc.sql("INSERT INTO owner_desktop_preferences(owner_id,mode) VALUES (?,?) ON CONFLICT(owner_id) DO UPDATE SET mode=EXCLUDED.mode,updated_at=clock_timestamp()")
                .params(ownerId,normalized).update();
        else modes.put(ownerId, normalized);
        return normalized;
    }

    public static String normalizeOrThrow(String rawMode) {
        if (rawMode == null || rawMode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Execution mode must be GUIDE, BACKGROUND, or DRIVE.");
        }
        String upper = rawMode.strip().toUpperCase(Locale.ROOT);
        if (!ALLOWED.contains(upper)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported execution mode.");
        }
        return upper;
    }
}
