package dev.jarvis.server.chat;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
class AiUsage {
    private final JdbcClient jdbc;
    private final AiSettings.Limits limits;

    AiUsage(JdbcClient jdbc, AiSettings settings) {
        this.jdbc = jdbc;
        this.limits = settings.limits();
    }

    String reserve(ChatStore.Row row, String model, int tokens) {
        int recent = jdbc.sql("""
                SELECT count(*) FROM ai_usage WHERE owner_id=? AND created_at>clock_timestamp()-interval '1 minute'
                """).param(row.owner()).query(Integer.class).single();
        if (recent >= limits.cloudRequestsPerMinute()) {
            return "CLOUD_RATE_LIMIT";
        }
        // Zero disables the local daily cap; usage accounting remains active.
        if (limits.cloudTokensPerDay() > 0) {
        long consumed = jdbc.sql("""
                SELECT coalesce(sum(coalesce(input_tokens::bigint + output_tokens, reserved_tokens)),0)
                FROM ai_usage WHERE owner_id=?
                  AND created_at >= (date_trunc('day', clock_timestamp() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC')
                """).param(row.owner()).query(Long.class).single();
        if (consumed + tokens > limits.cloudTokensPerDay()) {
            return "CLOUD_TOKEN_BUDGET";
        }
        }
        jdbc.sql("INSERT INTO ai_usage(id,owner_id,request_id,model,reserved_tokens) VALUES (?,?,?,?,?)")
                .params(UUID.randomUUID(), row.owner(), row.id(), model, tokens).update();
        return null;
    }

    void record(UUID id, AiProvider.Usage usage) {
        if (usage != null) {
            jdbc.sql("UPDATE ai_usage SET input_tokens=?,output_tokens=? WHERE id=(SELECT id FROM ai_usage WHERE request_id=? AND input_tokens IS NULL ORDER BY created_at DESC LIMIT 1)")
                    .params(usage.inputTokens(), usage.outputTokens(), id).update();
        }
    }
}
