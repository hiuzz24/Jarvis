
package dev.jarvis.server.chat;

import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
class GeminiModelRouter {
    private final GeminiTransport transport;
    private final GeminiQuotaStore quota;
    private final GeminiPreferences preferences;
    private final GeminiSettings settings;
    @org.springframework.beans.factory.annotation.Autowired private CloudConsents consents;
    GeminiModelRouter(GeminiTransport transport,GeminiQuotaStore quota,GeminiPreferences preferences,GeminiSettings settings){
        this.transport=transport;this.quota=quota;this.preferences=preferences;this.settings=settings;
    }
    AiProvider.Status status(String model){
        String reason=!settings.configured()?"PROVIDER_CONFIG_INVALID":null;
        var c=preferences.get();
        if(reason==null&&(!c.enabled()||!c.freeTierConfirmed()))reason="GEMINI_FREE_TIER_CONFIRM_REQUIRED";
        if(reason==null&&!c.enabledModels().contains(model))reason="GEMINI_MODEL_DISABLED";
        var state=quota.state(model);
        if(reason==null&&state!=null&&state.until().isAfter(Instant.now()))reason=state.reason();
        return new AiProvider.Status("gemini",model,reason==null,reason);
    }
    Route interpret(UUID turn,GeminiPreferences.Scope scope,String context,String catalog)throws InterruptedException {
        return route(turn,scope,context,catalog,false);
    }
    Route converse(UUID turn,GeminiPreferences.Scope scope,String context)throws InterruptedException{
        return route(turn,scope.forChat(),context,"[]",true);
    }
    private Route route(UUID turn,GeminiPreferences.Scope scope,String context,String catalog,boolean conversation)throws InterruptedException {
        if(scope==null||scope.models()==null||scope.models().isEmpty()||scope.models().stream().anyMatch(id->!GeminiModels.allowed(id)))
            throw new AiProvider.Failure("CLOUD_CONSENT_REQUIRED");
        if(!preferences.get().enabled()||!preferences.get().freeTierConfirmed())
            throw new AiProvider.Failure("GEMINI_FREE_TIER_CONFIRM_REQUIRED");
        if(!settings.configured())throw new AiProvider.Failure("PROVIDER_CONFIG_INVALID");
        UUID invocation=UUID.randomUUID();
        long deadline=System.nanoTime()+Duration.ofSeconds(settings.timeoutSeconds()).toNanos();
        int calls=0;
        String last="GEMINI_ALL_MODELS_UNAVAILABLE";
        for(String model:scope.models()){
            // Snapshot consent cannot be expanded by a later settings change. Disabling still takes effect.
            var current=preferences.get();
            if(!current.enabled()||!current.freeTierConfirmed())throw new AiProvider.Failure("GEMINI_FREE_TIER_CONFIRM_REQUIRED");
            if(!current.enabledModels().contains(model))continue;
            boolean retried=false;
            while(calls<settings.maxAttempts()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                long remaining=(deadline-System.nanoTime())/1000000;
                if(remaining<100)throw new AiProvider.Failure("PROVIDER_TIMEOUT");
                var ticket=quota.admit(invocation,turn,model,ChatText.bytes(context)+ChatText.bytes(catalog)+ChatText.bytes(SemanticPrompt.SYSTEM)+settings.maxOutputTokens(),Instant.now());
                if(ticket.id()==null){
                    last=ticket.reason();
                    if(Set.of("DAILY_QUOTA_EXHAUSTED","ZERO_DAILY_QUOTA","MODEL_UNAVAILABLE").contains(last))break;
                    if(scope.temporaryFallback())break;
                    throw new AiProvider.Failure(last);
                }
                if(consents!=null)consents.requireValid(turn);
                calls++;
                try{
                    var result=conversation?transport.chat(model,context,Duration.ofMillis(remaining),settings.maxOutputTokens()):transport.call(model,context,catalog,Duration.ofMillis(remaining),settings.maxOutputTokens());
                    quota.complete(ticket.id(),result.usage(),result.thoughtTokens());
                    return new Route(new AiProvider.Reply(result.text(),null,result.usage(),"stop"),model);
                }catch(GeminiTransport.Fault failure){
                    var error=failure.error;
                    quota.fail(ticket.id(),model,error);
                    last=error.kind().name();
                    if(error.kind()==GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED||error.kind()==GeminiErrors.Kind.MODEL_UNAVAILABLE)break;
                    boolean temporary=Set.of(GeminiErrors.Kind.RPM_LIMIT_EXCEEDED,GeminiErrors.Kind.TPM_LIMIT_EXCEEDED,
                        GeminiErrors.Kind.RATE_LIMIT_UNKNOWN,GeminiErrors.Kind.PROVIDER_OVERLOADED).contains(error.kind());
                    long wait=Math.max(100,Duration.between(Instant.now(),error.retryAt()).toMillis());
                    if(temporary&&!retried&&calls<settings.maxAttempts()&&wait<=1000
                        && (deadline-System.nanoTime())/1000000>wait+500){
                        retried=true;Thread.sleep(wait);continue;
                    }
                    if(temporary&&scope.temporaryFallback())break;
                    throw new AiProvider.Failure(last);
                }catch(InterruptedException cancelled){quota.interrupted(ticket.id());throw cancelled;}
                catch(AiProvider.Failure invalid){
                    quota.fail(ticket.id(),model,new GeminiErrors.Error(GeminiErrors.Kind.PROVIDER_RESPONSE_INVALID,Instant.now(),false));
                    throw invalid; // Never switch models to evade proposal/schema validation.
                }catch(RuntimeException unavailable){
                    quota.interrupted(ticket.id());throw new AiProvider.Failure("PROVIDER_UNAVAILABLE");
                }
            }
            if(calls>=settings.maxAttempts()&&!model.equals(scope.models().getLast()))throw new AiProvider.Failure("GEMINI_ATTEMPT_LIMIT");
        }
        throw new AiProvider.Failure("GEMINI_ALL_MODELS_UNAVAILABLE",last);
    }
    String recoveryMessage(GeminiPreferences.Scope scope){
        var states=scope.models().stream().map(quota::state).filter(Objects::nonNull).toList();
        if(states.size()==scope.models().size()&&states.stream().allMatch(s->s.until().isAfter(Instant.now())
            &&Set.of("DAILY_QUOTA_EXHAUSTED","ZERO_DAILY_QUOTA").contains(s.reason()))){
            var next=states.stream().map(GeminiQuotaStore.State::until).min(Comparator.naturalOrder()).orElseThrow();
            String local=java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh")).format(next);
            return "Google đã xác nhận hết quota ngày cho các model Gemini được phép. Có thể thử lại sau "+local+" (giờ Việt Nam; reset lúc nửa đêm Pacific).";
        }
        return "Các model Gemini được phép hiện chưa khả dụng. Xem AI Settings để biết nguyên nhân và thời điểm có thể thử lại.";
    }
    record Route(AiProvider.Reply reply,String model){}
}
