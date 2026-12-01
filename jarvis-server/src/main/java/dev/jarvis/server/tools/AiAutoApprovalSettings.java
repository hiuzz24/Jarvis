package dev.jarvis.server.tools;

import dev.jarvis.server.audit.AuditEvents;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Per-device Owner opt-in setting for automatic queueing of allowlisted AI-proposed actions.
 * Persisted in {@code app_metadata} without schema changes; defaults to disabled (OFF).
 */
@Service
class AiAutoApprovalSettings {

    private static final String KEY_PREFIX = "ai_auto_approve:";

    private final JdbcClient jdbc;
    private final ToolPermissions permissions;
    private final AuditEvents audit;

    AiAutoApprovalSettings(JdbcClient jdbc, ToolPermissions permissions, AuditEvents audit) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.audit = audit;
    }

    boolean isEnabled(UUID device) {
        if (device == null) {
            return false;
        }
        return jdbc.sql("SELECT metadata_value FROM app_metadata WHERE metadata_key = ?")
                .param(key(device))
                .query(String.class)
                .optional()
                .map("true"::equals)
                .orElse(false);
    }

    State get(UUID owner, UUID device) {
        requireActiveDevice(owner, device, false);
        return new State(device, isEnabled(device));
    }

    @Transactional
    State set(UUID owner, UUID device, boolean enabled) {
        requireActiveDevice(owner, device, true);
        jdbc.sql("""
                INSERT INTO app_metadata (metadata_key, metadata_value)
                VALUES (?, ?)
                ON CONFLICT (metadata_key)
                DO UPDATE SET metadata_value = EXCLUDED.metadata_value
                """).params(key(device), Boolean.toString(enabled)).update();
        audit.record(enabled ? AuditEvents.Kind.AI_AUTO_APPROVE_ENABLED : AuditEvents.Kind.AI_AUTO_APPROVE_DISABLED,
                owner, device);
        return new State(device, enabled);
    }

    private void requireActiveDevice(UUID owner, UUID device, boolean lock) {
        switch (permissions.device(owner, device, lock)) {
            case ACTIVE -> { }
            case MISSING -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found.");
            case REVOKED -> throw new ResponseStatusException(HttpStatus.CONFLICT, "Device was revoked.");
        }
    }

    private static String key(UUID device) {
        return KEY_PREFIX + device;
    }

    public record State(UUID deviceId, boolean enabled) {
    }
}
