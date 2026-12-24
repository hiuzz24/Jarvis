package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;import java.time.Duration;import java.util.Map;import java.util.UUID;import java.util.concurrent.CountDownLatch;import static org.junit.jupiter.api.Assertions.*;
class CursorCleanupQueueTest {
 @Test void inputHookCleanupNeverWaitsForTheApplicationDriverLock()throws Exception{
  try(var d=new ManagedCodeDrafts()){
   var field=ManagedCodeDrafts.class.getDeclaredField("cursorOwners");field.setAccessible(true);@SuppressWarnings("unchecked")var owners=(Map<Integer,UUID>)field.get(d);UUID request=UUID.randomUUID();owners.put(123456,request);
   var locked=new CountDownLatch(1);var release=new CountDownLatch(1);Thread holder=new Thread(()->{synchronized(d){locked.countDown();try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}}});holder.setDaemon(true);holder.start();assertTrue(locked.await(2,java.util.concurrent.TimeUnit.SECONDS));
   try{assertTimeoutPreemptively(Duration.ofMillis(300),()->{d.clearCursorsAsync();d.cancelCursorRequest(request);});}finally{release.countDown();holder.join(2000);}
  }
 }
}