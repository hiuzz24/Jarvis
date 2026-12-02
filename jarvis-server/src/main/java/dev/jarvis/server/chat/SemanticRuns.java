package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
class SemanticRuns {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    SemanticRuns(JdbcClient jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

    JsonNode goal(UUID id) {
        return jdbc.sql("SELECT safety_goal::text FROM semantic_runs WHERE request_id=?").param(id).query(String.class).optional().map(value->{try{return json.readTree(value);}catch(java.io.IOException bad){throw new IllegalStateException(bad);}}).orElse(null);
    }
    boolean bindGoal(UUID id,JsonNode proposed) {
        if(proposed==null)return true;
        var current=goal(id);
        if(current!=null){
            for(var field:List.of("browser","searchTarget","searchContext"))if(!current.path(field).asText().equals(proposed.path(field).asText()))return false;
            for(var field:List.of("allowOpenVideo","allowPlayback"))if(!current.path(field).asBoolean()&&proposed.path(field).asBoolean())return false;
            return true;
        }
        return jdbc.sql("UPDATE semantic_runs SET safety_goal=CAST(? AS jsonb) WHERE request_id=? AND safety_goal IS NULL").params(proposed.toString(),id).update()==1;
    }

    boolean exists(UUID id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM semantic_runs WHERE request_id=?)").param(id).query(Boolean.class).single();
    }

    void defer(UUID id, TaskPlan plan) {
        jdbc.sql("UPDATE semantic_runs SET stage='RESOLVING',pending_plan=CAST(? AS jsonb) WHERE request_id=?")
                .params(json.valueToTree(plan).toString(),id).update();
    }

    Optional<TaskPlan> pendingPlan(UUID id) {
        return jdbc.sql("SELECT pending_plan::text FROM semantic_runs WHERE request_id=? AND stage='RESOLVING'")
                .param(id).query(String.class).optional().map(value -> {
                    try { return json.readValue(value,TaskPlan.class); }
                    catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid persisted plan", invalid); }
                });
    }

    boolean review(UUID id) {
        return jdbc.sql("SELECT stage='REVIEW' FROM semantic_runs WHERE request_id=?")
                .param(id).query(Boolean.class).optional().orElse(false);
    }
    boolean reserve(UUID id) {
        jdbc.sql("INSERT INTO semantic_runs(request_id) VALUES (?) ON CONFLICT DO NOTHING").param(id).update();
        return jdbc.sql("UPDATE semantic_runs SET rounds=rounds+1,updated_at=clock_timestamp() WHERE request_id=? AND rounds<3")
                .param(id).update()==1;
    }
    void stage(UUID id, String stage) {
        jdbc.sql("UPDATE semantic_runs SET stage=?,pending_plan=NULL,updated_at=clock_timestamp() WHERE request_id=?").params(stage,id).update();
    }

    JsonNode context(ChatStore.Row row, JsonNode videoList) {
        var root=json.createObjectNode();
        root.put("request",row.input()).put("reviewAfterVerifiedTools",review(row.id()));
        if (videoList != null) root.set("recentVideoList",videoList);
        var bounded=goal(row.id());if(bounded!=null)root.set("boundedGoal",bounded);
        var history=root.putArray("recentRequests");
        if(row.device()!=null) {
            jdbc.sql("""
                SELECT m.content FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id
                JOIN messages m ON m.request_id=r.id AND m.kind='USER'
                WHERE c.owner_id=? AND r.conversation_id=? AND r.device_id=? AND r.id<>?
                  AND r.status='SUCCEEDED' AND r.cloud_consent AND r.provider=?
                  AND COALESCE(r.consent_revision,0)=COALESCE((SELECT revision FROM owner_cloud_consents
                        WHERE owner_id=c.owner_id AND provider=r.provider),0)
                  AND r.created_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY r.created_at DESC LIMIT 2
                """).params(row.owner(),row.conversation(),row.device(),row.id(),row.provider()).query(String.class).list()
                    .forEach(value -> { if(!ChatText.containsCredential(value)) history.add(value); });
        }
        if(row.device()!=null) {
            jdbc.sql("""
                SELECT sr.safety_goal::text
                FROM semantic_runs sr JOIN ai_requests r ON r.id=sr.request_id
                JOIN conversations c ON c.id=r.conversation_id
                WHERE c.owner_id=? AND c.id=? AND r.device_id=? AND r.provider=? AND r.id<>?
                  AND r.status='SUCCEEDED' AND r.cloud_consent AND sr.safety_goal IS NOT NULL
                  AND COALESCE(r.consent_revision,0)=COALESCE((SELECT revision FROM owner_cloud_consents
                        WHERE owner_id=c.owner_id AND provider=r.provider),0)
                  AND sr.safety_goal->>'browser' IN ('brave','edge','chrome','firefox')
                  AND EXISTS(SELECT 1 FROM agent_task_steps s WHERE s.task_id=r.id
                        AND s.tool_code='browser_open_in' AND s.state='SUCCEEDED'
                        AND s.verified_result->>'browser'=sr.safety_goal->>'browser'
                        AND ((jsonb_exists(s.verified_result,'tabId') AND s.verified_result->>'status' LIKE '2__')
                          OR (jsonb_exists(s.verified_result,'launchPid') AND s.verified_result->>'url'=s.arguments->>'url')))
                  AND r.created_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY r.created_at DESC LIMIT 1
                """).params(row.owner(),row.conversation(),row.device(),row.provider(),row.id())
                .query(String.class).optional().ifPresent(value -> {
                    try {
                        var prior=json.readTree(value);
                        var context=json.createObjectNode();
                        for(String key:List.of("browser","searchContext","searchTarget")) {
                            if(prior.path(key).isTextual()) context.set(key,prior.get(key));
                        }
                        if(!ChatText.containsCredential(context.toString())) root.set("recentBrowserContext",context);
                    } catch(java.io.IOException invalid) { throw new IllegalStateException("Invalid saved browser goal",invalid); }
                });
        }
        var evidence=root.putArray("verifiedEvidence");
        if(row.device()!=null) {
            var records=jdbc.sql("""
                SELECT s.tool_code,s.verified_result::text,s.updated_at,s.position,a.id AS task_id
                FROM agent_task_steps s JOIN ai_requests a ON a.id=s.task_id
                JOIN conversations c ON c.id=a.conversation_id
                WHERE c.owner_id=? AND a.conversation_id=? AND a.device_id=?
                  AND a.id=? AND a.cloud_consent AND s.state='SUCCEEDED' AND s.verified_result IS NOT NULL
                  AND s.updated_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY s.updated_at DESC LIMIT 4
                """).params(row.owner(),row.conversation(),row.device(),row.id()).query((rs,n)->{
                    try {
                        var item=json.createObjectNode().put("tool",rs.getString(1)).put("at",rs.getString(3))
                                .put("position",rs.getInt(4)).put("currentTask",row.id().toString().equals(rs.getString(5)));
                        item.set("result",limited(json.readTree(rs.getString(2))));
                        return item;
                    } catch(java.io.IOException e){ throw new IllegalArgumentException("Invalid stored evidence"); }
                }).list();
            for(var item:records) if(!ChatText.containsCredential(item.toString())) evidence.add(item);
            // Earlier tasks of this conversation, for short follow-ups ("đóng nó đi", "nhỏ hơn nữa").
            var earlier=jdbc.sql("""
                SELECT s.tool_code,s.verified_result::text,s.arguments::text,s.updated_at
                FROM agent_task_steps s JOIN ai_requests a ON a.id=s.task_id
                JOIN conversations c ON c.id=a.conversation_id
                WHERE c.owner_id=? AND a.conversation_id=? AND a.device_id=? AND a.id<>? AND a.provider=?
                  AND a.cloud_consent
                  AND COALESCE(a.consent_revision,0)=COALESCE((SELECT revision FROM owner_cloud_consents
                        WHERE owner_id=c.owner_id AND provider=a.provider),0)
                  AND s.state='SUCCEEDED' AND s.verified_result IS NOT NULL
                  AND s.updated_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY s.updated_at DESC LIMIT 12
                """).params(row.owner(),row.conversation(),row.device(),row.id(),row.provider()).query((rs,n)->{
                    try {
                        return new RecentActions.Row(rs.getString(1),json.readTree(rs.getString(2)),
                                json.readTree(rs.getString(3)),rs.getTimestamp(4).toInstant());
                    } catch(java.io.IOException e){ throw new IllegalArgumentException("Invalid stored evidence"); }
                }).list();
            var actions=RecentActions.build(earlier,java.time.Instant.now(),json);
            if(!actions.isEmpty()) root.set("recentActions",actions);
        }
        boolean memoryOn=jdbc.sql("SELECT metadata_value FROM app_metadata WHERE metadata_key=?")
                .param("memory_enabled:"+row.owner()).query(String.class).optional().map("true"::equals).orElse(true);
        if(memoryOn) {
            var saved=jdbc.sql("SELECT id,kind,content,updated_at FROM owner_memories WHERE owner_id=? ORDER BY updated_at DESC LIMIT ?")
                    .params(row.owner(),MemoryContext.MAX_ITEMS).query((rs,n)->new MemoryStore.Item(rs.getObject("id",java.util.UUID.class),
                            rs.getString("kind"),rs.getString("content"),rs.getObject("updated_at",java.time.OffsetDateTime.class))).list();
            var memories=MemoryContext.build(saved,json);
            if(!memories.isEmpty()) root.set("memories",memories);
        }
        return root;
    }

    // Never send process environments, executable paths, file content or credential fields to the model.
    private JsonNode limited(JsonNode result) {
        var safe=json.createObjectNode();
        for(String key:List.of("status","channel","videos","browser","currentVolume","muted",
                "percentage","percent","batteryPercent","charging","acConnected","usedPercent","totalBytes","availableBytes","usedBytes","sampledAt")) {
            if(result.has(key)) safe.set(key,result.get(key));
        }
        if(safe.path("videos").isArray()) {
            var videos=json.createArrayNode();
            for(int i=0;i<Math.min(5,safe.path("videos").size());i++) {
                var raw=safe.path("videos").get(i);
                var video=videos.addObject();
                for(String key:List.of("title")) if(raw.has(key)) video.set(key,raw.get(key));
            }
            safe.set("videos",videos);
        }
        return safe;
    }
}
