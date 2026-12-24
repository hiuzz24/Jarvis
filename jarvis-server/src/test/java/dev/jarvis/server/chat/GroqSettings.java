package dev.jarvis.server.chat;
import org.springframework.boot.context.properties.ConfigurationProperties;
public record GroqSettings(String apiKey, int timeoutSeconds, int maxOutputTokens) {
    public GroqSettings {
        if (timeoutSeconds < 1 || timeoutSeconds > 60 || maxOutputTokens < 512 || maxOutputTokens > 8192)
            throw new IllegalArgumentException("Invalid Groq limits");
    }
    public boolean configured() { return apiKey != null && apiKey.matches("[!-~]{12,256}"); }
    public boolean containsKey(String value) { return configured() && value != null && value.contains(apiKey); }
    @Override public String toString() { return "GroqSettings[configured=" + configured() + "]"; }
}
