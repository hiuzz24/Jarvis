package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

// Only synthetic controls owned by this process. Read coordinates, never inject input.
@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_VERIFY_DISPLAY", matches="fixture")
class VisionDisplayTest {
    interface Fixture extends StdCallLibrary {
        Fixture API = Native.load("user32", Fixture.class, W32APIOptions.UNICODE_OPTIONS);
        Pointer SetThreadDpiAwarenessContext(Pointer value);
        HWND CreateWindowEx(int ex,String type,String name,int style,int x,int y,int w,int h,
                            HWND parent,Pointer menu,Pointer instance,Pointer parameter);
        HWND WindowFromPoint(POINT.ByValue at);
    }

    @Test void measureEachAttachedMonitor() {
        var previous=Fixture.API.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
        assertNotNull(previous,"DPI context error "+Native.getLastError());
        try {
            var areas=new ArrayList<Bounds>();
            User32.INSTANCE.EnumDisplayMonitors(null,null,(handle,dc,rect,data)->{
                var info=new WinUser.MONITORINFO();
                if(User32.INSTANCE.GetMonitorInfo(handle,info).booleanValue())areas.add(Bounds.of(info.rcWork));
                return 1;
            },null);
            assertFalse(areas.isEmpty());
            System.out.println("NEXA displays="+areas.size());
            for(var area:areas) for(double zoom:new double[]{0.8,1,1.25}) measure(area,zoom);
            if(areas.size()>1) crossing(areas.get(0),areas.get(1));
        } finally {
            assertNotNull(Fixture.API.SetThreadDpiAwarenessContext(previous));
        }
    }

    private void crossing(Bounds first, Bounds second) {
        var api=User32.INSTANCE;
        var parent=Fixture.API.CreateWindowEx(0x08000088,"STATIC","NEXA display change",
                0x90000000,first.left()+100,first.top()+100,240,120,null,null,null,null);
        assertNotNull(parent);
        try {
            var info=new WindowInfo(Pointer.nativeValue(parent.getPointer()),(int)ProcessHandle.current().pid(),
                    true,false,false,false,"fixture");
            var original=WindowObservation.read(info);
            assertTrue(api.MoveWindow(parent,second.left()+100,second.top()+100,240,120,true));
            var moved=WindowObservation.read(info);
            assertNotEquals(original.display().id(),moved.display().id());
            var a=original.display().screen();
            var b=moved.display().screen();
            int left=Math.max(a.left(),b.left()), top=Math.max(a.top(),b.top());
            int right=Math.min(a.left()+a.width(),b.left()+b.width());
            int bottom=Math.min(a.top()+a.height(),b.top()+b.height());
            if(right==left && bottom-top>=120){
                assertTrue(api.MoveWindow(parent,left-120,top,240,120,true));
            }else if(bottom==top && right-left>=240){
                assertTrue(api.MoveWindow(parent,left,top-60,240,120,true));
            }else{
                System.out.println("NEXA moved=changed spanning=not-adjacent");
                return;
            }
            var rect=new RECT();
            assertTrue(api.GetClientRect(parent,rect));
            var origin=new POINT();
            assertTrue(WindowObservation.Coordinates.INSTANCE.ClientToScreen(parent,origin));
            var client=new Bounds(origin.x,origin.y,rect.right,rect.bottom);
            assertFalse(VisionMapping.contains(a,client));
            assertFalse(VisionMapping.contains(b,client));
            assertThrows(ToolFailure.class,()->WindowObservation.read(info));
            System.out.println("NEXA moved=changed spanning=stopped");
        }finally{api.DestroyWindow(parent);}
    }

    private void measure(Bounds area, double zoom) {
        var api=User32.INSTANCE;
        int x=area.left()+area.width()/2-160, y=area.top()+area.height()/2-90;
        // WS_EX_NOACTIVATE | TOOLWINDOW | TOPMOST, WS_POPUP | VISIBLE
        var parent=Fixture.API.CreateWindowEx(0x08000088,"STATIC","NEXA DPI fixture",
                0x90000000,x,y,320,180,null,null,null,null);
        assertNotNull(parent);
        try {
            var info=new WindowInfo(Pointer.nativeValue(parent.getPointer()),(int)ProcessHandle.current().pid(),
                    true,false,false,false,"fixture");
            int dpi=WindowObservation.Coordinates.INSTANCE.GetDpiForWindow(parent);
            double scale=zoom*dpi/96;
            int width=(int)Math.round(640*scale), height=(int)Math.round(360*scale);
            assertTrue(width<=area.width() && height<=area.height());
            assertTrue(api.MoveWindow(parent,area.left()+(area.width()-width)/2,area.top()+(area.height()-height)/2,width,height,true));
            var observation=WindowObservation.read(info);
            var client=observation.client();
            assertEquals(dpi,observation.display().dpi());
            var map=new VisionMapping(observation.display(),client,640,360,zoom,
                    VisionMappingTest.CROP,240,120,VisionMappingTest.ACTIVE);
            var preview=map.project(client,VisionMappingTest.IMAGE_BOX).orElseThrow();
            // Independent ground truth: native child at logical (170,110), size 60 x 40.
            var button=Fixture.API.CreateWindowEx(0,"BUTTON","GO",0x50000000,
                    (int)Math.round(170*scale),(int)Math.round(110*scale),(int)Math.round(60*scale),
                    (int)Math.round(40*scale),parent,null,null,null);
            assertNotNull(button);
            var rect=new RECT();
            assertTrue(api.GetWindowRect(button,rect));
            int dx=Math.abs(preview.center().x()-(rect.left+rect.right)/2);
            int dy=Math.abs(preview.center().y()-(rect.top+rect.bottom)/2);
            assertTrue(dx<=1 && dy<=1);
            for(int i=-2;i<=2;i++)for(int j=-2;j<=2;j++){
                var at=new POINT.ByValue();
                at.x=preview.center().x()+i;
                at.y=preview.center().y()+j;
                assertEquals(button,Fixture.API.WindowFromPoint(at));
            }
            assertEquals(observation,WindowObservation.read(info));
            assertTrue(api.MoveWindow(parent,client.left(),client.top(),width-10,height-10,true));
            assertNotEquals(observation,WindowObservation.read(info));
            System.out.printf("NEXA dpi=%d zoom=%.2f negativeOrigin=%s dx=%d dy=%d safe=25/25 resize=stopped%n",
                    dpi,zoom,area.left()<0||area.top()<0,dx,dy);
        }finally{api.DestroyWindow(parent);}
    }
}
