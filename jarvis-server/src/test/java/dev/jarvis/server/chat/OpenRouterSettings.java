package dev.jarvis.server.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

record OpenRouterSettings(String apiKey, int timeoutSeconds, int maxOutputTokens) {
    OpenRouterSettings {
        if (timeoutSeconds < 1 || timeoutSeconds > 60 || maxOutputTokens < 512 || maxOutputTokens > 8192)
            throw new IllegalArgumentException("Invalid OpenRouter limits");
    }
    boolean configured() { return apiKey != null && apiKey.matches("[!-~]{12,256}"); }
    boolean containsKey(String text) { return configured() && text.contains(apiKey); }
    @Override public String toString() { return "OpenRouterSettings[configured=" + configured() + "]"; }
}
