package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.ObservationFrameGate.Outcome;
import dev.jarvis.agent.tools.ObservationFrameGate.TargetKey;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class ObservationOptimizationTest {

    private static BufferedImage solidImage(int w, int h, Color color) {
        var img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    @Test
    void frameGateDeduplicatesUnchangedFramesEmitsOnSmallChangeHeartbeatActionAndTargetChange() {
        var gate = new ObservationFrameGate(6, 5_000L);
        var key1 = new TargetKey(101L, 5001, 1000L, new Bounds(0, 0, 640, 400), 96);
        var base = solidImage(640, 400, new Color(40, 40, 40));

        // 1. Initial frame always emits
        var e1 = gate.evaluate(base, key1, 1000L);
        assertEquals(Outcome.INITIAL, e1.outcome());
        assertTrue(e1.shouldEmitFrame());

        // 2. Identical frame within heartbeat is deduplicated
        var e2 = gate.evaluate(base, key1, 2000L);
        assertEquals(Outcome.UNCHANGED, e2.outcome());
        assertFalse(e2.shouldEmitFrame());

        // 3. Heartbeat forces periodic frame emission even when unchanged
        var e3 = gate.evaluate(base, key1, 6500L);
        assertEquals(Outcome.HEARTBEAT, e3.outcome());
        assertTrue(e3.shouldEmitFrame());

        // 4. Small UI edit (e.g. counter label change) triggers CHANGED with localized rect
        var edited = solidImage(640, 400, new Color(40, 40, 40));
        Graphics2D g = edited.createGraphics();
        g.setColor(new Color(220, 220, 220));
        g.fillRect(100, 80, 40, 24);
        g.dispose();
        var e4 = gate.evaluate(edited, key1, 7000L);
        assertEquals(Outcome.CHANGED, e4.outcome());
        assertTrue(e4.shouldEmitFrame());
        assertNotNull(e4.changedRect());
        assertTrue(e4.changedRect().width() < 640);

        // 5. Action occurred forces re-capture even if pixels appear identical
        gate.markActionOccurred();
        var e5 = gate.evaluate(edited, key1, 7100L);
        assertEquals(Outcome.FORCED_ACTION, e5.outcome());
        assertTrue(e5.shouldEmitFrame());

        // 6. Target DPI / bounds change forces re-capture
        var keyDpiChanged = new TargetKey(101L, 5001, 1000L, new Bounds(0, 0, 640, 400), 144);
        var e6 = gate.evaluate(edited, keyDpiChanged, 7200L);
        assertEquals(Outcome.FORCED_TARGET_CHANGE, e6.outcome());
        assertTrue(e6.shouldEmitFrame());
    }

    @Test
    void observationSessionBindsImageAndUiaToSameEpochAndEnforcesExactDpiMapping() {
        var display = new VisionMapping.Display("mon1", new Bounds(0, 0, 1920, 1080), 144); // 150% DPI
        var client = new Bounds(150, 150, 900, 600); // physical = 600*1.5 x 400*1.5
        var mapping = new VisionMapping(
                display, client, 600, 400, 1.0,
                new Bounds(0, 0, 600, 400),
                900, 600, new Bounds(0, 0, 900, 600));

        var session = new ObservationSession(
                "obs_1", 101L, 5001, 1000L, Instant.parse("2026-12-17T03:00:00Z"),
                "win_0123456789abcdef", "uia_fedcba9876543210",
                "pl_0123456789abcdef0123456789abcdef", "a".repeat(64),
                mapping, false, new Bounds(0, 0, 900, 600));

        // Exact matching DPI + bounds projects accurately into physical screen coordinates
        var projected = session.projectImageBox(101L, 5001, 1000L, client, 144, new Bounds(100, 100, 200, 60));
        assertTrue(projected.isPresent());
        assertEquals(250, projected.get().physicalBox().left());
        assertEquals(250, projected.get().physicalBox().top());
        assertEquals(350, projected.get().center().x());

        // DPI drift (144 -> 96) or window move fails closed!
        assertTrue(session.projectImageBox(101L, 5001, 1000L, client, 96, new Bounds(100, 100, 200, 60)).isEmpty());
        assertTrue(session.projectImageBox(101L, 5001, 1000L, new Bounds(200, 150, 900, 600), 144, new Bounds(100, 100, 200, 60)).isEmpty());
    }

    @Test
    void observationEventBufferEnforcesBoundedBackpressureZeroizesAndResetsHealth() {
        var buf = new ObservationEventBuffer(2);
        var key = new ObservationFrameGate.TargetKey(101L, 5001, 1000L, new Bounds(0, 0, 800, 600), 96);
        var f1 = buf.offer(key, Instant.parse("2026-12-21T06:00:00Z"), new byte[]{1, 2, 3, 4}, 2, 2);
        var f2 = buf.offer(key, Instant.parse("2026-12-21T06:00:01Z"), new byte[]{5, 6, 7, 8}, 2, 2);
        assertEquals(2, buf.size());
        assertEquals(0, buf.droppedStaleFrames());

        // Offering 3rd frame drops oldest (f1) and zeroizes its pixel array
        buf.offer(key, Instant.parse("2026-12-21T06:00:02Z"), new byte[]{9, 10, 11, 12}, 2, 2);
        assertEquals(2, buf.size());
        assertEquals(1, buf.droppedStaleFrames());
        assertTrue(f1.cleared);
        assertEquals(0, f1.sizeBytes());

        // pollLatest discards older frame (f2) and returns newest (f3)
        var latest = buf.pollLatest();
        assertNotNull(latest);
        assertArrayEquals(new byte[]{9, 10, 11, 12}, latest.copyPixels());
        assertTrue(f2.cleared);
        assertEquals(2, buf.droppedStaleFrames());
        assertEquals(0, buf.size());
        latest.close();
        assertEquals(0, latest.sizeBytes());

        // Health reset on capture loss/UAC/DPI drift clears pending frames
        var f4 = buf.offer(key, Instant.parse("2026-12-21T06:00:03Z"), new byte[]{13, 14}, 1, 2);
        buf.invalidate(ObservationEventBuffer.Health.DPI_OR_BOUNDS_CHANGED);
        assertEquals(ObservationEventBuffer.Health.DPI_OR_BOUNDS_CHANGED, buf.health());
        assertEquals(0, buf.size());
        assertTrue(f4.cleared);
    }
}
