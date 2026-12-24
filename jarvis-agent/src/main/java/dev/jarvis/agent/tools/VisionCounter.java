package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import javax.swing.*;
import java.awt.*;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/** Private, manual-only calibration surface. Never accepts coordinates, labels or window handles. */
final class VisionCounter {
    interface Hit extends StdCallLibrary {
        Hit API=Native.load("user32",Hit.class);
        HWND WindowFromPoint(POINT.ByValue at);
    }

    void close() {
        SwingUtilities.invokeLater(()->{
            if(active!=null) active.close();
            active=null;
        });
    }

    private Session active; // EDT only

    private static boolean foreground(Session session){
        var hwnd=User32.INSTANCE.GetForegroundWindow();
        return hwnd!=null && Pointer.nativeValue(hwnd.getPointer())==session.target.hwnd();
    }

    JsonNode execute(Map<String,String> args, BooleanSupplier permit) throws Exception {
        // Approval can leave the NEXA dialog in front. Never steal focus from another application.
        boolean increment="increment".equals(args.get("action"));
        Session prepared=null;
        if(increment){
            var claim=new FutureTask<Session>(()->{
                var previous=active;
                active=null;
                if(previous==null)throw denied();
                return previous;
            });
            SwingUtilities.invokeLater(claim);
            try { prepared=claim.get(); }
            catch(java.util.concurrent.ExecutionException failure){throw denied();}
            final Session selected=prepared;
            try {
                if(!selected.id.equals(args.get("session")))throw denied();
                long until=System.nanoTime()+7_000_000_000L;
                while(!foreground(selected)){
                    WindowsTools.check(permit);
                    if(!selected.frame.isShowing()||!WindowsDesktop.unlocked()||System.nanoTime()>=until)throw denied();
                    Thread.sleep(60);
                }
            } catch(RuntimeException|InterruptedException failure){
                SwingUtilities.invokeLater(selected::close);
                throw failure;
            }
        }
        final Session session=prepared;
        var task = new FutureTask<JsonNode>(() -> {
            WindowsTools.check(permit);
            if (!WindowsDesktop.unlocked()) throw denied();
            if ("open".equals(args.get("action"))) {
                if (active!=null) active.close();
                active=new Session();
                return WindowsTools.JSON.objectNode().put("count",0);
            }
            if (!increment || session==null) throw denied();
            try {
                session.check(args.get("session"),permit);
                if(!foreground(session)||!session.frame.isActive())throw denied();
                // This owned Swing control has an API. Never synthesize system input in production.
                session.button.doClick(0);
                if (session.value!=1 || !"1".equals(session.count.getText())) throw denied();
                return WindowsTools.JSON.objectNode().put("count",1);
            } finally {
                if (session.value==0) session.close();
                else { session.expire.setInitialDelay(3000); session.expire.restart(); }
            }
        });
        SwingUtilities.invokeLater(task);
        try { return task.get(); }
        catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof ToolFailure failure) throw failure;
            throw e;
        } catch (InterruptedException e) {
            task.cancel(false);
            throw e;
        }
    }

    private static ToolFailure denied(){return new ToolFailure(Error.ACCESS_DENIED);}

    static final class Session {
        final JFrame frame=new JFrame("NEXA · Vision");
        final JButton button=new JButton("+1");
        final JLabel count=new JLabel("0",SwingConstants.CENTER);
        final String id=UUID.randomUUID().toString().replace("-","");
        final long created=System.nanoTime();
        final NativeShare lease;
        final WindowInfo target;
        final javax.swing.Timer expire=new javax.swing.Timer(120_000,e->close());
        int value;

        Session(){
            frame.setUndecorated(true);
            frame.setResizable(false);
            frame.setAlwaysOnTop(true);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            var panel=new JPanel(null){
                @Override protected void paintComponent(Graphics g){
                    super.paintComponent(g);
                    String bits="a5c3"+id+"39da";
                    for(int i=0;i<160;i++){
                        int nibble=Character.digit(bits.charAt(i/4),16);
                        g.setColor((nibble & (8>>(i%4)))==0?Color.BLACK:Color.WHITE);
                        g.fillRect(80+i%16*20,20+i/16*18,20,18);
                    }
                }
            };
            panel.setBackground(new Color(46,53,79));
            var close=new JButton("×");
            close.setBounds(420,10,50,36);
            close.addActionListener(e->close());
            panel.add(close);
            count.setForeground(Color.WHITE);
            count.setBounds(96,212,80,48);
            count.setFont(new Font("Dialog",Font.BOLD,22));
            panel.add(count);
            button.setBounds(180,212,120,48);
            button.addActionListener(e->{value++;count.setText(Integer.toString(value));button.setEnabled(false);});
            panel.add(button);
            var label=new JLabel("NEXA · Bộ đếm thử · Tự đóng sau 2 phút",SwingConstants.CENTER);
            label.setForeground(Color.WHITE);
            label.setBounds(0,266,480,26);
            panel.add(label);
            frame.setContentPane(panel);
            frame.setSize(480,300);
            var area=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            frame.setLocation(area.x+area.width-496,area.y+30);
            try {
                frame.setVisible(true);
                target=new WindowInfo(Pointer.nativeValue(Native.getWindowPointer(frame)),
                        (int)ProcessHandle.current().pid(),true,false,false,false,"fixture");
                lease=NativeShare.open(target,()->frame.isShowing() && WindowsDesktop.unlocked());
                expire.setRepeats(false);
                expire.start();
            } catch(RuntimeException|LinkageError failure){frame.dispose();throw failure;}
        }

        Point check(String observed,BooleanSupplier permit){
            WindowsTools.check(permit);
            if (!id.equals(observed) || System.nanoTime()-created>=120_000_000_000L
                    || value!=0 || !button.isEnabled() || !button.isShowing()) throw denied();
            lease.verify();
            var evidence=WindowObservation.read(target);
            var client=evidence.client();
            int x=client.left()+client.width()/2;
            int y=client.top()+(int)Math.round(236.0*client.height()/300);
            if (SwingUtilities.getDeepestComponentAt(frame.getContentPane(),240,236)!=button) throw denied();
            for(int i=-2;i<=2;i++)for(int j=-2;j<=2;j++){
                var point=new POINT.ByValue();
                point.x=x+i;
                point.y=y+j;
                HWND hit=Hit.API.WindowFromPoint(point);
                if(hit==null || Pointer.nativeValue(hit.getPointer())!=target.hwnd())throw denied();
            }
            lease.verify();
            WindowsTools.check(permit);
            return new Point(x,y);
        }

        void close(){expire.stop();lease.close();frame.dispose();}
    }
}
