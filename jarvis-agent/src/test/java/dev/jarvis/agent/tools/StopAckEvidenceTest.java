package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Offline checks for the Stop gate evidence: ACK timing against typing cadence, ACK-instant count and verdict. */
class StopAckEvidenceTest {

    @Test
    void quietWindowFollowsTheTypingCadence() {
        assertEquals(TimeUnit.MILLISECONDS.toNanos(24), CuaSdkTransport.quietNanos(0));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(88), CuaSdkTransport.quietNanos(TimeUnit.MILLISECONDS.toNanos(40)));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(400), CuaSdkTransport.quietNanos(TimeUnit.SECONDS.toNanos(1)));
    }

    @Test
    void arbiterReportsTheLargestRecentGapBetweenInjectedEvents() {
        var arbiter = new EmergencyStopArbiter();
        long t = 10_000_000_000L;
        for (int i = 0; i < 6; i++) arbiter.recordInjectedEventAt(t + i * TimeUnit.MILLISECONDS.toNanos(35));
        long now = t + TimeUnit.MILLISECONDS.toNanos(200);
        assertEquals(TimeUnit.MILLISECONDS.toNanos(35), arbiter.recentInjectedCadenceNanos(now));
        assertEquals(0, arbiter.recentInjectedCadenceNanos(now + TimeUnit.SECONDS.toNanos(5)), "old bursts do not slow a later Stop");
        assertEquals(6, arbiter.injectedEventCount());
    }

    /** One tracked SDK op; cancel completes it, then a late key arrives 40 ms later (a typing pause). */
    static final class OneOpSdk implements CuaSdkTransport.NativeBinding {
        final Map<String, CuaSdkTransport.CompletionHandler> ops = new ConcurrentHashMap<>();
        @Override public void ensureStarted() {}
        @Override public JsonNode metadata() { return AgentProtocol.mapper().createObjectNode(); }
        @Override public CuaSdkTransport.StartResult invokeStart(String t, byte[] a, CuaSdkTransport.CompletionHandler d) {
            ops.put("op", d);
            return new CuaSdkTransport.StartResult(0, "op", d, "");
        }
        @Override public void operationCancel(Object h) { ops.get("op").onDone(CuaSdkTransport.STATUS_CANCELLED, "", "cancelled"); }
        @Override public void operationRelease(Object h) {}
        @Override public CuaSdkTransport.StartResult shutdownStart(CuaSdkTransport.CompletionHandler d) {
            d.onDone(0, "{}", "");
            return new CuaSdkTransport.StartResult(0, "s", d, "");
        }
        @Override public void destroy() {}
    }

    @Test
    void ackWaitsOutATypingPauseAndRecordsTheCountAtTheAckInstant() throws Exception {
        var sdk = new OneOpSdk();
        var transport = new CuaSdkTransport(sdk, List::of);
        var last = new AtomicLong(System.nanoTime());
        var count = new AtomicLong(5);
        // Typing cadence of 40 ms: the old fixed 24 ms window could ACK inside the pause before the next key.
        transport.observeInputDrain(last::get, () -> true, count::get, now -> TimeUnit.MILLISECONDS.toNanos(40));
        var pool = Executors.newFixedThreadPool(2);
        try {
            var typing = pool.submit(() -> transport.invoke("type_text", Map.of("text", "abc"), 3000, true));
            while (sdk.ops.isEmpty()) Thread.sleep(2);
            var late = pool.submit(() -> {
                Thread.sleep(40);
                last.set(System.nanoTime());
                count.incrementAndGet();
                return null;
            });
            var cancel = transport.cancelActive(2000);
            late.get(2, TimeUnit.SECONDS);
            typing.get(2, TimeUnit.SECONDS);
            assertTrue(cancel.ackValid());
            assertTrue(cancel.cancelAckNanos() - last.get() >= TimeUnit.MILLISECONDS.toNanos(88),
                    "ACK is published only after a quiet window longer than the typing pause");
            assertEquals(6L, transport.lastQuiescentInjectedCount(), "the late key is counted before the ACK, not after");
        } finally {
            pool.shutdownNow();
            transport.close();
        }
    }

    private static DesktopControlBackend.StopOutcome outcome(boolean acked, boolean quiescent, List<String> held, String code) {
        return new DesktopControlBackend.StopOutcome("cua_sdk", "t",
                quiescent ? DesktopControlBackend.StopState.STOPPED : DesktopControlBackend.StopState.STOP_FAILED,
                acked, quiescent, false, held, 1L, quiescent ? 1L : null, code, 10L);
    }

    @Test
    void verdictNeedsOverlapAckZeroEventsReleasedInputAndAWorkingHook() {
        assertEquals("PASS", WindowsTools.stopVerdict(outcome(true, true, List.of(), null), true, true, 0, List.of()));
        assertEquals("FAIL", WindowsTools.stopVerdict(outcome(true, true, List.of(), null), true, true, 1, List.of()));
        assertEquals("FAIL", WindowsTools.stopVerdict(outcome(true, true, List.of(), null), true, true, 0, List.of("VK_0x41")));
        assertEquals("FAIL", WindowsTools.stopVerdict(outcome(false, false, List.of("LBUTTON"), "STOP_NOT_QUIESCENT"), true, true, 0, List.of()));
        assertEquals("UNVERIFIED", WindowsTools.stopVerdict(outcome(true, true, List.of(), null), false, true, 0, List.of()));
        assertEquals("UNVERIFIED", WindowsTools.stopVerdict(outcome(true, true, List.of(), null), true, false, 0, List.of()));
        assertEquals("NOT_EXERCISED", WindowsTools.stopVerdict(outcome(false, true, List.of(), "NO_ACTIVE_OPERATION"), true, true, 0, List.of()));
        assertEquals("NOT_EXERCISED", WindowsTools.stopVerdict(outcome(false, true, List.of(), "ACTION_COMPLETED_BEFORE_CANCEL"), true, true, 0, List.of()));
    }

    @Test
    void lateStopStillMeasuresTheDrainAndFailsOnLaterInput() {
        var noOp = outcome(false, true, List.of(), "NO_ACTIVE_OPERATION");
        assertEquals("NOT_EXERCISED", WindowsTools.stopVerdict(noOp, true, true, 0, List.of()));
        assertEquals("FAIL", WindowsTools.stopVerdict(noOp, true, true, 2, List.of()));
        assertEquals("FAIL", WindowsTools.stopVerdict(noOp, true, true, 0, List.of("VK_0x10")));

        var sdk = new OneOpSdk();
        var transport = new CuaSdkTransport(sdk, List::of);
        var count = new AtomicLong(42);
        transport.observeInputDrain(() -> System.nanoTime() - TimeUnit.SECONDS.toNanos(1), () -> true, count::get, now -> 0);
        var cancel = transport.cancelActive(500);
        assertEquals("NO_ACTIVE_OPERATION", cancel.refusalCode());
        assertFalse(cancel.ackValid(), "a Stop that found nothing running is not an ACK");
        assertNotNull(cancel.quiescentNanos(), "but the drain point is recorded for the monitor");
        assertEquals(42L, transport.lastQuiescentInjectedCount());
        transport.close();
    }

    @Test
    void arbiterFollowsTheSharedPriorityTable() {
        var Y = EmergencyStopArbiter.Decision.OWNER_YIELD;
        var S = EmergencyStopArbiter.Decision.EMERGENCY_STOP;
        var N = EmergencyStopArbiter.Decision.NONE;
        assertEquals(S, EmergencyStopArbiter.escalate(Y, S), "Orb Stop after a click on the Orb");
        assertEquals(S, EmergencyStopArbiter.escalate(S, Y));
        assertEquals(Y, EmergencyStopArbiter.escalate(N, Y));
        assertEquals(Y, EmergencyStopArbiter.escalate(Y, N));
        assertEquals(N, EmergencyStopArbiter.escalate(N, N));
    }
}
