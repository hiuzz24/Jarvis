package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionObservation.*;
import dev.jarvis.agent.tools.VisionPreflight.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import javax.swing.*;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** A private component tree. No window, native input, real share or live permission. */
class VisionButtonFixtureTest {
    record Layout(int dpi, int origin, int column, int row) {}
    record Grant(Challenge preview, String target, int expectedCount) {}

    static Stream<Layout> layouts() {
        return IntStream.of(96,120,144,192).boxed().flatMap(dpi ->
                IntStream.of(-1920,0).boxed().flatMap(origin -> IntStream.range(0,6)
                        .mapToObj(i -> new Layout(dpi,origin,i%3,i/3))));
    }

    static final class Surface implements Adapter {
        final JPanel root = new JPanel(null);
        final JButton go = new JButton("GO") {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(new Color(20,170,70));
                g.fillRect(0,0,getWidth(),getHeight());
                g.setColor(Color.WHITE);
                g.setFont(new Font(Font.MONOSPACED,Font.BOLD,16));
                g.drawString(getText(),8,22);
            }
        };
        final JButton other = new JButton("NO");
        final JLabel count = new JLabel("0");
        final VisionMapping map;
        final Binding share;
        Challenge reviewGrant;
        Grant actionGrant;
        int captures, wrong;
        long now=1000;

        Surface(Layout l) {
            root.setSize(360,180);
            root.setBackground(Color.BLACK);
            go.setBounds(20+120*l.column(),12+90*l.row(),80,36);
            go.setBorderPainted(false);
            go.setName("increment");
            other.setBounds(140,60,80,32);
            root.add(go);
            root.add(other);
            go.addActionListener(e->count.setText(Integer.toString(Integer.parseInt(count.getText())+1)));
            other.addActionListener(e->wrong++);
            var client=new Bounds(l.origin()+100,100,360*l.dpi()/96,180*l.dpi()/96);
            map=new VisionMapping(new VisionMapping.Display("fixture",new Bounds(l.origin(),0,1920,1080),l.dpi()),
                    client,360,180,1,new Bounds(0,0,360,180),360,180,new Bounds(0,0,360,180));
            share=new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
                    new WindowObservation(1,2,Instant.EPOCH,client),"fixture");
        }

        public long monotonicMillis(){return now;}
        public Live live(){return new Live(true,true,true,List.of(share));}
        public boolean consumeOwnerApproval(Challenge challenge){
            var grant=reviewGrant;
            reviewGrant=null;
            return challenge.equals(grant);
        }
        public Capture capture(){
            var pixels=new BufferedImage(360,180,BufferedImage.TYPE_INT_RGB);
            var g=pixels.createGraphics();
            try {root.printAll(g);} finally {g.dispose();}
            var box=new Bounds(go.getX(),go.getY(),go.getWidth(),go.getHeight());
            var control=new Control(Source.API,"button",go.getText(),box,true,go.isEnabled(),go.getName());
            return new Capture(++captures,++now,new Frame(share,pixels,List.of(control),map));
        }
        public Hit hitTest(VisionMapping.Pixel point){
            var client=share.window().client();
            int x=(point.x()-client.left())*96/map.display().dpi();
            int y=(point.y()-client.top())*96/map.display().dpi();
            if(SwingUtilities.getDeepestComponentAt(root,x,y)!=go)return null;
            return new Hit(share,map,share.window().hwnd(),go.getName(),point,
                    new Bounds(point.x()-2,point.y()-2,5,5),"button",go.getText(),go.isEnabled(),true,++now);
        }

        boolean increment(VisionPreflight review){
            var grant=actionGrant;
            actionGrant=null;
            if(grant==null||!grant.preview().equals(review.challenge())||!grant.target().equals(go.getName())
                    ||Integer.parseInt(count.getText())+1!=grant.expectedCount()||!review.verifyOnce())return false;
            go.doClick(0);
            return true;
        }
    }

    @ParameterizedTest @MethodSource("layouts")
    void verifiesEffectSeparatelyFromDispatch(Layout layout) throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var surface=new Surface(layout);
            var review=VisionPreflight.preview(surface,surface.share,"GO",VisionObservationTest::greenExtent,
                    VisionObservationTest::read).orElseThrow();
            surface.reviewGrant=review.challenge();
            assertFalse(surface.increment(review),"preview is not an action permission");
            var receipt=new java.util.ArrayList<Object>();
            surface.go.addActionListener(event->receipt.add(event.getSource()));
            var grant=new Grant(review.challenge(),"increment",1);
            surface.actionGrant=grant;
            assertTrue(surface.increment(review));
            assertFalse(surface.increment(review));
            assertEquals(List.of(surface.go),receipt);
            assertEquals(Integer.toString(grant.expectedCount()),surface.count.getText());
            assertEquals(0,surface.wrong);
        });
    }
}
