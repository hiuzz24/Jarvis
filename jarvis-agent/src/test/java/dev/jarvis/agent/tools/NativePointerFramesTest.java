package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import static org.junit.jupiter.api.Assertions.*;
class NativePointerFramesTest {
    @Test void negativeVirtualDesktopCoordinatesAreNormalizedAndEveryEventTagged() {
        var frames=WindowInputController.Win32InputSender.clickInputs(-1920,0,new Bounds(-1920,0,3840,1080));
        assertEquals(3,frames.length);
        assertEquals(0,frames[0].input.mi.dx.intValue());
        assertEquals(0,frames[0].input.mi.dy.intValue());
        assertEquals(0xC001,frames[0].input.mi.dwFlags.intValue());
        assertEquals(2,frames[1].input.mi.dwFlags.intValue());
        assertEquals(4,frames[2].input.mi.dwFlags.intValue());
        for(var frame:frames) { frame.write(); assertEquals(EmergencyStopArbiter.NEXA_INJECTED_TAG,frame.input.mi.dwExtraInfo.longValue()); }
        var edge=WindowInputController.Win32InputSender.clickInputs(1919,1079,new Bounds(-1920,0,3840,1080));
        assertEquals(65535,edge[0].input.mi.dx.intValue()); assertEquals(65535,edge[0].input.mi.dy.intValue());
        assertThrows(IllegalArgumentException.class,()->WindowInputController.Win32InputSender.clickInputs(1920,0,new Bounds(-1920,0,3840,1080)));
    }
}
