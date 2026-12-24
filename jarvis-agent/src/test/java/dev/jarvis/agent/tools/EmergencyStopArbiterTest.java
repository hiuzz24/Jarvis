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

        // Real Owner mouse movement <= 8px jitter is tolerated
        assertEquals(Decision.NONE, arbiter.onMouseEvent(MouseKind.MOVE, 205, 204, 0L, false, 1600L));
        assertFalse(arbiter.isStopped());

        // Real Owner mouse movement > 8px yields immediately!
        assertEquals(Decision.OWNER_YIELD, arbiter.onMouseEvent(MouseKind.MOVE, 240, 200, 0L, false, 1650L));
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
                new WindowInputController.SurfaceProbe() {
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
}
