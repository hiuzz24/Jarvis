
package dev.jarvis.server.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("jarvis-gemini")
record GeminiSettings(String apiKey,String projectRef,int timeoutSeconds,int maxAttempts,String thinkingLevel,boolean nativePlanning,int maxOutputTokens) {
    GeminiSettings {
        if(projectRef==null || !projectRef.matches("[a-zA-Z0-9_-]{1,80}") || timeoutSeconds<1 || timeoutSeconds>60
            || maxOutputTokens<512 || maxOutputTokens>8192 || maxAttempts<1 || maxAttempts>6 || !java.util.Set.of("minimal","low","medium","high").contains(thinkingLevel))
            throw new IllegalArgumentException("Invalid Gemini settings");
    }
    boolean configured() { return apiKey!=null && apiKey.matches("[!-~]{12,256}"); }
    boolean containsKey(String text) { return configured() && text.contains(apiKey); }
    @Override public String toString() { return "GeminiSettings[projectRef="+projectRef+", configured="+configured()+"]"; }
}
