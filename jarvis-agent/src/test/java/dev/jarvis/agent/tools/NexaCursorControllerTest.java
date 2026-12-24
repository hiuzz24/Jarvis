package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class NexaCursorControllerTest {
    private static final BooleanSupplier PERMIT = () -> true;

    @Test
    void capabilityMatrixEvaluatesAllUiaPatternsAndNeverEscalatesHotkeyOrMissingPattern() {
        assertTrue(ExecutionMode.evaluateBackground("button", "click", Set.of("invoke")).supportedInBackground());
        assertEquals("invoke", ExecutionMode.evaluateBackground("button", "click", Set.of("invoke")).selectedPattern());

        assertTrue(ExecutionMode.evaluateBackground("checkbox", "click", Set.of("invoke", "toggle")).supportedInBackground());
        assertEquals("toggle", ExecutionMode.evaluateBackground("checkbox", "click", Set.of("invoke", "toggle")).selectedPattern());

        assertTrue(ExecutionMode.evaluateBackground("listitem", "select", Set.of("select")).supportedInBackground());
        assertTrue(ExecutionMode.evaluateBackground("edit", "type", Set.of("value")).supportedInBackground());
        assertTrue(ExecutionMode.evaluateBackground("edit", "scroll_down", Set.of("value", "scroll")).supportedInBackground());

        var hotkeyCap = ExecutionMode.evaluateBackground("edit", "hotkey", Set.of("value"));
        assertFalse(hotkeyCap.supportedInBackground());
        assertTrue(hotkeyCap.requiresDrive());
        assertEquals("HOTKEY_REQUIRES_FOREGROUND_DRIVE", hotkeyCap.reason());

        var noPatCap = ExecutionMode.evaluateBackground("button", "click", Set.of());
        assertFalse(noPatCap.supportedInBackground());
        assertTrue(noPatCap.requiresDrive());
    }

    @Test
    void guideBackgroundAndDriveBehaveIndependentlyWithoutSilentEscalation() throws Exception {
        var win = new WindowCandidate(101L, 5001, 1000L, "D:\\fixture\\Fixture.exe", "NEXA Fixture", true, false, false, false, false);
        var fg = new AtomicLong(999L); // Different window in foreground!
        var source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.of(win); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return hwnd == 101L ? Optional.of(win) : Optional.empty(); }
            @Override public long foregroundHwnd() { return fg.get(); }
        };

        var invoked = new ArrayList<String>();
        var uiaBackend = new UiaBackend() {
            @Override public SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) {
                return new SnapshotResult(SnapshotState.OK, List.of(
                        new RawRef("42,1", "button", "Count 0", List.of("invoke")),
                        new RawRef("42,2", "checkbox", "Enable Mode", List.of("toggle")),
                        new RawRef("42,3", "edit", "Input Field", List.of("value")),
                        new RawRef("42,4", "listitem", "Beta", List.of("select")),
                        new RawRef("42,5", "edit", "Log Box", List.of("value", "scroll"))
                ), false);
            }
            @Override public InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) {
                invoked.add(runtimeId + ":" + pattern);
                return InvokeState.VERIFIED;
            }
            @Override public InvokeState invokeWithParams(WindowCandidate target, String runtimeId, String pattern, String value, String direction, BooleanSupplier permit) {
                invoked.add(runtimeId + ":" + pattern + ":" + Objects.toString(value, "") + ":" + Objects.toString(direction, ""));
                return InvokeState.VERIFIED;
            }
        };

        var uia = new WindowsUiaInspector(source, uiaBackend, () -> true, List::of,
                Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), ZoneOffset.UTC), 9999L);
        var lastSpec = new AtomicReference<ScreenAnnotator.OverlaySpec>();
        var overlayBackend = new ScreenAnnotator.OverlayBackend() {
            @Override public boolean show(ScreenAnnotator.OverlaySpec spec, BooleanSupplier permit) { lastSpec.set(spec); return true; }
            @Override public void clear() {}
            @Override public void close() {}
        };
        var overlayProbe = new ScreenAnnotator.SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public Bounds virtualDesktopBounds() { return new Bounds(0, 0, 1920, 1080); }
            @Override public Optional<Bounds> windowBounds(long hwnd) { return Optional.of(new Bounds(100, 100, 500, 400)); }
            @Override public Optional<ScreenAnnotator.TargetBox> inspectControlBox(WindowCandidate t, String rid, BooleanSupplier p) {
                return Optional.of(new ScreenAnnotator.TargetBox(new Bounds(130, 130, 180, 40), false));
            }
            @Override public Optional<ScreenAnnotator.TargetBox> inspectWindowBox(WindowCandidate t, BooleanSupplier p) {
                return Optional.of(new ScreenAnnotator.TargetBox(new Bounds(100, 100, 500, 400), false));
            }
        };
        var annotator = new ScreenAnnotator(new ScreenAnnotator.TargetResolver() {
            @Override public ResolveResult resolveControl(String b, String s, String r) { return uia.resolveForInput(b, s, r); }
            @Override public WindowResolveResult resolveWindow(String b, String s) { return uia.resolveWindowForAnnotate(b, s); }
            @Override public void invalidate(String b) { uia.invalidateBinding(b); }
        }, overlayProbe, overlayBackend, Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), ZoneOffset.UTC), 500L, 4);

        var driveCalls = new AtomicInteger();
        var driveInput = new WindowInputController(
                new WindowInputController.TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) { return uia.resolveForInput(b, s, r); }
                    @Override public void invalidate(String b) { uia.invalidateBinding(b); }
                },
                new WindowInputController.SurfaceProbe() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return fg.get(); }
                    @Override public Point cursorPos() { return new Point(500, 500); }
                    @Override public long lastInputTickMs() { return 100L; }
                    @Override public Optional<WindowInputController.ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                        return Optional.of(new WindowInputController.ControlProbe(
                                new Bounds(130, 130, 180, 40), new Bounds(100, 100, 500, 400),
                                true, false, "state-" + driveCalls.get(), ""));
                    }
                    @Override public long windowAtPoint(int x, int y) { return 101L; }
                },
                new WindowInputController.InputSender() {
                    @Override public void clickAt(int x, int y) { driveCalls.incrementAndGet(); }
                    @Override public void typeUnicode(String text) { driveCalls.incrementAndGet(); }
                    @Override public void sendHotkey(String chord) { driveCalls.incrementAndGet(); }
                },
                ms -> {});

        var controller = new NexaCursorController(uia, annotator, driveInput);
        JsonNode snap = uia.snapshot("Fixture.exe", PERMIT);
        String bid = snap.path("bindingId").asText();
        String sid = snap.path("snapshotId").asText();

        // 1. GUIDE mode shows virtual cursor cue, zero input, zero UIA invoke
        JsonNode guide = controller.executeGuide(bid, sid, "u1", "Bấm Count 0", 5, PERMIT, PERMIT);
        assertEquals("GUIDE", guide.path("mode").asText());
        assertEquals("SHOWN", guide.path("status").asText());
        assertTrue(guide.path("cursorVisible").asBoolean());
        assertNotNull(lastSpec.get().cursorCue());
        assertEquals("GUIDE", lastSpec.get().cursorCue().mode());
        assertEquals(0, driveCalls.get());
        assertTrue(invoked.isEmpty());

        // 2. BACKGROUND mode runs Invoke, Toggle, Value, Select, Scroll EVEN WHILE fg == 999L (non-foreground!)
        assertEquals("VERIFIED", controller.executeBackground(bid, sid, "u1", "click", "", PERMIT, PERMIT).path("status").asText());
        assertEquals("VERIFIED", controller.executeBackground(bid, sid, "u2", "toggle", "", PERMIT, PERMIT).path("status").asText());
        assertEquals("VERIFIED", controller.executeBackground(bid, sid, "u3", "type", "Hello BG", PERMIT, PERMIT).path("status").asText());
        assertEquals("VERIFIED", controller.executeBackground(bid, sid, "u4", "select", "", PERMIT, PERMIT).path("status").asText());
        assertEquals("VERIFIED", controller.executeBackground(bid, sid, "u5", "scroll_down", "down", PERMIT, PERMIT).path("status").asText());
        assertEquals(5, invoked.size());
        assertEquals(0, driveCalls.get()); // Physical SendInput NEVER touched!

        // 3. BACKGROUND rejects credentials on Value pattern
        JsonNode credBlocked = controller.executeBackground(bid, sid, "u3", "type", "password: secret123", PERMIT, PERMIT);
        assertEquals("PRIVATE", credBlocked.path("status").asText());
        assertFalse(credBlocked.path("applied").asBoolean());

        // 4. BACKGROUND refuses hotkey with requiresMode=DRIVE and NEVER escalates to DRIVE
        JsonNode hotkeyBg = controller.executeBackground(bid, sid, "u3", "hotkey", "ctrl+a", PERMIT, PERMIT);
        assertEquals("BACKGROUND_UNSUPPORTED", hotkeyBg.path("status").asText());
        assertTrue(hotkeyBg.path("requiresDrive").asBoolean());
        assertEquals("DRIVE", hotkeyBg.path("requiresMode").asText());
        assertEquals(0, driveCalls.get());

        // 5. DRIVE mode requires foreground and valid permit
        fg.set(101L);
        JsonNode driveOk = controller.executeDrive(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1",
                "action", "click", "effect_class", "LOCAL_UI", "text", "",
                "permit_id", "inp_0123456789abcdef0123456789abcdef"), PERMIT, PERMIT);
        assertEquals("DRIVE", driveOk.path("mode").asText());
        assertEquals("VERIFIED", driveOk.path("status").asText());
        assertEquals(1, driveCalls.get());

        annotator.close();
    }
}
