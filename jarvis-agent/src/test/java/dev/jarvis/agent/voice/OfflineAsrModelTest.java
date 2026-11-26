package dev.jarvis.agent.voice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.vosk.*;
import static org.junit.jupiter.api.Assertions.*;
class OfflineAsrModelTest {
 @Test @EnabledIfEnvironmentVariable(named="NEXA_TEST_ASR_MODEL",matches=".+")
 void loadsRealVietnameseDecoderAndRecognizesSilenceWithoutMicrophone()throws Exception{
  long start=System.nanoTime();try(Model model=new Model(System.getenv("NEXA_TEST_ASR_MODEL"));Recognizer recognizer=new Recognizer(model,16000)){
   byte[] silence=new byte[32000];recognizer.acceptWaveForm(silence,silence.length);assertEquals("",new com.fasterxml.jackson.databind.ObjectMapper().readTree(recognizer.getFinalResult()).path("text").asText());
  }
  System.out.println("REAL_ASR_MODEL_LOAD_AND_SILENCE_MS="+(System.nanoTime()-start)/1_000_000+"; MICROPHONE_NOT_USED; VIETNAMESE_ACCURACY_NOT_VERIFIED");
 }
}
