package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.POINT;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.VisionObservation.*;
import dev.jarvis.agent.tools.VisionPreflight.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.UUID;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import static org.junit.jupiter.api.Assertions.*;

/** Native identity + private Swing client. Never move the system pointer or dispatch to another app. */
@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_COUNTER_TEST", matches="preview|once")
class NativeCounterTest {
    @Test void privateCounter() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view=new VisionButtonFixtureTest.Surface(new VisionButtonFixtureTest.Layout(96,0,1,0));
            var window=new JFrame("NEXA · Counter fixture");
            window.setUndecorated(true);
            window.setContentPane(view.root);
            window.setSize(360,180);
            window.setLocationRelativeTo(null);
            window.setAlwaysOnTop(true);
            try {
                window.setVisible(true);
                var selected=new WindowInfo(Pointer.nativeValue(Native.getWindowPointer(window)),
                        (int)ProcessHandle.current().pid(),true,false,false,false,"fixture");
                try(var lease=NativeShare.open(selected,window::isShowing)){
                    var probe=new Probe(lease,view);
                    var review=VisionPreflight.preview(probe,probe.binding,"GO",VisionObservationTest::greenExtent,
                            VisionObservationTest::read).orElseThrow();
                    probe.preview=review.challenge();
                    assertTrue(review.verifyOnce());
                    assertFalse(review.verifyOnce());
                    assertEquals("0",view.count.getText());
                    if("once".equals(System.getenv("NEXA_COUNTER_TEST"))){
                        var point=review.challenge().preview().center();
                        assertNotNull(probe.hitTest(point));
                        assertEquals("increment",review.challenge().elementId());
                        int x=probe.localX(point)-view.go.getX(), y=probe.localY(point)-view.go.getY();
                        // Component-local mouse events. No OS-wide input, retries, or remote coordinates.
                        for(int event:new int[]{MouseEvent.MOUSE_PRESSED,MouseEvent.MOUSE_RELEASED})
                            view.go.dispatchEvent(new MouseEvent(view.go,event,System.currentTimeMillis(),
                                    0,x,y,1,false,MouseEvent.BUTTON1));
                        assertEquals("1",view.count.getText());
                        assertEquals(0,view.wrong);
                        System.out.println("NEXA private counter 0 -> 1, wrong=0");
                    }
                }
            } finally {window.dispose();}
        });
    }

    static final class Probe implements Adapter {
        final NativeShare lease;
        final VisionButtonFixtureTest.Surface view;
        final Binding binding;
        final VisionMapping map;
        Challenge preview;
        long seq;
        Probe(NativeShare lease,VisionButtonFixtureTest.Surface view) {
            this.lease=lease;
            this.view=view;
            binding=lease.bind(UUID.randomUUID(),UUID.randomUUID());
            var w=binding.window();
            var rect=new Bounds(0,0,360,180);
            map=new VisionMapping(w.display(),w.client(),360,180,1,rect,360,180,rect);
        }
        public long monotonicMillis(){return System.nanoTime()/1_000_000;}
        public Live live(){
            lease.verify();
            var front=User32.INSTANCE.GetForegroundWindow();
            boolean active=front!=null && Pointer.nativeValue(front.getPointer())==binding.window().hwnd();
            return new Live(active,active,active,List.of(binding));
        }
        public boolean consumeOwnerApproval(Challenge challenge){
            var prior=preview;
            preview=null;
            return challenge.equals(prior);
        }
        public Capture capture(){
            lease.verify();
            var image=new BufferedImage(360,180,BufferedImage.TYPE_INT_RGB);
            var g=image.createGraphics();
            try{view.root.printAll(g);}finally{g.dispose();}
            var b=view.go;
            var bounds=new Bounds(b.getX(),b.getY(),b.getWidth(),b.getHeight());
            var control=new Control(Source.API,"button",b.getText(),bounds,true,b.isEnabled(),b.getName());
            lease.verify();
            return new Capture(++seq,monotonicMillis(),new Frame(binding,image,List.of(control),map));
        }
        int localX(VisionMapping.Pixel p){return (p.x()-map.content().left())*96/map.display().dpi();}
        int localY(VisionMapping.Pixel p){return (p.y()-map.content().top())*96/map.display().dpi();}
        public Hit hitTest(VisionMapping.Pixel p){
            if(!live().matches(binding)||!view.go.isEnabled())return null;
            for(int dx=-2;dx<=2;dx++)for(int dy=-2;dy<=2;dy++){
                var at=new POINT.ByValue();
                at.x=p.x()+dx;
                at.y=p.y()+dy;
                var h=VisionDisplayTest.Fixture.API.WindowFromPoint(at);
                if(h==null||Pointer.nativeValue(h.getPointer())!=binding.window().hwnd())return null;
                var q=new VisionMapping.Pixel(at.x,at.y);
                if(SwingUtilities.getDeepestComponentAt(view.root,localX(q),localY(q))!=view.go)return null;
            }
            return new Hit(binding,map,binding.window().hwnd(),view.go.getName(),p,
                    new Bounds(p.x()-2,p.y()-2,5,5),"button",view.go.getText(),true,true,monotonicMillis());
        }
    }
}
