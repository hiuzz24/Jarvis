package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Owner-scoped, read-only legacy and native task progress. No execution path. */
@Service
class TaskHistory {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final ToolHistory history;
    TaskHistory(JdbcClient jdbc,ObjectMapper json,ToolHistory history){
        this.jdbc=jdbc;this.json=json;this.history=history;
    }
    private JsonNode goal(UUID id) {
        return jdbc.sql("SELECT safety_goal::text FROM semantic_runs WHERE request_id=?").param(id).query(String.class).optional().map(value->{try{return json.readTree(value);}catch(java.io.IOException bad){throw new IllegalStateException(bad);}}).orElse(null);
    }
    TaskView view(UUID owner, UUID id) {
        return jdbc.sql("""
                SELECT t.*,a.conversation_id,m.content,r.content AS result
                FROM agent_tasks t JOIN ai_requests a ON a.id=t.id JOIN conversations c ON c.id=a.conversation_id
                JOIN messages m ON m.request_id=a.id AND m.kind='USER'
                LEFT JOIN messages r ON r.request_id=a.id AND r.kind='TOOL_RESULT'
                WHERE c.owner_id=? AND t.id=?
                """).params(owner,id).query((rs,n) -> new TaskView(id, rs.getObject("conversation_id",UUID.class),
                        rs.getString("content"), rs.getInt("plan_version"), rs.getString("state"), rs.getString("result"),
                        time(rs,"deadline"), time(rs,"created_at"), time(rs,"updated_at"), publicSteps(owner, id),goal(id)))
                .optional().orElseGet(() -> nativeView(owner,id));
    }

    private TaskView nativeView(UUID owner, UUID id) {
        // Authorize the parent before reading any child call. Never project loop_messages:
        // those contain model context, not a public task journal.
        return jdbc.sql("""
                SELECT l.state,l.deadline,l.updated_at,a.created_at,a.conversation_id,m.content,r.content AS result
                FROM loop_runs l JOIN ai_requests a ON a.id=l.request_id
                JOIN conversations c ON c.id=a.conversation_id
                JOIN messages m ON m.request_id=a.id AND m.kind='USER'
                LEFT JOIN messages r ON r.request_id=a.id AND r.kind='REPLY'
                WHERE l.owner_id=? AND c.owner_id=? AND l.request_id=?
                """).params(owner,owner,id).query((rs,n) -> new TaskView(id,
                        rs.getObject("conversation_id",UUID.class),rs.getString("content"),0,
                        publicState(rs.getString("state")),rs.getString("result"),time(rs,"deadline"),
                        time(rs,"created_at"),time(rs,"updated_at"),nativeSteps(owner,id),null))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found."));
    }

    private static String publicState(String state) {
        return switch (state) {
            case "COMPLETED" -> "SUCCEEDED";
            case "THINKING", "VALIDATING", "EXECUTING" -> "RUNNING";
            case "GUIDED_HELP" -> "NOT_VERIFIED";
            default -> state;
        };
    }

    private List<StepView> nativeSteps(UUID owner, UUID task) {
        return jdbc.sql("""
                SELECT c.tool_call_id,c.ordinal,c.tool_code,c.state,c.tool_request_id,
                       l.updated_at,a.created_at
                FROM loop_calls c JOIN loop_runs l ON l.request_id=c.request_id
                JOIN ai_requests a ON a.id=l.request_id WHERE c.request_id=? ORDER BY c.ordinal
                """).param(task).query((rs,n) -> {
            UUID request=rs.getObject("tool_request_id",UUID.class);
            UUID step=UUID.nameUUIDFromBytes((task+":"+rs.getString("tool_call_id")).getBytes(StandardCharsets.UTF_8));
            // The existing owner-scoped tool ledger owns public arguments, errors and
            // temporary-result expiry. Raw loop receipts must not revive expired data.
            if(request!=null) {
                var view=history.detail(owner,request);
                var ex=view.execution();
                return new StepView(step,rs.getInt("ordinal"),view.toolCode(),view.arguments(),null,
                        view.status().name(),request,null,
                        view.status()==dev.jarvis.server.tools.ToolState.SUCCEEDED && ex!=null ? ex.output() : null,
                        view.errorCode(),view.createdAt(),view.updatedAt());
            }
            String state=switch(rs.getString("state")) {
                case "FINAL" -> "NOT_VERIFIED";
                case "PENDING" -> "QUEUED";
                default -> rs.getString("state");
            };
            return new StepView(step,rs.getInt("ordinal"),rs.getString("tool_code"),json.createObjectNode(),
                    null,state,null,null,null,null,time(rs,"created_at"),time(rs,"updated_at"));
        }).list();
    }

    private List<StepView> publicSteps(UUID owner, UUID task) {
        return steps(task).stream().map(step -> {
            if (!ToolCatalog.temporaryResult(step.code(), step.arguments()) || !"SUCCEEDED".equals(step.state())) return step;
            var execution = history.detail(owner, step.requestId()).execution();
            return new StepView(step.id(), step.position(), step.code(), step.arguments(), step.dependency(),
                    step.state(), step.requestId(), step.permission(), execution == null ? null : execution.output(),
                    step.errorCode(), step.createdAt(), step.updatedAt());
        }).toList();
    }

    private List<StepView> steps(UUID task) {
        return jdbc.sql("SELECT * FROM agent_task_steps WHERE task_id=? ORDER BY position").param(task)
                .query((rs,n) -> new StepView(rs.getObject("id", UUID.class), rs.getInt("position"),rs.getString("tool_code"),
                        read(rs.getString("arguments")),rs.getObject("dependency",UUID.class),rs.getString("state"),
                        rs.getObject("request_id",UUID.class),rs.getString("permission"),read(rs.getString("verified_result")),
                        rs.getString("error_code"),time(rs,"created_at"),time(rs,"updated_at"))).list();
    }

    private JsonNode read(String text) throws SQLException {
        try { return text == null ? null : json.readTree(text); }
        catch (java.io.IOException invalid) { throw new SQLException("Invalid task JSON", invalid); }
    }

    private static OffsetDateTime time(ResultSet row, String field) throws SQLException {
        return row.getObject(field, OffsetDateTime.class);
    }

    record TaskView(UUID id, UUID conversationId, String input, int planVersion, String state, String result,
                    OffsetDateTime deadline, OffsetDateTime createdAt, OffsetDateTime updatedAt, List<StepView> steps, JsonNode goal) {}
    record StepView(UUID id, int position, String code, JsonNode arguments, UUID dependency, String state,
                    UUID requestId, String permission, JsonNode verifiedResult, String errorCode,
                    OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}
