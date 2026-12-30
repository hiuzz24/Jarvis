package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.EmergencyStopArbiter.Decision;
import dev.jarvis.agent.tools.EmergencyStopArbiter.MouseKind;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class EmergencyStopArbiterTest {
    @Test
    void twoPhysicalKeyDownsMustBeStrictlyLessThanSixHundredMillisecondsApart() {
        for (long gap : new long[] {599L,600L,601L}) {
            var a = new EmergencyStopArbiter();
            assertEquals(Decision.NONE, a.onKeyEvent(27,true,0,false,1000));
            assertEquals(Decision.NONE, a.onKeyEvent(27,true,0,false,1010)); // autorepeat
            assertEquals(Decision.NONE, a.onKeyEvent(27,false,EmergencyStopArbiter.NEXA_INJECTED_TAG,true,1020));
            assertEquals(Decision.NONE, a.onKeyEvent(27,true,0,false,1030));
            a.onKeyEvent(27,false,0,false,1050);
            assertEquals(Decision.NONE,a.onKeyEvent(27,true,EmergencyStopArbiter.NEXA_INJECTED_TAG,true,1100));
            assertEquals(gap < 600 ? Decision.EMERGENCY_STOP : Decision.NONE,
                    a.onKeyEvent(27,true,0,false,1000+gap), "gap "+gap);
        }
    }


    @Test
    void doubleEscapeWithinWindowTriggersEmergencyStopAndIgnoresAutoRepeatOrSlowPresses() {
        var arbiter = new EmergencyStopArbiter(600L, 300L, 8);
        var fired = new AtomicReference<String>();
        arbiter.setListener((d, reason) -> fired.set(d + ":" + reason));
        arbiter.beginSession(ExecutionMode.BACKGROUND, new Point(100, 100));

        // First Esc down
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1000L));
        // OS key auto-repeat while held -> must NOT false-trigger!
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1080L));
        assertFalse(arbiter.isStopped());
        // Release Esc
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 1120L));
        // Second Esc too late (>600ms after first down at 1000ms) -> resets window, no stop
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1750L));
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 1800L));
        assertFalse(arbiter.isStopped());
        // Third Esc within 600ms of 1750ms -> EMERGENCY_STOP!
        assertEquals(Decision.EMERGENCY_STOP, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 2100L));
        assertTrue(arbiter.isStopped());
        assertEquals("EMERGENCY_STOP:DOUBLE_ESCAPE_EMERGENCY_STOP", fired.get());
    }

    @Test
    void distinguishesAgentInjectedInputFromGenuineOwnerInputInDriveMode() {
        var arbiter = new EmergencyStopArbiter(600L, 300L, 8);
        arbiter.beginSession(ExecutionMode.DRIVE, new Point(200, 200));

        // Agent's own tagged Esc/click/move must be ignored
        arbiter.beginInjection();
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, EmergencyStopArbiter.NEXA_INJECTED_TAG, true, 1000L));
        assertEquals(Decision.NONE, arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, EmergencyStopArbiter.NEXA_INJECTED_TAG, true, 1100L));
        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.BUTTON_DOWN, 500, 500, EmergencyStopArbiter.NEXA_INJECTED_TAG, true, 1150L));
        arbiter.endInjection(1200L);
        // Injected event inside 300ms grace window is still ours
        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.MOVE, 520, 520, 0L, true, 1400L));
        assertFalse(arbiter.isStopped());

        // A real move is passive at every distance, including across monitors.
        long initialEpoch = arbiter.physicalInputEpoch();
        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.MOVE, 205, 204, 0L, false, 1600L));
        assertFalse(arbiter.isStopped());

        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.MOVE, -2400, 1200, 0L, false, 1650L));
        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.WHEEL, -2400, 1200, 0L, false, 1660L));
        assertEquals(initialEpoch, arbiter.physicalInputEpoch());
        assertFalse(arbiter.isStopped());
        assertEquals(Decision.OWNER_YIELD, arbiter.onMouseEvent(MouseKind.BUTTON_DOWN, -2400, 1200, 0L, false, 1670L));
        assertNotEquals(initialEpoch, arbiter.physicalInputEpoch());
        assertTrue(arbiter.isStopped());
        assertEquals(Decision.OWNER_YIELD, arbiter.lastDecision());
    }

    @Test
    void emergencyStopReleasesHeldInputsAndInvalidatesUiaBindingsRequiringFreshObservation() throws Exception {
        var win = new WindowCandidate(101L, 5001, 1000L, "D:\\fixture\\Fixture.exe", "NEXA Fixture", true, false, false, false, false);
        var source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.of(win); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return Optional.of(win); }
            @Override public long foregroundHwnd() { return 101L; }
        };
        var uia = new WindowsUiaInspector(source, new UiaBackend() {
            @Override public SnapshotResult readSnapshot(WindowCandidate t, java.util.function.BooleanSupplier p) {
                return new SnapshotResult(SnapshotState.OK, List.of(new RawRef("42,1", "button", "Count 0", List.of("invoke"))), false);
            }
            @Override public InvokeState invoke(WindowCandidate t, String rid, String pat, java.util.function.BooleanSupplier p) {
                return InvokeState.VERIFIED;
            }
        }, () -> true, List::of, Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), ZoneOffset.UTC), 9999L);

        var snap = uia.snapshot("Fixture.exe", () -> true);
        String bid = snap.path("bindingId").asText();
        String sid = snap.path("snapshotId").asText();

        var released = new AtomicInteger();
        var arbiter = new EmergencyStopArbiter();
        var input = new WindowInputController(
                new WindowInputController.TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) { return uia.resolveForInput(b, s, r); }
                    @Override public void invalidate(String b) { uia.invalidateBinding(b); }
                },
                new ElementClickTest.ClearSurface() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return 101L; }
                    @Override public Point cursorPos() { return new Point(100, 100); }
                    @Override public long lastInputTickMs() { return 10L; }
                    @Override public Optional<WindowInputController.ControlProbe> inspectControl(WindowCandidate t, String rid, java.util.function.BooleanSupplier p) {
                        return Optional.of(new WindowInputController.ControlProbe(new Bounds(110, 110, 80, 30), new Bounds(100, 100, 400, 300), true, false, "fp1", ""));
                    }
                    @Override public long windowAtPoint(int x, int y) { return 101L; }
                },
                new WindowInputController.InputSender() {
                    @Override public void clickAt(int x, int y) { throw new IllegalStateException("SIMULATED_ABORT"); }
                    @Override public void typeUnicode(String text) {}
                    @Override public void sendHotkey(String chord) {}
                    @Override public void releaseHeldInputs() { released.incrementAndGet(); }
                },
                ms -> {}, () -> {}, arbiter);

        // Dispatch exception releases held inputs cleanly
        var unk = input.execute(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1",
                "action", "click", "effect_class", "LOCAL_UI", "text", "",
                "permit_id", "inp_0123456789abcdef0123456789abcdef"), () -> true);
        assertEquals("UNKNOWN", unk.path("status").asText());
        assertEquals(1, released.get());

        // Trigger double-Esc emergency stop -> next execute blocked & binding invalidated -> resume requires fresh snapshot
        arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1000L);
        arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 1050L);
        arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1200L);
        var cancelled = input.execute(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1",
                "action", "click", "effect_class", "LOCAL_UI", "text", "",
                "permit_id", "inp_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"), () -> true);
        assertEquals("CANCELLED", cancelled.path("status").asText());
        assertEquals("EMERGENCY_STOP", cancelled.path("reason").asText());
        // Old binding was invalidated; resume MUST observe fresh snapshot!
        assertEquals(ResolveStatus.STALE_TARGET, uia.resolveForInput(bid, sid, "u1").status());
    }

    @Test void guardedDriveAdmitsOnlyOneActiveSessionOnATrustworthyCursorAndNeverResetsAStop() {
        var guard = new EmergencyStopArbiter();
        var anchor = new Point(200,300);
        long beforeCursor = guard.physicalInputEpoch();
        assertFalse(guard.beginGuardedDrive(null,beforeCursor));
        guard.onMouseEvent(MouseKind.BUTTON_DOWN,200,301,0L,false,5);
        assertFalse(guard.beginGuardedDrive(anchor,beforeCursor));
        assertTrue(guard.beginGuardedDrive(anchor,guard.physicalInputEpoch()));
        assertFalse(guard.beginGuardedDrive(anchor,guard.physicalInputEpoch()));
        assertFalse(guard.readyForNewTask());
        anchor.translate(90,0);
        assertEquals(Decision.NONE,guard.onMouseEvent(MouseKind.MOVE,208,300,0L,false,7));
        assertEquals(Decision.NONE,guard.onMouseEvent(MouseKind.MOVE,500,800,0L,true,8));
        assertEquals(Decision.NONE,guard.onKeyEvent(65,true,0L,true,9));
        assertEquals(Decision.OWNER_YIELD,guard.onMouseEvent(MouseKind.BUTTON_DOWN,209,300,0L,false,10));
        assertTrue(guard.endGuardedDrive());
        assertTrue(guard.isStopped());
        assertFalse(guard.beginGuardedDrive(anchor,guard.physicalInputEpoch()));
        guard.reset();
        assertTrue(guard.beginGuardedDrive(anchor,guard.physicalInputEpoch()));
        assertEquals(Decision.NONE,guard.onKeyEvent(27,true,0L,false,11));
        guard.onKeyEvent(27,false,0L,false,12);
        assertEquals(Decision.EMERGENCY_STOP,guard.onKeyEvent(27,true,0L,false,30));
        assertTrue(guard.endGuardedDrive());
        assertFalse(guard.beginGuardedDrive(anchor,guard.physicalInputEpoch()));
        assertEquals(Decision.EMERGENCY_STOP,guard.lastDecision());
    }

    @Test void hookDoesNotWaitForCancellationButDriveCompletionWaitsForTheWholeFence() throws Exception {
        var guard = new EmergencyStopArbiter();
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        guard.setAsyncListener((decision,why) -> {
            started.countDown();
            try { assertTrue(release.await(3,java.util.concurrent.TimeUnit.SECONDS)); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        });
        assertTrue(guard.beginGuardedDrive(new Point(),0));
        assertEquals(Decision.OWNER_YIELD,guard.onMouseEvent(MouseKind.BUTTON_DOWN,0,0,0L,false,1));
        assertTrue(started.await(1,java.util.concurrent.TimeUnit.SECONDS));
        var done = java.util.concurrent.CompletableFuture.supplyAsync(guard::endGuardedDrive);
        try {
            assertThrows(java.util.concurrent.TimeoutException.class, () -> done.get(50,java.util.concurrent.TimeUnit.MILLISECONDS));
            assertFalse(guard.readyForNewTask());
            assertFalse(guard.reset());
            assertTrue(guard.isStopped(),"a new request must not clear an intervention during cancellation");
        } finally { release.countDown(); }
        assertTrue(done.get(2,java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(guard.readyForNewTask());
    }

    @Test void failedStopHandlerLeavesTheDriverFencedAndExceptionsAlwaysEndTheSession() {
        var guard = new EmergencyStopArbiter();
        guard.setAsyncListener((decision,why) -> { throw new IllegalStateException("failed"); });
        var failure=assertThrows(ToolFailure.class,() -> WindowsTools.guardedDrive(guard,Point::new,()->true,()->true,()->true,
                (permit,live)-> {
                    assertTrue(permit.getAsBoolean());
                    guard.onMouseEvent(MouseKind.BUTTON_DOWN,0,0,0L,false,1000);
                    assertFalse(permit.getAsBoolean());
                    assertFalse(live.getAsBoolean());
                    return null;
                }));
        assertEquals(dev.jarvis.shared.protocol.ToolProtocol.Error.STOP_UNQUIESCED,failure.code);
        assertFalse(guard.readyForNewTask());
        var clean = new EmergencyStopArbiter();
        assertThrows(IllegalArgumentException.class,() -> WindowsTools.guardedDrive(clean,Point::new,()->true,()->true,()->true,
                (permit,live)-> { throw new IllegalArgumentException("unexpected"); }));
        assertTrue(clean.readyForNewTask());
        assertEquals(Decision.NONE,clean.onKeyEvent(65,true,0L,false,1001));
        assertThrows(ToolFailure.class,() -> WindowsTools.guardedDrive(clean,Point::new,()->false,()->true,()->true,
                (permit,live)-> { throw new AssertionError("hook missing"); }));
    }

    @Test void ownerPressWinsEvenInsideAnInjectionAndIsNotClearedByLaterMotion() {
        var guard = new EmergencyStopArbiter();
        long epoch = guard.physicalInputEpoch();
        guard.onMouseEvent(MouseKind.MOVE,101,200,0,false,1);
        guard.onMouseEvent(MouseKind.WHEEL,101,200,0,false,2);
        assertTrue(guard.beginGuardedDrive(new Point(101,200),epoch));
        assertEquals(Decision.NONE,guard.onMouseEvent(MouseKind.MOVE,-1000,300,0,false,3));
        assertEquals(Decision.NONE,guard.onMouseEvent(MouseKind.WHEEL,-1000,300,0,false,4));
        assertEquals(Decision.OWNER_YIELD,guard.onMouseEvent(MouseKind.BUTTON_DOWN,-1000,300,0,false,5));
        guard.onMouseEvent(MouseKind.MOVE,0,0,0,false,6);
        guard.onMouseEvent(MouseKind.WHEEL,0,0,0,false,7);
        assertTrue(guard.isStopped());
        assertEquals(Decision.OWNER_YIELD,guard.lastDecision());
        assertTrue(guard.endGuardedDrive());
    }

    @Test void passiveHookEvidenceIsExactFreshAndCannotClearAClick() {
        var guard = new EmergencyStopArbiter();
        long press = guard.physicalInputEpoch(), pointer = guard.pointerInputEpoch();
        long view = guard.scrollEpoch();
        guard.onMouseEvent(MouseKind.MOVE,-1500,30,0,false,3000,0xffff_ffffL);
        assertTrue(guard.passiveSince(pointer,press,0xffff_ffffL));
        assertFalse(guard.passiveSince(pointer,press,3000));
        assertEquals(view,guard.scrollEpoch());
        pointer = guard.pointerInputEpoch();
        assertFalse(guard.passiveSince(pointer,press,0xffff_ffffL));
        guard.onMouseEvent(MouseKind.WHEEL,-1500,30,0,false,3001,0);
        assertTrue(guard.passiveSince(pointer,press,0));
        assertNotEquals(view,guard.scrollEpoch());
        guard.onMouseEvent(MouseKind.BUTTON_DOWN,0,0,0,false,3001,0);
        guard.onMouseEvent(MouseKind.MOVE,0,0,0,false,3001,0);
        assertFalse(guard.passiveSince(pointer,press,0));
        long last = guard.pointerInputEpoch();
        guard.onMouseEvent(MouseKind.MOVE,0,0,EmergencyStopArbiter.NEXA_INJECTED_TAG,true,3002,1);
        assertEquals(last,guard.pointerInputEpoch());
    }
}
