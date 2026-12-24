package dev.jarvis.server.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

record LegacyAiSettings(String provider, Qwen qwen, AiSettings.Limits limits) {
    LegacyAiSettings {
        if (!"mock".equals(provider) && !"qwen".equals(provider) && !"gemini".equals(provider) && !"openrouter".equals(provider) && !"groq".equals(provider)) {
            throw new IllegalArgumentException("NEXA AI provider must be mock, qwen, gemini, openrouter or groq");
        }
    }

    record Qwen(boolean enabled, String baseUrl, String apiKey, String model) {
        @Override public String toString() {
            return "Qwen[enabled=" + enabled + ", model=" + model + "]";
        }
    }

    record Limits(int maxContextMessages, int maxContextBytes, int maxOutputTokens, int requestTimeoutSeconds,
                  int cloudRequestsPerMinute, int cloudTokensPerDay) {
        Limits {
            if (maxContextMessages < 1 || maxContextMessages > 20 || maxContextBytes < 4500 || maxContextBytes > 16000
                    || maxOutputTokens < 1 || maxOutputTokens > 1024 || requestTimeoutSeconds < 1
                    || requestTimeoutSeconds > 60 || cloudRequestsPerMinute < 1 || cloudRequestsPerMinute > 60
                    || cloudTokensPerDay < 0 || cloudTokensPerDay > 1_000_000) {
                throw new IllegalArgumentException("Invalid NEXA AI limits");
            }
        }
    }
}
