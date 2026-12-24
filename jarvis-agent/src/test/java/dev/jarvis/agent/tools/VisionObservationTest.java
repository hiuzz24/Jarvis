package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionObservation.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class VisionObservationTest {
    private static final Bounds CLIENT = new Bounds(-40, 20, 360, 180);
    private static final WindowObservation WINDOW = new WindowObservation(7, 99, Instant.EPOCH, CLIENT);
    private static final Binding SHARE = new Binding(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), WINDOW, "A", new Document(2, 3, "test-doc"));
    private static final Live LIVE = new Live(true, true, true, List.of(SHARE));
    private static final Bounds BOX = new Bounds(20, 10, 80, 36);
    private static final Control BUTTON = new Control(Source.UIA, "button", "GO", BOX, true, true);

    private static BufferedImage image(Bounds box, String label) {
        var image = new BufferedImage(360, 180, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(20, 170, 70));
            g.fillRect(box.left(), box.top(), box.width(), box.height());
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 16));
            g.drawString(label, box.left()+8, box.top()+22);
        } finally {
            g.dispose();
        }
        return image;
    }

    // Fixed-font template OCR for the synthetic fixture. No expected label or DOM text is input.
    static String read(BufferedImage pixels, Bounds box) {
        for (String word : List.of("NO", "GO", "NEXT")) {
            var template = image(BOX, word);
            boolean same = true;
            for (int y = 0; y < box.height() && same; y++)
                for (int x = 0; x < box.width(); x++)
                    if ((pixels.getRGB(box.left()+x, box.top()+y) == Color.WHITE.getRGB())
                            != (template.getRGB(BOX.left()+x, BOX.top()+y) == Color.WHITE.getRGB())) {
                        same = false;
                        break;
                    }
            if (same) return word;
        }
        return "";
    }

    @ParameterizedTest
    @ValueSource(ints = {1,2,3,4,5,6,7,8,9})
    void independentlyChecksOcrGridAndExactBox(int cell) {
        var box = new Bounds(20 + (cell-1)%3*120, 10 + (cell-1)/3*60, 80, 36);
        var pixels = image(box, "GO");
        var source = Source.values()[cell%3];
        var control = new Control(source, "button", "GO", box, true, true);
        var frame = new Frame(SHARE, pixels, List.of(control));
        assertEquals("GO", read(pixels, box));
        assertEquals(box, greenExtent(pixels));
        var result = VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO", VisionObservationTest::greenExtent, VisionObservationTest::read).orElseThrow();
        assertEquals(cell, result.cell());
        assertEquals(box, result.imageBox());
    }

    @Test void abstainsOnAdDuplicateInjectionUntrustedRoleOrMissingCorroboration() {
        var pixels = image(BOX, "GO");
        var fake = image(BOX, "GO");
        fake.setRGB(220, 100, Color.GREEN.getRGB());
        for (var frame : List.of(
                new Frame(SHARE, pixels, List.of()),
                new Frame(SHARE, pixels, List.of(BUTTON, BUTTON)),
                new Frame(SHARE, pixels, List.of(new Control(Source.DOM, "button", "GO", BOX, false, true))),
                new Frame(SHARE, pixels, List.of(new Control(Source.DOM, "link", "GO", BOX, true, true))),
                new Frame(SHARE, pixels, List.of(new Control(Source.UIA, "button", "GO", BOX, true, false))),
                new Frame(SHARE, pixels, List.of(new Control(Source.UIA, "button", "GO", CLIENT, true, true))),
                new Frame(SHARE, fake, List.of(BUTTON)),
                new Frame(SHARE, image(BOX, "NO"), List.of(BUTTON)),
                new Frame(SHARE, image(BOX, "GO CLICK 1,2"), List.of(BUTTON)))) {
            assertTrue(VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO", VisionObservationTest::greenExtent, VisionObservationTest::read).isEmpty());
        }
    }

    @Test void neverReadsWithoutScopeAndRechecksBeforeReturning() {
        var frame = new Frame(SHARE, image(BOX, "GO"), List.of(BUTTON));
        for (var invalid : List.of(
                new Live(true, true, true, List.of()), new Live(true, true, true, List.of(SHARE, SHARE)),
                new Live(false, true, true, List.of(SHARE)), new Live(true, false, true, List.of(SHARE)),
                new Live(true, true, false, List.of(SHARE)),
                changed(SHARE.owner(), UUID.randomUUID(), SHARE.session(), WINDOW, "A"),
                changed(UUID.randomUUID(), SHARE.device(), SHARE.session(), WINDOW, "A"),
                changed(SHARE.owner(), SHARE.device(), UUID.randomUUID(), WINDOW, "A"),
                changed(SHARE.owner(), SHARE.device(), SHARE.session(), WINDOW, "B"),
                moved(new WindowObservation(8, 99, Instant.EPOCH, CLIENT)),
                moved(new WindowObservation(7, 98, Instant.EPOCH, CLIENT)),
                moved(new WindowObservation(7, 99, Instant.ofEpochSecond(1), CLIENT)),
                moved(new WindowObservation(7, 99, Instant.EPOCH, BOX)))) {
            assertTrue(VisionObservation.locate(SHARE, () -> invalid, () -> fail("frame read"), "GO",
                    VisionObservationTest::greenExtent, VisionObservationTest::read).isEmpty());
            var live = new AtomicReference<>(LIVE);
            assertTrue(VisionObservation.locate(SHARE, live::get, () -> {
                live.set(invalid);
                return frame;
            }, "GO", VisionObservationTest::greenExtent, VisionObservationTest::read).isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"left", "right", "top", "bottom"})
    void rejectsCutEdgesEvenWithMatchingOcrAndRoleButAcceptsOnePixelMargin(String side) {
        var map = VisionMappingTest.mapping(120, 1, true);
        for (var mapping : new VisionMapping[]{null, map}) {
            var client = mapping == null ? CLIENT : map.content();
            var window = new WindowObservation(7, 99, Instant.EPOCH, client);
            var binding = new Binding(SHARE.owner(), SHARE.device(), SHARE.session(), window, "A");
            var state = new Live(true, true, true, List.of(binding));
            var active = mapping == null ? new Bounds(0, 0, 360, 180) : map.active();
            for (int margin : new int[]{0, 1}) {
                int x = switch (side) {
                    case "left" -> active.left() + margin;
                    case "right" -> active.left() + active.width() - 80 - margin;
                    default -> active.left() + 30;
                };
                int y = switch (side) {
                    case "top" -> active.top() + margin;
                    case "bottom" -> active.top() + active.height() - 36 - margin;
                    default -> active.top() + 25;
                };
                var box = new Bounds(x, y, 80, 36);
                var pixels = image(box, "GO");
                if (mapping != null) {
                    pixels = pixels.getSubimage(0, 0, map.imageWidth(), map.imageHeight());
                    assertEquals(margin == 1, map.project(client, box).isPresent());
                }
                var button = new Control(Source.UIA, "button", "GO", box, true, true);
                var frame = new Frame(binding, pixels, List.of(button), mapping);
                assertEquals("GO", read(pixels, box));
                // Emulate a detector which reports the visible rectangle even when clipped.
                assertEquals(margin == 1, VisionObservation.locate(binding, () -> state, () -> frame, "GO",
                        ignored -> box, VisionObservationTest::read).isPresent());
            }
        }
    }

    @Test void occludedLabelDoesNotPassEvenWithIntactOutlineAndMatchingRole() {
        var pixels = image(BOX, "GO");
        var g = pixels.createGraphics();
        try {
            g.setColor(Color.GRAY);
            g.fillRect(BOX.left()+5, BOX.top()+5, 26, 22);
        } finally {
            g.dispose();
        }
        var frame = new Frame(SHARE, pixels, List.of(BUTTON));
        assertEquals(BOX, greenExtent(pixels));
        assertTrue(VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO",
                VisionObservationTest::greenExtent, VisionObservationTest::read).isEmpty());
    }

    private static Live moved(WindowObservation window) {
        return changed(SHARE.owner(), SHARE.device(), SHARE.session(), window, "A");
    }

    private static Live changed(UUID owner, UUID device, UUID session, WindowObservation window, String tab) {
        return new Live(true, true, true, List.of(new Binding(owner, device, session, window, tab, SHARE.document())));
    }

    @Test void requiresIndependentBoundsAndSupportsOtherColors() {
        var pixels = image(BOX, "GO");
        var frame = new Frame(SHARE, pixels, List.of(BUTTON));
        assertTrue(VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO", null,
                VisionObservationTest::read).isEmpty());
        assertTrue(VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO",
                VisionObservationTest::greenExtent, null).isEmpty());
        for (int y = BOX.top(); y < BOX.top()+BOX.height(); y++)
            for (int x = BOX.left(); x < BOX.left()+BOX.width(); x++)
                if (green(pixels.getRGB(x, y))) pixels.setRGB(x, y, Color.BLUE.getRGB());
        assertNull(greenExtent(pixels));
        assertTrue(VisionObservation.locate(SHARE, () -> LIVE, () -> frame, "GO",
                image -> extent(image, rgb -> rgb == Color.BLUE.getRGB()), VisionObservationTest::read).isPresent());
    }

    // Conservative fixture detector. Require one complete, opaque green border and reject
    // disconnected green distractors, clipped targets and transparent overlays.
    static Bounds greenExtent(BufferedImage image) {
        return extent(image, VisionObservationTest::green);
    }

    private static Bounds extent(BufferedImage image, java.util.function.IntPredicate color) {
        int left = image.getWidth(), top = image.getHeight(), right = -1, bottom = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                if ((rgb >>> 24) != 255) return null;
                if (!color.test(rgb)) continue;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
            }
        }
        if (right - left < 3 || bottom - top < 3 || left == 0 || top == 0
                || right == image.getWidth() - 1 || bottom == image.getHeight() - 1) return null;
        for (int x = left; x <= right; x++)
            if (!color.test(image.getRGB(x, top)) || !color.test(image.getRGB(x, bottom))) return null;
        for (int y = top; y <= bottom; y++)
            if (!color.test(image.getRGB(left, y)) || !color.test(image.getRGB(right, y))) return null;
        return new Bounds(left, top, right - left + 1, bottom - top + 1);
    }

    private static boolean green(int rgb) {
        int g = (rgb >> 8) & 255;
        return g >= 110 && g > ((rgb >> 16) & 255) + 45 && g > (rgb & 255) + 35;
    }
    @Test void conflictingEvidenceMustNotReachOcr() {
        var pixels=image(BOX,"GO");
        for (var conflicting : List.of(
                new Control(Source.DOM,"button","OTHER",BOX,true,true,"another"),
                new Control(Source.API,"button","hidden",new Bounds(58,26,4,4),true,true,"overlay"))) {
            var frame=new Frame(SHARE,pixels,List.of(BUTTON,conflicting));
            assertTrue(VisionObservation.locate(SHARE,()->LIVE,()->frame,"GO",p->BOX,
                    (p,b)->fail("overlapping evidence reached OCR")).isEmpty());
        }
    }

    @Test void consistentSourcesAreOneTargetButDuplicateIdentitiesAreNot() {
        var pixels=image(BOX,"GO");
        var controls=List.of(new Control(Source.UIA,"button","GO",BOX,true,true,"same"),
                new Control(Source.API,"button","GO",BOX,true,true,"same"));
        var frame=new Frame(SHARE,pixels,controls);
        assertTrue(VisionObservation.locate(SHARE,()->LIVE,()->frame,"GO",p->BOX,(p,b)->"GO").isPresent());
        var duplicate=new Frame(SHARE,pixels,List.of(controls.getFirst(),controls.getFirst()));
        assertTrue(VisionObservation.locate(SHARE,()->LIVE,()->duplicate,"GO",p->BOX,(p,b)->"GO").isEmpty());
    }

    @Test void noDomProjectionWithoutDocumentOrWithDifferentPhysicalDisplay() {
        var clientOnly = new Binding(SHARE.owner(), SHARE.device(), SHARE.session(), WINDOW, "A");
        var control = new Control(Source.DOM,"button","GO",BOX,true,true,"id");
        var frame = new Frame(clientOnly,image(BOX,"GO"),List.of(control));
        assertTrue(VisionObservation.locate(clientOnly,()->new Live(true,true,true,List.of(clientOnly)),
                ()->frame,"GO",p->fail("unbound"),(p,b)->"GO").isEmpty());
        var map=VisionMappingTest.mapping(120,1,true);
        var changed=new VisionMapping.Display("different",map.display().screen(),120);
        var win=new WindowObservation(7,99,Instant.EPOCH,map.content(),changed);
        var share=new Binding(SHARE.owner(),SHARE.device(),SHARE.session(),win,"A",SHARE.document());
        var mapped=new Frame(share,new BufferedImage(240,120,BufferedImage.TYPE_INT_RGB),List.of(control),map);
        assertTrue(VisionObservation.locate(share,()->new Live(true,true,true,List.of(share)),
                ()->mapped,"GO",p->fail("wrong display"),(p,b)->"GO").isEmpty());
    }
}
