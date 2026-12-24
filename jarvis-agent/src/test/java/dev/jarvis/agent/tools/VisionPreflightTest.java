package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionMapping.Display;
import dev.jarvis.agent.tools.VisionMapping.Pixel;
import dev.jarvis.agent.tools.VisionObservation.*;
import dev.jarvis.agent.tools.VisionPreflight.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class VisionPreflightTest {
    private static final VisionMapping MAP = VisionMappingTest.mapping(120, 1, true);
    private static final WindowObservation WINDOW = new WindowObservation(7, 99, Instant.EPOCH, MAP.content());
    private static final Document DOC = new Document(8, 3, "page-1");
    private static final Binding SHARE = new Binding(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), WINDOW, "A", DOC);
    private static final Bounds BOX = VisionMappingTest.IMAGE_BOX;
    private static final Bounds SAFE = MAP.project(WINDOW.client(), BOX).orElseThrow().physicalBox();

    static final class Fixture implements Adapter {
        long now = 1_000;
        int captures;
        String fault = "";
        Challenge approved;
        final AtomicInteger attempts = new AtomicInteger();

        public long monotonicMillis() { return now; }

        public Live live() {
            return new Live(!fault.equals("policy"), !fault.equals("lock"), !fault.equals("overlay"),
                    switch (fault) {
                        case "revoked" -> List.of();
                        case "ambiguous" -> List.of(SHARE, SHARE);
                        case "device" -> List.of(new Binding(SHARE.owner(), UUID.randomUUID(), SHARE.session(), WINDOW, "A", DOC));
                        case "session" -> List.of(new Binding(SHARE.owner(), SHARE.device(), UUID.randomUUID(), WINDOW, "A", DOC));
                        case "tab" -> List.of(new Binding(SHARE.owner(), SHARE.device(), SHARE.session(), WINDOW, "B", DOC));
                        case "reload" -> List.of(new Binding(SHARE.owner(), SHARE.device(), SHARE.session(),
                                WINDOW, "A", new Document(8, 3, "page-2")));
                        case "reparent" -> List.of(new Binding(SHARE.owner(), SHARE.device(), SHARE.session(),
                                WINDOW, "A", new Document(9, 3, "page-1")));
                        default -> List.of(SHARE);
                    });
        }

        public boolean consumeOwnerApproval(Challenge challenge) {
            attempts.incrementAndGet();
            if (fault.equals("timeout")) now += 31_000;
            return challenge.equals(approved);
        }

        private VisionMapping mapping() {
            return switch (fault) {
                case "missing" -> null;
                case "dpi" -> VisionMappingTest.mapping(144, 1, true);
                case "zoom" -> VisionMappingTest.mapping(120, 1.25, true);
                case "move" -> VisionMappingTest.mapping(120, 1, false);
                case "resolution" -> new VisionMapping(new Display("left", new Bounds(-2560, 0, 2560, 1080), 120),
                        MAP.content(), 640, 360, 1, MAP.crop(), 240, 120, MAP.active());
                case "crop" -> new VisionMapping(MAP.display(), MAP.content(), 640, 360, 1,
                        new Bounds(81, 40, 400, 200), 240, 120, MAP.active());
                default -> MAP;
            };
        }

        public Capture capture() {
            captures++;
            if (fault.equals("unavailable")) throw new IllegalStateException();
            var pixels = new BufferedImage(240, 120, BufferedImage.TYPE_INT_RGB);
            var g = pixels.createGraphics();
            try {
                g.setColor(Color.GREEN);
                g.fillRect(BOX.left(), BOX.top(), BOX.width(), BOX.height());
                g.setColor(Color.WHITE);
                g.drawString("GO", BOX.left()+2, BOX.top()+14);
            } finally {
                g.dispose();
            }
            if (fault.equals("image")) pixels.setRGB(0, 0, Color.WHITE.getRGB());
            var control = new Control(Source.DOM, fault.equals("role") ? "link" : "button", "GO", BOX, true, true,
                    fault.equals("unbound") ? null : fault.equals("mismatch") ? "other" : "a");
            var frame = new Frame(SHARE, pixels, List.of(control), mapping());
            now += 10;
            long at = switch (fault) {
                case "old" -> now - 900;
                case "beforeApproval" -> now - 12;
                case "sameTick" -> now - 10;
                case "future" -> now + 1;
                default -> now;
            };
            return new Capture(fault.equals("replay") ? 1 : captures, at, frame);
        }

        public Hit hitTest(Pixel point) {
            if (fault.equals("missingHit")) return null;
            if (fault.equals("slow")) now += 501;
            var binding = switch (fault) {
                case "pid" -> replaced(7, 98, Instant.EPOCH);
                case "hwnd" -> replaced(8, 99, Instant.EPOCH);
                case "started" -> replaced(7, 99, Instant.ofEpochSecond(1));
                default -> SHARE;
            };
            var hit = new Hit(binding, mapping(), fault.equals("foreground") ? 8 : 7,
                    fault.equals("differentButton") ? "b" : "a", fault.equals("point") ? new Pixel(0, 0) : point,
                    fault.equals("unsafe") ? new Bounds(point.x(), point.y(), 1, 1) : SAFE,
                    fault.equals("hitRole") ? "link" : "button", fault.equals("label") ? "NO" : "GO",
                    !fault.equals("disabled"), !fault.equals("covered"), fault.equals("oldHit") ? now-1 : now);
            if (fault.equals("cancelDuringHit")) fault = "revoked";
            return hit;
        }

        private Binding replaced(long hwnd, int pid, Instant started) {
            return new Binding(SHARE.owner(), SHARE.device(), SHARE.session(),
                    new WindowObservation(hwnd, pid, started, WINDOW.client()), "A", DOC);
        }

        VisionPreflight preview() {
            return VisionPreflight.preview(this, SHARE, "GO", VisionObservationTest::greenExtent,
                    (pixels, region) -> fault.equals("ocr") ? "NO" : "GO").orElseThrow();
        }
    }

    @Test void concurrentVerificationSpendsExactlyOneDecision() {
        var fixture = new Fixture();
        var review = fixture.preview();
        fixture.approved = review.challenge();
        assertEquals(Operation.VERIFY_PREVIEW_ONLY, fixture.approved.operation());
        assertEquals(SHARE, fixture.approved.binding());
        assertEquals(new Pixel(-2210, 262), fixture.approved.preview().center());
        assertEquals(1, IntStream.range(0, 12).parallel().filter(i -> review.verifyOnce()).count());
        assertEquals(1, fixture.attempts.get());
        assertEquals(2, fixture.captures);
    }

    @Test void decisionDoesNotTransferAndDenialCannotBeRetried() {
        var fixture = new Fixture();
        var first = fixture.preview();
        var second = fixture.preview();
        fixture.approved = first.challenge();
        assertFalse(second.verifyOnce());
        fixture.approved = second.challenge();
        assertFalse(second.verifyOnce());
        assertEquals(2, fixture.captures);
        fixture.now += 30_001;
        assertFalse(first.verifyOnce());
        assertEquals(1, fixture.attempts.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"policy","lock","overlay","revoked","ambiguous","device","session","tab","reload","reparent","timeout",
            "missing","dpi","zoom","move","resolution","crop","unavailable","image","role","old","beforeApproval",
            "sameTick","unbound","mismatch","future","replay","missingHit","slow","pid","hwnd","started","foreground","differentButton","point",
            "unsafe","hitRole","label","disabled","covered","oldHit","cancelDuringHit","ocr"})
    void invalidatesChangedOrUnverifiableEvidence(String fault) {
        var fixture = new Fixture();
        var review = fixture.preview();
        fixture.approved = review.challenge();
        fixture.now += 100;
        fixture.fault = fault;
        assertFalse(review.verifyOnce());
        fixture.fault = "";
        assertFalse(review.verifyOnce());
    }

    @ParameterizedTest
    @ValueSource(strings = {"unbound", "mismatch", "missing", "missingHit", "foreground", "unsafe"})
    void noPreviewWithoutIndependentTargetBinding(String fault) {
        var fixture = new Fixture();
        fixture.fault = fault;
        assertTrue(VisionPreflight.preview(fixture, SHARE, "GO", VisionObservationTest::greenExtent,
                (pixels, region) -> "GO").isEmpty());
        assertEquals(0, fixture.attempts.get());
    }

    @Test void noCaptureWhenShareIsRevoked() {
        var fixture = new Fixture();
        fixture.fault = "revoked";
        assertTrue(VisionPreflight.preview(fixture, SHARE, "GO", VisionObservationTest::greenExtent,
                (pixels, region) -> "GO").isEmpty());
        assertEquals(0, fixture.captures);
    }
}
