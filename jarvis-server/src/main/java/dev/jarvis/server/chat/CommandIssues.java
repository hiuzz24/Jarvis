package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.OffsetDateTime;
import java.util.*;

@Repository
class CommandIssues {
    static final int LIMIT = 1000;
    private final JdbcClient jdbc;
    CommandIssues(JdbcClient jdbc) { this.jdbc = jdbc; }

    record Sample(UUID id, UUID conversationId, String command, OffsetDateTime at) {}
    record Group(String id, String category, String code, String diagnostic, List<String> tools, UUID deviceId,
                 String provider, String model, String promptDigest, String catalogDigest, int count, int reviewedCount, OffsetDateTime firstSeen,
                 OffsetDateTime lastSeen, List<UUID> requestIds, List<Sample> samples) {}
    record View(OffsetDateTime generatedAt, int days, int limit, boolean truncated, int occurrenceCount, List<Group> groups, List<Performance> performance) {}
    record Performance(String prompt, String catalog, int total, int succeeded, int failed,
                       int measured, long tokens, long meanMillis) {}
    record Occurrence(UUID id, UUID conversationId, UUID deviceId, String provider, String model, String code,
                      String diagnostic, String promptDigest, String catalogDigest, String tools, String category, String command, OffsetDateTime at, boolean reviewed) {}
    private record Key(String category, String code, String diagnostic, List<String> tools, UUID device,
                       String provider, String model, String promptDigest, String catalogDigest) {}

    View list(UUID owner, UUID device, int days, boolean includeReviewed) {
        if (days < 1 || days > 90) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Days must be 1..90.");
        if (device != null && !jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=?)")
                .params(device, owner).query(Boolean.class).single()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var outcomes = """
            WITH outcomes AS (
                SELECT r.id,r.conversation_id,r.device_id,r.provider,coalesce(r.actual_model,r.model) AS model,
                    r.created_at,r.updated_at,r.issue_reviewed_at,r.failure_diagnostic,r.prompt_digest,r.catalog_digest,
                    coalesce(nullif(r.failure_tools,''),dt.code,s.tool_codes,'') AS tool_codes,
                    coalesce(nullif(r.error_code,''),nullif(t.error_code,''),s.error_code) AS code,
                    CASE WHEN r.owner_reported_failure THEN 'OWNER_REPORTED'
                         WHEN t.status='DENIED' OR s.denied THEN 'DENIED'
                         WHEN r.status='CANCELLED' OR r.nexa_action='control_denied' THEN 'CANCELLED'
                         WHEN r.nexa_action IN ('control_blocked','control_only','no_reply','no_device') THEN 'INCOMPLETE'
                         WHEN r.status='FAILED' OR t.status IN ('FAILED','EXPIRED','UNCERTAIN') OR s.failed THEN 'FAILED'
                         WHEN r.decision_type='CLARIFICATION' AND coalesce(s.total,0)=0 AND t.id IS NULL THEN 'CLARIFICATION'
                         WHEN r.decision_type='NO_ACTION' AND coalesce(s.total,0)=0 AND t.id IS NULL THEN 'UNSUPPORTED'
                    END AS category
                FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
                LEFT JOIN tool_requests t ON t.id=r.tool_request_id AND t.owner_id=c.owner_id
                LEFT JOIN tools dt ON dt.id=t.tool_id
                LEFT JOIN LATERAL (
                    SELECT count(*) AS total,string_agg(DISTINCT st.tool_code,',' ORDER BY st.tool_code) AS tool_codes,
                        bool_or(st.state='DENIED' OR tr.status='DENIED') AS denied,
                        bool_or(st.state IN ('FAILED','EXPIRED','UNCERTAIN') OR tr.status IN ('FAILED','EXPIRED','UNCERTAIN')) AS failed,
                        max(coalesce(nullif(st.error_code,''),nullif(tr.error_code,''))) AS error_code
                    FROM agent_task_steps st
                    LEFT JOIN tool_requests tr ON tr.id=st.request_id AND tr.owner_id=c.owner_id
                    WHERE st.task_id=r.id
                ) s ON true
                WHERE c.owner_id=:owner AND (CAST(:device AS uuid) IS NULL OR r.device_id=CAST(:device AS uuid))
                    AND r.status IN ('FAILED','SUCCEEDED','CANCELLED')
                    AND r.created_at>=clock_timestamp()-make_interval(days => :days)
                    AND (:includeReviewed OR r.issue_reviewed_at IS NULL)
            )
            """;
        var rows = jdbc.sql(outcomes + """
            SELECT o.*,m.content FROM outcomes o
            LEFT JOIN messages m ON m.request_id=o.id AND m.conversation_id=o.conversation_id AND m.kind='USER'
            WHERE category IS NOT NULL ORDER BY created_at DESC,id DESC LIMIT :limit
            """).param("owner", owner).param("device", device).param("days", days)
                .param("includeReviewed", includeReviewed).param("limit", LIMIT + 1)
                .query((rs,n) -> new Occurrence(rs.getObject("id",UUID.class),rs.getObject("conversation_id",UUID.class),
                    rs.getObject("device_id",UUID.class),rs.getString("provider"),rs.getString("model"),rs.getString("code"),
                    rs.getString("failure_diagnostic"),rs.getString("prompt_digest"),rs.getString("catalog_digest"),rs.getString("tool_codes"),rs.getString("category"),rs.getString("content"),
                    rs.getObject("created_at",OffsetDateTime.class),rs.getObject("issue_reviewed_at") != null)).list();
        boolean truncated = rows.size() > LIMIT;
        var visible = rows.stream().limit(LIMIT).toList();
        return new View(OffsetDateTime.now(), days, LIMIT, truncated, visible.size(), group(visible),
                performance(outcomes, owner, device, days));
    }

    // Include reviewed and successful turns. Aggregate usage before joining (multiple calls per turn).
    private List<Performance> performance(String outcomes, UUID owner, UUID device, int days) {
        return jdbc.sql(outcomes + """
            , usage_per_turn AS (
              SELECT u.request_id, sum(u.input_tokens::bigint + u.output_tokens) AS tokens
              FROM ai_usage u JOIN outcomes o ON o.id=u.request_id
              WHERE u.owner_id=:owner GROUP BY u.request_id
              HAVING count(*)=count(u.input_tokens + u.output_tokens)
            )
            SELECT prompt_digest, catalog_digest, count(*) AS total,
                   count(*) FILTER (WHERE category IS NULL) AS succeeded,
                   count(*) FILTER (WHERE category IN ('OWNER_REPORTED','FAILED','INCOMPLETE')) AS failed,
                   count(u.tokens) AS measured, coalesce(sum(u.tokens),0) AS tokens,
                   round(avg(greatest(0,extract(epoch FROM (o.updated_at-o.created_at))*1000))) AS elapsed
            FROM outcomes o LEFT JOIN usage_per_turn u ON u.request_id=o.id
            GROUP BY prompt_digest,catalog_digest
            ORDER BY max(o.created_at) DESC, prompt_digest, catalog_digest LIMIT 12
            """).param("owner",owner).param("device",device).param("days",days)
                .param("includeReviewed",true)
                .query((rs,n) -> new Performance(safeDigest(rs.getString("prompt_digest")),
                        safeDigest(rs.getString("catalog_digest")),rs.getInt("total"),rs.getInt("succeeded"),
                        rs.getInt("failed"),rs.getInt("measured"),rs.getLong("tokens"),rs.getLong("elapsed"))).list();
    }

    static List<Group> group(List<Occurrence> rows) {
        var groups = new LinkedHashMap<Key,List<Occurrence>>();
        for (var row : rows) {
            String provider = Set.of("deepseek","qwen","gemini","openrouter","groq","mock").contains(row.provider()) ? row.provider() : "unknown";
            // Only current, closed model identifiers are exported. Historical IDs are not trusted labels.
            String model = DeepSeekCloudProvider.acceptsModel(row.model()) ? row.model() : "legacy-or-unknown";
            var tools = Arrays.stream(Objects.toString(row.tools(),"").split(",")).filter(x -> ToolCatalog.get(x) != null).distinct().sorted().toList();
            String code = safeCode(row.code());
            var key = new Key(row.category(),code,FailureDetails.diagnostic(row.diagnostic()),tools,row.deviceId(),provider,model,safeDigest(row.promptDigest()),safeDigest(row.catalogDigest()));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        var result = new ArrayList<Group>();
        for (var entry : groups.entrySet()) {
            var k = entry.getKey();var items = entry.getValue().stream().sorted(Comparator.comparing(Occurrence::at).reversed().thenComparing(Occurrence::id)).toList();
            result.add(new Group(digest(k.toString()),k.category(),k.code(),k.diagnostic(),k.tools(),k.device(),k.provider(),k.model(),k.promptDigest(),k.catalogDigest(),items.size(),
                (int)items.stream().filter(Occurrence::reviewed).count(),items.getLast().at(),items.getFirst().at(),items.stream().map(Occurrence::id).toList(),
                items.stream().limit(3).map(x -> new Sample(x.id(),x.conversationId(),redact(x.command()),x.at())).toList()));
        }
        result.sort(Comparator.comparingInt(Group::count).reversed().thenComparing(Group::lastSeen,Comparator.reverseOrder()).thenComparing(Group::id));
        return List.copyOf(result);
    }

    @Transactional public void report(UUID owner, UUID id) {
        int changed = jdbc.sql("""
            UPDATE ai_requests r SET owner_reported_failure=true,issue_reviewed_at=NULL
            FROM conversations c WHERE r.conversation_id=c.id AND c.owner_id=? AND r.id=?
                AND r.status IN ('FAILED','SUCCEEDED','CANCELLED')
            """).params(owner,id).update();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Completed request not found.");
    }

    @Transactional public void review(UUID owner, List<UUID> ids, boolean reviewed) {
        if (ids == null || ids.isEmpty() || ids.size() > LIMIT || ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size() != ids.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected 1..1000 distinct request IDs.");
        int changed = jdbc.sql("""
            UPDATE ai_requests r SET issue_reviewed_at=CASE WHEN :reviewed THEN clock_timestamp() ELSE NULL END
            FROM conversations c WHERE r.conversation_id=c.id AND c.owner_id=:owner AND r.id IN (:ids)
                AND r.status IN ('FAILED','SUCCEEDED','CANCELLED')
            """).param("reviewed",reviewed).param("owner",owner).param("ids",ids).update();
        if (changed != ids.size()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Completed requests not found.");
    }

    private static String safeDigest(String value) { return value != null && value.matches("[a-f0-9]{64}") ? value : "unavailable"; }
    static String safeCode(String code) {
        return code != null && code.matches("[A-Z][A-Z0-9_]{0,63}") && !ChatText.containsCredential(code)
            && !ToolCatalog.sensitive(code) ? code : "UNSPECIFIED";
    }
    static String redact(String command) {
        if (command == null) return "[nội dung không có sẵn]";
        String text = command.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
        if (ChatText.containsCredential(text) || text.matches("(?i).*(?:mật\\s*khẩu|mat\\s*khau|password|passphrase|secret|token|api[\\s_-]*key|credential|authorization|bearer|-----BEGIN).*"))
            return "[đã ẩn câu có thông tin nhạy cảm]";
        if (text.matches("(?i).*(?:[a-z]:[\\\\/]|(?:https?|file|postgres(?:ql)?)\\:\\/\\/).*") || text.contains("\\\\"))
            return "[đã ẩn câu có địa chỉ hoặc đường dẫn]";
        text = text.replaceAll("(?i)[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}", "[đã ẩn email]")
            .replaceAll("[\\p{L}\\p{N}_+/=-]{20,}|(?:\\d[\\s.-]*){7,}", "[đã ẩn chuỗi]").strip();
        return text.length() > 180 ? text.substring(0,180) + "…" : text;
    }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
