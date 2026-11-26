
package dev.jarvis.server.chat;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
class GeminiQuotaStore {
    private final JdbcClient jdbc;
    private final GeminiSettings settings;
    GeminiQuotaStore(JdbcClient jdbc,GeminiSettings settings){this.jdbc=jdbc;this.settings=settings;}
    private String project(){return settings.projectRef();}
    @Transactional Ticket admit(UUID invocation,UUID request,String model,int tokens,Instant now){
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,0))").param("gemini:"+project()).query(Object.class).single();
        jdbc.sql("UPDATE gemini_attempts SET state='INTERRUPTED',error_code='PROCESSING_INTERRUPTED',finished_at=clock_timestamp() WHERE project_ref=? AND state='RUNNING' AND started_at<clock_timestamp()-interval '90 seconds'").param(project()).update();
        var state=state(model);
        if(state!=null&&state.until()!=null&&state.until().isAfter(now))return new Ticket(null,state.reason(),state.until());
        var stats=jdbc.sql("""
            SELECT count(*) AS requests,coalesce(sum(coalesce(input_tokens,reserved_tokens)),0) AS tokens
            FROM gemini_attempts WHERE project_ref=? AND model=? AND started_at>?
            """).params(project(),model,OffsetDateTime.ofInstant(now.minusSeconds(60),ZoneOffset.UTC))
            .query((rs,n)->new long[]{rs.getLong(1),rs.getLong(2)}).single();
        if(stats[0]>=GeminiModels.rpm(model)||stats[1]+tokens>GeminiModels.TPM)
            return new Ticket(null,stats[0]>=GeminiModels.rpm(model)?"RPM_LIMIT_EXCEEDED":"TPM_LIMIT_EXCEEDED",now.plusSeconds(60));
        UUID id=UUID.randomUUID();
        jdbc.sql("INSERT INTO gemini_attempts(id,invocation_id,request_id,project_ref,model,state,reserved_tokens) VALUES (?,?,?,?,?,'RUNNING',?)")
            .params(id,invocation,request,project(),model,tokens).update();
        return new Ticket(id,null,null);
    }
    @Transactional void complete(UUID id,AiProvider.Usage usage,int thoughts){
        jdbc.sql("UPDATE gemini_attempts SET state='SUCCEEDED',input_tokens=?,output_tokens=?,thought_tokens=?,finished_at=clock_timestamp() WHERE id=? AND state='RUNNING'")
            .param(usage==null?null:usage.inputTokens()).param(usage==null?null:usage.outputTokens()).params(thoughts,id).update();
    }
    @Transactional void fail(UUID id,String model,GeminiErrors.Error error){
        jdbc.sql("UPDATE gemini_attempts SET state='FAILED',error_code=?,retry_at=?,finished_at=clock_timestamp() WHERE id=? AND state='RUNNING'")
            .params(error.kind().name(),at(error.retryAt()),id).update();
        if(error.kind()==GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED||error.kind()==GeminiErrors.Kind.MODEL_UNAVAILABLE){
            Instant until=error.kind()==GeminiErrors.Kind.MODEL_UNAVAILABLE?Instant.now().plusSeconds(3600):error.retryAt();
            String reason=error.zeroQuota()&&error.kind()==GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED?"ZERO_DAILY_QUOTA":error.kind().name();
            jdbc.sql("""
                INSERT INTO gemini_model_state(project_ref,model,reason,blocked_until) VALUES (?,?,?,?)
                ON CONFLICT(project_ref,model) DO UPDATE SET reason=excluded.reason,blocked_until=excluded.blocked_until,updated_at=clock_timestamp()
                """).params(project(),model,reason,at(until)).update();
        }
    }
    @Transactional void interrupted(UUID id){
        jdbc.sql("UPDATE gemini_attempts SET state='INTERRUPTED',error_code='PROCESSING_INTERRUPTED',finished_at=clock_timestamp() WHERE id=? AND state='RUNNING'").param(id).update();
    }
    State state(String model){
        return jdbc.sql("SELECT reason,blocked_until FROM gemini_model_state WHERE project_ref=? AND model=?").params(project(),model)
            .query((rs,n)->new State(rs.getString(1),rs.getObject(2,OffsetDateTime.class).toInstant())).optional().orElse(null);
    }
    List<ModelView> views(){
        Instant now=Instant.now();
        Instant day=now.atZone(ZoneId.of("America/Los_Angeles")).toLocalDate().atStartOfDay(ZoneId.of("America/Los_Angeles")).toInstant();
        return GeminiModels.IDS.stream().map(model->{
            State state=state(model);
            long count=jdbc.sql("SELECT count(*) FROM gemini_attempts WHERE project_ref=? AND model=? AND started_at>=?")
                .params(project(),model,at(day)).query(Long.class).single();
            var last=jdbc.sql("SELECT error_code FROM gemini_attempts WHERE project_ref=? AND model=? AND error_code IS NOT NULL ORDER BY started_at DESC LIMIT 1")
                .params(project(),model).query(String.class).optional().orElse(null);
            boolean blocked=state!=null&&state.until().isAfter(now);
            return new ModelView(model,GeminiModels.rpm(model),GeminiModels.TPM,GeminiModels.rpd(model),count,
                Math.max(0,GeminiModels.rpd(model)-count),blocked?state.reason():null,blocked?state.until():null,last);
        }).toList();
    }
    String current(){
        return jdbc.sql("SELECT model FROM gemini_attempts WHERE project_ref=? AND state='SUCCEEDED' ORDER BY finished_at DESC LIMIT 1")
            .param(project()).query(String.class).optional().orElse(null);
    }
    private static OffsetDateTime at(Instant t){return t==null?null:OffsetDateTime.ofInstant(t,ZoneOffset.UTC);}
    record Ticket(UUID id,String reason,Instant retryAt){}
    record State(String reason,Instant until){}
    record ModelView(String model,int estimatedRpm,int estimatedTpm,int estimatedRpd,long observedRequests,
        long estimatedRemaining,String confirmedUnavailable,Instant nextReset,String lastError){}
}
