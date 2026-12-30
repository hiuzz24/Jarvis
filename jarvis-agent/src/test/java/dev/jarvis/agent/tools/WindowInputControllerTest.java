package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Offline Phase 11 counter/form fixture tests covering DPI/negative multi-monitor coordinates,
 * pre-dispatch focus/target/user-intervention/PRIVATE/UAC checks, single-use permits,
 * and post-dispatch UIA verification (VERIFIED vs SENT_UNVERIFIED vs UNKNOWN).
 */
class WindowInputControllerTest {
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_fedcba9876543210";
    private static final String PERMIT_1 = "inp_11111111111111111111111111111111";
    private static final String PERMIT_2 = "inp_22222222222222222222222222222222";
    private static final long HWND = 42_001L;

    private static final class FakeCounterFixture {
        boolean unlocked = true;
        long foregroundHwnd = HWND;
        long hitHwnd = HWND;
        Point cursor = new Point(100, 100);
        long lastInputTick = 5000L;
        boolean passwordSurface = false;
        boolean enabled = true;
        boolean focused = true;
        boolean exact=true, document=true;
        Runnable afterFocusClick = () -> {};
        java.util.function.Supplier<ElementClick> hitTest;
        Runnable afterText = () -> {};
        Runnable beforeDispatch = () -> {};
        boolean approvalHost = false;
        boolean focusReturnSucceeds = true;
        boolean interveneDuringFocusReturn = false;
        final EmergencyStopArbiter arbiter = new EmergencyStopArbiter();
        int focusReturns = 0;
        boolean elevated = false;
        boolean targetAlive = true;
        boolean loseTargetAfterDispatch = false;
        boolean throwAfterDispatch = false;
        boolean mutateOnClick = true;
        boolean activateOnClick = false;
        boolean ownerInputDuringSettle = false;
        boolean ownerInputDuringReadback = false;
        boolean moveCursorBeforeDispatch = false;
        EmergencyStopArbiter.MouseKind observedPointer;
        boolean advanceInputTickBeforeDispatch = false;
        boolean changeForegroundBeforeDispatch = false;
        String controlKind = "button";
        String executable = "C:/Fixture/CounterApp.exe";
        Bounds clientBox = new Bounds(0, 0, 800, 600);
        Bounds controlBox = new Bounds(200, 180, 120, 48);

        int counter = 0;
        String textValue = "";
        String hotkeyTextAfter = null;
        int resolveCalls = 0;
        final List<String> sentEvents = new ArrayList<>();
        final AtomicInteger inspectCalls = new AtomicInteger();

        WindowCandidate candidate() {
            return new WindowCandidate(HWND, 9001, 1700000000L, executable,
                    "NEXA Counter Fixture", true, false, false, false, elevated);
        }

        WindowInputController controller() {
            TargetResolver resolver = new TargetResolver() {
                @Override public String shellRole(WindowCandidate window) {
                    if (!sentEvents.isEmpty()) beforeDispatch.run();
                    return "NONE";
                }
                @Override
                public ResolveResult resolve(String bindingId, String snapshotId, String ref) {
                    resolveCalls++;
                    if (!targetAlive || !BINDING.equals(bindingId) || !SNAP.equals(snapshotId)) {
                        return new ResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_CHANGED");
                    }
                    if (elevated) {
                        return new ResolveResult(ResolveStatus.UAC_SECURE_DESKTOP, null, "ELEVATED_WINDOW");
                    }
                    return new ResolveResult(ResolveStatus.OK,
                            new ResolvedControl(bindingId, snapshotId, ref, "42.1.7", controlKind, Set.of("invoke"), candidate()),
                            null);
                }

                @Override
                public void invalidate(String bindingId) {
                    targetAlive = false;
                }
            };

            SurfaceProbe probe = new ElementClickTest.ClearSurface() {
                @Override public ElementClick clickPoint(WindowCandidate window, String id, ControlProbe control,
                                                        java.util.function.BooleanSupplier active) {
                    assertEquals(HWND,window.hwnd());
                    assertEquals("42.1.7",id);
                    return hitTest==null ? ElementClickTest.ClearSurface.super.clickPoint(window,id,control,active) : hitTest.get();
                }
                @Override public boolean desktopUnlocked() { return unlocked; }
                @Override public long foregroundHwnd() { return foregroundHwnd; }
                @Override public Point cursorPos() { return cursor; }
                @Override public long lastInputTickMs() { return lastInputTick; }
                @Override public long windowAtPoint(int x, int y) { return hitHwnd; }
                @Override public boolean approvalHostForeground() { return approvalHost; }
                @Override public boolean returnApprovedFocus(WindowCandidate target, java.util.function.BooleanSupplier permit) {
                    focusReturns++;
                    if (!permit.getAsBoolean() || !focusReturnSucceeds) return false;
                    foregroundHwnd = HWND;
                    lastInputTick += 50; // Simulate OS input generated by UIA focus itself.
                    arbiter.onKeyEvent(0x12, true, 0, true, System.currentTimeMillis());
                    if (interveneDuringFocusReturn) arbiter.onKeyEvent(0x41, true, 0, false, System.currentTimeMillis());
                    return true;
                }

                @Override
                public Optional<ControlProbe> inspectControl(WindowCandidate target, String runtimeId, java.util.function.BooleanSupplier permit) {
                    int call = inspectCalls.incrementAndGet();
                    if (call == 1) {
                        if (moveCursorBeforeDispatch) cursor = new Point(cursor.x + 25, cursor.y);
                        if (observedPointer != null) {
                            lastInputTick += 16;
                            arbiter.onMouseEvent(observedPointer, cursor.x, cursor.y, 0, false, lastInputTick);
                        }
                        if (advanceInputTickBeforeDispatch) lastInputTick += 50;
                        if (changeForegroundBeforeDispatch) foregroundHwnd = 99_999L;
                    }
                    if (call > 1 && throwAfterDispatch) {
                        throw new RuntimeException("UIA readback lost");
                    }
                    if (call > 1 && loseTargetAfterDispatch) {
                        return Optional.empty();
                    }
                    if (call > 1 && ownerInputDuringReadback) {
                        arbiter.onKeyEvent(0x41, true, 0, false, 20000);
                    }
                    String fp = "count=" + counter + "|val=" + textValue;
                    return Optional.of(new ControlProbe(controlBox,clientBox,enabled,passwordSurface,fp,textValue,focused,false,null,controlKind,exact && focused,document));
                }
            };

            InputSender sender = new InputSender() {
                @Override
                public void clickAt(int physicalX, int physicalY) {
                    sentEvents.add("click:" + physicalX + "," + physicalY);
                    if(activateOnClick)foregroundHwnd=HWND;
                    afterFocusClick.run();
                    if (mutateOnClick) counter++;
                }
                @Override public void scrollAt(int physicalX, int physicalY, String direction) { sentEvents.add("scroll:" + physicalX + "," + physicalY + ":" + direction); if (mutateOnClick) counter++; }

                @Override
                public void typeUnicode(String text) {
                    sentEvents.add("type:" + text);
                    textValue = textValue + text;
                    afterText.run();
                }

                @Override
                public void sendHotkey(String chord) {
                    sentEvents.add("hotkey:" + chord);
                    if (mutateOnClick) counter++;
                    if (hotkeyTextAfter != null) textValue = hotkeyTextAfter;
                }
            };

            return new WindowInputController(resolver, probe, sender, millis -> {
                if (ownerInputDuringSettle) arbiter.onMouseEvent(EmergencyStopArbiter.MouseKind.BUTTON_DOWN, 100, 100, 0, false, 20000);
            }, () -> {}, arbiter);
        }

        Map<String, String> args(String action, String effectClass, String text, String permitId) {
            return Map.of(
                    "binding_id", BINDING,
                    "snapshot_id", SNAP,
                    "ref", "u1",
                    "action", action,
                    "effect_class", effectClass,
                    "text", text,
                    "permit_id", permitId);
        }
    }

    @Test void ordinaryControlsAreRoutineButPositiveConsequencesCannotForgeRoutine() throws Exception {
        var ordinary=new FakeCounterFixture();var args=new java.util.HashMap<>(ordinary.args("click","LOCAL_UI","",PERMIT_1));args.put("input_policy","ROUTINE");
        assertEquals("VERIFIED",ordinary.controller().execute(args,()->true).path("status").asText());assertEquals(1,ordinary.sentEvents.size());
        var dangerous=new FakeCounterFixture();var guarded=new java.util.HashMap<>(dangerous.args("click","LOCAL_UI","",PERMIT_2));guarded.put("input_policy","ROUTINE");guarded.put("consequence","DESTRUCTIVE");
        assertEquals("TARGET_MISMATCH",dangerous.controller().execute(guarded,()->true).path("status").asText());assertTrue(dangerous.sentEvents.isEmpty());
    }

    @Test
    void approvedKeyboardFocusReturnNeverTakesFocusFromAnotherAppOrPrivateTarget() throws Exception {
        var fx = new FakeCounterFixture();
        fx.controlKind="edit";
        fx.foregroundHwnd = 99_999L;
        var denied = fx.controller().execute(fx.args("type", "LOCAL_UI", "synthetic", PERMIT_1), () -> true);
        assertEquals("FOCUS_CHANGED", denied.path("status").asText());
        assertEquals(0, fx.focusReturns);
        assertTrue(fx.sentEvents.isEmpty());
        fx.approvalHost = true;
        fx.passwordSurface = true;
        var privateResult = fx.controller().execute(fx.args("type", "LOCAL_UI", "synthetic", PERMIT_2), () -> true);
        assertEquals("PRIVATE", privateResult.path("status").asText());
        assertEquals(0, fx.focusReturns);
    }

    @Test
    void approvedKeyboardFocusReturnStillChecksCancellationInterventionAndOsRefusal() throws Exception {
        for (String mode : List.of("success", "cancel", "intervention", "refused")) {
            var fx = new FakeCounterFixture();
        fx.controlKind="edit";
            fx.foregroundHwnd = 99_999L;
            fx.approvalHost = true;
            fx.focusReturnSucceeds = !mode.equals("refused");
            fx.interveneDuringFocusReturn = mode.equals("intervention");
            var out = fx.controller().execute(fx.args("type", "LOCAL_UI", "synthetic", PERMIT_1), () -> !mode.equals("cancel"));
            if (mode.equals("success")) {
                assertEquals("VERIFIED", out.path("status").asText());
                assertEquals("synthetic",fx.textValue);
                assertEquals(1,fx.focusReturns);
            } else {
                assertEquals("false", out.path("effectOccurred").asText());
                assertTrue(fx.sentEvents.isEmpty(), mode);
            }
        }
    }

    @Test void visibleClickCanActivateAnotherWindowWithoutApprovalFocusReturn() throws Exception {
        var fx=new FakeCounterFixture();fx.foregroundHwnd=99_999L;fx.approvalHost=false;fx.activateOnClick=true;
        var out=fx.controller().execute(fx.args("click","LOCAL_UI","",PERMIT_1),()->true);
        assertEquals("VERIFIED",out.path("status").asText());
        assertEquals(1,fx.counter);assertEquals(0,fx.focusReturns);assertEquals(1,fx.sentEvents.size());
    }
    @Test void unfocusedClickStillCannotPassAnObscuredTargetOrUserIntervention() throws Exception {
        var obscured=new FakeCounterFixture();obscured.foregroundHwnd=99_999L;obscured.hitHwnd=88_888L;
        var blocked=obscured.controller().execute(obscured.args("click","LOCAL_UI","",PERMIT_1),()->true);
        assertEquals("TARGET_OBSCURED",blocked.path("reason").asText());assertTrue(obscured.sentEvents.isEmpty());
        var intervened=new FakeCounterFixture();intervened.foregroundHwnd=99_999L;intervened.moveCursorBeforeDispatch=true;
        var stopped=intervened.controller().execute(intervened.args("click","LOCAL_UI","",PERMIT_2),()->true);
        assertEquals("USER_INTERVENED",stopped.path("status").asText());assertTrue(intervened.sentEvents.isEmpty());
    }
    @Test void mouseHitTestRequiresDirectOwnerRelationAndReportsStructuredOccluder() throws Exception {
        var target = new WindowCandidate(100L, 4242, 1000L, "C:/Apps/App.exe", "Main", true, false, false, false, false);
        assertTrue(WindowInputController.isAllowedHitWindow(target, 100L, null));
        assertTrue(WindowInputController.isAllowedHitWindow(target, 101L,
                new WindowInputController.HitWindowInfo(101L, 4242, 100L, 100L, false, "Owned Dialog")));
        assertTrue(WindowInputController.isAllowedHitWindow(target, 102L,
                new WindowInputController.HitWindowInfo(102L, 4242, 0L, 100L, false, "Nested Child")));
        // Shared root owner is allowed
        assertTrue(WindowInputController.isAllowedHitWindow(target, 50L, 105L,
                new WindowInputController.HitWindowInfo(105L, 4242, 0L, 50L, true, "Sibling Owned")));
        // Independent same-PID popup/flyout WITHOUT direct owner/rootOwner link must be REJECTED
        assertFalse(WindowInputController.isAllowedHitWindow(target, 103L,
                new WindowInputController.HitWindowInfo(103L, 4242, 0L, 103L, true, "Independent Popup")));
        assertFalse(WindowInputController.isAllowedHitWindow(target, 104L,
                new WindowInputController.HitWindowInfo(104L, 4242, 0L, 0L, false, "Other Top Window")));
        assertFalse(WindowInputController.isAllowedHitWindow(target, 200L,
                new WindowInputController.HitWindowInfo(200L, 9999, 100L, 100L, true, "Foreign Overlay")));

        var origOut = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        JsonNode blocked;
        try {
            System.setOut(new java.io.PrintStream(buf, true, java.nio.charset.StandardCharsets.UTF_8));
            var fx = new FakeCounterFixture();
            TargetResolver resolver = new TargetResolver() {
                @Override public ResolveResult resolve(String b, String s, String r) {
                    return new ResolveResult(ResolveStatus.OK,
                            new ResolvedControl(BINDING, SNAP, "u1", "rt-1", "button", java.util.Set.of("invoke"), target, "OK"),
                            null);
                }
                @Override public void invalidate(String b) {}
            };
            SurfaceProbe probe = new ElementClickTest.ClearSurface() {
                @Override public boolean desktopUnlocked() { return true; }
                @Override public long foregroundHwnd() { return 100L; }
                @Override public Point cursorPos() { return new Point(10, 10); }
                @Override public long lastInputTickMs() { return 100L; }
                @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, java.util.function.BooleanSupplier p) {
                    return Optional.of(new ControlProbe(fx.controlBox, fx.clientBox, true, false, "fp0", "", true));
                }
                @Override public long windowAtPoint(int x, int y) { return 103L; }
                @Override public Optional<WindowInputController.HitWindowInfo> describeWindow(long hwnd) {
                    if (hwnd == 100L) {
                        return Optional.of(new WindowInputController.HitWindowInfo(100L, 4242, 0L, 100L, false, "Main"));
                    }
                    return Optional.of(new WindowInputController.HitWindowInfo(103L, 4242, 0L, 103L, true, "Independent Popup"));
                }
            };
            InputSender sender = new InputSender() {
                @Override public void clickAt(int x, int y) { fx.sentEvents.add("click:" + x + "," + y); }
                @Override public void typeUnicode(String text) {}
                @Override public void sendHotkey(String chord) {}
            };
            blocked = new WindowInputController(resolver, probe, sender, ms -> {})
                    .execute(fx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
            assertTrue(fx.sentEvents.isEmpty(), "Must not click through an independent same-PID popup");
        } finally {
            System.setOut(origOut);
        }
        assertEquals("TARGET_MISMATCH", blocked.path("status").asText());
        assertEquals("TARGET_OBSCURED", blocked.path("reason").asText());
        assertEquals("false", blocked.path("effectOccurred").asText());
        assertEquals(103L, blocked.path("topHwnd").asLong());
        assertEquals(4242, blocked.path("topPid").asInt());
        assertEquals("Independent Popup", blocked.path("topTitle").asText());
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, blocked), blocked.toString());

        String logged = buf.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(logged.contains("NEXA input TARGET_OBSCURED"), logged);
        assertTrue(logged.contains("topHwnd=103"), logged);
        assertTrue(logged.contains("topPid=4242"), logged);
        assertTrue(logged.contains("topTitle=\"Independent Popup\""), logged);
    }

    @Test
    void occludedOrMinimizedClickActivatesBoundWindowVerifiesAndNeverClicksThroughOnRefusal() throws Exception {
        var target = new WindowCandidate(100L, 4242, 1000L, "C:/Apps/Browser.exe", "Web Page", true, false, false, false, false);
        var box = new Bounds(100, 100, 200, 32);
        var client = new Bounds(0, 0, 800, 600);

        // 1. Occluded by another app -> activates bound HWND+PID -> foreground & unobscured verified -> click succeeds
        var fx1 = new FakeCounterFixture();
        var fg1 = new java.util.concurrent.atomic.AtomicLong(999L);
        var hit1 = new java.util.concurrent.atomic.AtomicLong(999L);
        var actCalls1 = new java.util.concurrent.atomic.AtomicInteger();
        var state1 = new java.util.concurrent.atomic.AtomicInteger();
        var ctrl1 = new WindowInputController(
                new TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) {
                        return new ResolveResult(ResolveStatus.OK,
                                new ResolvedControl(BINDING, SNAP, "u1", "rt-1", "button", java.util.Set.of("invoke"), target, "Address"), null);
                    }
                    @Override public void invalidate(String b) {}
                },
                new ElementClickTest.ClearSurface() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return fg1.get(); }
                    @Override public Point cursorPos() { return new Point(10, 10); }
                    @Override public long lastInputTickMs() { return 100L; }
                    @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, java.util.function.BooleanSupplier p) {
                        return Optional.of(new ControlProbe(box, client, true, false, "fp" + state1.get(), "", true));
                    }
                    @Override public long windowAtPoint(int x, int y) { return hit1.get(); }
                    @Override public Optional<WindowInputController.HitWindowInfo> describeWindow(long hwnd) {
                        return Optional.of(new WindowInputController.HitWindowInfo(hwnd, hwnd == 100L ? 4242 : 7777, 0L, hwnd, false, hwnd == 100L ? "Web Page" : "Other App"));
                    }
                    @Override public WindowInputController.ActivationOutcome activateBoundWindow(WindowCandidate t, java.util.function.BooleanSupplier p) {
                        assertEquals(100L, t.hwnd());
                        assertEquals(4242, t.pid());
                        actCalls1.incrementAndGet();
                        fg1.set(100L);
                        hit1.set(100L);
                        return WindowInputController.ActivationOutcome.ACTIVATED;
                    }
                },
                new InputSender() {
                    @Override public void clickAt(int x, int y) { fx1.sentEvents.add("click:" + x + "," + y); state1.incrementAndGet(); }
                    @Override public void typeUnicode(String text) {}
                    @Override public void sendHotkey(String chord) {}
                },
                ms -> {});
        JsonNode ok = ctrl1.execute(fx1.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("VERIFIED", ok.path("status").asText(), ok.toString());
        assertEquals(1, actCalls1.get());
        assertEquals(1, fx1.sentEvents.size());

        // 2. OS refuses activation -> FOCUS_CHANGED / FOREGROUND_ACTIVATION_FAILED with occluder metadata, 0 clicks
        var fx2 = new FakeCounterFixture();
        var ctrl2 = new WindowInputController(
                new TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) {
                        return new ResolveResult(ResolveStatus.OK,
                                new ResolvedControl(BINDING, SNAP, "u1", "rt-1", "button", java.util.Set.of("invoke"), target, "Address"), null);
                    }
                    @Override public void invalidate(String b) {}
                },
                new ElementClickTest.ClearSurface() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return 999L; }
                    @Override public Point cursorPos() { return new Point(10, 10); }
                    @Override public long lastInputTickMs() { return 100L; }
                    @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, java.util.function.BooleanSupplier p) {
                        return Optional.of(new ControlProbe(box, client, true, false, "fp0", "", false));
                    }
                    @Override public long windowAtPoint(int x, int y) { return 999L; }
                    @Override public Optional<WindowInputController.HitWindowInfo> describeWindow(long hwnd) {
                        return Optional.of(new WindowInputController.HitWindowInfo(999L, 8888, 0L, 999L, false, "Covering App"));
                    }
                    @Override public WindowInputController.ActivationOutcome activateBoundWindow(WindowCandidate t, java.util.function.BooleanSupplier p) {
                        return WindowInputController.ActivationOutcome.OS_REFUSED;
                    }
                },
                new InputSender() {
                    @Override public void clickAt(int x, int y) { fx2.sentEvents.add("click"); }
                    @Override public void typeUnicode(String text) {}
                    @Override public void sendHotkey(String chord) {}
                },
                ms -> {});
        JsonNode refused = ctrl2.execute(fx2.args("click", "LOCAL_UI", "", PERMIT_2), () -> true);
        assertEquals("FOCUS_CHANGED", refused.path("status").asText());
        assertEquals("FOREGROUND_ACTIVATION_FAILED", refused.path("reason").asText());
        assertEquals("false", refused.path("effectOccurred").asText());
        assertEquals(999L, refused.path("topHwnd").asLong());
        assertEquals(8888, refused.path("topPid").asInt());
        assertEquals("Covering App", refused.path("topTitle").asText());
        assertTrue(fx2.sentEvents.isEmpty(), "Never click through occluder when OS refuses activation");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, refused));

        // 3. Activation puts window in foreground, but an always-on-top window still covers the control -> TARGET_OBSCURED, 0 clicks
        var fx3 = new FakeCounterFixture();
        var fg3 = new java.util.concurrent.atomic.AtomicLong(999L);
        var ctrl3 = new WindowInputController(
                new TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) {
                        return new ResolveResult(ResolveStatus.OK,
                                new ResolvedControl(BINDING, SNAP, "u1", "rt-1", "button", java.util.Set.of("invoke"), target, "Address"), null);
                    }
                    @Override public void invalidate(String b) {}
                },
                new ElementClickTest.ClearSurface() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return fg3.get(); }
                    @Override public Point cursorPos() { return new Point(10, 10); }
                    @Override public long lastInputTickMs() { return 100L; }
                    @Override public Optional<ControlProbe> inspectControl(WindowCandidate t, String rid, java.util.function.BooleanSupplier p) {
                        return Optional.of(new ControlProbe(box, client, true, false, "fp0", "", true));
                    }
                    @Override public long windowAtPoint(int x, int y) { return 777L; }
                    @Override public Optional<WindowInputController.HitWindowInfo> describeWindow(long hwnd) {
                        return Optional.of(new WindowInputController.HitWindowInfo(777L, 5555, 0L, 777L, false, "Topmost App"));
                    }
                    @Override public WindowInputController.ActivationOutcome activateBoundWindow(WindowCandidate t, java.util.function.BooleanSupplier p) {
                        fg3.set(100L);
                        return WindowInputController.ActivationOutcome.ACTIVATED;
                    }
                },
                new InputSender() {
                    @Override public void clickAt(int x, int y) { fx3.sentEvents.add("click"); }
                    @Override public void typeUnicode(String text) {}
                    @Override public void sendHotkey(String chord) {}
                },
                ms -> {});
        JsonNode stillObscured = ctrl3.execute(fx3.args("click", "LOCAL_UI", "", "inp_33333333333333333333333333333333"), () -> true);
        assertEquals("TARGET_MISMATCH", stillObscured.path("status").asText());
        assertEquals("TARGET_OBSCURED", stillObscured.path("reason").asText());
        assertTrue(fx3.sentEvents.isEmpty(), "Never click through still-obscuring topmost window");
    }
    @Test
    void counterClickVerifiedAcrossDpiAndNegativeMonitorCoordinates() throws Exception {
        int[][] cases = {
                // DPI 100%, primary monitor
                {0, 0, 800, 600, 200, 180, 120, 48, 260, 204},
                // DPI 125%
                {0, 0, 1000, 750, 250, 225, 150, 60, 325, 255},
                // DPI 150%
                {0, 0, 1200, 900, 300, 270, 180, 72, 390, 306},
                // DPI 200%, left secondary monitor with negative X coordinates
                {-1920, 0, 1600, 1200, -1400, 360, 240, 96, -1280, 408}
        };
        int idx = 0;
        for (int[] tc : cases) {
            var fx = new FakeCounterFixture();
            fx.clientBox = new Bounds(tc[0], tc[1], tc[2], tc[3]);
            fx.controlBox = new Bounds(tc[4], tc[5], tc[6], tc[7]);
            String permit = String.format("inp_%032x", ++idx);

            JsonNode out = fx.controller().execute(fx.args("click", "LOCAL_UI", "", permit), () -> true);
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
            assertEquals("VERIFIED", out.path("status").asText());
            assertEquals("true", out.path("effectOccurred").asText());
            assertEquals("UIA_STATE_CHANGED", out.path("verification").asText());
            assertEquals(1, fx.counter);
            assertEquals(List.of("click:" + tc[8] + "," + tc[9]), fx.sentEvents);
        }
    }

    @Test
    void typeOnEditableControlVerifiesWithoutClipboardAndRejectsNonEditable() throws Exception {
        var fx = new FakeCounterFixture();
        fx.controlKind = "edit";
        JsonNode ok = fx.controller().execute(fx.args("type", "LOCAL_UI", "Xin chao NEXA", PERMIT_1), () -> true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, ok));
        assertEquals("VERIFIED", ok.path("status").asText());
        assertEquals("Xin chao NEXA", fx.textValue);
        assertEquals(List.of("type:Xin chao NEXA"), fx.sentEvents);

        var buttonFx = new FakeCounterFixture();
        buttonFx.controlKind = "button";
        JsonNode denied = buttonFx.controller().execute(buttonFx.args("type", "LOCAL_UI", "hello", PERMIT_2), () -> true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, denied));
        assertEquals("TARGET_MISMATCH", denied.path("status").asText());
        assertEquals("false", denied.path("effectOccurred").asText());
        assertTrue(buttonFx.sentEvents.isEmpty());
    }

    @Test void keyboardInputRequiresTheExactControlToHoldFocus() throws Exception {
        var fx=new FakeCounterFixture();fx.controlKind="edit";fx.focused=false;
        var out=fx.controller().execute(fx.args("type","SUBMIT_OR_WRITE","synthetic",PERMIT_1),()->true);
        assertEquals("TARGET_MISMATCH",out.path("status").asText());assertEquals("CONTROL_NOT_FOCUSED",out.path("reason").asText());assertTrue(fx.sentEvents.isEmpty());
    }
    @Test
    void clickSentWithoutUiaStateChangeReportsSentUnverifiedAndNeverRetries() throws Exception {
        var fx = new FakeCounterFixture();
        fx.mutateOnClick = false;
        JsonNode out = fx.controller().execute(fx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
        assertEquals("SENT_UNVERIFIED", out.path("status").asText());
        assertEquals("unknown", out.path("effectOccurred").asText());
        assertEquals("UNVERIFIED", out.path("verification").asText());
        assertEquals(1, fx.sentEvents.size());
    }

    @Test
    void evidenceLostAfterDispatchReportsUnknownAndNeverRetries() throws Exception {
        var fx = new FakeCounterFixture();
        fx.loseTargetAfterDispatch = true;
        JsonNode out = fx.controller().execute(fx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
        assertEquals("UNKNOWN", out.path("status").asText());
        assertEquals("unknown", out.path("effectOccurred").asText());
        assertEquals("NONE", out.path("verification").asText());
        assertEquals(1, fx.sentEvents.size());
    }

    @Test
    void preDispatchGuardsBlockFocusChangeUserInterventionObscuredPrivateUacCancelAndReplay() throws Exception {
        // Focus changed before dispatch
        var focusFx = new FakeCounterFixture();
        focusFx.changeForegroundBeforeDispatch = true;
        focusFx.controlKind="edit";
        var focusOut = focusFx.controller().execute(focusFx.args("type", "LOCAL_UI", "synthetic", PERMIT_1), () -> true);
        assertEquals("FOCUS_CHANGED", focusOut.path("status").asText());
        assertEquals("false", focusOut.path("effectOccurred").asText());
        assertTrue(focusFx.sentEvents.isEmpty());

        // Unattributed displacement without matching hook evidence still blocks dispatch.
        var userMouseFx = new FakeCounterFixture();
        userMouseFx.moveCursorBeforeDispatch = true;
        var userMouseOut = userMouseFx.controller().execute(userMouseFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("USER_INTERVENED", userMouseOut.path("status").asText());
        assertTrue(userMouseFx.sentEvents.isEmpty());

        // User pressed key/button -> USER_INTERVENED
        var userKeyFx = new FakeCounterFixture();
        userKeyFx.advanceInputTickBeforeDispatch = true;
        var userKeyOut = userKeyFx.controller().execute(userKeyFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("USER_INTERVENED", userKeyOut.path("status").asText());
        assertTrue(userKeyFx.sentEvents.isEmpty());

        // Obscured by another window -> TARGET_MISMATCH
        var obsFx = new FakeCounterFixture();
        obsFx.hitHwnd = 77_777L;
        var obsOut = obsFx.controller().execute(obsFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("TARGET_MISMATCH", obsOut.path("status").asText());
        assertTrue(obsFx.sentEvents.isEmpty());

        // Password surface -> PRIVATE
        var pwFx = new FakeCounterFixture();
        pwFx.passwordSurface = true;
        var pwOut = pwFx.controller().execute(pwFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("PRIVATE", pwOut.path("status").asText());
        assertTrue(pwFx.sentEvents.isEmpty());

        // Locked / UAC -> UAC_SECURE_DESKTOP
        var lockFx = new FakeCounterFixture();
        lockFx.unlocked = false;
        var lockOut = lockFx.controller().execute(lockFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
        assertEquals("UAC_SECURE_DESKTOP", lockOut.path("status").asText());
        assertTrue(lockFx.sentEvents.isEmpty());

        // Cancelled before dispatch -> CANCELLED
        var cancelFx = new FakeCounterFixture();
        var cancelOut = cancelFx.controller().execute(cancelFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> false);
        assertEquals("CANCELLED", cancelOut.path("status").asText());
        assertTrue(cancelFx.sentEvents.isEmpty());

        // Replay of same permit_id -> STALE_TARGET, no double click
        var replayFx = new FakeCounterFixture();
        var ctrl = replayFx.controller();
        assertEquals("VERIFIED", ctrl.execute(replayFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true).path("status").asText());
        assertEquals("STALE_TARGET", ctrl.execute(replayFx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true).path("status").asText());
        assertEquals(1, replayFx.sentEvents.size());
    }
    @Test
    void eraseHotkeysVerifyRemovalWhenReadableAndRemainGenericOtherwise() throws Exception {
        for (String chord : List.of("backspace", "delete")) {
            var fx = new FakeCounterFixture();
            fx.controlKind = "edit";
            fx.textValue = "abcde";
            fx.hotkeyTextAfter = "abde";
            var ctrl = fx.controller();
            var args = fx.args("hotkey", "LOCAL_UI", chord, PERMIT_1);
            assertEquals("VERIFIED", ctrl.execute(args, () -> true).path("status").asText());
            assertEquals(List.of("hotkey:" + chord), fx.sentEvents);
            assertEquals("STALE_TARGET", ctrl.execute(args, () -> true).path("status").asText());
            assertEquals(1, fx.sentEvents.size());
            var nonEdit = new FakeCounterFixture();
            var out = nonEdit.controller().execute(nonEdit.args("hotkey", "LOCAL_UI", chord, PERMIT_1), () -> true);
            assertEquals("SENT_UNVERIFIED", out.path("status").asText());
            assertEquals(List.of("hotkey:"+chord),nonEdit.sentEvents);
            var unchanged = new FakeCounterFixture();
            unchanged.controlKind = "edit";
            unchanged.textValue = "abc";
            assertEquals("SENT_UNVERIFIED", unchanged.controller().execute(unchanged.args("hotkey", "LOCAL_UI", chord, PERMIT_1), () -> true).path("status").asText());
            var unrelated = new FakeCounterFixture();
            unrelated.controlKind = "edit";
            unrelated.textValue = "abcde";
            unrelated.hotkeyTextAfter = "xyz";
            assertEquals("SENT_UNVERIFIED", unrelated.controller().execute(unrelated.args("hotkey", "LOCAL_UI", chord, PERMIT_1), () -> true).path("status").asText());
            var password = new FakeCounterFixture();
            password.controlKind = "edit";
            password.passwordSurface = true;
            assertEquals("PRIVATE", password.controller().execute(password.args("hotkey", "LOCAL_UI", chord, PERMIT_1), () -> true).path("status").asText());
            assertTrue(password.sentEvents.isEmpty());
        }
    }
    @Test
    void keyEncodingDoesNotGuessConsequencesFromTheChord() {
        var args = new java.util.HashMap<String, String>(java.util.Map.of("binding_id", "win_0123456789abcdef", "snapshot_id", "uia_0123456789abcdef", "ref", "u1", "action", "hotkey", "effect_class", "LOCAL_UI", "text", "backspace"));
        assertTrue(dev.jarvis.shared.protocol.ToolCatalog.valid("window_input_action", args));
        assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad", "edit", "hotkey", "LOCAL_UI", "backspace"));
        assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad", "edit", "hotkey", "LOCAL_UI", "tab"));
        args.put("text", "delete");
        assertTrue(dev.jarvis.shared.protocol.ToolCatalog.valid("window_input_action", args));
        assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad", "edit", "hotkey", "LOCAL_UI", "delete"));
        args.put("text", "ctrl+alt+delete");
        assertTrue(dev.jarvis.shared.protocol.ToolCatalog.valid("window_input_action", args));
        assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad", "edit", "hotkey", "LOCAL_UI", "ctrl+alt+delete"));
    }
    @Test
    void nativeHotkeyMappingsUseGenericWindowsEncoding() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0x08}, WindowInputController.Win32InputSender.hotkeyVks("backspace"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0x2E}, WindowInputController.Win32InputSender.hotkeyVks("delete"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0x11, 0x41}, WindowInputController.Win32InputSender.hotkeyVks("ctrl+a"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0x11,0x12,0x2E}, WindowInputController.Win32InputSender.hotkeyVks("ctrl+alt+delete"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0x5B,0x53}, WindowInputController.Win32InputSender.hotkeyVks("win+s"));
    }
    @Test void scrollDispatchIsSingleShotAndUnverified() throws Exception { for (String direction : java.util.List.of("up", "down")) { var fx = new FakeCounterFixture(); var controller = fx.controller(); var args = fx.args("scroll", "LOCAL_UI", direction, PERMIT_1); JsonNode out = controller.execute(args, () -> true); assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out)); assertEquals("SENT_UNVERIFIED", out.path("status").asText()); assertEquals("unknown", out.path("effectOccurred").asText()); assertEquals("UNVERIFIED", out.path("verification").asText()); assertEquals(java.util.List.of("scroll:260,204:" + direction), fx.sentEvents); assertEquals("STALE_TARGET", controller.execute(args, () -> true).path("status").asText()); assertEquals(1, fx.sentEvents.size()); } }
    @Test
    void scrollRejectsBadDirectionAndPrivateTargets() throws Exception {
        var invalid = new FakeCounterFixture();
        assertEquals("STALE_TARGET", invalid.controller().execute(invalid.args("scroll", "LOCAL_UI", "diagonal", PERMIT_1), () -> true).path("status").asText());
        assertTrue(invalid.sentEvents.isEmpty());
        var password = new FakeCounterFixture();
        password.passwordSurface = true;
        assertEquals("PRIVATE", password.controller().execute(password.args("scroll", "LOCAL_UI", "up", PERMIT_1), () -> true).path("status").asText());
        assertTrue(password.sentEvents.isEmpty());
    }
    @Test
    void wheelPacketsEncodeOneNotchAndRejectInvalidInput() {
        var desktop = new Bounds(0, 0, 800, 600);
        var up = WindowInputController.Win32InputSender.wheelInputs(260, 204, desktop, "up");
        var down = WindowInputController.Win32InputSender.wheelInputs(260, 204, desktop, "down");
        assertEquals(2, up.length);
        assertEquals(0x0800, up[1].input.mi.dwFlags.intValue());
        assertEquals(120, up[1].input.mi.mouseData.intValue());
        assertEquals(-120, down[1].input.mi.mouseData.intValue());
        var horizontal=WindowInputController.Win32InputSender.wheelInputs(260,204,desktop,"right");assertEquals(0x1000,horizontal[1].input.mi.dwFlags.intValue());assertEquals(120,horizontal[1].input.mi.mouseData.intValue());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> WindowInputController.Win32InputSender.wheelInputs(260, 204, desktop, "diagonal"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> WindowInputController.Win32InputSender.wheelInputs(-1, 204, desktop, "up"));
    }
    @Test
    void scrollOutputNeverClaimsVerification() throws Exception {
        var fx = new FakeCounterFixture();
        var out = (com.fasterxml.jackson.databind.node.ObjectNode) fx.controller().execute(fx.args("scroll", "LOCAL_UI", "up", PERMIT_1), () -> true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
        out.put("status", "VERIFIED");
        out.put("effectOccurred", "true");
        out.put("verification", "UIA_STATE_CHANGED");
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, out));
    }
    @Test void ownersCorrectionDuringSettleOrReadbackCannotBeReportedAsAgentSuccess() throws Exception {
        for (boolean duringReadback : new boolean[]{false, true}) {
            var fx = new FakeCounterFixture();
            fx.ownerInputDuringSettle = !duringReadback;
            fx.ownerInputDuringReadback = duringReadback;
            var result = fx.controller().execute(fx.args("click", "LOCAL_UI", "", PERMIT_1), () -> true);
            assertEquals("UNKNOWN", result.path("status").asText());
            assertEquals("OWNER_INPUT_DURING_VERIFICATION", result.path("reason").asText());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, result));
            assertEquals("unknown", result.path("effectOccurred").asText());
            assertEquals(1, fx.sentEvents.size(), "Never replay input after Owner correction");
            assertFalse(fx.targetAlive, "Old binding must be invalidated");
        }
    }

    @Test void chunkedTypingChecksStopBetweenChunksAndNeverSplitsASurrogatePair() {
        var emitted = new ArrayList<String>();
        String text = "1234567😀abcdefgh😀ijklmnop";
        WindowInputController.typeChunks(text, () -> true, emitted::add);
        assertEquals(text, String.join("", emitted));
        for (String chunk : emitted) {
            assertFalse(Character.isHighSurrogate(chunk.charAt(chunk.length()-1)));
            assertFalse(Character.isLowSurrogate(chunk.charAt(0)));
        }
        emitted.clear();
        assertThrows(IllegalStateException.class, () ->
            WindowInputController.typeChunks(text, () -> emitted.isEmpty(), emitted::add));
        assertEquals(1, emitted.size());
        assertNotEquals(text, String.join("", emitted));
    }

    @Test void theSamePhysicalControllerWorksForUnregisteredApplicationIdentities() throws Exception {
        for(String app:List.of("SyntheticEditorAlpha", "SyntheticCanvasBeta", "UnregisteredGamma")) {
            var click=new FakeCounterFixture();click.executable="D:/Fixture/"+app+".exe";
            var result=click.controller().execute(click.args("click","LOCAL_UI","",PERMIT_1),()->true);
            assertEquals("VERIFIED",result.path("status").asText(),app);
            assertEquals(1,click.sentEvents.size());assertTrue(click.sentEvents.getFirst().startsWith("click:"));
            var edit=new FakeCounterFixture();edit.executable=click.executable;edit.controlKind="edit";
            var typed=edit.controller().execute(edit.args("type","LOCAL_UI","Synthetic text",PERMIT_2),()->true);
            assertEquals("VERIFIED",typed.path("status").asText(),app);assertEquals("Synthetic text",edit.textValue);
        }
    }



    private static Map<String,String> combined(FakeCounterFixture fx,boolean submit) {
        var args=new java.util.HashMap<>(fx.args(submit ? "type_and_submit" : "type","LOCAL_UI","draft",PERMIT_1));
        args.put("editor_guard",submit ? "FOCUS_DOCUMENT" : "FOCUS");
        args.put("execution_mode","DRIVE");
        args.put("input_policy","ROUTINE");
        return args;
    }

    @Test void oneEditorPermitCanClickThenTypeWithoutReturningToTheModel() throws Exception {
        var fx=new FakeCounterFixture(); fx.controlKind="edit"; fx.focused=false;
        fx.afterFocusClick=() -> fx.focused=true;
        var controller=fx.controller();
        var args=combined(fx,false);
        var result=controller.execute(args,()->true);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,result),result.toString());
        assertEquals("VERIFIED",result.path("status").asText());
        assertEquals(List.of("click:260,204","type:draft"),fx.sentEvents);
        assertEquals("PERMIT_REPLAYED",controller.execute(args,()->true).path("reason").asText());
        assertEquals(2,fx.sentEvents.size());
    }

    @Test void afterTheFocusClickNoTextCanEscapeToAnotherEditorOrWindowOrPastStop() throws Exception {
        for(String change : List.of("unfocused","otherEditor","otherWindow","owner","stop","revoked",
                "password","gone","unreadable","uac","document","kind")) {
            var fx=new FakeCounterFixture(); fx.controlKind="edit"; fx.focused=false;
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            fx.afterFocusClick=() -> {
                fx.focused=!"unfocused".equals(change);
                switch(change) {
                    case "otherEditor" -> fx.exact=false;
                    case "otherWindow" -> fx.foregroundHwnd=999;
                    case "owner" -> fx.arbiter.onMouseEvent(EmergencyStopArbiter.MouseKind.BUTTON_DOWN,100,100,0,false,20000);
                    case "stop" -> {
                        fx.arbiter.onKeyEvent(27,true,0,false,20000);
                        fx.arbiter.onKeyEvent(27,false,0,false,20030);
                        fx.arbiter.onKeyEvent(27,true,0,false,20100);
                    }
                    case "revoked" -> permit.set(false);
                    case "password" -> fx.passwordSurface=true;
                    case "gone" -> fx.targetAlive=false;
                    case "unreadable" -> fx.loseTargetAfterDispatch=true;
                    case "uac" -> fx.unlocked=false;
                    case "document" -> fx.document=false;
                    case "kind" -> fx.controlKind="button";
                }
            };
            var result=fx.controller().execute(combined(fx,true),permit::get);
            assertEquals(List.of("click:260,204"),fx.sentEvents,change);
            assertEquals("",fx.textValue,change);
            assertEquals("NOT_SENT",result.path("typedStatus").asText(),change+result);
            assertEquals("NOT_SENT",result.path("submitStatus").asText(),change);
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,result),change+result);
            assertFalse(result.path("reason").asText().isBlank(),change);
        }
    }

    @Test void liveDocumentMembershipMustStillHoldWhenEnterIsAboutToBeSent() throws Exception {
        for (boolean inside : List.of(true,false)) {
            var fx=new FakeCounterFixture(); fx.controlKind="edit"; fx.focused=false;
            fx.afterFocusClick=() -> fx.focused=true;
            fx.afterText=() -> fx.document=inside;
            var result=fx.controller().execute(combined(fx,true),()->true);
            assertEquals(inside,fx.sentEvents.contains("hotkey:enter"),result.toString());
            assertEquals("draft",fx.textValue);
            assertEquals(inside ? "SENT" : "NOT_SENT",result.path("submitStatus").asText());
        }
    }

    @Test void editorClickIsNotAvailableForPrivateCoveredOrRetryTargets() throws Exception {
        for (String issue : List.of("private","covered","retry","background","disabled")) {
            var fx=new FakeCounterFixture(); fx.controlKind="edit"; fx.focused=false;
            var args=combined(fx,false);
            switch(issue) {
                case "private" -> fx.passwordSurface=true;
                case "covered" -> fx.hitHwnd=600;
                case "retry" -> args.put("retry_of","uia_0000000000000001");
                case "background" -> args.put("execution_mode","BACKGROUND");
                case "disabled" -> fx.enabled=false;
            }
            var result=fx.controller().execute(args,()->true);
            assertTrue(fx.sentEvents.isEmpty(),issue);
            assertFalse(result.path("reason").asText().isBlank(),issue);
        }
    }


    @Test void aStopRacingTheLastDispatchCheckStaysLatchedAcrossFocusAndTyping() throws Exception {
        for (boolean submit : List.of(false,true)) {
            var fx=new FakeCounterFixture(); fx.focused=false; fx.controlKind="edit";
            fx.afterFocusClick=() -> fx.focused=true;
            fx.beforeDispatch=() -> {
                fx.arbiter.onKeyEvent(27,true,0,false,20000);
                fx.arbiter.onKeyEvent(27,false,0,false,20030);
                fx.arbiter.onKeyEvent(27,true,0,false,20090);
                assertTrue(fx.arbiter.isStopped());
            };
            var result=fx.controller().execute(combined(fx,submit),()->true);
            assertTrue(fx.arbiter.isStopped(),"Stop must survive entry to text dispatch");
            assertEquals("EMERGENCY_STOP",fx.arbiter.lastDecision().name());
            assertEquals(List.of("click:260,204"),fx.sentEvents);
            assertEquals("NOT_SENT",result.path("typedStatus").asText());
        }
    }

    @Test void nativeControlAndEditorUseOnlyTheProvedPartOfTheSameElement() throws Exception {
        for (boolean editor : List.of(false,true)) {
            for (boolean covered : List.of(false,true)) {
                var fx=new FakeCounterFixture();
                if (editor) {
                    fx.focused=false;
                    fx.controlKind="edit";
                    fx.afterFocusClick=() -> fx.focused=true;
                }
                fx.hitTest=() -> covered ? ElementClick.refused(ElementClick.COVERED)
                        : new ElementClick(new Point(260,220),null,true);
                var args=editor ? combined(fx,false) : fx.args("click","LOCAL_UI","",PERMIT_1);
                var out=fx.controller().execute(args,()->true);
                assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out),out.toString());
                if (covered) {
                    assertEquals(ElementClick.COVERED,out.path("reason").asText());
                    assertEquals("false",out.path("effectOccurred").asText());
                    assertTrue(fx.sentEvents.isEmpty());
                    assertFalse(fx.targetAlive);
                } else {
                    assertEquals(editor ? List.of("click:260,220","type:draft") : List.of("click:260,220"),fx.sentEvents);
                }
            }
        }
    }

    @Test void nativePointProofNeverOutlivesThePermitWindowOrOwner() throws Exception {
        for (String change : List.of("permit","lost","user","locked","popup")) {
            var fx=new FakeCounterFixture();
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            fx.hitTest=() -> {
                switch (change) {
                    case "permit" -> permit.set(false);
                    case "lost" -> fx.targetAlive=false;
                    case "user" -> fx.lastInputTick+=50;
                    case "locked" -> fx.unlocked=false;
                    case "popup" -> fx.hitHwnd=HWND+1;
                }
                return new ElementClick(new Point(260,220),null,true);
            };
            var out=fx.controller().execute(fx.args("click","LOCAL_UI","",PERMIT_1),permit::get);
            assertEquals("false",out.path("effectOccurred").asText(),change);
            assertTrue(fx.sentEvents.isEmpty(),change);
        }
    }

    @Test void onlyHookConfirmedMotionExplainsTheNewWindowsInputTick() throws Exception {
        for (String event : List.of("move", "wheel", "press", "unexplained")) {
            var fx = new FakeCounterFixture();
            fx.moveCursorBeforeDispatch = !"wheel".equals(event);
            fx.observedPointer = switch (event) {
                case "press" -> EmergencyStopArbiter.MouseKind.BUTTON_DOWN;
                case "wheel" -> EmergencyStopArbiter.MouseKind.WHEEL;
                default -> EmergencyStopArbiter.MouseKind.MOVE;
            };
            fx.advanceInputTickBeforeDispatch = "unexplained".equals(event);
            var out = fx.controller().execute(fx.args("click","LOCAL_UI","",PERMIT_1), () -> true);
            if ("move".equals(event) || "wheel".equals(event)) {
                assertEquals(1,fx.sentEvents.size(),event + out.path("status").asText());
                assertFalse(fx.arbiter.isStopped());
            } else {
                assertTrue(fx.sentEvents.isEmpty(),event);
                assertEquals("USER_INTERVENED",out.path("status").asText());
            }
        }
    }
}
