
package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;

@Service
class GeminiPreferences {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    GeminiPreferences(JdbcClient jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    Config get(){
        String raw=jdbc.sql("SELECT config::text FROM gemini_preferences WHERE singleton").query(String.class).single();
        try{return json.readValue(raw,Config.class);}catch(java.io.IOException e){throw new IllegalStateException("Invalid saved Gemini settings",e);}
    }
    @Transactional Config save(Config config){
        if(config==null || config.chatProvider()==null || config.chatModel()==null || config.plannerModel()==null || !Set.of("qwen","gemini").contains(config.chatProvider()) || config.modelOrder()==null
            || config.enabledModels()==null || config.modelOrder().stream().anyMatch(Objects::isNull) || config.enabledModels().stream().anyMatch(Objects::isNull) || config.modelOrder().size()!=GeminiModels.IDS.size()
            || !new HashSet<>(config.modelOrder()).equals(new HashSet<>(GeminiModels.IDS))
            || config.enabledModels().isEmpty() || new HashSet<>(config.enabledModels()).size()!=config.enabledModels().size()
            || !GeminiModels.IDS.containsAll(config.enabledModels())
            || !config.enabledModels().containsAll(List.of(config.chatModel(),config.plannerModel()))
            || config.enabled() && !config.freeTierConfirmed()
            || config.chatProvider().equals("gemini") && !config.enabled())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid Gemini configuration or missing Free Tier confirmation.");
        try{jdbc.sql("UPDATE gemini_preferences SET config=CAST(? AS jsonb) WHERE singleton").param(json.writeValueAsString(config)).update();}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
        return config;
    }
    Scope scope(String selected){
        Config c=get();
        if(!c.enabled()||!c.freeTierConfirmed())throw new AiProvider.Failure("GEMINI_FREE_TIER_CONFIRM_REQUIRED");
        if(!c.enabledModels().contains(selected))throw new AiProvider.Failure("GEMINI_MODEL_DISABLED");
        var models=new ArrayList<String>(); models.add(c.plannerModel());
        if(c.autoFallback()) for(String id:c.modelOrder()) if(c.enabledModels().contains(id)&&!models.contains(id))models.add(id);
        return new Scope(List.copyOf(models),c.temporaryFallback(),selected);
    }
    record Config(boolean enabled,boolean freeTierConfirmed,String chatProvider,String chatModel,String plannerModel,
        boolean autoFallback,boolean temporaryFallback,List<String> modelOrder,List<String> enabledModels){}
    record Scope(List<String> models,boolean temporaryFallback,String chatModel){
        Scope(List<String> models,boolean temporaryFallback){this(models,temporaryFallback,models.getFirst());}
        Scope forChat(){
            var choices=new ArrayList<String>();choices.add(chatModel);
            if(models.size()>1)for(String model:models)if(!choices.contains(model))choices.add(model);
            return new Scope(List.copyOf(choices),temporaryFallback,chatModel);
        }
    }
}
