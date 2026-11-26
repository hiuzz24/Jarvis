package dev.jarvis.server.chat;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;

@Component
@EnableConfigurationProperties({AiSettings.class,GeminiSettings.class})
class AiProviders {
    private final AiSettings settings;
    private final MockAiProvider mock;
    private final QwenCloudProvider qwen;
    private final GeminiModelRouter gemini;
    private final GeminiPreferences preferences;

    AiProviders(AiSettings settings, MockAiProvider mock, QwenCloudProvider qwen, GeminiModelRouter gemini, GeminiPreferences preferences) {
        this.settings = settings;
        this.mock = mock;
        this.qwen = qwen;
        this.gemini=gemini;this.preferences=preferences;
    }

    AiProvider.Status select(String provider, String model) {
        String selected = provider == null ? (preferences.get().chatProvider().equals("gemini") ? "gemini" : settings.provider()) : provider;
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
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown AI provider or model.");
    }

    MockAiProvider mock() {
        return mock;
    }

    Catalog catalog() {
        var statuses = new ArrayList<AiProvider.Status>();
        statuses.add(mock.status());
        QwenCloudProvider.MODELS.forEach(model -> statuses.add(qwen.status(model)));
        GeminiModels.IDS.forEach(model -> statuses.add(gemini.status(model)));
        String selected=preferences.get().chatProvider().equals("gemini") ? "gemini" : settings.provider();
        String model = selected.equals("gemini") ? preferences.get().chatModel() : "qwen".equals(selected) ? settings.qwen().model() : mock.status().model();
        return new Catalog(selected, model, List.copyOf(statuses));
    }

    record Catalog(String defaultProvider, String defaultModel, List<AiProvider.Status> providers) {
    }
}
