package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;
import java.awt.image.DataBufferInt;
import static org.junit.jupiter.api.Assertions.*;

class PointerSpriteTest {
    @Test void hotspotStaysAtTheGivenPhysicalPixelOnEitherMonitorAndAtEdges() {
        for (int dpi : new int[] {96,120,144,192,288}) for (int left : new int[] {-1920,0}) {
            var display = new PointerSprite.Display(left,0,left+1920,1080,dpi);
            for (int x : new int[] {left,left+15,left+1024,left+1919})
                for (int y : new int[] {0,200,1079}) {
                    var place = PointerSprite.place(x,y,display);
                    assertEquals(x, place.left()+place.hotX());
                    assertEquals(y, place.top()+place.hotY());
                    assertTrue(place.left() >= left && place.left()+place.width() <= display.right());
                    assertTrue(place.top() >= 0 && place.top()+place.height() <= display.bottom());
                    var arrow = PointerSprite.render(place, PointerSprite.artwork(place,false,-1));
                    assertTrue(arrow.getRGB(place.hotX(),place.hotY()) >>> 24 > 95, "tip overlaps target");
                    int dx = (int)Math.round(5 * place.scale()) * place.side();
                    int dy = (int)Math.round(5 * place.scale()) * place.direction();
                    assertEquals(0xff0a0b0f, arrow.getRGB(place.hotX()+dx,place.hotY()+dy));
                }
            assertThrows(IllegalArgumentException.class, () -> PointerSprite.place(left-1,10,display));
        }
    }

    @Test void roundedInkArrowHasWhiteRimTransparentCornersAndNoBadge() {
        for (int dpi : new int[] {96,120,144,192,288}) {
            var pos = PointerSprite.place(300,200,new PointerSprite.Display(0,0,1920,1080,dpi));
            var image = PointerSprite.render(pos,PointerSprite.artwork(pos,false,-1));
            assertTrue(image.isAlphaPremultiplied());
            int minX = image.getWidth(), minY = image.getHeight(), maxX = -1, maxY = -1;
            int white = 0, shadow = 0;
            for (int x = 0; x < image.getWidth(); x++) for (int y = 0; y < image.getHeight(); y++) {
                int p = image.getRGB(x,y);
                if ((p >>> 24) < 128) {
                    if ((p >>> 24) > 0) shadow++;
                    continue;
                }
                minX = Math.min(minX,x); maxX = Math.max(maxX,x);
                minY = Math.min(minY,y); maxY = Math.max(maxY,y);
                if ((p & 255) > 232 && (p >>> 8 & 255) > 232 && (p >>> 16 & 255) > 232) white++;
                assertTrue(Math.abs((p & 255) - (p >>> 8 & 255)) < 8 && Math.abs((p >>> 16 & 255) - (p >>> 8 & 255)) < 8);
            }
            assertEquals(22 * pos.scale(), maxX-minX+1, 1.5);
            assertEquals(23 * pos.scale(), maxY-minY+1, 1.5);
            assertTrue(white > 10 && shadow > 10);
            assertEquals(0, image.getRGB(0,0));
            assertEquals(0, image.getRGB(pos.hotX()+(int)(18*pos.scale()),pos.hotY()+(int)(18*pos.scale())));
        }
    }

    @Test void pressIsVisibleEvenWhenDownAndUpArriveBetweenFrames() {
        var pos = PointerSprite.place(300,200,new PointerSprite.Display(0,0,1920,1080,120));
        var rest = PointerSprite.artwork(pos,false,-1);
        var click = PointerSprite.artwork(pos,false,75_000_000);
        var image = PointerSprite.render(pos,rest);
        var pulse = PointerSprite.render(pos,click);
        var pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        var active = ((DataBufferInt) pulse.getRaster().getDataBuffer()).getData();
        assertFalse(java.util.Arrays.equals(pixels,active));
        assertTrue(PointerSprite.artwork(pos,true,PointerSprite.PULSE_NS).press() > click.press());
        assertEquals(rest, PointerSprite.artwork(pos,false,PointerSprite.PULSE_NS));
    }

    @Test void motionIsBoundedDoesNotMoveTheSystemPointerAndFadesOnlyAtTheEnd() {
        assertEquals(-133, PointerSprite.interpolate(-133,201,0));
        int halfway = PointerSprite.interpolate(-133,201,PointerSprite.MOVE_NS/2);
        assertTrue(halfway > -133 && halfway < 201);
        assertEquals(201, PointerSprite.interpolate(-133,201,PointerSprite.MOVE_NS));
        assertEquals(255, PointerSprite.opacity(2_000_000_000L));
        assertEquals(0, PointerSprite.opacity(PointerSprite.LIFETIME_NS));
        assertEquals(0, PointerSprite.opacity(Long.MAX_VALUE));
    }
}
