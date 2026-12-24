package dev.jarvis.server.audit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AuditEvents {

    public enum Kind {
        OWNER_CREATED, LOGIN_SUCCEEDED, LOGIN_FAILED, LOGOUT,
        PAIR_CODE_CREATED, PAIR_FAILED, DEVICE_PAIRED, DEVICE_REVOKED,
        AGENT_CONNECTED, AGENT_DISCONNECTED, AGENT_TIMED_OUT,
        TOOL_SCOPE_GRANTED, TOOL_SCOPE_RESET, TOOL_SCOPE_BLOCKED,
        AI_AUTO_APPROVE_ENABLED, AI_AUTO_APPROVE_DISABLED,
        TOOL_REQUEST_CREATED, TOOL_TRUSTED_QUEUED, TOOL_AI_AUTO_QUEUED, TOOL_APPROVED, TOOL_DENIED, TOOL_EXPIRED, TOOL_DISPATCHED, TOOL_FINISHED
    }

    private final JdbcClient jdbc;

    AuditEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void record(Kind kind, UUID ownerId, UUID deviceId) {
        record(kind, ownerId, deviceId, null);
    }

    public void record(Kind kind, UUID ownerId, UUID deviceId, UUID requestId) {
        jdbc.sql("""
                INSERT INTO audit_events (id, owner_id, device_id, event_type, tool_request_id) VALUES (?, ?, ?, ?, ?)
                """).param(UUID.randomUUID()).param(ownerId).param(deviceId).param(kind.name()).param(requestId).update();
    }
}
