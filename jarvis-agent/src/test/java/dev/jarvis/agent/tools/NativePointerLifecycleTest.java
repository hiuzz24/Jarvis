package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NativePointerLifecycleTest {
    private static ControlProbe probe(Bounds field, Bounds client) {
        return new ControlProbe(field, client, true, false, "", "", true);
    }

    @Test void besideEditorPointStaysInsideClientAndNeverGuesses() {
        var client = new Bounds(100, 100, 500, 300);

        // Space available on the right side of the input field.
        assertArrayEquals(new int[]{308, 165},
                CuaDesktopBackend.besideEditorPoint(probe(new Bounds(120, 150, 180, 30), client)));

        // Right edge touches client edge -> fall back to left outside the editor.
        assertArrayEquals(new int[]{412, 165},
                CuaDesktopBackend.besideEditorPoint(probe(new Bounds(420, 150, 180, 30), client)));

        // Full-width editor filling the client -> inner right margin.
        assertArrayEquals(new int[]{592, 136},
                CuaDesktopBackend.besideEditorPoint(probe(new Bounds(100, 100, 500, 300), client)));

        // Clipped or missing bounds never guess coordinates.
        assertNull(CuaDesktopBackend.besideEditorPoint(null));
        assertNull(CuaDesktopBackend.besideEditorPoint(probe(null, client)));
        assertNull(CuaDesktopBackend.besideEditorPoint(probe(new Bounds(120, 150, 180, 30), null)));
        assertNull(CuaDesktopBackend.besideEditorPoint(probe(new Bounds(120, 150, 0, 30), client)));
        assertNull(CuaDesktopBackend.besideEditorPoint(probe(new Bounds(700, 500, 100, 30), client)));
    }

    @Test void runSessionPersistsPastSingleClickLifetimeAndHideResumeNeverResurrectsClearedCursor() {
        assertFalse(NativePointerOverlay.sessionValidForTest(false, false, true, PointerSprite.LIFETIME_NS));
        assertEquals(0, NativePointerOverlay.alphaForTest(false, PointerSprite.LIFETIME_NS));
        assertTrue(NativePointerOverlay.sessionValidForTest(true, false, true, PointerSprite.LIFETIME_NS + 10_000_000_000L));
        assertEquals(255, NativePointerOverlay.alphaForTest(true, PointerSprite.LIFETIME_NS + 10_000_000_000L));
        assertFalse(NativePointerOverlay.sessionValidForTest(true, true, true, 1_000_000L));
        assertFalse(NativePointerOverlay.sessionValidForTest(true, false, true, NativePointerOverlay.RUN_IDLE_CEILING_NS));
        assertEquals(0, NativePointerOverlay.alphaForTest(true, NativePointerOverlay.RUN_IDLE_CEILING_NS));

        try (var overlay = new NativePointerOverlay(true)) {
            UUID run1 = UUID.randomUUID();
            UUID run2 = UUID.randomUUID();
            var active = new AtomicBoolean(true);
            var feed1 = overlay.beginRun(run1, active::get);
            feed1.accept(new NativePointerOverlay.Event(220, 180, false));
            assertEquals(new NativePointerOverlay.Event(220, 180, false), overlay.lastPublishedEvent());

            // Same run keeps last position across consecutive actions.
            var feed1Next = overlay.beginRun(run1, active::get);
            assertEquals(new NativePointerOverlay.Event(220, 180, false), overlay.lastPublishedEvent());
            assertTrue(overlay.hasActiveSession());

            // Temporary hide for model screenshot preserves session and restores afterwards.
            assertTrue(overlay.hideForCaptureAndAwait());
            assertTrue(overlay.isCaptureHidden());
            assertTrue(overlay.hasActiveSession());
            overlay.resumeAfterCapture();
            assertFalse(overlay.isCaptureHidden());
            assertEquals(new NativePointerOverlay.Event(220, 180, false), overlay.lastPublishedEvent());

            // Clear during capture (Stop/takeover/disconnect/end) never resurrects on resume.
            assertTrue(overlay.hideForCaptureAndAwait());
            overlay.clear();
            overlay.resumeAfterCapture();
            assertFalse(overlay.hasActiveSession());
            assertNull(overlay.lastPublishedEvent());
            feed1Next.accept(new NativePointerOverlay.Event(300, 300, false));
            assertNull(overlay.lastPublishedEvent());

            // New run resets state cleanly.
            var feed2 = overlay.beginRun(run2, active::get);
            feed2.accept(new NativePointerOverlay.Event(410, 260, false));
            assertEquals(new NativePointerOverlay.Event(410, 260, false), overlay.lastPublishedEvent());
            overlay.beginRun(run1, active::get);
            assertNull(overlay.lastPublishedEvent());
        }
    }

    @Test void pointerClearSentinelIsDistinctFromOverlayRevokeAndDoesNotTriggerEmergencyStop() {
        assertNotEquals(ToolCatalog.OVERLAY_REVOKE_REQUEST_ID, ToolCatalog.POINTER_CLEAR_REQUEST_ID);
        var stops = new AtomicInteger();
        try (var runner = new ToolRunner((req, permit) -> null, reason -> {
            stops.incrementAndGet();
            return null;
        })) {
            runner.cancel(ToolCatalog.POINTER_CLEAR_REQUEST_ID, new Object());
            assertEquals(0, stops.get());
        }
    }

    @Test void timeoutAndInterruptDoNotLeaveTheRunHidden() throws Exception {
        try (var overlay = new NativePointerOverlay(true)) {
            var event = new NativePointerOverlay.Event(23, 42, false);
            overlay.beginRun(UUID.randomUUID(), () -> true).accept(event);
            // Hold the compositor busy without creating an HWND or sending input.
            var presenting = NativePointerOverlay.class.getDeclaredField("presenting");
            presenting.setAccessible(true);
            presenting.setBoolean(overlay, true);
            assertFalse(overlay.hideForCaptureAndAwait());
            assertFalse(overlay.isCaptureHidden(), "timeout must release the capture mask");
            assertEquals(event, overlay.lastPublishedEvent());
            try {
                Thread.currentThread().interrupt();
                assertFalse(overlay.hideForCaptureAndAwait());
                assertTrue(Thread.currentThread().isInterrupted());
                assertFalse(overlay.isCaptureHidden(), "interrupt must release the capture mask");
            } finally {
                Thread.interrupted();
            }
            presenting.setBoolean(overlay, false);
            assertTrue(overlay.hideForCaptureAndAwait());
            overlay.clear();
            overlay.resumeAfterCapture();
            assertFalse(overlay.hasActiveSession());
        }
    }

    @Test void releasingOrMovingWhileRenderingKeepsTheLastPixelButNeverCommitsTheStaleFrame() {
        try (var overlay = new NativePointerOverlay(true)) {
            var run = UUID.randomUUID();
            var send = overlay.beginRun(run, () -> true);
            send.accept(new NativePointerOverlay.Event(54, 75, true));
            var pressed = overlay.new PaintTick();
            assertEquals(NativePointerOverlay.PaintDecision.DRAW, pressed.decision());

            // A release arrives between painting the bitmap and checking whether to hide it.
            send.accept(new NativePointerOverlay.Event(54, 75, false));
            assertEquals(NativePointerOverlay.PaintDecision.KEEP, pressed.decision());
            var released = overlay.new PaintTick();
            assertEquals(NativePointerOverlay.PaintDecision.DRAW, released.decision());

            var next = overlay.beginRun(run, () -> true);
            next.accept(new NativePointerOverlay.Event(163, 129, false));
            assertEquals(NativePointerOverlay.PaintDecision.KEEP, released.decision());
            assertEquals(NativePointerOverlay.PaintDecision.DRAW, overlay.new PaintTick().decision());
        }
    }

    @Test void supersedingAFrameCannotOverrideCaptureStopOrTheCurrentRun() {
        try (var overlay = new NativePointerOverlay(true)) {
            var permit = new AtomicBoolean(true);
            var send = overlay.beginRun(UUID.randomUUID(), permit::get);
            var held = new NativePointerOverlay.Event(25, 60, true);
            var up = new NativePointerOverlay.Event(25, 60, false);
            send.accept(held);
            var old = overlay.new PaintTick();
            send.accept(up);
            assertTrue(overlay.hideForCaptureAndAwait());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, old.decision());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, overlay.new PaintTick().decision());
            overlay.resumeAfterCapture();
            assertEquals(NativePointerOverlay.PaintDecision.DRAW, overlay.new PaintTick().decision());
            permit.set(false);
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, old.decision());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, overlay.new PaintTick().decision());

            permit.set(true);
            var replacement = overlay.beginRun(UUID.randomUUID(), permit::get);
            replacement.accept(held);
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, old.decision());
            var snapshot = overlay.new PaintTick();
            replacement.accept(up);
            overlay.clear();
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, snapshot.decision());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, overlay.new PaintTick().decision());
        }
    }

    @Test void timedFeedbackDoesNotHoldSupersededFrames() {
        try (var overlay = new NativePointerOverlay(true)) {
            var feed = overlay.begin(() -> true);
            feed.accept(new NativePointerOverlay.Event(23, 27, true));
            var stale = overlay.new PaintTick();
            feed.accept(new NativePointerOverlay.Event(50, 30, false));
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, stale.decision());
            assertEquals(NativePointerOverlay.PaintDecision.DRAW, overlay.new PaintTick().decision());
        }
    }

    @Test void clearDuringThePermissionCheckStillHidesTheLayer() {
        try (var overlay = new NativePointerOverlay(true)) {
            var stop = new AtomicBoolean(false);
            var send = overlay.beginRun(UUID.randomUUID(), () -> {
                if (stop.get()) overlay.clear();
                return true;
            });
            send.accept(new NativePointerOverlay.Event(54, 75, true));
            var tick = overlay.new PaintTick();
            stop.set(true);
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, tick.decision());
            assertFalse(overlay.hasActiveSession());
        }
    }

    @Test void aNewFrameCannotOutliveAThrowingPermitOrAClose() {
        try (var overlay = new NativePointerOverlay(true)) {
            var id = UUID.randomUUID();
            var send = overlay.beginRun(id, () -> true);
            send.accept(new NativePointerOverlay.Event(51, 85, true));
            var previous = overlay.new PaintTick();
            send.accept(new NativePointerOverlay.Event(51, 85, false));
            var current = overlay.new PaintTick();
            overlay.beginRun(id, () -> { throw new IllegalStateException(); });
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, previous.decision());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, current.decision());
            overlay.beginRun(id, () -> true);
            overlay.close();
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, previous.decision());
            assertEquals(NativePointerOverlay.PaintDecision.HIDE, current.decision());
        }
    }

    @Test void aVisibleLayerWithoutTopmostIsNotProofOfPresentation() {
        // Style returned by GetWindowLongW on the original overlay after a successful SetWindowPos.
        int visibleButObscured = 0x080800A0;
        int passiveTopmost = visibleButObscured | 0x8;
        assertEquals(passiveTopmost, NativePointerOverlay.POINTER_STYLE);
        assertFalse(NativePointerOverlay.hasPresentationStyles(visibleButObscured));
        assertTrue(NativePointerOverlay.hasPresentationStyles(passiveTopmost | 0x100));
        for (int required : new int[] {0x8, 0x20, 0x80, 0x80000, 0x8000000}) {
            assertFalse(NativePointerOverlay.hasPresentationStyles(passiveTopmost & ~required));
        }
    }
}
