package dev.jarvis.agent.tools;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_VERIFY_DISPLAY", matches="fixture")
class NativeShareTest {
    @Test void bindOnlyToSelectedNativeWindowAndInvalidatePermanently() {
        var api=User32.INSTANCE;
        var fixture=VisionDisplayTest.Fixture.API;
        var old=fixture.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
        assertNotNull(old);
        var hwnd=fixture.CreateWindowEx(0x08000088,"STATIC","NEXA share",
                0x90000000,80,80,320,160,null,null,null,null);
        try {
            assertNotNull(hwnd);
            var selected=new WindowInfo(Pointer.nativeValue(hwnd.getPointer()),(int)ProcessHandle.current().pid(),
                    true,false,false,false,"fixture");
            var allowed=new AtomicBoolean(true);
            var owner=UUID.randomUUID();
            var device=UUID.randomUUID();
            var share=NativeShare.open(selected,allowed::get);
            var first=share.bind(owner,device);
            assertEquals(selected.hwnd(),first.window().hwnd());
            assertSame(first,share.bind(owner,device));
            assertThrows(ToolFailure.class,()->share.bind(owner,UUID.randomUUID()));
            assertThrows(ToolFailure.class,share::verify);
            var second=NativeShare.open(selected,allowed::get);
            assertNotEquals(first.session(),second.bind(owner,device).session());
            allowed.set(false);
            assertThrows(ToolFailure.class,second::verify);
            allowed.set(true);
            assertThrows(ToolFailure.class,second::verify);
            var third=NativeShare.open(selected,allowed::get);
            assertTrue(api.MoveWindow(hwnd,90,90,320,160,true));
            assertThrows(ToolFailure.class,third::verify);
            assertTrue(api.MoveWindow(hwnd,80,80,320,160,true));
            assertThrows(ToolFailure.class,third::verify);
        } finally {
            if(hwnd!=null)api.DestroyWindow(hwnd);
            fixture.SetThreadDpiAwarenessContext(old);
        }
    }
}
