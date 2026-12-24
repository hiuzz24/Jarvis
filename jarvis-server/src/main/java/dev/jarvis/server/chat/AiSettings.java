package dev.jarvis.server.chat;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("jarvis.ai")
record AiSettings(Limits limits) {
 record Limits(int maxContextMessages,int maxContextBytes,int maxOutputTokens,int requestTimeoutSeconds,int cloudRequestsPerMinute,int cloudTokensPerDay) {
  Limits {if(maxContextMessages<1||maxContextMessages>1024||maxContextBytes<4500||maxContextBytes>4194304||maxOutputTokens<1||maxOutputTokens>8192||requestTimeoutSeconds<1||requestTimeoutSeconds>60||cloudRequestsPerMinute<1||cloudRequestsPerMinute>60||cloudTokensPerDay<0||cloudTokensPerDay>1000000)throw new IllegalArgumentException("Invalid NEXA AI limits");}
 }
}
