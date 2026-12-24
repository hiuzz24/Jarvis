package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
class GroqPreferences {
    static final List<String> MODELS = List.of("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");
    record Config(boolean enabled, boolean freePlanConfirmed, boolean autoFallback, List<String> modelOrder) {
        Config { if (modelOrder != null) modelOrder = List.copyOf(modelOrder); }
    }
    record Scope(List<String> models) {
        Scope {
            if(models==null||models.isEmpty()||models.size()>MODELS.size()||!MODELS.containsAll(models)||models.stream().distinct().count()!=models.size())
                throw new AiProvider.Failure("CLOUD_CONSENT_REQUIRED");
            models=List.copyOf(models);
        }
    }
    private final JdbcClient jdbc; private final ObjectMapper json;
    GroqPreferences(JdbcClient jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }
    Config get() {
        String raw=jdbc.sql("SELECT config::text FROM groq_preferences WHERE singleton").query(String.class).single();
        try { return validate(json.readValue(raw,Config.class)); }
        catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid saved Groq configuration"); }
    }
    static Config validate(Config c) {
        if(c==null || c.modelOrder()==null || c.modelOrder().isEmpty() || c.modelOrder().size()>MODELS.size()
                || !MODELS.containsAll(c.modelOrder()) || c.modelOrder().stream().distinct().count()!=c.modelOrder().size()
                || c.enabled() && !c.freePlanConfirmed())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid Groq models or missing Free Plan confirmation");
        return c;
    }
    @Transactional Config save(Config c) {
        validate(c);
        try { jdbc.sql("UPDATE groq_preferences SET config=CAST(? AS jsonb) WHERE singleton").param(json.writeValueAsString(c)).update(); }
        catch(java.io.IOException invalid) { throw new IllegalStateException("Cannot save Groq settings"); }
        return c;
    }
    Scope scope(String selected) {
        var c=get();
        if(!c.enabled() || !c.freePlanConfirmed()) throw new AiProvider.Failure("GROQ_DISABLED");
        if(!c.modelOrder().contains(selected)) throw new AiProvider.Failure("MODEL_NOT_ALLOWED");
        var models=new ArrayList<String>(); models.add(selected);
        if(c.autoFallback()) c.modelOrder().stream().filter(m->!m.equals(selected)).forEach(models::add);
        return new Scope(models);
    }
}
