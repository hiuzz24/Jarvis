package dev.jarvis.server.chat;

import dev.jarvis.server.tools.ToolHistory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class ChatStore {

    private static final String TURNS = """
            SELECT r.*, c.owner_id, u.content AS input, m.content AS reply, t.content AS tool_result,
                   b.input_tokens, b.output_tokens
            FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
            JOIN messages u ON u.request_id=r.id AND u.kind='USER'
            LEFT JOIN messages m ON m.request_id=r.id AND m.kind='REPLY'
            LEFT JOIN messages t ON t.request_id=r.id AND t.kind='TOOL_RESULT'
            LEFT JOIN LATERAL (SELECT sum(input_tokens)::integer AS input_tokens,sum(output_tokens)::integer AS output_tokens FROM ai_usage WHERE request_id=r.id) b ON true
            """;
    private final JdbcClient jdbc;
    private final ToolHistory tools;

    ChatStore(JdbcClient jdbc, ToolHistory tools) {
        this.jdbc = jdbc;
        this.tools = tools;
    }

    void lockOwner(UUID owner) {
        jdbc.sql("SELECT id FROM users WHERE id=? FOR UPDATE").param(owner).query(UUID.class).single();
    }

    void geminiScope(UUID id,GeminiPreferences.Scope scope,com.fasterxml.jackson.databind.ObjectMapper json){
        try{jdbc.sql("UPDATE ai_requests SET cloud_scope=CAST(? AS jsonb) WHERE id=? AND provider='gemini'")
            .params(json.writeValueAsString(scope),id).update();}
        catch(java.io.IOException invalid){throw new IllegalStateException(invalid);}
    }
    GeminiPreferences.Scope geminiScope(UUID id,com.fasterxml.jackson.databind.ObjectMapper json){
        String raw=jdbc.sql("SELECT cloud_scope::text FROM ai_requests WHERE id=? AND provider='gemini'").param(id).query(String.class).single();
        try{return json.readValue(raw,GeminiPreferences.Scope.class);}catch(java.io.IOException invalid){throw new AiProvider.Failure("CLOUD_CONSENT_REQUIRED");}
    }
    void actualModel(UUID id,String model){
        jdbc.sql("UPDATE ai_requests SET actual_model=? WHERE id=? AND status='RUNNING'").params(model,id).update();
    }

    void changed(UUID owner, UUID conversation) {
        jdbc.sql("UPDATE users SET chat_revision=chat_revision+1 WHERE id=?").param(owner).update();
        if (conversation != null) {
            jdbc.sql("UPDATE conversations SET updated_at=clock_timestamp() WHERE id=?").param(conversation).update();
        }
    }

    Conversation create(UUID owner, String title) {
        return jdbc.sql("""
                INSERT INTO conversations(id,owner_id,title) VALUES (?,?,?) RETURNING id,title,created_at,updated_at
                """).params(UUID.randomUUID(), owner, title).query(ChatStore::conversation).single();
    }

    List<Conversation> conversations(UUID owner) {
        return jdbc.sql("SELECT * FROM conversations WHERE owner_id=? ORDER BY updated_at DESC,id")
                .param(owner).query(ChatStore::conversation).list();
    }

    void requireConversation(UUID owner, UUID id) {
        if (!jdbc.sql("SELECT EXISTS(SELECT 1 FROM conversations WHERE owner_id=? AND id=?)")
                .params(owner, id).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found.");
        }
    }

    void delete(UUID owner, UUID conversation) {
        requireConversation(owner, conversation);
        jdbc.sql("DELETE FROM conversations WHERE id=? AND owner_id=?").params(conversation, owner).update();
    }

    boolean ownsDevice(UUID owner, UUID device) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE owner_id=? AND id=?)")
                .params(owner, device).query(Boolean.class).single();
    }

    boolean busy(UUID conversation) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM ai_requests WHERE conversation_id=?
                    AND status IN ('QUEUED','RUNNING','WAITING_TOOL'))
                """).param(conversation).query(Boolean.class).single();
    }

    int pending(UUID owner) {
        return jdbc.sql("""
                SELECT count(*) FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
                WHERE c.owner_id=? AND r.status IN ('QUEUED','RUNNING')
                """).param(owner).query(Integer.class).single();
    }

    Optional<Row> replay(UUID conversation, UUID key) {
        return jdbc.sql(TURNS + "WHERE r.conversation_id=? AND r.client_request_id=?")
                .params(conversation, key).query(ChatStore::row).optional();
    }

    UUID enqueue(UUID conversation, UUID key, String provider, String model, UUID device, String input, boolean consent) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ai_requests(id,conversation_id,client_request_id,provider,model,device_id,cloud_consent,status,cloud_scope)
                VALUES (?,?,?,?,?,?,?,'QUEUED',CASE WHEN ?='gemini' THEN '{}'::jsonb ELSE NULL END)
                """).params(id, conversation, key, provider, model).param(device).param(consent).param(provider).update();
        message(id, conversation, "USER", input);
        if (device != null) {
            jdbc.sql("UPDATE speech_jobs SET status='STOPPED',updated_at=clock_timestamp() WHERE device_id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING')")
                    .param(device).update();
        }
        return id;
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql(TURNS + "WHERE r.id=?").param(id).query(ChatStore::row).optional();
    }

    List<Turn> turns(UUID owner, UUID conversation) {
        requireConversation(owner, conversation);
        return jdbc.sql(TURNS + "WHERE r.conversation_id=? AND c.owner_id=? ORDER BY r.created_at,r.id")
                .params(conversation, owner).query(ChatStore::row).list().stream().map(this::view).toList();
    }

    Turn view(Row row) {
        if (row.tool() == null && java.util.Set.of("qwen","gemini").contains(row.provider()) && row.reply() != null
                && ChatText.claimsDeviceAction(row.reply())) {
            return new Turn(row.id(), row.provider(), row.model(), State.FAILED, "UNVERIFIED_ACTION_CLAIM",
                    row.input(), null, null, row.createdAt(), row.inputTokens(), row.outputTokens(), null, row.actualModel());
        }
        return new Turn(row.id(), row.provider(), row.model(), row.status(), row.error(), row.input(), row.reply(),
                row.result(), row.createdAt(), row.inputTokens(), row.outputTokens(),
                row.tool() == null ? null : tools.get(row.owner(), row.tool()),row.actualModel());
    }

    Optional<UUID> next() {
        return jdbc.sql("SELECT id FROM ai_requests WHERE status='QUEUED' ORDER BY created_at,id LIMIT 1")
                .query(UUID.class).optional();
    }

    List<UUID> completedTools() {
        return jdbc.sql("""
                SELECT r.id FROM ai_requests r JOIN tool_requests t ON t.id=r.tool_request_id
                WHERE r.status='WAITING_TOOL' AND (t.status IN ('SUCCEEDED','FAILED','DENIED','EXPIRED','CANCELLED','UNCERTAIN')
                  OR EXISTS(SELECT 1 FROM agent_tasks a WHERE a.id=r.id AND
                    (a.deadline<=clock_timestamp() OR a.state='WAITING_APPROVAL' AND t.status<>'PENDING_APPROVAL')))
                ORDER BY r.created_at LIMIT 16
                """).query(UUID.class).list();
    }

    List<UUID> running() {
        return jdbc.sql("SELECT id FROM ai_requests WHERE status='RUNNING'").query(UUID.class).list();
    }

    List<AiProvider.ContextMessage> context(Row turn, int limit) {
        var pairs = jdbc.sql("""
                SELECT u.content AS input,m.content AS reply
                FROM ai_requests r JOIN messages u ON u.request_id=r.id AND u.kind='USER'
                JOIN messages m ON m.request_id=r.id AND m.kind='REPLY'
                WHERE r.conversation_id=? AND r.provider=? AND r.status='SUCCEEDED'
                  AND (r.provider = 'mock' OR r.cloud_consent)
                  AND NOT EXISTS(SELECT 1 FROM agent_tasks a WHERE a.id=r.id)
                  AND r.tool_request_id IS NULL AND r.created_at < ?
                ORDER BY r.created_at DESC,r.id DESC LIMIT ?
                """).params(turn.conversation(), turn.provider(), turn.createdAt(), limit / 2)
                .query((row, index) -> List.of(new AiProvider.ContextMessage("assistant", row.getString("reply")),
                        new AiProvider.ContextMessage("user", row.getString("input")))).list();
        var context = new ArrayList<AiProvider.ContextMessage>();
        for (var pair : pairs) {
            if (!"qwen".equals(turn.provider()) || !ChatText.claimsDeviceAction(pair.getFirst().content())) {
                context.addAll(pair);
            }
        }
        return context;
    }

    void state(Row row, State next, String error, UUID tool) {
        int changed = jdbc.sql("""
                UPDATE ai_requests SET status=?, error_code=?,tool_request_id=?,updated_at=clock_timestamp()
                WHERE id=? AND status=?
                """).param(next.name()).param(error).param(tool).param(row.id()).param(row.status().name()).update();
        if (changed != 1) {
            throw new IllegalStateException("AI turn changed before its transition");
        }
        changed(row.owner(), row.conversation());
        String phase = next == State.WAITING_TOOL ? "PENDING"
                : next == State.SUCCEEDED || next == State.FAILED ? "FINAL" : null;
        if (phase != null && row.device() != null) {
            int queuedSpeech = jdbc.sql("""
                    INSERT INTO speech_jobs(id,device_id,turn_id,phase)
                    SELECT ?,s.device_id,?,? FROM voice_settings s JOIN ai_requests a ON a.id=?
                    WHERE s.device_id=? AND s.enabled AND s.automatic AND a.created_at>=s.enabled_at
                      AND (s.include_chat OR a.tool_request_id IS NOT NULL OR EXISTS(SELECT 1 FROM agent_tasks t WHERE t.id=a.id))
                      AND (?='FINAL' OR NOT EXISTS(SELECT 1 FROM agent_tasks t WHERE t.id=a.id))
                      AND (?='FINAL' OR EXISTS(SELECT 1 FROM tool_requests t WHERE t.id=a.tool_request_id AND t.status='PENDING_APPROVAL'))
                    ON CONFLICT(turn_id,phase) DO NOTHING
                    """).params(UUID.randomUUID(),row.id(),phase,row.id(),row.device(),phase,phase).update();
            if (queuedSpeech == 1) {
                jdbc.sql("UPDATE users SET speech_revision=speech_revision+1 WHERE id=?").param(row.owner()).update();
            }
        }
    }

    void taskSummary(UUID request, UUID conversation, String content) {
        String bounded = content.length() > 4000 ? content.substring(0,4000) : content;
        jdbc.sql("INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,'TOOL_RESULT',?) ON CONFLICT(request_id,kind) DO UPDATE SET content=EXCLUDED.content,created_at=clock_timestamp()")
                .params(UUID.randomUUID(),conversation,request,bounded).update();
    }

    void message(UUID request, UUID conversation, String kind, String content) {
        jdbc.sql("INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,?,?)")
                .params(UUID.randomUUID(), conversation, request, kind, content).update();
    }

    private static Conversation conversation(ResultSet row, int index) throws SQLException {
        return new Conversation(row.getObject("id", UUID.class), row.getString("title"),
                row.getObject("created_at", OffsetDateTime.class), row.getObject("updated_at", OffsetDateTime.class));
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(row.getObject("id", UUID.class), row.getObject("conversation_id", UUID.class),
                row.getObject("owner_id", UUID.class), row.getObject("device_id", UUID.class),
                row.getString("provider"), row.getString("model"), State.valueOf(row.getString("status")),
                row.getString("error_code"), row.getObject("tool_request_id", UUID.class), row.getString("input"),
                row.getString("reply"), row.getString("tool_result"), row.getObject("created_at", OffsetDateTime.class),
                row.getBoolean("cloud_consent"),
                row.getObject("input_tokens", Integer.class), row.getObject("output_tokens", Integer.class),row.getString("actual_model"));
    }

    enum State { QUEUED, RUNNING, WAITING_TOOL, SUCCEEDED, FAILED, CANCELLED }
    record Conversation(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }
    record Turn(UUID id, String provider, String model, State status, String errorCode, String input, String reply,
                String toolResult, OffsetDateTime createdAt, Integer inputTokens, Integer outputTokens,
                ToolHistory.View tool,String actualModel) {
    }
    record Row(UUID id, UUID conversation, UUID owner, UUID device, String provider, String model, State status,
               String error, UUID tool, String input, String reply, String result, OffsetDateTime createdAt, boolean consent,
               Integer inputTokens, Integer outputTokens,String actualModel) {
    }
}
