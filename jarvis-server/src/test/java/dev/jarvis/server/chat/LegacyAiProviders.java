package dev.jarvis.server.chat;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;



class LegacyAiProviders {
    private final LegacyAiSettings settings;
    private final MockAiProvider mock;
    private final QwenCloudProvider qwen;
    private final GeminiModelRouter gemini;
    private final GeminiPreferences preferences;
    private final OpenRouterModelRouter openrouter;
    private final OpenRouterPreferences openrouterPreferences;
    private final GroqModelRouter groq;
    private final GroqPreferences groqPreferences;

    LegacyAiProviders(LegacyAiSettings settings, MockAiProvider mock, QwenCloudProvider qwen, GeminiModelRouter gemini, GeminiPreferences preferences, OpenRouterModelRouter openrouter, OpenRouterPreferences openrouterPreferences, GroqModelRouter groq, GroqPreferences groqPreferences) {
        this.settings = settings;
        this.mock = mock;
        this.qwen = qwen;
        this.gemini=gemini;this.preferences=preferences;
        this.openrouter=openrouter;this.openrouterPreferences=openrouterPreferences;this.groq=groq;this.groqPreferences=groqPreferences;
    }

    private String defaultProvider() { return settings.provider().equals("gemini") ? "groq" : settings.provider(); }

    AiProvider.Status select(String provider, String model) {
        String selected = provider == null ? defaultProvider() : provider;
        if ("mock".equals(selected) && (model == null || "mock-fixed".equals(model))) {
            return mock.status();
        }
        if ("qwen".equals(selected)) {
            String chosen = model == null ? settings.qwen().model() : model;
            if (chosen != null && QwenCloudProvider.MODELS.contains(chosen)) {
                return qwen.status(chosen);
            }
        }
        if ("gemini".equals(selected)) {
            String chosen=model==null ? preferences.get().chatModel() : model;
            if(GeminiModels.allowed(chosen)) return gemini.status(chosen);
        }
        if ("openrouter".equals(selected)) {
            var models = openrouterPreferences.get().models();
            String chosen = model == null ? models.stream().filter(OpenRouterPreferences.Model::enabled).findFirst().orElseThrow().id() : model;
            if (models.stream().anyMatch(m -> m.id().equals(chosen))) return openrouter.status(chosen);
        }
        if ("groq".equals(selected)) {
            String chosen = model == null ? groqPreferences.get().modelOrder().getFirst() : model;
            if (GroqPreferences.MODELS.contains(chosen)) return groq.status(chosen);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown AI provider or model.");
    }

    MockAiProvider mock() {
        return mock;
    }

    Catalog catalog() {
        var statuses = new ArrayList<AiProvider.Status>();
        statuses.add(mock.status());
        QwenCloudProvider.MODELS.forEach(model -> statuses.add(qwen.status(model)));
        GroqPreferences.MODELS.forEach(model -> statuses.add(groq.status(model)));
        openrouterPreferences.get().models().forEach(model -> statuses.add(openrouter.status(model.id())));
        String selected=defaultProvider();
        String model = selected.equals("openrouter") ? openrouterPreferences.get().models().stream().filter(OpenRouterPreferences.Model::enabled).findFirst().orElseThrow().id() : selected.equals("groq") ? groqPreferences.get().modelOrder().getFirst() : "qwen".equals(selected) ? settings.qwen().model() : mock.status().model();
        return new Catalog(selected, model, List.copyOf(statuses));
    }

    record Catalog(String defaultProvider, String defaultModel, List<AiProvider.Status> providers) {
    }
}
