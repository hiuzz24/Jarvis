package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
class DeepSeekTestBudgetTest {
 @Test void concurrentCallsNeverExceedFiveReservations() throws Exception {
  var provider=new DeepSeekCloudProvider(new DeepSeekSettings("fixture"),new AiSettings(new AiSettings.Limits(20,8000,4096,30,60,0)),dev.jarvis.shared.protocol.AgentProtocol.mapper());
  org.springframework.test.util.ReflectionTestUtils.setField(provider,"testRequestLimit",5);
  var accepted=new AtomicInteger();
  try(var pool=Executors.newFixedThreadPool(8)) {
   var jobs=new java.util.ArrayList<Future<?>>();
   for(int i=0;i<40;i++)jobs.add(pool.submit(()->{try{provider.reserveTestRequest();accepted.incrementAndGet();}catch(AiProvider.Failure exhausted){assertEquals("CLOUD_TOKEN_BUDGET",exhausted.code());}}));
   for(var job:jobs)job.get();
  }
  assertEquals(5,accepted.get());
 }
}
