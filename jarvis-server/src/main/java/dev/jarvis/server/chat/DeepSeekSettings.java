package dev.jarvis.server.chat;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("jarvis-deepseek")
record DeepSeekSettings(String apiKey) {
 boolean configured(){return apiKey!=null&&apiKey.matches("[!-~]{12,256}");}
 boolean containsKey(String text){return configured()&&text!=null&&text.contains(apiKey);}
 @Override public String toString(){return "DeepSeekSettings[configured="+configured()+"]";}
}
