package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowInputController.DirectionalOutcome;
import dev.jarvis.agent.tools.WindowInputController.InputSender;
import dev.jarvis.agent.tools.WindowInputController.SurfaceProbe;
import dev.jarvis.agent.tools.WindowInputController.TargetResolver;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveStatus;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class TypeAndSubmitAndSliderTest {
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAPSHOT = "uia_0123456789abcdef";
    private static final String PERMIT = "inp_0123456789abcdef0123456789abcdef";
    private static final Bounds BOX = new Bounds(100, 100, 200, 32);
    private static final Bounds CLIENT = new Bounds(0, 0, 800, 600);
    private static final WindowCandidate WIN = new WindowCandidate(
            42L, 1234, 1L, "C:/Fixture/App.exe", "Test Window", true, false, false, false, false);
    private static final ResolvedControl EDIT = new ResolvedControl(
            BINDING, SNAPSHOT, "u1", "rt-1", "edit", java.util.Set.of("value"), WIN, "Search");

    private static Map<String, String> args(String action, String effectClass, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("binding_id", BINDING);
        m.put("snapshot_id", SNAPSHOT);
        m.put("ref", "u1");
        m.put("action", action);
        m.put("effect_class", effectClass);
        m.put("text", text);
        m.put("permit_id", PERMIT);
        return m;
    }

    private static void pressEscapeTwice(EmergencyStopArbiter arbiter) {
        assertEquals(EmergencyStopArbiter.Decision.NONE, arbiter.onKeyEvent(0x1B, true, 0L, false, 100L));
        assertEquals(EmergencyStopArbiter.Decision.NONE, arbiter.onKeyEvent(0x1B, false, 0L, false, 160L));
        assertEquals(EmergencyStopArbiter.Decision.EMERGENCY_STOP, arbiter.onKeyEvent(0x1B, true, 0L, false, 300L));
        arbiter.onKeyEvent(0x1B, false, 0L, false, 340L);
        assertTrue(arbiter.isStopped());
    }

    @Test
    void typeAndSubmitAllowsLocalUiWhenFocusedAndRejectsUnfocusedOrHighRiskRoutine() throws Exception {
        TargetResolver resolver = new TargetResolver() {
            @Override public ResolveResult resolve(String b, String s, String r) {
                return new ResolveResult(ResolveStatus.OK, EDIT, null);
            }
            @Override public void invalidate(String b) {}
        };
        AtomicBoolean sent = new AtomicBoolean(false);
        var field = new StringBuilder();
        AtomicBoolean focused = new AtomicBoolean(false);
        SurfaceProbe probe = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp0", field.toString(), focused.get()));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        InputSender sender = new InputSender() {
            @Override public void clickAt(int x, int y) { sent.set(true); }
            @Override public void typeUnicode(String text) { field.append(text); sent.set(true); }
            @Override public void sendHotkey(String chord) { sent.set(true); }
        };
        var ctrl = new WindowInputController(resolver, probe, sender, ms -> {});

        // Unfocused is still rejected
        JsonNode unfocused = ctrl.execute(args("type_and_submit", "LOCAL_UI", "hello"), () -> true);
        assertEquals("TARGET_MISMATCH", unfocused.path("status").asText());
        assertEquals("CONTROL_NOT_FOCUSED", unfocused.path("reason").asText());
        assertFalse(sent.get());

        // High-risk consequence cannot bypass REVIEW via input_policy=ROUTINE
        focused.set(true);
        Map<String, String> risky = args("type_and_submit", "LOCAL_UI", "delete all");
        risky.put("permit_id", "inp_11111111111111111111111111111111");
        risky.put("input_policy", "ROUTINE");
        risky.put("consequence", "DESTRUCTIVE");
        JsonNode blockedRisk = ctrl.execute(risky, () -> true);
        assertEquals("TARGET_MISMATCH", blockedRisk.path("status").asText());
        assertEquals("CONSEQUENCE_REQUIRES_REVIEW", blockedRisk.path("reason").asText());
        assertFalse(sent.get());

        // Routine navigation/search with LOCAL_UI is allowed when editable and focused
        Map<String, String> localUi = args("type_and_submit", "LOCAL_UI", "calculator");
        localUi.put("permit_id", "inp_fedcba9876543210fedcba9876543210");
        localUi.put("input_policy", "ROUTINE");
        JsonNode allowed = ctrl.execute(localUi, () -> true);
        assertEquals("SENT_UNVERIFIED", allowed.path("status").asText());
        assertEquals("COMPLETE", allowed.path("typedStatus").asText());
        assertEquals("SENT", allowed.path("submitStatus").asText());
        assertTrue(sent.get());
    }

    @Test
    void keyboardActionsSkipGeometryAndHitTestWhileKeepingIdentityAndFocusChecks() throws Exception {
        TargetResolver resolver = new TargetResolver() {
            @Override public ResolveResult resolve(String b, String s, String r) {
                return new ResolveResult(ResolveStatus.OK, EDIT, null);
            }
            @Override public void invalidate(String b) {}
        };
        Bounds outOfClientBox = new Bounds(950, 700, 120, 30);
        AtomicBoolean focused = new AtomicBoolean(true);
        AtomicInteger hitCalls = new AtomicInteger();
        // Simulate no visible change in the first draft. The next entry starts with an already selected value.
        var entryValue = new java.util.concurrent.atomic.AtomicReference<>("");
        AtomicBoolean selected = new AtomicBoolean();
        List<String> events = new ArrayList<>();
        SurfaceProbe probe = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                return Optional.of(new ControlProbe(outOfClientBox, CLIENT, true, false, "fp1",
                        entryValue.get(), focused.get(), selected.get()));
            }
            @Override public long windowAtPoint(int x, int y) {
                hitCalls.incrementAndGet();
                return 99999L; // completely obscured by another window
            }
        };
        InputSender sender = new InputSender() {
            @Override public void clickAt(int x, int y) { events.add("CLICK"); }
            @Override public void typeUnicode(String text) { events.add("TYPE:" + text); }
            @Override public void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
                if (selected.getAndSet(false)) entryValue.set(text);
                events.add("TYPE:" + text);
            }
            @Override public void sendHotkey(String chord) { events.add("KEY:" + chord); }
        };
        var ctrl = new WindowInputController(resolver, probe, sender, ms -> {});

        JsonNode typed = ctrl.execute(args("type", "LOCAL_UI", "hello"), () -> true);
        assertEquals("SENT_UNVERIFIED", typed.path("status").asText());
        assertEquals(0, hitCalls.get(), "type must not invoke mouse hit-test");

        entryValue.set("old query");
        selected.set(true);
        Map<String, String> tas = args("type_and_submit", "LOCAL_UI", "search");
        tas.put("permit_id", "inp_22222222222222222222222222222222");
        JsonNode submitted = ctrl.execute(tas, () -> true);
        assertEquals("SENT_UNVERIFIED", submitted.path("status").asText());
        assertEquals(0, hitCalls.get(), "type_and_submit must not invoke mouse hit-test");

        Map<String, String> hk = args("hotkey", "LOCAL_UI", "ctrl+l");
        hk.put("permit_id", "inp_33333333333333333333333333333333");
        JsonNode hotkey = ctrl.execute(hk, () -> true);
        assertEquals("SENT_UNVERIFIED", hotkey.path("status").asText());
        assertEquals(0, hitCalls.get(), "hotkey must not invoke mouse hit-test");

        // Unfocused typing must still be rejected even without hit-test
        focused.set(false);
        Map<String, String> unfocusedType = args("type", "LOCAL_UI", "blocked");
        unfocusedType.put("permit_id", "inp_44444444444444444444444444444444");
        JsonNode blocked = ctrl.execute(unfocusedType, () -> true);
        assertEquals("TARGET_MISMATCH", blocked.path("status").asText());
        assertEquals("CONTROL_NOT_FOCUSED", blocked.path("reason").asText());
        assertEquals(List.of("TYPE:hello", "TYPE:search", "KEY:enter", "KEY:ctrl+l"), events);
    }

    @Test
    void focusLossRightBeforeEnterBlocksSubmitAndReportsSplitReceipt() throws Exception {
        TargetResolver resolver = new TargetResolver() {
            @Override public ResolveResult resolve(String b, String s, String r) {
                return new ResolveResult(ResolveStatus.OK, EDIT, null);
            }
            @Override public void invalidate(String b) {}
        };
        AtomicInteger inspections = new AtomicInteger();
        List<String> events = new ArrayList<>();
        SurfaceProbe probe = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                // First inspection focused; pre-Enter inspection loses focus!
                boolean focused = inspections.incrementAndGet() == 1;
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp1", "", focused));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        InputSender sender = new InputSender() {
            @Override public void clickAt(int x, int y) {}
            @Override public void typeUnicode(String text) { events.add("TYPE:" + text); }
            @Override public void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
                events.add("TYPE:" + text);
            }
            @Override public void sendHotkey(String chord) { events.add("KEY:" + chord); }
        };
        var ctrl = new WindowInputController(resolver, probe, sender, ms -> {});
        JsonNode out = ctrl.execute(args("type_and_submit", "SUBMIT_OR_WRITE", "test query"), () -> true);
        assertEquals("UNKNOWN", out.path("status").asText());
        assertEquals("CONTROL_LOST_FOCUS_BEFORE_SUBMIT", out.path("reason").asText());
        assertEquals("COMPLETE", out.path("typedStatus").asText());
        assertEquals("NOT_SENT", out.path("submitStatus").asText());
        assertEquals("unknown", out.path("effectOccurred").asText());
        assertTrue(events.stream().noneMatch(e -> e.startsWith("KEY:")));
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
    }

    @Test
    void changedValuePermitOrStopDuringReadbackNeverReleasesEnter() throws Exception {
        for (String change : List.of("prefix", "permit", "stop", "stale", "unselected")) {
            var arbiter = new EmergencyStopArbiter();
            var permitted = new AtomicBoolean(true);
            var invalidated = new AtomicBoolean();
            var events = new ArrayList<String>();
            TargetResolver resolver = new TargetResolver() {
                @Override public ResolveResult resolve(String b, String s, String r) {
                    return invalidated.get() ? null : new ResolveResult(ResolveStatus.OK, EDIT, null);
                }
                @Override public void invalidate(String b) { invalidated.set(true); }
            };
            SurfaceProbe probe = new SurfaceProbe() {
                @Override public boolean desktopUnlocked() { return true; }
                @Override public long foregroundHwnd() { return 42L; }
                @Override public Point cursorPos() { return new Point(10, 10); }
                @Override public long lastInputTickMs() { return 100L; }
                @Override public long windowAtPoint(int x, int y) { return 42L; }
                @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier permit) {
                    if (events.isEmpty()) return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp",
                            "previous", true, !"unselected".equals(change)));
                    switch (change) {
                        case "permit" -> permitted.set(false);
                        case "stop" -> {
                            pressEscapeTwice(arbiter);
                        }
                        case "stale" -> invalidated.set(true);
                    }
                    return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp",
                            "prefix".equals(change) ? "previousnew" : "new", true));
                }
            };
            InputSender sender = new InputSender() {
                @Override public void clickAt(int x, int y) { fail(); }
                @Override public void typeUnicode(String text) { events.add(text); }
                @Override public void sendHotkey(String chord) { fail("no keys after " + change); }
            };
            var ctrl = new WindowInputController(resolver, probe, sender, ms -> {}, () -> {}, arbiter);
            var out = ctrl.execute(args("type_and_submit", "LOCAL_UI", "new"), permitted::get);
            boolean before = "unselected".equals(change);
            assertEquals(before ? List.of() : List.of("new"), events, change);
            assertEquals(before ? "TARGET_MISMATCH" : "UNKNOWN", out.path("status").asText(), change);
            assertEquals("NOT_SENT", out.path("submitStatus").asText(), change);
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
        }
    }

    @Test
    void genericSliderDirectionalVerificationDistinguishesDirectionAndUnreadable() {
        assertEquals(DirectionalOutcome.CORRECT_DIRECTION,
                WindowInputController.verifyDirectionalChange("80%", "50%", -1));
        assertEquals(DirectionalOutcome.WRONG_DIRECTION,
                WindowInputController.verifyDirectionalChange("50%", "70%", -1));
        assertEquals(DirectionalOutcome.UNCHANGED,
                WindowInputController.verifyDirectionalChange("42", "42", 1));
        assertEquals(DirectionalOutcome.UNREADABLE,
                WindowInputController.verifyDirectionalChange("muted", "50%", -1));
    }

    @Test
    void executeEnforcesExpectedDirectionAndNeverVerifiesWrongDirection() throws Exception {
        TargetResolver resolver = new TargetResolver() {
            @Override public ResolveResult resolve(String b, String s, String r) {
                return new ResolveResult(ResolveStatus.OK, EDIT, null);
            }
            @Override public void invalidate(String b) {}
        };
        InputSender sender = new InputSender() {
            @Override public void clickAt(int x, int y) {}
            @Override public void typeUnicode(String text) {}
            @Override public void sendHotkey(String chord) {}
        };

        // 1. Requested decrease, actual 80% -> 95% => SENT_UNVERIFIED + DIRECTION_MISMATCH
        AtomicInteger call1 = new AtomicInteger();
        SurfaceProbe wrongDir = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                String val = call1.incrementAndGet() == 1 ? "80%" : "95%";
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp-" + val, val, true));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        var aWrong = args("hotkey", "LOCAL_UI", "down");
        aWrong.put("expected_direction", "decrease");
        JsonNode outWrong = new WindowInputController(resolver, wrongDir, sender, ms -> {}).execute(aWrong, () -> true);
        assertEquals("SENT_UNVERIFIED", outWrong.path("status").asText());
        assertEquals("DIRECTION_MISMATCH", outWrong.path("reason").asText());
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, outWrong));

        // 2. Requested decrease, actual 80% -> 50% => VERIFIED
        AtomicInteger call2 = new AtomicInteger();
        SurfaceProbe rightDir = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                String val = call2.incrementAndGet() == 1 ? "80%" : "50%";
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp-" + val, val, true));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        var aRight = args("hotkey", "LOCAL_UI", "down");
        aRight.put("permit_id", "inp_11111111111111111111111111111111");
        aRight.put("expected_direction", "decrease");
        JsonNode outRight = new WindowInputController(resolver, rightDir, sender, ms -> {}).execute(aRight, () -> true);
        assertEquals("VERIFIED", outRight.path("status").asText());
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, outRight));

        // 3. Unreadable value => SENT_UNVERIFIED + VALUE_UNREADABLE
        AtomicInteger call3 = new AtomicInteger();
        SurfaceProbe unreadable = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                String val = call3.incrementAndGet() == 1 ? "muted" : "50%";
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp-" + val, val, true));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        var aUnk = args("hotkey", "LOCAL_UI", "down");
        aUnk.put("permit_id", "inp_22222222222222222222222222222222");
        aUnk.put("expected_direction", "decrease");
        JsonNode outUnk = new WindowInputController(resolver, unreadable, sender, ms -> {}).execute(aUnk, () -> true);
        assertEquals("SENT_UNVERIFIED", outUnk.path("status").asText());
        assertEquals("VALUE_UNREADABLE", outUnk.path("reason").asText());
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, outUnk));
    }

    @Test
    void unicodeTypeAndSubmitStopMidChunkAbortsWithoutEnterAndMeasuresBlockLatency() throws Exception {
        TargetResolver resolver = new TargetResolver() {
            @Override public ResolveResult resolve(String b, String s, String r) {
                return new ResolveResult(ResolveStatus.OK, EDIT, null);
            }
            @Override public void invalidate(String b) {}
        };
        EmergencyStopArbiter arbiter = new EmergencyStopArbiter();
        List<String> events = new ArrayList<>();
        long[] stopAndAbortNanos = new long[2];
        SurfaceProbe probe = new SurfaceProbe() {
            @Override public boolean desktopUnlocked() { return true; }
            @Override public long foregroundHwnd() { return 42L; }
            @Override public Point cursorPos() { return new Point(10, 10); }
            @Override public long lastInputTickMs() { return 100L; }
            @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                return Optional.of(new ControlProbe(BOX, CLIENT, true, false, "fp0", "", true));
            }
            @Override public long windowAtPoint(int x, int y) { return 42L; }
        };
        InputSender sender = new InputSender() {
            @Override public void clickAt(int x, int y) {}
            @Override public void typeUnicode(String text) { events.add("TYPE:" + text); }
            @Override public void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
                events.add("CHUNK:" + text);
                if (events.size() == 1) {
                    stopAndAbortNanos[0] = System.nanoTime();
                    pressEscapeTwice(arbiter);
                }
            }
            @Override public void sendHotkey(String chord) { events.add("KEY:" + chord); }
        };
        var ctrl = new WindowInputController(resolver, probe, sender, ms -> {}, () -> {}, arbiter);
        var a = args("type_and_submit", "SUBMIT_OR_WRITE", "Tiếng Việt rất dài hơn tám ký tự kiểm tra");
        a.put("permit_id", "inp_33333333333333333333333333333333");
        JsonNode out = ctrl.execute(a, () -> true);
        stopAndAbortNanos[1] = System.nanoTime();
        double blockMs = (stopAndAbortNanos[1] - stopAndAbortNanos[0]) / 1_000_000.0;
        System.out.printf("NEXA_METRIC input_block_mid_chunk_ms=%.3f%n", blockMs);

        assertEquals("UNKNOWN", out.path("status").asText());
        assertEquals("PARTIAL", out.path("typedStatus").asText());
        assertEquals("NOT_SENT", out.path("submitStatus").asText());
        assertEquals("unknown", out.path("effectOccurred").asText());
        assertTrue(events.stream().noneMatch(e -> e.startsWith("KEY:")));
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
    }
}
