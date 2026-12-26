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

    private final java.util.function.BooleanSupplier voiceAvailable;

    ChatStore(JdbcClient jdbc, ToolHistory tools) {
        this(jdbc, tools, () -> false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    ChatStore(JdbcClient jdbc, ToolHistory tools, dev.jarvis.server.speech.SpeechService speech) {
        this(jdbc, tools, speech::localVoiceAvailable);
    }

    private ChatStore(JdbcClient jdbc, ToolHistory tools, java.util.function.BooleanSupplier available) {
        this.voiceAvailable = available;
        this.jdbc = jdbc;
        this.tools = tools;
    }

    void lockOwner(UUID owner) {
        jdbc.sql("SELECT id FROM users WHERE id=? FOR NO KEY UPDATE").param(owner).query(UUID.class).single();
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
                SELECT EXISTS(SELECT 1 FROM ai_requests r WHERE r.conversation_id=?
                    AND r.status IN ('QUEUED','RUNNING','WAITING_TOOL')
                    AND NOT EXISTS(SELECT 1 FROM loop_runs l WHERE l.request_id=r.id AND l.state='WAITING_USER'))
                """).param(conversation).query(Boolean.class).single();
    }

    Optional<UUID> controlTarget(UUID owner, UUID conversation, UUID device) {
        if (device == null) return Optional.empty();
        return jdbc.sql("""
                SELECT r.id FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
                WHERE c.owner_id=? AND r.conversation_id=? AND r.device_id=? AND r.nexa_target_id IS NULL
                  AND r.status IN ('QUEUED','RUNNING','WAITING_TOOL')
                  AND NOT EXISTS(SELECT 1 FROM loop_runs l WHERE l.request_id=r.id AND l.state='WAITING_USER')
                  AND NOT EXISTS (SELECT 1 FROM ai_requests n WHERE n.conversation_id=r.conversation_id
                        AND n.nexa_target_id IS NOT NULL AND n.status IN ('QUEUED','RUNNING','WAITING_TOOL'))
                """).params(owner, conversation, device).query(UUID.class).optional();
    }

    Optional<UUID> previousAnswer(Row command) {
        if (command.device() == null) return Optional.empty();
        return jdbc.sql("""
                SELECT r.id FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
                WHERE c.owner_id=? AND r.conversation_id=? AND r.device_id=? AND r.created_at < ?
                  AND r.status='SUCCEEDED' AND r.nexa_action IS NULL
                  AND EXISTS(SELECT 1 FROM messages m WHERE m.request_id=r.id AND m.kind IN ('REPLY','TOOL_RESULT')
                      AND length(btrim(m.content))>0)
                ORDER BY r.created_at DESC,r.id DESC LIMIT 1
                """).params(command.owner(), command.conversation(), command.device(), command.createdAt())
                .query(UUID.class).optional();
    }

    void nexaAction(UUID id, String action) {
        jdbc.sql("UPDATE ai_requests SET nexa_action=? WHERE id=?").params(action,id).update();
    }

    boolean claimNexaUi(UUID id) {
        return jdbc.sql("""
                UPDATE ai_requests SET nexa_consumed_at=clock_timestamp()
                WHERE id=? AND status='SUCCEEDED' AND nexa_consumed_at IS NULL
                  AND updated_at>=clock_timestamp()-interval '2 minutes'
                """).param(id).update() == 1;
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

    UUID enqueue(UUID conversation, UUID key, String provider, String model, UUID device, String input, boolean consent, UUID controlTarget) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ai_requests(id,conversation_id,client_request_id,provider,model,device_id,cloud_consent,status,cloud_scope,nexa_target_id)
                VALUES (?,?,?,?,?,?,?,'QUEUED',CASE WHEN ? = 'deepseek' THEN '{}'::jsonb ELSE NULL END,?)
                """).params(id, conversation, key, provider, model).param(device).param(consent).param(provider).param(controlTarget).update();
        message(id, conversation, "USER", input);
        if (device != null && controlTarget == null) {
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

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ReplyPresentationStore replyPresentations;

    Turn view(Row row) {
        if (row.tool() == null && "deepseek".equals(row.provider()) && row.reply() != null
                && ChatText.claimsDeviceAction(row.reply())) {
            return new Turn(row.id(), row.provider(), row.model(), State.FAILED, "UNVERIFIED_ACTION_CLAIM",
                    row.input(), null, null, row.createdAt(), row.inputTokens(), row.outputTokens(), null, row.actualModel(), null,null);
        }
        return new Turn(row.id(), row.provider(), row.model(), row.status(), row.error(), row.input(), row.reply(),
                row.result(), row.createdAt(), row.inputTokens(), row.outputTokens(),
                row.tool() == null ? null : tools.get(row.owner(), row.tool()),row.actualModel(),
                row.nexaConsumedAt() == null ? row.nexaAction() : null,replyPresentations==null?null:replyPresentations.brief(row.owner(),row.id(),row.reply()));
    }

    Optional<UUID> next(boolean control) {
        return jdbc.sql("""
                SELECT id FROM ai_requests WHERE status='QUEUED' AND (nexa_target_id IS NOT NULL)=?
                ORDER BY created_at,id LIMIT 1
                """).param(control).query(UUID.class).optional();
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

    List<UUID> running(boolean control) {
        return jdbc.sql("SELECT id FROM ai_requests WHERE status='RUNNING' AND (nexa_target_id IS NOT NULL)=?")
                .param(control).query(UUID.class).list();
    }

    List<AiProvider.ContextMessage> context(Row turn, int limit) {
        var pairs = jdbc.sql("""
                SELECT u.content AS input,m.content AS reply
                FROM ai_requests r JOIN messages u ON u.request_id=r.id AND u.kind='USER'
                JOIN messages m ON m.request_id=r.id AND m.kind='REPLY'
                WHERE r.conversation_id=? AND r.provider=? AND r.status='SUCCEEDED'
                  AND (r.provider = 'mock' OR r.cloud_consent)
                  AND NOT EXISTS(SELECT 1 FROM agent_tasks a WHERE a.id=r.id)
                  AND r.tool_request_id IS NULL AND r.nexa_action IS NULL AND r.created_at < ?
                ORDER BY r.created_at DESC,r.id DESC LIMIT ?
                """).params(turn.conversation(), turn.provider(), turn.createdAt(), limit / 2)
                .query((row, index) -> List.of(new AiProvider.ContextMessage("assistant", LocalPageCitations.forModel(row.getString("reply"))),
                        new AiProvider.ContextMessage("user", row.getString("input")))).list();
        var context = new ArrayList<AiProvider.ContextMessage>();
        for (var pair : pairs) {
            if (!"qwen".equals(turn.provider()) || !ChatText.claimsDeviceAction(pair.getFirst().content())) {
                context.addAll(pair);
            }
        }
        return context;
    }

    List<NativeConversationContext.PriorTurn> nativeHistory(Row turn, OffsetDateTime since, int limit) {
        return jdbc.sql("""
                SELECT r.id, r.created_at, u.content AS input, m.content AS reply, t.content AS tool_result,
                       (r.tool_request_id IS NOT NULL OR EXISTS (
                           SELECT 1 FROM loop_calls lc
                           WHERE lc.request_id = r.id AND lc.state = 'FINAL' AND lc.result->>'status' = 'verified'
                       )) AS verified_action
                FROM ai_requests r
                JOIN conversations c ON c.id = r.conversation_id
                JOIN messages u ON u.request_id = r.id AND u.kind = 'USER'
                JOIN messages m ON m.request_id = r.id AND m.kind = 'REPLY'
                LEFT JOIN messages t ON t.request_id = r.id AND t.kind = 'TOOL_RESULT'
                WHERE r.conversation_id = ? AND c.owner_id = ? AND r.provider = 'deepseek'
                  AND r.cloud_consent AND r.status = 'SUCCEEDED' AND r.nexa_action IS NULL
                  AND NOT r.owner_reported_failure AND r.device_id IS NOT DISTINCT FROM CAST(? AS uuid)
                  AND COALESCE(r.consent_revision,0)=COALESCE((SELECT revision FROM owner_cloud_consents
                    WHERE owner_id=c.owner_id AND provider=r.provider),0)
                  AND r.created_at < ?
                  AND (CAST(? AS timestamptz) IS NULL OR r.created_at >= CAST(? AS timestamptz))
                ORDER BY r.created_at ASC, r.id ASC
                LIMIT ?
                """)
                .param(turn.conversation()).param(turn.owner()).param(turn.device()).param(turn.createdAt())
                .param(since).param(since).param(limit)
                .query((rs, idx) -> new NativeConversationContext.PriorTurn(
                        rs.getObject("id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("input"),
                        LocalPageCitations.forModel(rs.getString("reply")),
                        rs.getString("tool_result"),
                        rs.getBoolean("verified_action"), nativeExchanges(rs.getObject("id", UUID.class))))
                .list();
    }

    private List<NativeMessage> nativeExchanges(UUID request) {
        var mapper = dev.jarvis.shared.protocol.AgentProtocol.mapper();
        return jdbc.sql("""
                SELECT role,content,tool_calls::text,tool_call_id FROM loop_messages
                WHERE request_id=:id AND COALESCE(content,'') !~ :internal
                  AND ordinal >= COALESCE((SELECT max(ordinal) FROM loop_messages
                      WHERE request_id=:id AND role='user' AND COALESCE(content,'') !~ :internal), 0)
                ORDER BY ordinal
                """)
            // The server's own notes to the model are not what the Owner said (1135 e733588: "mở máy tính" was replaced by one).
            .param("id", request).param("internal", LoopCoordinator.INTERNAL_NOTES).query((rs,n) -> {
                try {
                    String raw = rs.getString("tool_calls");
                    List<NativeToolCall> calls = raw == null ? List.of() : List.of(mapper.readValue(raw, NativeToolCall[].class));
                    return new NativeMessage(rs.getString("role"),rs.getString("content"),calls,rs.getString("tool_call_id"));
                } catch (java.io.IOException corrupt) { throw new SQLException("Invalid protected native history",corrupt); }
            }).list();
    }

    void failureDetails(UUID id, String diagnostic, com.fasterxml.jackson.databind.JsonNode shape) {
        jdbc.sql("UPDATE ai_requests SET failure_diagnostic=?,failure_tools=? WHERE id=?")
                .param(FailureDetails.diagnostic(diagnostic)).param(FailureDetails.tools(shape)).param(id).update();
    }

    void promptMetadata(UUID id, String promptDigest, String catalog) {
        jdbc.sql("UPDATE ai_requests SET prompt_digest=?,catalog_digest=? WHERE id=?")
                .params(promptDigest,FailureDetails.fingerprint(catalog),id).update();
    }

    void decision(UUID id, String type) {
        if (!java.util.Set.of("ACTION", "CHAT", "CLARIFICATION", "NO_ACTION", "GUIDED_HELP", "HANDOFF").contains(type)) throw new IllegalArgumentException("Invalid decision type");
        jdbc.sql("UPDATE ai_requests SET decision_type=? WHERE id=?").params(type,id).update();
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
        if (next == State.SUCCEEDED && row.device() != null && voiceAvailable.getAsBoolean()) {
            // Voice submissions are scoped to this Owner, turn and device. Never replay old turns.
            jdbc.sql("""
                INSERT INTO speech_jobs(id,device_id,turn_id,phase)
                SELECT ?,a.device_id,a.id,'FINAL' FROM ai_requests a
                JOIN devices d ON d.id=a.device_id AND d.owner_id=? AND d.revoked_at IS NULL
                JOIN voice_settings v ON v.device_id=d.id AND v.enabled AND v.automatic
                WHERE a.id=? AND a.device_id=? AND a.created_at>=v.enabled_at
                  AND (v.include_chat OR EXISTS (SELECT 1 FROM voice_submissions s
                     WHERE s.owner_id=d.owner_id AND s.request_id=a.id AND s.conversation_id=a.conversation_id))
                ON CONFLICT(turn_id,phase) DO NOTHING
                """).params(UUID.randomUUID(),row.owner(),row.id(),row.device()).update();
        }
    }

    void taskSummary(UUID request, UUID conversation, String content) {
        String bounded = content.length() > 4000 ? content.substring(0,4000) : content;
        jdbc.sql("INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,'TOOL_RESULT',?) ON CONFLICT(request_id,kind) DO UPDATE SET content=EXCLUDED.content,created_at=clock_timestamp()")
                .params(UUID.randomUUID(),conversation,request,bounded).update();
    }

    void controlReply(Row row, String text) {
        jdbc.sql("""
                INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,'REPLY',?)
                ON CONFLICT(request_id,kind) DO UPDATE SET content=EXCLUDED.content
                """).params(UUID.randomUUID(), row.conversation(), row.id(), text).update();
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
                row.getObject("input_tokens", Integer.class), row.getObject("output_tokens", Integer.class),row.getString("actual_model"),
                row.getObject("nexa_target_id", UUID.class), row.getString("nexa_action"),
                row.getObject("nexa_consumed_at", OffsetDateTime.class));
    }

    enum State { QUEUED, RUNNING, WAITING_TOOL, SUCCEEDED, FAILED, CANCELLED }
    record Conversation(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }
    record Turn(UUID id, String provider, String model, State status, String errorCode, String input, String reply,
                String toolResult, OffsetDateTime createdAt, Integer inputTokens, Integer outputTokens,
                ToolHistory.View tool,String actualModel, String nexaAction,String briefReply) {
    }
    record Row(UUID id, UUID conversation, UUID owner, UUID device, String provider, String model, State status,
               String error, UUID tool, String input, String reply, String result, OffsetDateTime createdAt, boolean consent,
               Integer inputTokens, Integer outputTokens,String actualModel, UUID nexaTarget, String nexaAction,
               OffsetDateTime nexaConsumedAt) {
    }
}
