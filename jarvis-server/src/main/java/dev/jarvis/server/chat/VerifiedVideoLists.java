package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
class VerifiedVideoLists {
    private static final String SCOPED = """
            SELECT s.id, s.verified_result::text AS result
            FROM agent_task_steps s
            JOIN ai_requests r ON r.id=s.task_id
            JOIN conversations c ON c.id=r.conversation_id
            WHERE c.owner_id=? AND r.conversation_id=? AND r.device_id=? AND r.cloud_consent
              AND r.id<>? AND r.provider=? AND s.tool_code='youtube_entities' AND s.state='SUCCEEDED'
              AND s.verified_result->>'status'='FOUND'
              AND s.updated_at>=clock_timestamp()-interval '15 minutes'
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    VerifiedVideoLists(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Evidence> latest(ChatStore.Row row) {
        if (row.device() == null) return Optional.empty();
        return query(row, SCOPED + " ORDER BY s.updated_at DESC,s.id DESC LIMIT 1").optional();
    }

    Optional<Evidence> find(ChatStore.Row row, UUID id) {
        if (row.device() == null) return Optional.empty();
        return query(row, SCOPED + " AND s.id=?", id).optional();
    }

    private JdbcClient.MappedQuerySpec<Evidence> query(ChatStore.Row row, String sql, Object... extra) {
        var statement = jdbc.sql(sql).params(row.owner(), row.conversation(), row.device(), row.id(),row.provider());
        for (var param : extra) statement.param(param);
        return statement.query((rs, index) -> {
            try {
                return new Evidence(rs.getObject("id", UUID.class), json.readTree(rs.getString("result")));
            } catch (java.io.IOException corrupt) {
                throw new java.sql.SQLException("Invalid verified video evidence", corrupt);
            }
        });
    }

    Optional<JsonNode> lastOpened(ChatStore.Row row, Evidence evidence) {
        if (row.device() == null) return Optional.empty();
        return jdbc.sql("""
                SELECT s.verified_result::text AS result FROM agent_task_steps s
                JOIN ai_requests r ON r.id=s.task_id JOIN conversations c ON c.id=r.conversation_id
                WHERE c.owner_id=? AND r.conversation_id=? AND r.device_id=? AND r.id<>?
                  AND r.cloud_consent AND r.provider=? AND s.state='SUCCEEDED' AND s.tool_code='browser_open_in'
                  AND s.updated_at>=clock_timestamp()-interval '15 minutes'
                  AND EXISTS (SELECT 1 FROM jsonb_array_elements(CAST(? AS jsonb)) v
                    WHERE v->>'url'=s.verified_result->>'url')
                ORDER BY s.updated_at DESC,s.id DESC LIMIT 1
                """).params(row.owner(),row.conversation(),row.device(),row.id(),row.provider(),evidence.result().path("videos").toString())
                .query((rs,index) -> {
                    try { return json.readTree(rs.getString("result")); }
                    catch (java.io.IOException corrupt) { throw new java.sql.SQLException("Invalid opened video evidence",corrupt); }
                }).optional();
    }

    JsonNode context(Evidence evidence) {
        var result = json.createObjectNode();
        var items = result.putArray("items");
        for (var video : evidence.result().path("videos")) {
            String title = video.path("title").asText();
            items.addObject().put("index",items.size()+1).put("title",ChatText.containsCredential(title) ? "" : title);
        }
        String channel = evidence.result().path("channel").path("title").asText();
        if (!channel.isBlank() && !ChatText.containsCredential(channel)) result.put("channel",channel);
        return result;
    }

    record Evidence(UUID id, JsonNode result) {}
}
