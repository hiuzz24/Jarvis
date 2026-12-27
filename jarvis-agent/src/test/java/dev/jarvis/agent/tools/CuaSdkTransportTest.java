package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class CuaSdkTransportTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    static final class FakeNative implements CuaSdkTransport.NativeBinding {
        final AtomicInteger seq = new AtomicInteger();
        final AtomicInteger invokeCount = new AtomicInteger();
        final AtomicInteger shutdownStartCount = new AtomicInteger();
        final AtomicInteger destroyCount = new AtomicInteger();
        final AtomicInteger doubleReleases = new AtomicInteger();
        final AtomicInteger destroyWhileLive = new AtomicInteger();
        final Map<String, Integer> releaseCounts = new ConcurrentHashMap<>();
        final Map<String, CuaSdkTransport.CompletionHandler> callbacks = new ConcurrentHashMap<>();
        final List<String> handles = Collections.synchronizedList(new ArrayList<>());
        final List<String> shutdownHandles = Collections.synchronizedList(new ArrayList<>());
        final List<String> cancelledHandles = Collections.synchronizedList(new ArrayList<>());
        final List<String> eventOrder = Collections.synchronizedList(new ArrayList<>());
        final java.util.Set<String> liveHandles = ConcurrentHashMap.newKeySet();
        volatile boolean cancelCompletes;
        volatile boolean shutdownAutoComplete = true;
        volatile int shutdownInitErrorRc;
        volatile int invokeInitErrorRc;

        @Override public void ensureStarted() {}
        @Override public JsonNode metadata() { return JSON.createObjectNode().put("driver_version", "0.84.1-fake"); }

        @Override
        public CuaSdkTransport.StartResult invokeStart(String toolName, byte[] args, CuaSdkTransport.CompletionHandler onDone) {
            invokeCount.incrementAndGet();
            if (invokeInitErrorRc != 0) {
                return new CuaSdkTransport.StartResult(invokeInitErrorRc, null, null, "INIT_ERROR");
            }
            String h = "op_" + seq.incrementAndGet();
            handles.add(h);
            liveHandles.add(h);
            callbacks.put(h, onDone);
            return new CuaSdkTransport.StartResult(CuaSdkTransport.STATUS_OK, h, onDone, "");
        }

        @Override
        public void operationCancel(Object opHandle) {
            String h = String.valueOf(opHandle);
            cancelledHandles.add(h);
            if (cancelCompletes) {
                deliver(h, CuaSdkTransport.STATUS_CANCELLED, "", "cancelled");
            }
        }

        @Override
        public void operationRelease(Object opHandle) {
            String h = String.valueOf(opHandle);
            int c = releaseCounts.merge(h, 1, Integer::sum);
            if (c > 1) doubleReleases.incrementAndGet();
            liveHandles.remove(h);
            eventOrder.add("release:" + h);
        }

        @Override
        public CuaSdkTransport.StartResult shutdownStart(CuaSdkTransport.CompletionHandler onDone) {
            shutdownStartCount.incrementAndGet();
            if (shutdownInitErrorRc != 0) {
                return new CuaSdkTransport.StartResult(shutdownInitErrorRc, null, null, "SHUTDOWN_INIT_ERROR");
            }
            String h = "sd_" + seq.incrementAndGet();
            shutdownHandles.add(h);
            liveHandles.add(h);
            callbacks.put(h, onDone);
            if (shutdownAutoComplete) {
                deliver(h, CuaSdkTransport.STATUS_OK, "{}", "");
            }
            return new CuaSdkTransport.StartResult(CuaSdkTransport.STATUS_OK, h, onDone, "");
        }

        @Override
        public void destroy() {
            if (!liveHandles.isEmpty()) destroyWhileLive.incrementAndGet();
            destroyCount.incrementAndGet();
            eventOrder.add("destroy");
        }

        void deliver(String h, int status, String res, String err) {
            var cb = callbacks.remove(h);
            if (cb != null) cb.onDone(status, res, err);
        }
    }

    @Test
    void timeoutKeepsOperationTrackedBlocksOverlapAndReleasesOnceOnLateCallback() throws Exception {
        FakeNative fake = new FakeNative();
        CuaSdkTransport sdk = new CuaSdkTransport(fake, List::of);
        var res = sdk.invoke("type_text", Map.of("text", "slow"), 40, true);
        assertTrue(res.timedOut());
        assertTrue(res.operationStillAlive());
        assertTrue(sdk.hasLiveOperations());

        var overlap = sdk.invoke("click", Map.of("x", 10, "y", 20), 40, true);
        assertTrue(overlap.refusedOverlap());
        assertEquals("ACTIVE_OPERATION_IN_FLIGHT", overlap.errorCode());
        assertEquals(1, fake.invokeCount.get());

        String h = fake.handles.get(0);
        fake.deliver(h, CuaSdkTransport.STATUS_OK, "{}", "");
        long deadline = System.currentTimeMillis() + 2000;
        while (sdk.hasLiveOperations() && System.currentTimeMillis() < deadline) Thread.sleep(10);
        assertFalse(sdk.hasLiveOperations());
        assertEquals(1, fake.releaseCounts.get(h));
        assertEquals(0, fake.doubleReleases.get());
        sdk.close();
    }

    @Test
    void cancelKeepsDispatchBlockedAndPublishesAckAfterObservedInputDrains() throws Exception {
        FakeNative fake = new FakeNative();
        CuaSdkTransport sdk = new CuaSdkTransport(fake, List::of);
        var lateInputNanos = new java.util.concurrent.atomic.AtomicLong();
        sdk.observeInputDrain(lateInputNanos::get, () -> true);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<CuaSdkTransport.InvokeResult> actFut = pool.submit(() ->
                    sdk.invoke("type_text", Map.of("text", "abc"), 3000, true));
            long waitOp = System.currentTimeMillis() + 2000;
            while (fake.handles.isEmpty() && System.currentTimeMillis() < waitOp) Thread.sleep(5);

            Future<CuaSdkTransport.CancelResult> cancelFut = pool.submit(() -> sdk.cancelActive(2000));
            long waitStopping = System.currentTimeMillis() + 1000;
            while (sdk.stopState() != DesktopControlBackend.StopState.STOPPING && System.currentTimeMillis() < waitStopping) {
                Thread.sleep(5);
            }
            assertEquals(DesktopControlBackend.StopState.STOPPING, sdk.stopState());
            var blocked = sdk.invoke("click", Map.of("x", 1, "y", 2), 50, true);
            assertEquals("STOP_IN_PROGRESS", blocked.errorCode());

            fake.deliver(fake.handles.get(0), CuaSdkTransport.STATUS_CANCELLED, "", "cancelled");
            lateInputNanos.set(System.nanoTime());
            var c = cancelFut.get(2, TimeUnit.SECONDS);
            var a = actFut.get(2, TimeUnit.SECONDS);
            assertTrue(a.cancelled());
            assertTrue(c.ok());
            assertTrue(c.ackValid());
            assertTrue(c.quiescent());
            assertEquals(DesktopControlBackend.StopState.STOPPED, c.stopState());
            assertNotNull(c.cancelAckNanos());
            assertNotNull(c.quiescentNanos());
            assertTrue(c.cancelAckNanos() - lateInputNanos.get() >= TimeUnit.MILLISECONDS.toNanos(24));
        } finally {
            pool.shutdownNow();
            sdk.close();
        }
    }

    @Test
    void stuckHeldInputsProduceStopFailedAndKeepDispatchBlocked() throws Exception {
        FakeNative fake = new FakeNative();
        fake.cancelCompletes = true;
        CuaSdkTransport sdk = new CuaSdkTransport(fake, () -> List.of("VK_0x1"));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<CuaSdkTransport.InvokeResult> actFut = pool.submit(() ->
                    sdk.invoke("drag", Map.of("x", 1), 3000, true));
            long deadline = System.currentTimeMillis() + 2000;
            while (fake.handles.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5);

            var c = sdk.cancelActive(2000);
            actFut.get(2, TimeUnit.SECONDS);
            assertFalse(c.ok());
            assertFalse(c.ackValid(), "SDK cancellation is not a public ACK while any input remains held");
            assertFalse(c.quiescent());
            assertEquals(DesktopControlBackend.StopState.STOP_FAILED, c.stopState());
            assertNull(c.quiescentNanos());
            assertEquals(List.of("VK_0x1"), c.heldInputsAfter());

            var blocked = sdk.invoke("click", Map.of("x", 1, "y", 2), 50, true);
            assertEquals("STOP_UNQUIESCED", blocked.errorCode());
        } finally {
            pool.shutdownNow();
            sdk.close();
        }
    }

    @Test
    void shutdownWaitsForActionCompletionAndDestroysExactlyOnce() throws Exception {
        FakeNative fake = new FakeNative();
        fake.shutdownAutoComplete = true;
        CuaSdkTransport sdk = new CuaSdkTransport(fake, List::of);
        sdk.invoke("type_text", Map.of("text", "slow"), 30, true);
        String hAct = fake.handles.get(0);

        var close1 = sdk.closeTransport(60);
        assertTrue(close1.shutdownOk());
        assertFalse(close1.destroyed());
        assertEquals(0, fake.destroyCount.get());
        assertEquals(1, close1.remainingLiveOps());

        fake.deliver(hAct, CuaSdkTransport.STATUS_OK, "{}", "");
        long deadline = System.currentTimeMillis() + 2000;
        while (!sdk.isDestroyed() && System.currentTimeMillis() < deadline) Thread.sleep(10);
        assertTrue(sdk.isDestroyed());
        assertEquals(1, fake.destroyCount.get());
        assertEquals(0, fake.destroyWhileLive.get());
        assertEquals(0, fake.doubleReleases.get());
        assertTrue(fake.eventOrder.indexOf("release:" + hAct) < fake.eventOrder.indexOf("destroy"));

        var close2 = sdk.closeTransport(100);
        assertTrue(close2.alreadyDestroyed());
        assertEquals(1, fake.shutdownStartCount.get());
        assertEquals(1, fake.destroyCount.get());
    }

    @Test
    void shutdownErrorAndInitErrorNeverDestroyOrDoubleRelease() {
        FakeNative fakeErr = new FakeNative();
        fakeErr.shutdownInitErrorRc = 3;
        CuaSdkTransport sdkErr = new CuaSdkTransport(fakeErr, List::of);
        var info = sdkErr.closeTransport(100);
        assertFalse(info.shutdownOk());
        assertFalse(info.destroyed());
        assertEquals(0, fakeErr.destroyCount.get());
        assertTrue(sdkErr.isClosingOrUnclean());

        FakeNative fakeCbErr = new FakeNative();
        fakeCbErr.shutdownAutoComplete = false;
        CuaSdkTransport sdkCb = new CuaSdkTransport(fakeCbErr, List::of);
        AtomicReference<CuaSdkTransport.CloseResult> ref = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            started.countDown();
            ref.set(sdkCb.closeTransport(1500));
        });
        t.start();
        try {
            started.await(1, TimeUnit.SECONDS);
            long deadline = System.currentTimeMillis() + 1000;
            while (fakeCbErr.shutdownHandles.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5);
            fakeCbErr.deliver(fakeCbErr.shutdownHandles.get(0), 6, "", "boom");
            t.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertFalse(ref.get().shutdownOk());
        assertFalse(ref.get().destroyed());
        assertEquals(0, fakeCbErr.destroyCount.get());
    }

    @Test void revokedInputsNeverAcquireHandlesAndNeverInventACancellationAck() throws Exception {
        var fake = new FakeNative();
        try (var sdk = new CuaSdkTransport(fake,List::of)) {
            for (var action : List.of("type_text","press_key","click","scroll","drag")) {
                var res=sdk.invokeInput(action,Map.of(),500,()->false);
                assertFalse(res.ok());
                assertTrue(res.cancelled());
                assertEquals("INPUT_REVOKED",res.errorCode());
                assertFalse(sdk.hasLiveOperations());
            }
            assertEquals(0,fake.invokeCount.get());
            var cancel=sdk.cancelActive(250);
            assertFalse(cancel.ackValid());
            assertEquals("NO_ACTIVE_OPERATION",cancel.refusalCode());
        }
    }
}
