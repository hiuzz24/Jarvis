package dev.jarvis.server.devices;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("jarvis-groq-asr")
public record GroqAsrSettings(String apiKey) {
 public boolean configured(){return apiKey!=null&&apiKey.matches("[!-~]{12,256}");}
 public boolean containsKey(String value){return configured()&&value!=null&&value.contains(apiKey);}
 @Override public String toString(){return "GroqAsrSettings[configured="+configured()+"]";}
}
