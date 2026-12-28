package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Accepted;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Result;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ToolRunnerTest {

    private final LinkedBlockingQueue<Message> replies = new LinkedBlockingQueue<>();
    private final Object route = new Object();

    @Test
    void rejectsUnsupportedToolsArgumentsAndExpiredJobsBeforeLaunch() throws Exception {
        try (var runner = new ToolRunner(id -> { throw new AssertionError("Launcher must not run"); })) {
            reject(runner, "powershell", Map.of(), Instant.now().plusSeconds(30), Error.UNSUPPORTED_TOOL);
            reject(runner, "list_open_windows", Map.of("appKey", "calc"), Instant.now().plusSeconds(30),
                    Error.INVALID_ARGUMENTS);
            reject(runner, "list_open_windows", Map.of("appKey", "notepad", "path", "other"),
                    Instant.now().plusSeconds(30), Error.INVALID_ARGUMENTS);
            reject(runner, "list_open_windows", Map.of(),
                    Instant.now().minusSeconds(1), Error.DEADLINE_EXCEEDED);
        }
    }

    @Test
    void acknowledgesAndExecutesAnIdOnlyOnceAcrossSocketChanges() throws Exception {
        var launches = new AtomicInteger();
        UUID id = UUID.randomUUID();
        var request = valid(id);
        try (var runner = new ToolRunner(requestId -> {
            launches.incrementAndGet();
            return new Result(requestId, new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            assertTrue(runner.submit(request, route, () -> true, replies::add));
            assertEquals(id, assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS)).requestId());
            assertEquals(id, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).requestId());
            assertTrue(runner.submit(request, new Object(), () -> true, replies::add));
            assertNull(replies.poll(200, TimeUnit.MILLISECONDS));
            assertEquals(1, launches.get());
        }
    }

    @Test
    void cancellationBeforeLaunchAndFailedAcknowledgementPreventExecution() throws Exception {
        var launches = new AtomicInteger();
        var sendFailed = new CountDownLatch(1);
        try (var runner = new ToolRunner(id -> {
            launches.incrementAndGet();
            return new Result(id, new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            var cancelled = valid(UUID.randomUUID());
            assertTrue(runner.submit(cancelled, route, () -> true, reply -> {
                if (reply instanceof Accepted) {
                    runner.cancel(cancelled.requestId(), route);
                }
                replies.add(reply);
            }));
            assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS));
            assertEquals(Error.CANCELLED, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
            assertTrue(runner.submit(valid(UUID.randomUUID()), route, () -> true, reply -> {
                sendFailed.countDown();
                throw new IOException("Simulated broken socket");
            }));
            assertTrue(sendFailed.await(2, TimeUnit.SECONDS));
            assertEquals(0, launches.get());
        }
    }

    @Test
    void cancellationDuringOperationIsCooperativeAndSocketScoped() throws Exception {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var followupEffects = new AtomicInteger();
        var request = valid(UUID.randomUUID());
        try (var runner = new ToolRunner((execution, permitted) -> {
            started.countDown();
            try { assertTrue(resume.await(2, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            if (!permitted.getAsBoolean()) return new Result(execution.requestId(), null, Error.CANCELLED);
            followupEffects.incrementAndGet();
            return new Result(execution.requestId(), new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            assertTrue(runner.submit(request, route, () -> true, replies::add));
            assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            runner.cancel(request.requestId(), new Object());
            runner.cancel(request.requestId(), route);
            resume.countDown();
            assertEquals(Error.CANCELLED, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
            assertEquals(0, followupEffects.get());
            assertTrue(runner.submit(request, new Object(), () -> true, replies::add));
            assertNull(replies.poll(100, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    void cancellationOnAnotherConnectionCannotRevokeCurrentExecution() throws Exception {
        var request = valid(UUID.randomUUID());
        try (var runner = new ToolRunner((execution, permitted) -> {
            assertTrue(permitted.getAsBoolean());
            return new Result(execution.requestId(), new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            assertTrue(runner.submit(request, route, () -> true, reply -> {
                if (reply instanceof Accepted) runner.cancel(request.requestId(), new Object());
                replies.add(reply);
            }));
            assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS));
            assertNull(assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
        }
    }

    @Test
    void overlayRevokeSentinelAndDisconnectHooksAreIdempotent() {
        try (var runner = new ToolRunner(id -> new Result(id, new ToolProtocol.Output("notepad", true, 123), null))) {
            assertDoesNotThrow(() -> runner.cancel(dev.jarvis.shared.protocol.ToolCatalog.OVERLAY_REVOKE_REQUEST_ID, route));
            assertDoesNotThrow(runner::onDisconnected);
            assertDoesNotThrow(runner::onDisconnected);
        }
    }

    @Test void appSpecificLaunchesNeverReachTheBackendEvenWithValidArguments() throws Exception {
        try(var runner=new ToolRunner(id -> { throw new AssertionError("Legacy backend reached"); })) {
            reject(runner,"browser_open_url",Map.of("url","https://example.org"),Instant.now().plusSeconds(30),Error.UNSUPPORTED_TOOL);
            reject(runner,"system_info",Map.of("action","uptime"),Instant.now().plusSeconds(30),Error.UNSUPPORTED_TOOL);
        }
    }

    private void reject(ToolRunner runner, String code, Map<String, String> args, Instant expiry, Error error)
            throws InterruptedException {
        var request = new Execute(UUID.randomUUID(), code, args, expiry.toString());
        assertTrue(runner.submit(request, route, () -> true, replies::add));
        assertEquals(error, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
    }

    private static Execute valid(UUID id) {
        return new Execute(id, "list_open_windows", Map.of(), Instant.now().plusSeconds(30).toString());
    }
    @Test void cancellingEarlierRequestFencesCurrentSiblingOfSameTask()throws Exception{
        var task=new ToolProtocol.ExecutionTask(UUID.randomUUID(),Instant.now().toString());
        var first=new Execute(UUID.randomUUID(),"list_open_windows",Map.of(),Instant.now().plusSeconds(30).toString(),task);
        var second=new Execute(UUID.randomUUID(),"list_open_windows",Map.of(),Instant.now().plusSeconds(30).toString(),task);
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var runner=new ToolRunner((execution,permitted)->{
            if(execution.requestId().equals(second.requestId())){started.countDown();try{assertTrue(release.await(2,TimeUnit.SECONDS));}catch(InterruptedException e){throw new AssertionError(e);}return permitted.getAsBoolean()?new Result(execution.requestId(),new ToolProtocol.Output("notepad",true,123),null):new Result(execution.requestId(),null,Error.CANCELLED);}
            return new Result(execution.requestId(),new ToolProtocol.Output("notepad",true,123),null);
        })){
            assertTrue(runner.submit(first,route,()->true,replies::add));assertInstanceOf(Accepted.class,replies.poll(2,TimeUnit.SECONDS));assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS));
            assertTrue(runner.submit(second,route,()->true,replies::add));assertInstanceOf(Accepted.class,replies.poll(2,TimeUnit.SECONDS));assertTrue(started.await(2,TimeUnit.SECONDS));
            runner.cancel(first.requestId(),route);release.countDown();assertEquals(Error.CANCELLED,assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS)).errorCode());
        }
    }

    @Test void matchingStopAndDurableCancelDrainTheSameJobOnlyOnce() throws Exception {
        var arrived=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var stops=new AtomicInteger();
        var request=valid(UUID.randomUUID());
        try(var runner=new ToolRunner((execution, permitted) -> {
            arrived.countDown();
            try { assertTrue(release.await(2,TimeUnit.SECONDS)); }
            catch (InterruptedException e) { throw new AssertionError(e); }
            assertFalse(permitted.getAsBoolean());
            return new Result(execution.requestId(),null,Error.CANCELLED);
        },why -> {
            stops.incrementAndGet();
            return DesktopControlBackend.StopOutcome.clean("cua_sdk","sdk",true,1L,1L);
        })) {
            assertTrue(runner.submit(request,route,()->true,replies::add));
            assertInstanceOf(Accepted.class,replies.poll(2,TimeUnit.SECONDS));
            assertTrue(arrived.await(1,TimeUnit.SECONDS));
            runner.cancel(request.requestId(),new Object());
            var queued = valid(UUID.randomUUID());
            assertTrue(runner.submit(queued,route,()->true,replies::add));
            runner.cancel(queued.requestId(),route);
            assertEquals(0,stops.get(), "neither a wrong socket nor a queued sibling can cancel the SDK");
            runner.cancel(request.requestId(),route);
            runner.cancel(request.requestId(),route);
            release.countDown();
            assertEquals(Error.CANCELLED,assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS)).errorCode());
            var skipped=assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS));
            assertEquals(queued.requestId(),skipped.requestId());
            assertEquals(Error.CANCELLED,skipped.errorCode());
            runner.cancel(request.requestId(),route);
            assertEquals(1,stops.get());
        }
    }

    @Test void ownerYieldReturnsAnUnknownEffectOnlyForTheActiveDriveAndAHardStopAlwaysWins() throws Exception {
        for (String event : java.util.List.of("OWNER_POINTER_MOVED","OWNER_KEYBOARD_INTERVENTION","OWNER_MOUSE_INTERVENTION",
                "OWNER_THEN_ESC","STOP_THEN_OWNER","OWNER_THEN_CANCEL","UNCLEAN_THEN_OWNER","DISCONNECTED")) {
            var started=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            var sends=new AtomicInteger();
            var task=new ToolProtocol.ExecutionTask(UUID.randomUUID(),Instant.now().minusSeconds(1).toString());
            var args=Map.of("binding_id","win_0123456789abcdef","snapshot_id","uia_0123456789abcdef",
                    "ref","u1","action","type","text","synthetic","effect_class","LOCAL_UI","execution_mode","DRIVE",
                    "permit_id","inp_"+"a".repeat(32),"input_policy","ROUTINE");
            var request=new Execute(UUID.randomUUID(),"window_input_action",args,Instant.now().plusSeconds(30).toString(),task);
            try(var runner=new ToolRunner((execution,permit) -> {
                sends.incrementAndGet();
                started.countDown();
                try { assertTrue(release.await(3,TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                assertFalse(permit.getAsBoolean());
                return new Result(execution.requestId(),null,Error.CANCELLED);
            },why -> event.equals("UNCLEAN_THEN_OWNER") && why.equals("OWNER_MOUSE_INTERVENTION")
                    ? DesktopControlBackend.StopOutcome.failed("cua_sdk","sdk",false,true,java.util.List.of("SHIFT"),null,"NOT_DRAINED")
                    : DesktopControlBackend.StopOutcome.clean("cua_sdk","sdk",true,1L,1L))) {
                assertTrue(runner.submit(request,route,()->true,replies::add));
                assertInstanceOf(Accepted.class,replies.poll(2,TimeUnit.SECONDS),event);
                assertTrue(started.await(1,TimeUnit.SECONDS));
                if (event.equals("STOP_THEN_OWNER")) runner.emergencyStop("OVERLAY_STOP");
                runner.emergencyStop(event.endsWith("MOVED")||event.endsWith("INTERVENTION")?event:"OWNER_MOUSE_INTERVENTION");
                switch (event) {
                    case "OWNER_THEN_ESC" -> runner.emergencyStop("DOUBLE_ESCAPE_EMERGENCY_STOP");
                    case "OWNER_THEN_CANCEL" -> runner.cancel(request.requestId(),route);
                    case "UNCLEAN_THEN_OWNER" -> runner.emergencyStop("OWNER_POINTER_MOVED");
                    case "DISCONNECTED" -> runner.onRouteDisconnected(route);
                    default -> {}
                }
                release.countDown();
                var result=assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS));
                if (event.equals("UNCLEAN_THEN_OWNER")) assertEquals(Error.STOP_UNQUIESCED,result.errorCode(),event);
                else if (event.endsWith("MOVED") || event.endsWith("INTERVENTION")) {
                    assertNull(result.errorCode(),event);
                    var data=result.output().data();
                    assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("window_input_action",data));
                    assertEquals("UNKNOWN",data.path("status").asText());
                    assertEquals("unknown",data.path("effectOccurred").asText());
                    assertEquals("OWNER_INPUT_DURING_DISPATCH",data.path("reason").asText());
                    assertFalse(data.toString().contains("synthetic"));
                } else assertEquals(Error.CANCELLED,result.errorCode(),event);
                var sibling=new Execute(UUID.randomUUID(),request.toolCode(),args,request.expiresAt(),task);
                assertTrue(runner.submit(sibling,route,()->true,replies::add));
                assertEquals(Error.CANCELLED,assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS)).errorCode());
                assertEquals(1,sends.get());
            } finally { release.countDown(); }
        }
    }

    @Test void interruptedCountsSurviveStopOwnerYieldSteeringAndConfirmedReconnect() throws Exception {
        for (String kind:java.util.List.of("OVERLAY_STOP","OWNER_POINTER_MOVED","STEER","DISCONNECT","FAILED_DRAIN")) {
            var started=new CountDownLatch(1);
            var release=new CountDownLatch(1);
            var sent=new AtomicInteger();
            var task=new ToolProtocol.ExecutionTask(UUID.randomUUID(),Instant.now().minusSeconds(1).toString());
            var args=Map.of("binding_id","win_0123456789abcdef","snapshot_id","uia_0123456789abcdef",
                    "ref","u1","action","type","text","synthetic","effect_class","LOCAL_UI","execution_mode","DRIVE",
                    "permit_id","inp_"+"a".repeat(32),"input_policy","ROUTINE");
            var id=UUID.randomUUID();
            var req=new Execute(id,"window_input_action",args,Instant.now().plusSeconds(30).toString(),task);
            var progress=dev.jarvis.shared.protocol.InputInterruption.text(3,true);
            try (var runner=new ToolRunner((execution,permit)->{
                sent.incrementAndGet();
                started.countDown();
                try { assertTrue(release.await(3,TimeUnit.SECONDS)); }
                catch(InterruptedException e){throw new AssertionError(e);}
                assertFalse(permit.getAsBoolean());
                var data=ReceiptGuard.unknownInputReceipt(execution);
                data.put("typedStatus","PARTIAL").put("reason","DISPATCH_INTERRUPTED").set("interruption",progress);
                return new Result(id,new ToolProtocol.Output(data),null);
            },reason->"FAILED_DRAIN".equals(kind)
                    ? DesktopControlBackend.StopOutcome.failed("sdk","test",false,true,java.util.List.of("LEFT"),null,"UNCONFIRMED")
                    : DesktopControlBackend.StopOutcome.clean("sdk","test",true,1L,1L))) {
                assertTrue(runner.submit(req,route,()->true,replies::add));
                assertInstanceOf(Accepted.class,replies.poll(2,TimeUnit.SECONDS));
                assertTrue(started.await(2,TimeUnit.SECONDS));
                if (kind.equals("STEER")) runner.cancel(id,route);
                else if (kind.equals("DISCONNECT")) {
                    runner.onRouteDisconnected(route);
                    assertTrue(runner.reconnectHalts(java.util.Set.of()).isEmpty());
                    assertThrows(IllegalArgumentException.class,()->runner.haltConfirmation(java.util.List.of(id)));
                } else runner.emergencyStop(kind);
                release.countDown();
                var result=assertInstanceOf(Result.class,replies.poll(2,TimeUnit.SECONDS),kind);
                if (kind.equals("DISCONNECT")) {
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                    while (runner.reconnectHalts(java.util.Set.of()).isEmpty() && System.nanoTime()<deadline)
                        Thread.sleep(5);
                    var ids=runner.reconnectHalts(java.util.Set.of());
                    assertEquals(java.util.List.of(id),ids);
                    assertEquals(progress,runner.haltConfirmation(ids).interruptions().get(id));
                } else if (kind.equals("OWNER_POINTER_MOVED")) {
                    assertNull(result.errorCode());
                    assertEquals("UNKNOWN",result.output().data().path("status").asText());
                    assertEquals(progress,result.output().data().path("interruption"));
                    assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput(req.toolCode(),result.output().data()));
                } else {
                    assertEquals(kind.equals("FAILED_DRAIN") ? Error.STOP_UNQUIESCED : Error.CANCELLED,result.errorCode(),kind);
                    assertEquals(progress,result.interruption());
                    assertNull(result.output());
                }
                assertFalse(result.toString().contains("synthetic"));
                assertEquals(1,sent.get());
            } finally { release.countDown(); }
        }
    }
}
