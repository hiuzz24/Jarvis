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
        return reserve(row.owner(),row.id(),UUID.randomUUID(),model,tokens);
    }

    @org.springframework.transaction.annotation.Transactional(noRollbackFor=AiProvider.Failure.class)
    public UUID reserveImage(UUID owner,int questionBytes) {
        jdbc.sql("SELECT id FROM users WHERE id=? FOR UPDATE").param(owner).query(UUID.class).single();
        UUID receipt=UUID.randomUUID();
        // Independent request, no chat row. Reserve a conservative image and response allowance.
        String error=reserve(owner,null,receipt,DeepSeekCloudProvider.MODEL,
                4096+questionBytes+Math.min(limits.maxOutputTokens(),1000));
        if(error!=null)throw new AiProvider.Failure(error);
        return receipt;
    }

    void recordImage(UUID receipt,AiProvider.Usage actual){
        if(actual!=null)jdbc.sql("UPDATE ai_usage SET input_tokens=?,output_tokens=? WHERE id=? AND request_id IS NULL")
                .params(actual.inputTokens(),actual.outputTokens(),receipt).update();
    }

    /** True while the last minute is full; a run that already started waits for it instead of failing. */
    boolean minuteIsFull(UUID owner) {
        return jdbc.sql("""
                SELECT count(*) FROM ai_usage WHERE owner_id=? AND created_at>clock_timestamp()-interval '1 minute'
                """).param(owner).query(Integer.class).single() >= limits.cloudRequestsPerMinute();
    }

    private String reserve(UUID owner,UUID request,UUID receipt,String model,int tokens) {
        if (minuteIsFull(owner)) {
            return "CLOUD_RATE_LIMIT";
        }
        // Zero disables the local daily cap; usage accounting remains active.
        if (limits.cloudTokensPerDay() > 0) {
        long consumed = jdbc.sql("""
                SELECT coalesce(sum(coalesce(input_tokens::bigint + output_tokens, reserved_tokens)),0)
                FROM ai_usage WHERE owner_id=?
                  AND created_at >= (date_trunc('day', clock_timestamp() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC')
                """).param(owner).query(Long.class).single();
        if (consumed + tokens > limits.cloudTokensPerDay()) {
            return "CLOUD_TOKEN_BUDGET";
        }
        }
        jdbc.sql("INSERT INTO ai_usage(id,owner_id,request_id,model,reserved_tokens) VALUES (?,?,?,?,?)")
                .params(receipt, owner, request, model, tokens).update();
        return null;
    }

    void record(UUID id, AiProvider.Usage usage) {
        if (usage != null) {
            jdbc.sql("UPDATE ai_usage SET input_tokens=?,output_tokens=?,cache_hit_tokens=?,cache_miss_tokens=? WHERE id=(SELECT id FROM ai_usage WHERE request_id=? AND input_tokens IS NULL ORDER BY created_at DESC LIMIT 1)")
                    .param(usage.inputTokens()).param(usage.outputTokens())
                    .param(usage.cacheHitTokens()).param(usage.cacheMissTokens())
                    .param(id).update();
        }
    }
}
