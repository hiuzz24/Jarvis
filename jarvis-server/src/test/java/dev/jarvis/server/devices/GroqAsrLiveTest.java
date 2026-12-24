package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="NEXA_GROQ_ASR_LIVE_APPROVED",matches="free-plan-synthetic")
class GroqAsrLiveTest {
 @Test void recognizesOnlyAnExplicitSyntheticFixture() throws Exception {
  Path pcm=Path.of(System.getenv("NEXA_GROQ_SYNTHETIC_PCM")).toAbsolutePath().normalize();assertTrue(pcm.startsWith(Path.of("D:/jarvis/.local").toAbsolutePath().normalize()));assertTrue(pcm.getFileName().toString().equals("synthetic-speech.pcm"));
  Path ledger=pcm.resolveSibling("asr-live.ndjson");assertFalse(Files.exists(ledger));int attempt=Integer.parseInt(System.getenv("NEXA_GROQ_PRIOR_ATTEMPTS"))+1;assertTrue(attempt>=173&&attempt<=400);
  Files.writeString(ledger,"{\"phase\":\"attempt\",\"model\":\""+GroqAsr.MODEL+"\",\"synthetic\":true,\"attemptTotal\":"+attempt+"}\n");
  var asr=new GroqAsr(new GroqAsrSettings(System.getenv("GROQ_API_KEY")),AgentProtocol.mapper());
  long start=System.nanoTime();String result=asr.recognize(Files.readAllBytes(pcm)).get(12,TimeUnit.SECONDS);
  boolean matched=result.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z ]", "").strip().equals("open the sample browser");
  Files.writeString(ledger,"{\"phase\":\"result\",\"model\":\""+GroqAsr.MODEL+"\",\"synthetic\":true,\"attemptTotal\":"+attempt+",\"nonEmpty\":"+!result.isBlank()+",\"matched\":"+matched+",\"elapsedMs\":"+(System.nanoTime()-start)/1000000+"}\n",StandardOpenOption.APPEND);
  System.out.println("GROQ_ASR_PROBE nonEmpty="+!result.isBlank()+" matched="+matched);assertTrue(matched);
 }
}
