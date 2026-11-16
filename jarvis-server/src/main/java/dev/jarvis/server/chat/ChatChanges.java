package dev.jarvis.server.chat;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
public class ChatChanges {
    private final JdbcClient jdbc;

    ChatChanges(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long revision(UUID owner) {
        return jdbc.sql("SELECT chat_revision FROM users WHERE id = ?").param(owner).query(Long.class).optional()
                .orElse(0L);
    }

    public long speechRevision(UUID owner) {
        return jdbc.sql("SELECT speech_revision FROM users WHERE id=?").param(owner).query(Long.class).optional().orElse(0L);
    }

    public java.util.List<TaskStatus> taskStatuses(UUID owner) {
        return jdbc.sql("""
                SELECT t.id,t.state,t.updated_at,s.id AS step_id,s.state AS step_state
                FROM agent_tasks t JOIN ai_requests a ON a.id=t.id JOIN conversations c ON c.id=a.conversation_id
                LEFT JOIN LATERAL (
                    SELECT id,state FROM agent_task_steps WHERE task_id=t.id AND state NOT IN ('READY','SKIPPED')
                    ORDER BY position DESC LIMIT 1
                ) s ON true WHERE c.owner_id=?
                ORDER BY t.updated_at DESC,t.id LIMIT 12
                """).param(owner).query((row,n) -> new TaskStatus(row.getObject("id",UUID.class),
                        row.getString("state"),row.getObject("step_id",UUID.class),row.getString("step_state"),
                        row.getObject("updated_at",java.time.OffsetDateTime.class))).list();
    }

    public record TaskStatus(UUID taskId,String state,UUID stepId,String stepState,java.time.OffsetDateTime updatedAt) {}
}
