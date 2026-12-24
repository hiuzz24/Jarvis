package dev.jarvis.agent.tools;
import dev.jarvis.shared.protocol.*;
import dev.jarvis.shared.protocol.ToolProtocol.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
/** Additional generic-command stop coverage. Original legacy tests are left unchanged and their failures remain reported. */
class GenericTaskScopedStopTest {
 private final Object route=new Object();
 private final BlockingQueue<AgentProtocol.Message> replies=new LinkedBlockingQueue<>();
 private Execute command(ExecutionTask task){return new Execute(UUID.randomUUID(),"list_open_windows",Map.of(),Instant.now().plusSeconds(30).toString(),task);}
 private AgentProtocol.Message next()throws Exception{return Objects.requireNonNull(replies.poll(3,TimeUnit.SECONDS),"missing receipt");}
 @Test void stoppedRunCannotResumeBySendingANewToolIdAndQueuedJobsReceiveCancellation()throws Exception{
  var started=new CountDownLatch(1);var release=new CountDownLatch(1);var effects=new AtomicInteger();
  var task=new ExecutionTask(UUID.randomUUID(),Instant.now().minusSeconds(2).toString());
  try(var runner=new ToolRunner((r,allowed)->{started.countDown();try{assertTrue(release.await(3,TimeUnit.SECONDS));}catch(InterruptedException e){throw new AssertionError(e);}if(!allowed.getAsBoolean())return new Result(r.requestId(),null,ToolProtocol.Error.CANCELLED);effects.incrementAndGet();return new Result(r.requestId(),new Output("notepad",true,123),null);})){
   var first=command(task);var queued=command(task);
   assertTrue(runner.submit(first,route,()->true,replies::add));assertInstanceOf(Accepted.class,next());assertTrue(started.await(2,TimeUnit.SECONDS));
   assertTrue(runner.submit(queued,route,()->true,replies::add));runner.emergencyStop("OWNER_STOP");release.countDown();
   var one=assertInstanceOf(Result.class,next());var two=assertInstanceOf(Result.class,next());
   assertEquals(Set.of(first.requestId(),queued.requestId()),Set.of(one.requestId(),two.requestId()));assertEquals(ToolProtocol.Error.CANCELLED,one.errorCode());assertEquals(ToolProtocol.Error.CANCELLED,two.errorCode());assertEquals(0,effects.get());
   runner.submit(command(task),route,()->true,replies::add);assertEquals(ToolProtocol.Error.CANCELLED,assertInstanceOf(Result.class,next()).errorCode());
   // A run already thinking before Stop, even unseen by the Agent, cannot execute later.
   runner.submit(command(new ExecutionTask(UUID.randomUUID(),task.startedAt())),route,()->true,replies::add);assertEquals(ToolProtocol.Error.CANCELLED,assertInstanceOf(Result.class,next()).errorCode());
   Thread.sleep(5);var fresh=new ExecutionTask(UUID.randomUUID(),Instant.now().toString());runner.submit(command(fresh),route,()->true,replies::add);assertInstanceOf(Accepted.class,next());assertNull(assertInstanceOf(Result.class,next()).errorCode());assertEquals(1,effects.get());
   // An old task stays blocked even after a fresh authorized task succeeds.
   runner.submit(command(task),route,()->true,replies::add);assertEquals(ToolProtocol.Error.CANCELLED,assertInstanceOf(Result.class,next()).errorCode());assertEquals(1,effects.get());
  }finally{release.countDown();}
 }
 @Test void oldServerFramesRemainCompatibleButCannotSilentlyResumeAfterStop()throws Exception{
  try(var runner=new ToolRunner(r->new Result(r,new Output("notepad",true,123),null))){runner.submit(command(null),route,()->true,replies::add);assertInstanceOf(Accepted.class,next());assertNull(assertInstanceOf(Result.class,next()).errorCode());runner.emergencyStop("STOP");runner.submit(command(null),route,()->true,replies::add);assertEquals(ToolProtocol.Error.CANCELLED,assertInstanceOf(Result.class,next()).errorCode());}
 }
 @Test void taskScopeIsOutsideModelArgumentsAndLegacySerializationOmitsIt()throws Exception{
  var json=AgentProtocol.mapper();var old=command(null);String wire=json.writeValueAsString(old);assertFalse(wire.contains("\"task\""));assertNull(((Execute)json.readValue(wire,AgentProtocol.Message.class)).task());
  var scoped=command(new ExecutionTask(UUID.randomUUID(),Instant.now().toString()));var decoded=(Execute)json.readValue(json.writeValueAsString(scoped),AgentProtocol.Message.class);assertEquals(scoped.task(),decoded.task());assertEquals(old.arguments(),decoded.arguments());
  assertThrows(java.time.format.DateTimeParseException.class,()->new ExecutionTask(UUID.randomUUID(),"tomorrow"));
 }
}
