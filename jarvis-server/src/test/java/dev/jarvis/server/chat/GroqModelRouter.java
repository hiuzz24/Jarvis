package dev.jarvis.server.chat;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
class GroqModelRouter {
    record State(String model,String reason,Instant retryAt) {}
    record Route(AiProvider.Reply reply,String model) {}
    private final GroqSettings settings;private final GroqPreferences preferences;private final GroqTransport transport;private final CloudConsents consents;
    private final Map<String,State> blocked=new ConcurrentHashMap<>();private volatile String currentModel;
    GroqModelRouter(GroqSettings settings,GroqPreferences preferences,GroqTransport transport,CloudConsents consents) {
        this.settings=settings;this.preferences=preferences;this.transport=transport;this.consents=consents;
    }
    AiProvider.Status status(String model) {
        var config=preferences.get();String reason=!settings.configured()?"PROVIDER_CONFIG_INVALID":!config.enabled()||!config.freePlanConfirmed()?"GROQ_DISABLED":!config.modelOrder().contains(model)?"MODEL_NOT_ALLOWED":null;
        return new AiProvider.Status("groq",model,reason==null,reason);
    }
    int maxOutputTokens(){return settings.maxOutputTokens();}
    boolean containsKey(String value){return settings.containsKey(value);}
    String currentModel(){return currentModel;}
    List<State> states(){return blocked.values().stream().filter(s->s.retryAt().isAfter(Instant.now())).sorted(Comparator.comparing(State::model)).toList();}
    Route interpret(UUID turn,GroqPreferences.Scope scope,String context,String catalog) throws InterruptedException {
        if(scope==null || scope.models().isEmpty() || scope.models().size()>3 || !GroqPreferences.MODELS.containsAll(scope.models())
                || scope.models().stream().distinct().count()!=scope.models().size())throw new AiProvider.Failure("CLOUD_CONSENT_REQUIRED");
        if(!settings.configured())throw new AiProvider.Failure("PROVIDER_CONFIG_INVALID");
        long deadline=System.nanoTime()+Duration.ofSeconds(settings.timeoutSeconds()).toNanos();
        for(String model:scope.models()) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            var config=preferences.get();
            if(!config.enabled()||!config.freePlanConfirmed())throw new AiProvider.Failure("GROQ_DISABLED");
            if(!config.autoFallback()&&!model.equals(scope.models().getFirst()))break;
            if(!config.modelOrder().contains(model))continue;
            var state=blocked.get(model);if(state!=null&&state.retryAt().isAfter(Instant.now()))continue;
            long remaining=(deadline-System.nanoTime())/1000000;
            if(remaining<100)throw new AiProvider.Failure("PROVIDER_TIMEOUT");
            consents.requireValid(turn);
            try {var reply=transport.call(model,context,catalog,Duration.ofMillis(remaining));
                consents.requireValid(turn);blocked.remove(model);currentModel=model;return new Route(reply,model);
            } catch(GroqTransport.Fault failure) {
                if(!failure.fallback)throw new AiProvider.Failure(failure.code);
                blocked.put(model,new State(model,failure.code,failure.retryAt));
            }
        }
        throw new AiProvider.Failure("GROQ_ALL_MODELS_UNAVAILABLE");
    }
}
