package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

class OpenRouterPreferences {
    enum Format { JSON_SCHEMA, JSON, TEXT }
    record Model(String id, Format format, boolean enabled) {}
    record Config(boolean enabled, boolean dataPolicyAccepted, boolean autoFallback, List<Model> models) {
        Config { if (models != null) models = List.copyOf(models); }
    }
    record Scope(List<Model> models) {
        Scope { models = List.copyOf(models); }
    }
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    OpenRouterPreferences(JdbcClient jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }
    Config get() {
        String raw = jdbc.sql("SELECT config::text FROM openrouter_preferences WHERE singleton").query(String.class).single();
        try { return validate(json.readValue(raw, Config.class)); }
        catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid saved OpenRouter configuration"); }
    }
    static boolean freeId(String id) {
        return id != null && id.length() <= 64 && id.matches("[a-z0-9][a-z0-9._-]*/[a-z0-9][a-z0-9._-]*:free");
    }
    static Config validate(Config c) {
        if (c == null || c.models() == null || c.models().isEmpty() || c.models().size() > 8
                || c.models().stream().anyMatch(m -> m == null || !freeId(m.id()) || m.format() == null)
                || c.models().stream().map(Model::id).distinct().count() != c.models().size()
                || c.models().stream().noneMatch(Model::enabled) || c.enabled() && !c.dataPolicyAccepted())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid free model list or missing data policy acknowledgement.");
        return c;
    }
    @Transactional Config save(Config config) {
        validate(config);
        try { jdbc.sql("UPDATE openrouter_preferences SET config=CAST(? AS jsonb) WHERE singleton")
                .param(json.writeValueAsString(config)).update(); }
        catch (java.io.IOException invalid) { throw new IllegalStateException("Cannot serialize OpenRouter configuration"); }
        return config;
    }
    Scope scope(String selected) {
        Config c = get();
        if (!c.enabled() || !c.dataPolicyAccepted()) throw new AiProvider.Failure("OPENROUTER_DISABLED");
        Model primary = c.models().stream().filter(m -> m.enabled() && m.id().equals(selected)).findFirst()
                .orElseThrow(() -> new AiProvider.Failure("OPENROUTER_MODEL_DISABLED"));
        var choices = new ArrayList<Model>(); choices.add(primary);
        if (c.autoFallback()) for (Model m : c.models()) if (m.enabled() && !m.id().equals(selected)) choices.add(m);
        return new Scope(choices);
    }
}
