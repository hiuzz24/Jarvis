package dev.jarvis.server.tools;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/** Durable per-device barrier. Disconnect, timeout and server restart are not halt acknowledgements. */
@Component
public class DeviceExecutionFence {
    public record PendingCancel(UUID requestId, UUID connectionId, Instant markedAt) {}
    private final JdbcClient jdbc;

    public DeviceExecutionFence(JdbcClient jdbc) { this.jdbc = jdbc; }

    public void markPendingCancel(UUID deviceId, UUID requestId, UUID connectionId) {
        markPendingCancel(deviceId, requestId, connectionId, null);
    }

    public void markPendingCancel(UUID deviceId, UUID requestId, UUID connectionId, String agentSession) {
        if (deviceId == null || requestId == null || connectionId == null) {
            throw new IllegalArgumentException("Execution fence requires device, request and connection");
        }
        jdbc.sql("""
                INSERT INTO device_execution_fences(request_id,device_id,connection_id,agent_session)
                VALUES (:request,:device,:connection,:session) ON CONFLICT(request_id) DO NOTHING
                """).param("request", requestId).param("device", deviceId).param("connection", connectionId).param("session", agentSession, java.sql.Types.VARCHAR).update();
    }

    /** Caller must first authenticate the terminal Result against request device AND original connection. */
    public void markAgentHalted(UUID deviceId, UUID requestId) {
        if (deviceId == null || requestId == null) return;
        jdbc.sql("DELETE FROM device_execution_fences WHERE device_id=? AND request_id=?")
                .params(deviceId,requestId).update();
    }

    public boolean markReconnectedAgentHalted(UUID device, UUID request, String session) {
        return session != null && jdbc.sql("""
                DELETE FROM device_execution_fences
                WHERE device_id=? AND request_id=? AND agent_session=?
                """).params(device, request, session).update() == 1;
    }

    /** A transport event supplies no proof that an old worker has stopped. Retain the durable barrier. */
    public void markConnectionClosed(UUID connectionId) { }

    public boolean hasPendingUncertain(UUID deviceId) {
        if (deviceId == null) return false;
        return Boolean.TRUE.equals(jdbc.sql("SELECT EXISTS(SELECT 1 FROM device_execution_fences WHERE device_id=?)")
                .param(deviceId).query(Boolean.class).single());
    }

    public boolean hasPendingOtherThan(UUID deviceId, UUID requestId) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT EXISTS(SELECT 1 FROM device_execution_fences WHERE device_id=? AND request_id<>?)")
                .params(deviceId,requestId).query(Boolean.class).single());
    }

    public Set<PendingCancel> pendingForDevice(UUID deviceId) {
        if (deviceId == null) return Set.of();
        return Set.copyOf(jdbc.sql("SELECT request_id,connection_id,marked_at FROM device_execution_fences WHERE device_id=?")
                .param(deviceId).query((rs,n) -> new PendingCancel(rs.getObject("request_id",UUID.class),
                        rs.getObject("connection_id",UUID.class),rs.getObject("marked_at",OffsetDateTime.class).toInstant())).list());
    }
}
