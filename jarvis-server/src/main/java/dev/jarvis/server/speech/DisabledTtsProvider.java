package dev.jarvis.server.speech;

/** No remote TTS provider is configured: Groq is speech-to-text only. */

final class DisabledTtsProvider implements TtsProvider {
 public boolean available(){return false;}
 public Audio synthesize(String text,String voice,double speed)throws Failure{throw new Failure("TTS_DISABLED");}
}
