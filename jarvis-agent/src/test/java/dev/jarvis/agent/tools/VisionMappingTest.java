package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionMapping.Display;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class VisionMappingTest {
    static final Bounds IMAGE_BOX = new Bounds(65, 45, 30, 20);
    static final Bounds ACTIVE = new Bounds(20, 10, 200, 100);
    static final Bounds CROP = new Bounds(80, 40, 400, 200);

    static VisionMapping mapping(int dpi, double zoom, boolean left) {
        int origin = left ? -2560 : 0;
        var display = new Display(left ? "left" : "right", new Bounds(origin, 0, 2560, 1440), dpi);
        double scale = zoom * dpi / 96.0;
        var content = new Bounds(origin + 100, 100, (int)(640 * scale), (int)(360 * scale));
        return new VisionMapping(display, content, 640, 360, zoom, CROP, 240, 120, ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(ints = {96,120,144,192})
    void mapsResizedCropWithPaddingAndZoomToBothMonitors(int dpi) {
        for (double zoom : new double[]{0.8, 1, 1.25}) {
            for (boolean left : new boolean[]{false, true}) {
                var map = mapping(dpi, zoom, left);
                var client = new Bounds(left ? -2500 : 60, 45, 1800, 1100);
                var preview = map.project(client, IMAGE_BOX).orElseThrow();
                // Fixture button center in the original document is (200,130).
                double scale = dpi / 96.0 * zoom;
                assertEquals((left ? -2460 : 100) + 200 * scale, preview.center().x(), 1.0);
                assertEquals(100 + 130 * scale, preview.center().y(), 1.0);
                assertTrue(VisionMapping.contains(preview.physicalBox(),
                        new Bounds(preview.center().x()-2, preview.center().y()-2, 5, 5)));
            }
        }
    }

    @Test void rejectsPaddingClippedOrTinyTargetsInvalidTransformsAndSpanningClients() {
        var map = mapping(96, 1, false);
        var client = map.content();
        for (var box : new Bounds[]{null, new Bounds(19, 45, 40, 30), new Bounds(200, 90, 21, 20),
                new Bounds(30, 30, 1, 1), new Bounds(25, 30, Integer.MAX_VALUE, 20)})
            assertTrue(map.project(client, box).isEmpty());
        assertFalse(map.valid(client, 239, 120));
        assertFalse(map.valid(new Bounds(-20, 0, 900, 600), 240, 120));
        for (double invalid : new double[]{Double.NaN, 0, 1.25, Double.POSITIVE_INFINITY})
            assertFalse(new VisionMapping(map.display(), client, 640, 360, invalid, CROP, 240, 120, ACTIVE)
                    .valid(client, 240, 120));
        assertFalse(new VisionMapping(map.display(), client, 640, 360, 1, CROP, 240, 120,
                new Bounds(0, 0, 120, 100)).valid(client, 240, 120));
    }
}
