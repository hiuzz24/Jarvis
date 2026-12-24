package dev.jarvis.server.speech;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class OfflineVietnameseTest {
 @Test void localVoiceAdvertisesAvailability() {
  TtsProvider p=org.mockito.Mockito.mock(TtsProvider.class);
  org.mockito.Mockito.when(p.available()).thenReturn(true);
  assertEquals(true,new SpeechService(null,null,p).catalog().get("configured"));
 }
 @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="nexa.voice.models",matches=".+")
 void offlineSpeechProducesAgentWav() throws Exception {
  var p=new VietnameseVoice();
  try {
   assertTrue(p.available());
   for(String text:new String[]{"Tôi đây.", "Mình đã sẵn sàng nghe yêu cầu của bạn."}){
    byte[] wav=p.synthesize(text,"vais1000",1).wav();
    var audio=javax.sound.sampled.AudioSystem.getAudioInputStream(new java.io.ByteArrayInputStream(wav));
    assertEquals(24000,audio.getFormat().getSampleRate());
    assertTrue(audio.getFrameLength()>4000);
    assertTrue(java.util.stream.IntStream.range(44,wav.length).anyMatch(i->wav[i]!=0));
    if(text.equals("Tôi đây.") && System.getProperty("nexa.fixture")!=null)
     java.nio.file.Files.write(java.nio.file.Path.of(System.getProperty("nexa.fixture")),wav);
   }
  } finally {p.close();}
 }
}
