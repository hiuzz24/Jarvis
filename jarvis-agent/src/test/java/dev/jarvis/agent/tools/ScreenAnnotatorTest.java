package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlayBackend;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlaySpec;
import dev.jarvis.agent.tools.ScreenAnnotator.Placement;
import dev.jarvis.agent.tools.ScreenAnnotator.SurfaceProbe;
import dev.jarvis.agent.tools.ScreenAnnotator.TargetBox;
import dev.jarvis.agent.tools.ScreenAnnotator.TargetResolver;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveStatus;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowResolveResult;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ScreenAnnotatorTest {
    private static final String BINDING = "win_0123456789abcdef";
    private static final String SNAP = "uia_0123456789abcdef";
    private static final WindowCandidate WIN = new WindowCandidate(
            4242L, 1234, 1700000000000L, "C:\\Apps\\Counter.exe", "NEXA Counter Fixture",
            true, false, false, false, false);
    private static final ResolvedControl CTRL = new ResolvedControl(
            BINDING, SNAP, "u1", "42,100,1", "button", Set.of("invoke"), WIN);
    private static final Bounds SCREEN = new Bounds(0, 0, 1920, 1080);

    private static Map<String, String> showArgs(String ref, String style, String color, String label, int step, int ttl) {
        return Map.of(
                "action", "show",
                "binding_id", BINDING,
                "snapshot_id", SNAP,
                "ref", ref,
                "style", style,
                "color", color,
                "label", label,
                "step", Integer.toString(step),
                "duration_seconds", Integer.toString(ttl));
    }

    private static Map<String, String> clearArgs() {
        return Map.of(
                "action", "clear",
                "binding_id", "",
                "snapshot_id", "",
                "ref", "",
                "style", "box",
                "color", "cyan",
                "label", "",
                "step", "0",
                "duration_seconds", "8");
    }

    private static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-16T15:00:00Z"));

        void advanceSeconds(long seconds) {
            now.set(now.get().plusSeconds(seconds));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }

    private static final class FakeBackend implements OverlayBackend {
        final AtomicReference<OverlaySpec> lastSpec = new AtomicReference<>();
        final AtomicInteger showCalls = new AtomicInteger();
        final AtomicInteger clearCalls = new AtomicInteger();
        final AtomicInteger closeCalls = new AtomicInteger();
        volatile boolean showResult = true;
        volatile boolean visible = false;

        @Override
        public boolean show(OverlaySpec spec, BooleanSupplier permit) {
            showCalls.incrementAndGet();
            lastSpec.set(spec);
            visible = showResult;
            return showResult;
        }

        @Override
        public boolean isVisible() {
            return visible;
        }

        @Override
        public void clear() {
            visible = false;
            clearCalls.incrementAndGet();
        }

        @Override
        public void close() {
            visible = false;
            closeCalls.incrementAndGet();
        }
    }

    private static final class FakeResolver implements TargetResolver {
        volatile ResolveResult controlResult = new ResolveResult(ResolveStatus.OK, CTRL, null);
        volatile WindowResolveResult windowResult = new WindowResolveResult(ResolveStatus.OK, WIN, null);
        final AtomicReference<String> invalidated = new AtomicReference<>();

        @Override
        public ResolveResult resolveControl(String bindingId, String snapshotId, String ref) {
            return controlResult;
        }

        @Override
        public WindowResolveResult resolveWindow(String bindingId, String snapshotId) {
            return windowResult;
        }

        @Override
        public void invalidate(String bindingId) {
            invalidated.set(bindingId);
        }
    }

    private static final class FakeProbe implements SurfaceProbe {
        volatile boolean unlocked = true;
        volatile Bounds virtualBounds = SCREEN;
        volatile Optional<Bounds> windowRect = Optional.of(new Bounds(200, 150, 640, 480));
        volatile Optional<TargetBox> controlBox = Optional.of(new TargetBox(new Bounds(400, 300, 140, 42), false));
        volatile Optional<TargetBox> windowBox = Optional.of(new TargetBox(new Bounds(200, 150, 640, 480), false));

        @Override public boolean desktopUnlocked() { return unlocked; }
        @Override public Bounds virtualDesktopBounds() { return virtualBounds; }
        @Override public Optional<Bounds> windowBounds(long hwnd) { return windowRect; }
        @Override public Optional<TargetBox> inspectControlBox(WindowCandidate target, String runtimeId, BooleanSupplier permit) { return controlBox; }
        @Override public Optional<TargetBox> inspectWindowBox(WindowCandidate target, BooleanSupplier permit) { return windowBox; }
    }

    private static void awaitCondition(BooleanSupplier cond, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(15);
        }
        assertTrue(cond.getAsBoolean(), "Condition did not become true within " + timeoutMs + "ms");
    }

    @Test void toolProtocolExecuteAcceptsNineArgScreenAnnotateFrame() throws Exception {
        var mapper = AgentProtocol.mapper();
        var req = new ToolProtocol.Execute(
                UUID.randomUUID(),
                ToolCatalog.SCREEN_ANNOTATE,
                showArgs("u1", "callout", "cyan", "Bấm nút này", 1, 8),
                Instant.now().plusSeconds(15).toString());
        byte[] wire = mapper.writeValueAsBytes(req);
        assertTrue(wire.length <= AgentProtocol.MAX_MESSAGE_BYTES);
        var decoded = mapper.readValue(wire, AgentProtocol.Message.class);
        assertEquals(req, decoded);
    }

    @Test void showsCalloutArrowAndWindowAndValidatesOutputContract() throws Exception {
        var resolver = new FakeResolver();
        var probe = new FakeProbe();
        var backend = new FakeBackend();
        try (var annotator = new ScreenAnnotator(resolver, probe, backend, new MutableClock(), 25L, 2)) {
            JsonNode callout = annotator.execute(showArgs("u1", "callout", "cyan", "Bấm nút này", 1, 10), () -> true);
            assertEquals("SHOWN", callout.path("status").asText());
            assertTrue(callout.path("visible").asBoolean());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, callout));
            assertNotNull(backend.lastSpec.get().badgeRect());
            assertNull(backend.lastSpec.get().arrowFrom());
            assertEquals(1, backend.lastSpec.get().step());
            assertTrue(annotator.isMonitoring());

            JsonNode arrow = annotator.execute(showArgs("u1", "arrow", "amber", "Nút tăng", 2, 8), () -> true);
            assertEquals("SHOWN", arrow.path("status").asText());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, arrow));
            assertNotNull(backend.lastSpec.get().arrowFrom());
            assertNotNull(backend.lastSpec.get().arrowTo());

            JsonNode wholeWindow = annotator.execute(showArgs("window", "box", "emerald", "", 0, 6), () -> true);
            assertEquals("SHOWN", wholeWindow.path("status").asText());
            assertEquals("window", wholeWindow.path("ref").asText());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, wholeWindow));
            assertEquals(640, backend.lastSpec.get().targetBox().width());

            JsonNode cleared = annotator.execute(clearArgs(), () -> true);
            assertEquals("CLEARED", cleared.path("status").asText());
            assertFalse(cleared.path("visible").asBoolean());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, cleared));
            assertFalse(annotator.isMonitoring());
        }
        assertEquals(1, backend.closeCalls.get());
    }

    @Test void requestPermitCompletionDoesNotKillOverlayUntilTtlExpiresAndReleasesMonitor() throws Exception {
        var resolver = new FakeResolver();
        var probe = new FakeProbe();
        var backend = new FakeBackend();
        var clock = new MutableClock();
        var requestPermit = new AtomicBoolean(true);
        var sessionAuth = new AtomicBoolean(true);

        try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
            JsonNode shown = annotator.execute(
                    showArgs("u1", "callout", "cyan", "Giữ hiển thị", 1, 8),
                    requestPermit::get, UUID.randomUUID(), sessionAuth::get);
            assertEquals("SHOWN", shown.path("status").asText());

            // Simulate RPC request completion / per-request permit turning false.
            requestPermit.set(false);
            Thread.sleep(80);
            assertTrue(backend.visible, "Overlay must remain visible after request RPC completes while lease is valid");
            assertTrue(annotator.isMonitoring());

            // Advance clock past TTL (8s) -> monitor must dismiss and release itself.
            clock.advanceSeconds(9);
            awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
            assertEquals("TTL_EXPIRED", annotator.lastDismissReason());
        }
    }

    @Test void monitorDismissesOnMoveCloseBindingChangeLockPasswordAndRevoke() throws Exception {
        var clock = new MutableClock();

        // 1. Window moved after SHOWN
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                probe.windowRect = Optional.of(new Bounds(260, 190, 640, 480));
                awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
                assertEquals("TARGET_MOVED_OR_RESIZED", annotator.lastDismissReason());
            }
        }

        // 2. Window closed / binding invalidated after SHOWN (never re-attaches)
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                resolver.controlResult = new ResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_CLOSED");
                awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
                assertEquals("TARGET_INVALIDATED", annotator.lastDismissReason());
            }
        }

        // 3. Control runtimeId changed after SHOWN (never re-attaches)
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                var otherCtrl = new ResolvedControl(BINDING, SNAP, "u1", "42,999,9", "button", Set.of("invoke"), WIN);
                resolver.controlResult = new ResolveResult(ResolveStatus.OK, otherCtrl, null);
                awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
                assertEquals("CONTROL_CHANGED", annotator.lastDismissReason());
            }
        }

        // 4. Desktop locked after SHOWN
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                probe.unlocked = false;
                awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
                assertEquals("UAC_SECURE_DESKTOP", annotator.lastDismissReason());
            }
        }

        // 5. Password field appears after SHOWN (PRIVATE)
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 1)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                probe.controlBox = Optional.of(new TargetBox(new Bounds(400, 300, 140, 42), true));
                awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
                assertEquals("PRIVATE", annotator.lastDismissReason());
            }
        }

        // 6. Permission revoked after SHOWN
        {
            var resolver = new FakeResolver();
            var probe = new FakeProbe();
            var backend = new FakeBackend();
            try (var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2)) {
                assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true).path("status").asText());
                annotator.revokePermission();
                assertFalse(annotator.isMonitoring());
                assertFalse(backend.visible);
                assertEquals("PERMISSION_REVOKED", annotator.lastDismissReason());
            }
        }
    }

    @Test void cancelDisconnectShutdownAndRepeatedClearAreSafeAndDoNotAffectNewerOverlay() throws Exception {
        var resolver = new FakeResolver();
        var probe = new FakeProbe();
        var backend = new FakeBackend();
        var clock = new MutableClock();
        var sessionAuth = new AtomicBoolean(true);

        var annotator = new ScreenAnnotator(resolver, probe, backend, clock, 20L, 2);
        try {
            UUID req1 = UUID.randomUUID();
            UUID req2 = UUID.randomUUID();
            assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "cyan", "", 0, 10), () -> true, req1, sessionAuth::get).path("status").asText());
            assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "amber", "", 0, 10), () -> true, req2, sessionAuth::get).path("status").asText());

            // Stale cancel for req1 must NOT kill req2's overlay.
            annotator.cancelRequest(req1);
            assertTrue(backend.visible);
            assertTrue(annotator.isMonitoring());

            // Cancel for req2 dismisses it cleanly.
            annotator.cancelRequest(req2);
            assertFalse(backend.visible);
            assertFalse(annotator.isMonitoring());
            assertEquals("CANCELLED", annotator.lastDismissReason());

            // Repeated clear/cancel calls are idempotent and never throw.
            annotator.clear();
            annotator.clear();
            annotator.cancelRequest(req2);
            annotator.revokePermission();

            // Disconnect (sessionAuth -> false) dismisses active overlay automatically.
            UUID req3 = UUID.randomUUID();
            assertEquals("SHOWN", annotator.execute(showArgs("u1", "box", "emerald", "", 0, 10), () -> true, req3, sessionAuth::get).path("status").asText());
            sessionAuth.set(false);
            awaitCondition(() -> !annotator.isMonitoring() && !backend.visible, 500);
            assertEquals("SESSION_REVOKED", annotator.lastDismissReason());
        } finally {
            annotator.close();
        }
        assertFalse(annotator.isMonitoring());
        assertEquals(1, backend.closeCalls.get());
    }

    @Test void privateUacStaleOffscreenUnavailableAndCancelledNeverDraw() throws Exception {
        var resolver = new FakeResolver();
        var probe = new FakeProbe();
        var backend = new FakeBackend();
        try (var annotator = new ScreenAnnotator(resolver, probe, backend, new MutableClock(), 50L, 2)) {
            probe.controlBox = Optional.of(new TargetBox(new Bounds(400, 300, 140, 42), true));
            JsonNode priv = annotator.execute(showArgs("u1", "box", "cyan", "Test", 0, 8), () -> true);
            assertEquals("PRIVATE", priv.path("status").asText());
            assertFalse(priv.path("visible").asBoolean());
            assertEquals(0, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, priv));

            probe.controlBox = Optional.of(new TargetBox(new Bounds(400, 300, 140, 42), false));
            probe.unlocked = false;
            JsonNode locked = annotator.execute(showArgs("u1", "box", "cyan", "", 0, 8), () -> true);
            assertEquals("UAC_SECURE_DESKTOP", locked.path("status").asText());
            assertEquals(0, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, locked));

            probe.unlocked = true;
            probe.controlBox = Optional.empty();
            JsonNode stale = annotator.execute(showArgs("u1", "box", "cyan", "", 0, 8), () -> true);
            assertEquals("STALE_TARGET", stale.path("status").asText());
            assertEquals(BINDING, resolver.invalidated.get());
            assertEquals(0, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, stale));

            probe.controlBox = Optional.of(new TargetBox(new Bounds(5000, 5000, 100, 40), false));
            JsonNode offscreen = annotator.execute(showArgs("u1", "box", "cyan", "", 0, 8), () -> true);
            assertEquals("TARGET_OFFSCREEN", offscreen.path("status").asText());
            assertEquals(0, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, offscreen));

            probe.controlBox = Optional.of(new TargetBox(new Bounds(400, 300, 140, 42), false));
            JsonNode cancelled = annotator.execute(showArgs("u1", "box", "cyan", "", 0, 8), () -> false);
            assertEquals("CANCELLED", cancelled.path("status").asText());
            assertEquals(0, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, cancelled));

            backend.showResult = false;
            JsonNode unavail = annotator.execute(showArgs("u1", "box", "cyan", "", 0, 8), () -> true);
            assertEquals("OVERLAY_UNAVAILABLE", unavail.path("status").asText());
            assertFalse(unavail.path("visible").asBoolean());
            assertEquals(1, backend.showCalls.get());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.SCREEN_ANNOTATE, unavail));
        }
    }

    @Test void placementClampsTopRightAndNegativeMultiMonitorCoordinates() {
        Bounds nearTop = new Bounds(500, 10, 120, 32);
        Placement flipped = ScreenAnnotator.computePlacement(nearTop, SCREEN, "callout", "Nhãn ở trên cùng", 1);
        assertNotNull(flipped.badgeRect());
        assertTrue(flipped.badgeRect().top() >= nearTop.top() + nearTop.height());

        Bounds nearRight = new Bounds(1840, 400, 70, 32);
        Placement rightClamped = ScreenAnnotator.computePlacement(nearRight, SCREEN, "callout", "Nhãn rất dài sát mép phải màn hình", 2);
        assertTrue(rightClamped.badgeRect().left() + rightClamped.badgeRect().width() <= SCREEN.left() + SCREEN.width() - 8);

        Bounds dualMonitor = new Bounds(-1920, 0, 3840, 1080);
        Bounds leftTarget = new Bounds(-1900, 300, 120, 40);
        Bounds clipped = ScreenAnnotator.clipToVirtualScreen(leftTarget, dualMonitor);
        assertEquals(leftTarget, clipped);
        Placement negPlace = ScreenAnnotator.computePlacement(clipped, dualMonitor, "arrow", "Màn hình trái", 1);
        assertTrue(negPlace.badgeRect().left() >= -1920 + 8);
        assertTrue(negPlace.overlayWindowBounds().left() >= -1920);
        assertNotNull(negPlace.arrowFrom());
        assertNotNull(negPlace.arrowTo());
    }

    @Test void windowInputControllerClearsOverlayBeforeHitCheck() throws Exception {
        var cleared = new AtomicBoolean(false);
        var controller = new WindowInputController(
                new WindowInputController.TargetResolver() {
                    @Override public ResolveResult resolve(String b, String s, String r) { return new ResolveResult(ResolveStatus.OK, CTRL, null); }
                    @Override public void invalidate(String b) {}
                },
                new WindowInputController.SurfaceProbe() {
                    @Override public boolean desktopUnlocked() { return true; }
                    @Override public long foregroundHwnd() { return WIN.hwnd(); }
                    @Override public java.awt.Point cursorPos() { return new java.awt.Point(10, 10); }
                    @Override public long lastInputTickMs() { return 100L; }
                    @Override public Optional<WindowInputController.ControlProbe> inspectControl(WindowCandidate t, String rid, BooleanSupplier p) {
                        return Optional.of(new WindowInputController.ControlProbe(
                                new Bounds(100, 100, 80, 30), new Bounds(50, 50, 400, 300), true, false, "fp0", ""));
                    }
                    @Override public long windowAtPoint(int x, int y) {
                        assertTrue(cleared.get(), "Overlay must be cleared before WindowFromPoint hit check");
                        return WIN.hwnd();
                    }
                },
                new WindowInputController.InputSender() {
                    @Override public void clickAt(int x, int y) {}
                    @Override public void typeUnicode(String text) {}
                    @Override public void sendHotkey(String chord) {}
                },
                ms -> {},
                () -> cleared.set(true));

        controller.execute(Map.of(
                "binding_id", BINDING,
                "snapshot_id", SNAP,
                "ref", "u1",
                "action", "click",
                "effect_class", "LOCAL_UI",
                "text", "",
                "permit_id", "inp_0123456789abcdef0123456789abcdef"), () -> true);
        assertTrue(cleared.get());
    }
}
