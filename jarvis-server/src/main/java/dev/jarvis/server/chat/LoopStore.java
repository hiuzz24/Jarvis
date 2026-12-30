package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.*;
/** Protected conversation data. Never use this table as a diagnostic/export source. */
@Repository class LoopStore {
    // Allow dependent observations plus a final answer. Provider quotas remain independent.
    static final int MAX_MODEL_REQUESTS=128;
    static final int MAX_TOOL_CALLS=512;

    static boolean fitsToolBudget(int completed,int proposed) {
        return completed>=0 && proposed>0 && proposed<=MAX_TOOL_CALLS-completed;
    }
    final JdbcClient jdbc;
    final ObjectMapper json;
    LoopStore(JdbcClient jdbc,ObjectMapper json) {
        this.jdbc=jdbc;
        this.json=json;
    }
    record Run(UUID id,UUID owner,UUID device,String state,long revision,long epoch,int requests,int calls, OffsetDateTime deadline,Set<String> tools,Set<String> repairs,boolean stop,String promptVersion,String schemaVersion,String handoffReason,int clarificationCount,UUID resumedFromId,int historyEpoch,
               UUID supersededId,String windowAnchor, ExistingWindowIntent.Choice windowDecision) {
        Run(UUID id,UUID owner,UUID device,String state,long revision,long epoch,int requests,int calls,OffsetDateTime deadline,
            Set<String> tools,Set<String> repairs,boolean stop,String promptVersion,String schemaVersion,String handoffReason,
            int clarificationCount,UUID resumedFromId,int historyEpoch,UUID supersededId,String windowAnchor) {
            this(id,owner,device,state,revision,epoch,requests,calls,deadline,tools,repairs,stop,promptVersion,schemaVersion,
                    handoffReason,clarificationCount,resumedFromId,historyEpoch,supersededId,windowAnchor,null);
        }
        Run(UUID id,UUID owner,UUID device,String state,long revision,long epoch,int requests,int calls,OffsetDateTime deadline,
            Set<String> tools,Set<String> repairs,boolean stop,String promptVersion,String schemaVersion,String handoffReason,
            int clarificationCount,UUID resumedFromId,int historyEpoch) {
            this(id,owner,device,state,revision,epoch,requests,calls,deadline,tools,repairs,stop,promptVersion,schemaVersion,
                    handoffReason,clarificationCount,resumedFromId,historyEpoch,null,null);
        }
        Run(UUID id,UUID owner,UUID device,String state,long revision,long epoch,int requests,int calls, OffsetDateTime deadline,Set<String> tools,Set<String> repairs,boolean stop,String promptVersion,String schemaVersion) {
            this(id,owner,device,state,revision,epoch,requests,calls,deadline,tools,repairs,stop,promptVersion,schemaVersion,null,0,null,1);
        }
        Run(UUID id,UUID owner,UUID device,String state,long revision,long epoch,int requests,int calls, OffsetDateTime deadline,Set<String> tools,Set<String> repairs,boolean stop,String promptVersion,String schemaVersion,String handoffReason,int clarificationCount,UUID resumedFromId) {
            this(id,owner,device,state,revision,epoch,requests,calls,deadline,tools,repairs,stop,promptVersion,schemaVersion,handoffReason,clarificationCount,resumedFromId,1);
        }
        boolean terminal() {
            return Set.of("GUIDED_HELP","COMPLETED","FAILED","CANCELLED","EXPIRED").contains(state);
        }
    }
    record Call(String id,int ordinal,String code,JsonNode arguments,String fingerprint,String target,String state,UUID request,JsonNode result) {
    }
    private static ExistingWindowIntent.Choice windowDecision(String choice) {
        return choice==null ? null : ExistingWindowIntent.Choice.valueOf(choice);
    }

    /** Called in the same transaction as linkContinuation, never from a model call. */
    void recordWindowDecision(UUID id,UUID prior,ExistingWindowIntent.Choice choice) {
        if (choice==null) return;
        int count=jdbc.sql("""
                UPDATE loop_runs n SET window_decision=? FROM loop_runs p
                WHERE n.request_id=? AND n.resumed_from_id=p.request_id AND p.request_id=?
                  AND n.owner_id=p.owner_id AND n.device_id=p.device_id AND n.continuation_root IS NOT NULL
                  AND n.window_decision IS NULL AND n.state='QUEUED' AND p.state='CANCELLED'
                  AND (p.handoff_reason='WINDOW_SCOPE_CHOICE' OR p.window_decision=?)
                """).params(choice.name(),id,prior,choice.name()).update();
        if(count!=1)throw new IllegalStateException("Window choice does not match its continuation");
    }

    Optional<Run> find(UUID id) {
        return jdbc.sql("SELECT * FROM loop_runs WHERE request_id=?").param(id).query((r,n)->new Run(id, r.getObject("owner_id",UUID.class),r.getObject("device_id",UUID.class),r.getString("state"),r.getLong("revision"),r.getLong("epoch"),r.getInt("model_requests"),r.getInt("tool_calls"),r.getObject("deadline",OffsetDateTime.class),strings(r.getString("tools")),strings(r.getString("repair_fingerprints")),r.getBoolean("stop_execution"),r.getString("prompt_version"),r.getString("schema_version"),r.getString("handoff_reason"),r.getInt("clarification_count"),r.getObject("resumed_from_id",UUID.class),r.getInt("history_epoch"),r.getObject("superseded_id",UUID.class),r.getString("window_anchor"),windowDecision(r.getString("window_decision")))).optional();
    }
    Optional<Run> findWaitingUserInConversation(UUID owner, UUID conversation) {
        return jdbc.sql("""
                SELECT l.* FROM loop_runs l JOIN ai_requests r ON r.id = l.request_id
                WHERE l.owner_id=? AND r.conversation_id=? AND l.state='WAITING_USER'
                ORDER BY l.updated_at DESC LIMIT 1
                """).params(owner, conversation).query((r,n)->new Run(r.getObject("request_id",UUID.class), r.getObject("owner_id",UUID.class),r.getObject("device_id",UUID.class),r.getString("state"),r.getLong("revision"),r.getLong("epoch"),r.getInt("model_requests"),r.getInt("tool_calls"),r.getObject("deadline",OffsetDateTime.class),strings(r.getString("tools")),strings(r.getString("repair_fingerprints")),r.getBoolean("stop_execution"),r.getString("prompt_version"),r.getString("schema_version"),r.getString("handoff_reason"),r.getInt("clarification_count"),r.getObject("resumed_from_id",UUID.class),r.getInt("history_epoch"),r.getObject("superseded_id",UUID.class),r.getString("window_anchor"),windowDecision(r.getString("window_decision")))).optional();
    }
    NativeConversationContext.EpochState loadEpoch(UUID owner, UUID conversation) {
        return jdbc.sql("SELECT epoch, anchor_created_at, summary_text FROM loop_conversation_epochs WHERE conversation_id=? AND owner_id=?")
                .params(conversation, owner)
                .query((r, n) -> new NativeConversationContext.EpochState(
                        r.getInt("epoch"),
                        r.getObject("anchor_created_at", OffsetDateTime.class),
                        r.getString("summary_text")))
                .optional()
                .orElseGet(NativeConversationContext.EpochState::initial);
    }
    void saveEpoch(UUID owner, UUID conversation, NativeConversationContext.EpochState state) {
        jdbc.sql("""
                INSERT INTO loop_conversation_epochs (conversation_id, owner_id, epoch, anchor_created_at, summary_text, updated_at)
                VALUES (?, ?, ?, ?, ?, clock_timestamp())
                ON CONFLICT (conversation_id) DO UPDATE
                    SET epoch = EXCLUDED.epoch,
                        anchor_created_at = EXCLUDED.anchor_created_at,
                        summary_text = EXCLUDED.summary_text,
                        updated_at = clock_timestamp()
                """).param(conversation).param(owner).param(state.epoch())
                .param(state.anchorCreatedAt()).param(state.summaryText()).update();
    }
    void create(ChatStore.Row row,Set<String> tools) {
        create(row, tools, row.input(), null, 0, null);
    }
    void create(ChatStore.Row row,Set<String> tools,String initialUserContent,String handoffReason,int clarificationCount,UUID resumedFromId) {
        create(row, tools, List.of(NativeMessage.user(initialUserContent)), handoffReason, clarificationCount, resumedFromId, 1);
    }
    void create(ChatStore.Row row,Set<String> tools,List<NativeMessage> initialMessages,String handoffReason,int clarificationCount,UUID resumedFromId,int historyEpoch) {
        create(row,tools,initialMessages,handoffReason,clarificationCount,resumedFromId,historyEpoch,null,
                ExistingWindowIntent.initial(row.input(), null));
    }
    void create(ChatStore.Row row, Set<String> tools, List<NativeMessage> initialMessages, String handoffReason,
                int clarificationCount, UUID resumedFromId, int historyEpoch, UUID supersededId, String windowAnchor) {
        jdbc.sql("""
                INSERT INTO loop_runs(request_id,owner_id,device_id,prompt_version,schema_version,tools,
                    handoff_reason,clarification_count,resumed_from_id,history_epoch,superseded_id,window_anchor)
                VALUES (?,?,?,?,?,CAST(? AS jsonb),?,?,?,?,?,?)
                """)
                .params(row.id(),row.owner()).param(row.device()).params(NativePrompt.VERSION,NativeToolSchema.VERSION).param(write(tools))
                .param(handoffReason).param(clarificationCount).param(resumedFromId).param(Math.max(1, historyEpoch))
                .param(supersededId).param(windowAnchor).update();
        for (NativeMessage msg : initialMessages) {
            JsonNode callsNode = msg.toolCalls() == null || msg.toolCalls().isEmpty() ? null : json.valueToTree(msg.toolCalls());
            append(row.id(), msg.role(), msg.content(), callsNode, msg.toolCallId());
        }
    }
    boolean exists(UUID id) {
        return find(id).isPresent();
    }
    List<UUID> active() {
        return jdbc.sql("SELECT request_id FROM loop_runs WHERE state IN ('EXECUTING','WAITING_APPROVAL') OR (deadline<=clock_timestamp() AND state IN ('QUEUED','THINKING','VALIDATING','WAITING_USER')) ORDER BY updated_at LIMIT 16").query(UUID.class).list();
    }
    List<UUID> interrupted() {
        return jdbc.sql("SELECT request_id FROM loop_runs WHERE state IN ('THINKING','VALIDATING')").query(UUID.class).list();
    }
    Run transition(Run r,String state) {
        return transition(r, state, r.handoffReason(), r.clarificationCount());
    }
    Run transition(Run r,String state,String handoffReason,int clarificationCount) {
        int count=jdbc.sql("UPDATE loop_runs SET state=?,handoff_reason=?,clarification_count=?,revision=revision+1,updated_at=clock_timestamp() WHERE request_id=? AND revision=? AND epoch=?")
                .param(state).param(handoffReason).param(clarificationCount).params(r.id(),r.revision(),r.epoch()).update();
        if(count!=1)throw new IllegalStateException("Stale native run");
        return find(r.id()).orElseThrow();
    }
    void reserve(Run r) {
        if(jdbc.sql("UPDATE loop_runs SET model_requests=model_requests+1 WHERE request_id=? AND model_requests<?").params(r.id(),MAX_MODEL_REQUESTS).update()!=1)throw new IllegalStateException("Native request reservation rejected");
    }
    void stop(UUID id) {
        jdbc.sql("UPDATE loop_runs SET stop_execution=true WHERE request_id=?").param(id).update();
    }
    void linkContinuation(UUID id, UUID prior) {
        int changed = jdbc.sql("""
                UPDATE loop_runs l SET continuation_root=coalesce(p.continuation_root, p.request_id)
                FROM loop_runs p WHERE p.request_id=? AND l.request_id=? AND l.resumed_from_id=p.request_id
                    AND p.state='CANCELLED' AND l.state='QUEUED' AND l.continuation_root IS NULL
                    AND l.owner_id=p.owner_id AND l.device_id=p.device_id
                """).params(prior,id).update();
        if (changed != 1) throw new IllegalStateException("Continuation predecessor changed");
    }

    boolean isContinuation(UUID id, UUID prior) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM loop_runs WHERE request_id=? AND resumed_from_id=? AND continuation_root IS NOT NULL)")
                .params(id,prior).query(Boolean.class).single();
    }

    // A Stop can race the response to a Continue click. A new instruction, even on the same device,
    // is a distinct lineage, so an old UI receipt can never cancel an unrelated task.
    Optional<UUID> liveContinuation(ChatStore.Row from) {
        return jdbc.sql("""
                SELECT l.request_id FROM loop_runs p JOIN loop_runs l
                    ON l.continuation_root=coalesce(p.continuation_root,p.request_id)
                JOIN ai_requests a ON a.id=l.request_id
                WHERE p.request_id=? AND p.owner_id=? AND p.device_id=? AND a.conversation_id=?
                    AND l.owner_id=p.owner_id AND l.device_id=p.device_id
                    AND l.state IN ('QUEUED','THINKING','VALIDATING','EXECUTING','WAITING_APPROVAL','WAITING_USER')
                """).param(from.id()).param(from.owner()).param(from.device()).param(from.conversation())
                .query(UUID.class).optional();
    }

    void cancel(Run r) {
        jdbc.sql("UPDATE loop_runs SET state='CANCELLED',epoch=epoch+1,revision=revision+1 WHERE request_id=? AND revision=?").params(r.id(),r.revision()).update();
    }
    void repair(UUID id,String fingerprint) {
        jdbc.sql("UPDATE loop_runs SET repair_fingerprints=repair_fingerprints || CAST(? AS jsonb) WHERE request_id=?").params(write(List.of(fingerprint)),id).update();
    }
    void append(UUID id,String role,String content,JsonNode calls,String callId) {
        jdbc.sql("INSERT INTO loop_messages(request_id,ordinal,role,content,tool_calls,tool_call_id) VALUES (?,(SELECT coalesce(max(ordinal),-1)+1 FROM loop_messages WHERE request_id=?),?,?,CAST(? AS jsonb),?)").params(id,id,role).param(content).param(calls==null?null:calls.toString()).param(callId).update();
    }
    /** Match the first persisted call of this run, never a later self-reported outcome or prior context. */
    String firstGoal(UUID id, String firstCall) {
        return jdbc.sql("""
                SELECT coalesce(tool_calls->0->'arguments'->>'goal_check','') FROM loop_messages
                WHERE request_id=? AND role='assistant' AND tool_calls->0->>'id'=?
                ORDER BY ordinal DESC LIMIT 1
                """).params(id,firstCall).query(String.class).optional().orElse(null);
    }
    /** Read numeric metadata only from the persisted single proposal of this run. */
    String adjustment(UUID id,String call) {
        return jdbc.sql("""
                SELECT tool_calls->0->'arguments'->>'adjust_to' FROM loop_messages
                WHERE request_id=? AND role='assistant' AND tool_calls->0->>'id'=?
                    AND tool_calls->0->>'name'='window_input_action' AND tool_calls->1 IS NULL
                    AND jsonb_typeof(tool_calls->0->'arguments'->'adjust_to')='string'
                ORDER BY ordinal DESC LIMIT 1
                """).params(id,call).query(String.class).optional().orElse(null);
    }
    /** Read optional action_label from the persisted assistant proposal for this call (supports G4 batches). */
    String actionLabel(UUID id, String call) {
        return jdbc.sql("""
                SELECT elem->'arguments'->>'action_label'
                FROM loop_messages, LATERAL jsonb_array_elements(tool_calls) AS elem
                WHERE request_id=? AND role='assistant' AND tool_calls IS NOT NULL
                    AND elem->>'id'=? AND jsonb_typeof(elem->'arguments'->'action_label')='string'
                ORDER BY ordinal DESC LIMIT 1
                """).params(id, call).query(String.class).optional().orElse(null);
    }
    List<NativeMessage> messages(UUID id) {
        return jdbc.sql("SELECT * FROM loop_messages WHERE request_id=? ORDER BY ordinal").param(id).query((r,n)->new NativeMessage(r.getString("role"),r.getString("content"),parseCalls(r.getString("tool_calls")),r.getString("tool_call_id"))).list();
    }
    List<NativeMessage> modelMessages(UUID id,List<NativeMessage> all) {
        return jdbc.sql("SELECT source_count,messages::text FROM loop_context_windows WHERE request_id=?").param(id).query((r,n)->{
            int count=r.getInt(1);if(count>all.size())throw new IllegalStateException("Context projection ahead of history");
            try {var out=new ArrayList<>(List.of(json.readValue(r.getString(2),NativeMessage[].class)));out.addAll(all.subList(count,all.size()));return List.copyOf(out);}
            catch(java.io.IOException e){throw new IllegalStateException("Invalid protected context",e);}
        }).optional().orElse(all);
    }
    void checkpointContext(UUID id,int sourceCount,List<NativeMessage> view) {
        jdbc.sql("INSERT INTO loop_context_windows(request_id,source_count,messages) VALUES (?,?,CAST(? AS jsonb)) ON CONFLICT(request_id) DO UPDATE SET source_count=EXCLUDED.source_count,messages=EXCLUDED.messages,updated_at=clock_timestamp()")
            .params(id,sourceCount,write(view)).update();
        jdbc.sql("UPDATE loop_runs SET history_epoch=history_epoch+1 WHERE request_id=?").param(id).update();
    }
    List<NativeToolCall> parseCalls(String raw) {
        if(raw==null)return List.of();
        try {
            return List.of(json.readValue(raw,NativeToolCall[].class));
        }
        catch(Exception e) {
            throw new IllegalStateException("Invalid protected native exchange");
        }
    }
    List<Call> calls(UUID id) {
        return jdbc.sql("SELECT * FROM loop_calls WHERE request_id=? ORDER BY ordinal").param(id).query((r,n)->new Call(r.getString("tool_call_id"),r.getInt("ordinal"),r.getString("tool_code"),read(r.getString("arguments")),r.getString("fingerprint"),r.getString("target_ref"),r.getString("state"),r.getObject("tool_request_id",UUID.class),read(r.getString("result")))).list();
    }
    void add(UUID id,NativeToolCall c,int ordinal,String fingerprint,String target) {
        jdbc.sql("INSERT INTO loop_calls(request_id,tool_call_id,ordinal,tool_code,arguments,fingerprint,target_ref) VALUES (?,?,?,?,CAST(? AS jsonb),?,?)").params(id,c.id(),ordinal,c.name(),c.arguments().toString(),fingerprint,target).update();
        if(jdbc.sql("UPDATE loop_runs SET tool_calls=tool_calls+1 WHERE request_id=? AND tool_calls<?")
                .params(id,MAX_TOOL_CALLS).update()!=1)throw new IllegalStateException("Native tool budget exhausted");
    }
    void link(UUID id,Call c,dev.jarvis.server.tools.ToolHistory.View v) {
        jdbc.sql("UPDATE loop_calls SET tool_request_id=?,approval_id=?,state=? WHERE request_id=? AND tool_call_id=? AND state='PENDING'").param(v.id()).param(v.approval()==null?null:v.approval().id()).param(v.status()==dev.jarvis.server.tools.ToolState.PENDING_APPROVAL?"WAITING_APPROVAL":"EXECUTING").params(id,c.id()).update();
    }
    /** Both timestamps come from PostgreSQL. No page content or model-provided clock. */
    Optional<Long> addressReadAgeMillis(UUID run, UUID request) {
        return jdbc.sql("""
                SELECT floor(extract(epoch FROM (clock_timestamp()-e.finished_at))*1000)::bigint
                FROM loop_calls c JOIN tool_executions e ON e.request_id=c.tool_request_id
                WHERE c.request_id=? AND c.tool_request_id=? AND c.state='FINAL' AND e.finished_at IS NOT NULL
                  AND ((c.tool_code='uia_snapshot' AND c.result->>'code'=?)
                    OR (c.tool_code='window_input_action' AND c.result->>'code'='SENT_UNVERIFIED'
                        AND c.result->'data'->>'reason'='PUBLIC_LINK_LOADING'
                        AND jsonb_typeof(c.result->'data'->'pendingLink')='object'))
                """).params(run,request,OwnerWebLaunch.UNREADABLE).query(Long.class).optional();
    }
    void finish(UUID id,Call c,JsonNode result) {
        int changed=jdbc.sql("UPDATE loop_calls SET state='FINAL',result=CAST(? AS jsonb) WHERE request_id=? AND tool_call_id=? AND state<>'FINAL'").params(result.toString(),id,c.id()).update();
        if (changed == 1 && "uia_snapshot".equals(c.code()) && c.request() != null) {
            String anchor = ExistingWindowIntent.verifiedAnchor(result);
            if (anchor != null) {
                jdbc.sql("UPDATE loop_runs SET window_anchor=? WHERE request_id=? AND window_anchor='acquire'")
                        .params(anchor, id).update();
            }
        }
        // A G4 self-check observation has no model tool_call, so it gets no tool message either.
        if(changed==1&&!MultiStepPlan.isCheckId(c.id()))append(id,"tool",BrowserReturn.history(result).toString(),null,c.id());
    }
    boolean rebind(UUID id,String callId,JsonNode arguments,String fingerprint) {
        return jdbc.sql("UPDATE loop_calls SET arguments=CAST(? AS jsonb),fingerprint=? WHERE request_id=? AND tool_call_id=? AND state='PENDING' AND tool_request_id IS NULL")
                .params(arguments.toString(),fingerprint,id,callId).update()==1;
    }
    void pruneOldSnapshots(UUID id, String keepCallId) {
        var rows = jdbc.sql("SELECT m.tool_call_id, m.content FROM loop_messages m JOIN loop_calls c ON c.request_id=m.request_id AND c.tool_call_id=m.tool_call_id WHERE m.request_id=? AND m.role='tool' AND c.tool_code='browser_snapshot' AND m.tool_call_id<>?")
                .params(id, keepCallId)
                .query((r, n) -> Map.entry(r.getString("tool_call_id"), r.getString("content"))).list();
        for (var entry : rows) {
            if (entry.getValue() == null) continue;
            var node = read(entry.getValue());
            var data = node.path("data");
            if (data.isObject() && data.path("refs").isArray() && !data.path("refs").isEmpty()) {
                var obj = (com.fasterxml.jackson.databind.node.ObjectNode) data;
                obj.putArray("refs");
                obj.put("pruned", true);
                jdbc.sql("UPDATE loop_messages SET content=? WHERE request_id=? AND tool_call_id=?")
                        .params(node.toString(), id, entry.getKey()).update();
            }
        }
    }
    Optional<UUID> runForTool(UUID id) {
        return jdbc.sql("SELECT request_id FROM loop_calls WHERE tool_request_id=?").param(id).query(UUID.class).optional();
    }
    boolean acquireTarget(Run r,String target) {
        jdbc.sql("INSERT INTO loop_target_locks(target_ref,request_id,epoch) VALUES (?,?,?) ON CONFLICT DO NOTHING").params(target,r.id(),r.epoch()).update();
        return ownsTarget(r,target);
    }
    boolean ownsTarget(Run r,String target) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM loop_target_locks WHERE target_ref=? AND request_id=? AND epoch=?)").params(target,r.id(),r.epoch()).query(Boolean.class).single();
    }
    void releaseTargets(UUID id) {
        jdbc.sql("DELETE FROM loop_target_locks WHERE request_id=?").param(id).update();
    }
    JsonNode read(String s) {
        if(s==null)return null;
        try {
            return json.readTree(s);
        }
        catch(Exception e) {
            throw new IllegalStateException("Invalid native state");
        }
    }
    String write(Object value) {
        try {
            return json.writeValueAsString(value);
        }
        catch(Exception e) {
            throw new IllegalStateException("Invalid native state");
        }
    }
    Set<String> strings(String raw) {
        Set<String> values=new TreeSet<>();
        for(var n:read(raw))values.add(n.asText());
        return Set.copyOf(values);
    }
}
