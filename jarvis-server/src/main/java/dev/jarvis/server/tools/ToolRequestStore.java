package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.audit.AuditEvents.Kind;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class ToolRequestStore {

    private static final String DETAILS = """
            SELECT r.*, t.code AS tool_code, t.risk_level AS tool_risk, d.name AS device_name,
                   a.id AS approval_id, a.status AS approval_status, a.expires_at AS approval_expires, a.decided_at,
                   e.id AS execution_id, e.connection_id, e.expires_at AS execution_expires,
                   e.dispatched_at, e.accepted_at, e.finished_at, e.output
            FROM tool_requests r JOIN tools t ON t.id = r.tool_id JOIN devices d ON d.id = r.device_id
            LEFT JOIN approvals a ON a.request_id = r.id LEFT JOIN tool_executions e ON e.request_id = r.id
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AuditEvents audit;

    ToolRequestStore(JdbcClient jdbc, ObjectMapper json, AuditEvents audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
    }

    OffsetDateTime now() {
        return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
    }

    void lockOwner(UUID owner) {
        // Serialize owner work without blocking audit/relationship foreign-key checks.
        jdbc.sql("SELECT id FROM users WHERE id = ? FOR NO KEY UPDATE").param(owner).query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    Optional<UUID> owner(UUID id) {
        return jdbc.sql("SELECT owner_id FROM tool_requests WHERE id = ?").param(id).query(UUID.class).optional();
    }

    Optional<Row> replay(UUID owner, UUID key) {
        return jdbc.sql(DETAILS + "WHERE r.owner_id = ? AND r.idempotency_key = ?")
                .params(owner, key).query(this::read).optional();
    }

    Optional<Row> lock(UUID id) {
        // The lock and detail query are separate so concurrent changes to the left-joined rows are visible.
        return jdbc.sql("SELECT id FROM tool_requests WHERE id = ? FOR UPDATE").param(id).query(UUID.class).optional()
                .flatMap(locked -> jdbc.sql(DETAILS + "WHERE r.id = ?").param(locked).query(this::read).optional());
    }

    Optional<UUID> executionId(UUID owner, UUID request) {
        return jdbc.sql("""
                SELECT e.id FROM tool_executions e JOIN tool_requests r ON r.id=e.request_id
                WHERE r.owner_id=? AND r.id=?
                """).params(owner, request).query(UUID.class).optional();
    }

    ToolHistory.View view(UUID owner, UUID id) {
        return jdbc.sql(DETAILS + "WHERE r.owner_id = ? AND r.id = ?")
                .params(owner, id).query(this::read).optional().map(Row::view)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tool request not found."));
    }

    List<ToolHistory.View> history(UUID owner) {
        return jdbc.sql(DETAILS + "WHERE r.owner_id = ? ORDER BY r.created_at DESC, r.id DESC LIMIT 50")
                .param(owner).query(this::read).list().stream().map(Row::view).toList();
    }

    UUID create(UUID owner, UUID device, UUID tool, UUID key, JsonNode input, UUID grant,
                dev.jarvis.shared.protocol.ApplicationProtocol.Entry application) {
        return create(owner, device, tool, key, input, grant, false, application);
    }

    UUID create(UUID owner, UUID device, UUID tool, UUID key, JsonNode input, UUID grant, boolean aiAuto,
                dev.jarvis.shared.protocol.ApplicationProtocol.Entry application) {
        UUID id = UUID.randomUUID();
        var state = grant == null ? ToolState.CREATED : ToolState.QUEUED;
        var deadline = grant == null ? null : now().plusSeconds(20);
        jdbc.sql("""
                INSERT INTO tool_requests (id, owner_id, device_id, tool_id, idempotency_key, arguments,
                    status, queue_until, trusted_grant_id, application_snapshot)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, CAST(? AS jsonb))
                """).params(id, owner, device, tool, key, input.toString(), state.name())
                .param(deadline).param(grant).param(application == null ? null : json.valueToTree(application).toString()).update();
        audit.record(Kind.TOOL_REQUEST_CREATED, owner, device, id);
        if (grant != null) {
            audit.record(aiAuto ? Kind.TOOL_AI_AUTO_QUEUED : Kind.TOOL_TRUSTED_QUEUED, owner, device, id);
        }
        return id;
    }

    void openApproval(UUID requestId, OffsetDateTime expires) {
        jdbc.sql("""
                INSERT INTO approvals (id, request_id, status, expires_at) VALUES (?, ?, 'PENDING', ?)
                """).params(UUID.randomUUID(), requestId, expires).update();
        change(requestId, ToolState.CREATED, ToolState.PENDING_APPROVAL, null, null);
    }

    Optional<UUID> requestForApproval(UUID owner, UUID approvalId) {
        return jdbc.sql("""
                SELECT r.id FROM approvals a JOIN tool_requests r ON r.id = a.request_id
                WHERE a.id = ? AND r.owner_id = ?
                """).params(approvalId, owner).query(UUID.class).optional();
    }

    void decide(Row row, ApprovalDecision decision, OffsetDateTime now) {
        jdbc.sql("UPDATE approvals SET status = ?, decided_at = ? WHERE request_id = ? AND status = 'PENDING'")
                .params(decision.name(), now, row.view.id()).update();
        switch (decision) {
            case APPROVED -> {
                change(row.view.id(), ToolState.PENDING_APPROVAL, ToolState.QUEUED, null, now.plusSeconds(20));
                audit(row, Kind.TOOL_APPROVED);
            }
            case DENIED -> {
                change(row.view.id(), ToolState.PENDING_APPROVAL, ToolState.DENIED, null, null);
                audit(row, Kind.TOOL_DENIED);
            }
            case EXPIRED -> {
                change(row.view.id(), ToolState.PENDING_APPROVAL, ToolState.EXPIRED, "APPROVAL_EXPIRED", null);
                audit(row, Kind.TOOL_EXPIRED);
            }
            default -> throw new IllegalArgumentException("Decision is still pending");
        }
    }

    List<UUID> pendingExpiry() {
        return jdbc.sql("""
                SELECT request_id FROM approvals WHERE status = 'PENDING' AND expires_at <= clock_timestamp()
                ORDER BY expires_at LIMIT 32
                """).query(UUID.class).list();
    }

    List<UUID> queued() {
        return jdbc.sql("SELECT id FROM tool_requests WHERE status = 'QUEUED' ORDER BY created_at, id LIMIT 8")
                .query(UUID.class).list();
    }

    List<UUID> running() {
        return jdbc.sql("SELECT id FROM tool_requests WHERE status = 'RUNNING' ORDER BY created_at")
                .query(UUID.class).list();
    }

    List<UUID> runningOn(UUID connection) {
        return jdbc.sql("""
                SELECT request_id FROM tool_executions WHERE connection_id = ? AND finished_at IS NULL
                """).param(connection).query(UUID.class).list();
    }

    boolean hasOtherRunningOnDevice(UUID deviceId, UUID excludeRequestId) {
        if (deviceId == null) return false;
        if (excludeRequestId == null) {
            return Boolean.TRUE.equals(jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM tool_requests WHERE device_id = ? AND status = 'RUNNING')
                    """).param(deviceId).query(Boolean.class).single());
        }
        return Boolean.TRUE.equals(jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM tool_requests WHERE device_id = ? AND status = 'RUNNING' AND id <> ?)
                """).params(deviceId, excludeRequestId).query(Boolean.class).single());
    }

    List<UUID> executionExpiry() {
        return jdbc.sql("""
                SELECT request_id FROM tool_executions WHERE finished_at IS NULL AND expires_at <= clock_timestamp()
                ORDER BY expires_at LIMIT 32
                """).query(UUID.class).list();
    }

    void stopQueued(Row row, ToolState status, String error) {
        change(row.view.id(), ToolState.QUEUED, status, error, null);
        audit(row, status == ToolState.EXPIRED ? Kind.TOOL_EXPIRED : Kind.TOOL_FINISHED);
    }

    void claim(Row row, UUID connection, OffsetDateTime now, OffsetDateTime expires) {
        change(row.view.id(), ToolState.QUEUED, ToolState.RUNNING, null, null);
        jdbc.sql("""
                INSERT INTO tool_executions (id, request_id, connection_id, claimed_at, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """).params(UUID.randomUUID(), row.view.id(), connection, now, expires).update();
    }

    void dispatched(Row row, OffsetDateTime now) {
        jdbc.sql("UPDATE tool_executions SET dispatched_at = ? WHERE request_id = ? AND dispatched_at IS NULL")
                .params(now, row.view.id()).update();
        audit(row, Kind.TOOL_DISPATCHED);
    }

    void accepted(Row row, OffsetDateTime now) {
        jdbc.sql("UPDATE tool_executions SET accepted_at = ? WHERE request_id = ? AND accepted_at IS NULL")
                .params(now, row.view.id()).update();
    }

    /** Append evidence once to the accepted, finished request. No change to status, error or timestamps. */
    void recordInterruption(Row row, JsonNode counts) {
        jdbc.sql("""
                UPDATE tool_executions SET output = CAST(? AS jsonb)
                WHERE request_id = ? AND connection_id = ? AND accepted_at IS NOT NULL
                  AND finished_at IS NOT NULL AND output IS NULL
                """).params(counts.toString(),row.view().id(),row.connection()).update();
    }

    void finish(Row row, ToolState status, String error, JsonNode output, OffsetDateTime now) {
        change(row.view.id(), ToolState.RUNNING, status, error, null);
        // Only definite pre-send cancellation may release a claim without an Agent terminal receipt.
        if (status == ToolState.CANCELLED && row.view.execution().dispatchedAt() == null) {
            jdbc.sql("DELETE FROM device_execution_fences WHERE request_id=?").param(row.view.id()).update();
        }
        jdbc.sql("UPDATE tool_executions SET finished_at = ?, output = CAST(? AS jsonb) WHERE request_id = ?")
                .param(now).param(output == null ? null : output.toString()).param(row.view.id()).update();
        audit(row, Kind.TOOL_FINISHED);
    }

    private void change(UUID id, ToolState from, ToolState to, String error, OffsetDateTime queueUntil) {
        from.requireTransitionTo(to);
        int changed = jdbc.sql("""
                UPDATE tool_requests SET status = ?, error_code = ?, queue_until = ?, updated_at = clock_timestamp()
                WHERE id = ? AND status = ?
                """).param(to.name()).param(error).param(queueUntil).param(id).param(from.name()).update();
        if (changed != 1) {
            throw new IllegalStateException("Tool request changed before its transition");
        }
    }

    private void audit(Row row, Kind kind) {
        audit.record(kind, row.owner, row.view.deviceId(), row.view.id());
    }

    private Row read(ResultSet row, int index) throws SQLException {
        try {
            UUID approvalId = uuid(row, "approval_id");
            var approval = approvalId == null ? null : new ToolHistory.Approval(approvalId,
                    ApprovalDecision.valueOf(row.getString("approval_status")), time(row, "approval_expires"),
                    time(row, "decided_at"));
            String output = row.getString("output");
            var execution = uuid(row, "execution_id") == null ? null : new ToolHistory.Execution(
                    time(row, "dispatched_at"), time(row, "accepted_at"), time(row, "finished_at"),
                    output == null ? null : json.readTree(output));
            var grant = uuid(row, "trusted_grant_id");
            String app = row.getString("application_snapshot");
            var application = app == null ? null : json.readValue(app, dev.jarvis.shared.protocol.ApplicationProtocol.Entry.class);
            var view = new ToolHistory.View(uuid(row, "id"), uuid(row, "device_id"), row.getString("device_name"),
                    row.getString("tool_code"), json.readTree(row.getString("arguments")),
                    application != null && !application.autoEligible() ? "HIGH" : row.getString("tool_risk"),
                    ToolState.valueOf(row.getString("status")), row.getString("error_code"), time(row, "created_at"),
                    time(row, "updated_at"), approval, execution, grant != null, application);
            return new Row(uuid(row, "owner_id"), time(row, "queue_until"), uuid(row, "connection_id"),
                    time(row, "execution_expires"), grant, view);
        } catch (IOException invalid) {
            throw new SQLException("Invalid persisted tool JSON", invalid);
        }
    }

    private static UUID uuid(ResultSet row, String column) throws SQLException {
        return row.getObject(column, UUID.class);
    }

    private static OffsetDateTime time(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class);
    }

    record Row(UUID owner, OffsetDateTime queueUntil, UUID connection, OffsetDateTime executionExpires,
               UUID trustedGrant, ToolHistory.View view) {
    }
}
