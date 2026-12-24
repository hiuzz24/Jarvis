package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.awt.image.BufferedImage;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;
class Win32ClientCaptureTest {
    @Test void invalidOrOversizedClientFailsBeforeAcquiringAnyDesktopDc() {
        assertThrows(ToolFailure.class,()->Win32ClientCapture.capture(new WindowObservation(0,1,Instant.EPOCH,new Bounds(0,0,100,100))));
        assertThrows(ToolFailure.class,()->Win32ClientCapture.capture(new WindowObservation(1,1,Instant.EPOCH,new Bounds(0,0,100000,100000))));
    }
    @Test void capturedPixelBufferIsZeroedAfterUse() {
        var image=new BufferedImage(20,20,BufferedImage.TYPE_INT_RGB);image.setRGB(4,5,0xAB1234);
        WindowsVisionCapture.clearImage(image);
        for(int pixel:((java.awt.image.DataBufferInt)image.getRaster().getDataBuffer()).getData())assertEquals(0,pixel);
    }
}
