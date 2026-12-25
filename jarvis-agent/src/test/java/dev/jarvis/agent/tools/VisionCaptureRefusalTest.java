package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowSource;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** SearchHost P0: a refused capture names its layer and becomes a receipt the loop can recover from. */
class VisionCaptureRefusalTest {
    private static final String REF = "pl_0123456789abcdef0123456789abcdef";
    private static final BooleanSupplier PERMIT = () -> true;

    static final class OneWindow implements WindowSource {
        final WindowCandidate searchHost = new WindowCandidate(501L, 77, 1000L,
                "C:\\Apps\\SearchHost.exe", "Search", true, false, false, false, false);
        @Override public List<WindowCandidate> listTopLevelWindows() { return List.of(searchHost); }
        @Override public Optional<WindowCandidate> findWindow(long hwnd) { return hwnd == 501L ? Optional.of(searchHost) : Optional.empty(); }
        @Override public long foregroundHwnd() { return 501L; }
    }

    private static WindowsVisionCapture vision(CaptureRefused refusal, AtomicBoolean uploaded) {
        return new WindowsVisionCapture(new OneWindow(),
                (target, permit) -> { throw refusal; },
                (ref, jpeg, permit) -> { uploaded.set(true); throw new AssertionError("no upload"); },
                (target, permit) -> false, () -> true, List::of, 9999L);
    }

    @Test
    void blackFrameWithUnknownAffinityIsARecoverableReceiptNotABareAccessDenied() throws Exception {
        var uploaded = new AtomicBoolean();
        var out = vision(new CaptureRefused(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN, "lastError=5"), uploaded)
                .capture("searchhost", REF, PERMIT);
        assertEquals("OCCLUDED", out.path("status").asText());
        assertEquals("DISPLAY_AFFINITY_UNKNOWN", out.path("reason").asText());
        assertEquals("", out.path("payloadRef").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", out), out.toString());
        assertFalse(uploaded.get());
    }

    @Test
    void eachLayerKeepsItsOwnStatus() throws Exception {
        var uploaded = new AtomicBoolean();
        var prot = vision(new CaptureRefused(CaptureRefused.CAPTURE_PROTECTED, "affinity=0x11"), uploaded).capture("searchhost", REF, PERMIT);
        assertEquals("CAPTURE_PROTECTED", prot.path("reason").asText());
        var scope = vision(new CaptureRefused(CaptureRefused.FULL_DESKTOP_SCOPE_NOT_GRANTED, ""), uploaded).capture("searchhost", REF, PERMIT);
        assertEquals("NOT_FOUND", scope.path("status").asText());
        var priv = vision(new CaptureRefused(CaptureRefused.DESKTOP_CONTAINS_PRIVATE_SURFACE, ""), uploaded).capture("searchhost", REF, PERMIT);
        assertEquals("PRIVATE", priv.path("status").asText());
        for (var o : List.of(prot, scope, priv)) assertTrue(ToolCatalog.validOutput("window_vision_read", o), o.toString());
        assertFalse(uploaded.get());
    }

    @Test
    void blackClientFrameNeverFallsBackToAScreenCropWhenProtectionIsUnknown() {
        var obs = new WindowObservation(501L, 77, Instant.ofEpochMilli(1000), new WindowLayout.Bounds(0, 0, 64, 48),
                new VisionMapping.Display("m1", new WindowLayout.Bounds(0, 0, 1280, 720), 96));
        var cropped = new AtomicBoolean();
        var refused = assertThrows(CaptureRefused.class, () -> Win32ClientCapture.captureWithFallback(obs,
                () -> new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB),
                b -> { cropped.set(true); return new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB); },
                () -> new CaptureRefused(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN, "lastError=5"), () -> true));
        assertEquals(Error.ACCESS_DENIED, refused.code);
        assertEquals(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN, refused.reason);
        assertTrue(refused.evidence.contains("UNIFORM_BLACK") && refused.evidence.contains("lastError=5"));
        assertFalse(cropped.get());
    }
}
