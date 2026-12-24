package dev.jarvis.agent.tools;

import com.sun.jna.*;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.win32.*;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Display-only desktop pointer feedback. Never emits input or grants a tool permission.
 * One coalesced frame, no-activate/disabled/click-through window, permit generation, bounded TTL.
 */
final class NativePointerOverlay implements AutoCloseable {
    record Event(int x,int y,boolean held) {}
    private record Frame(Event event,long expires,Object scope) {}
    interface PaintApi extends StdCallLibrary {
        PaintApi INSTANCE=Native.load("user32",PaintApi.class,W32APIOptions.DEFAULT_OPTIONS);
        Pointer SetThreadDpiAwarenessContext(Pointer context);
        HDC BeginPaint(HWND hwnd,Pointer paint);boolean EndPaint(HWND hwnd,Pointer paint);
        boolean EnableWindow(HWND hwnd,boolean enabled);int FillRect(HDC dc,RECT rect,HBRUSH brush);
    }
    interface Drawing extends StdCallLibrary {
        Drawing INSTANCE=Native.load("gdi32",Drawing.class,W32APIOptions.DEFAULT_OPTIONS);
        HBRUSH CreateSolidBrush(int color);boolean Ellipse(HDC dc,int l,int t,int r,int b);
        int SetTextColor(HDC dc,int color);int SetBkMode(HDC dc,int mode);
        boolean TextOutW(HDC dc,int x,int y,WString text,int length);
    }
    private final AtomicReference<Frame> latest=new AtomicReference<>();
    private final AtomicLong painted=new AtomicLong(),published=new AtomicLong(),failures=new AtomicLong(),stage=new AtomicLong(),nativeError=new AtomicLong(),showAttempts=new AtomicLong();
    private volatile Object scope;private volatile HWND window;private volatile boolean closed;
    private volatile Thread thread;private volatile BooleanSupplier permit=()->false;
    private volatile Event displayed=new Event(0,0,false);
    synchronized Consumer<Event> begin(BooleanSupplier allowed){
        if(closed)return e->{};Object token=new Object();scope=token;permit=allowed;latest.set(null);
        if(thread==null){thread=Thread.ofPlatform().daemon().name("nexa-pointer-feedback").start(this::run);}
        return e->{try{if(!closed&&scope==token&&allowed.getAsBoolean()){published.incrementAndGet();latest.set(new Frame(e,System.nanoTime()+700_000_000L,token));}}catch(RuntimeException ignored){}};
    }
    void clear(){scope=null;latest.set(null);}
    boolean hideAndAwait(){clear();long end=System.nanoTime()+300_000_000L;while(System.nanoTime()<end){HWND h=window;if(h==null||!User32.INSTANCE.IsWindowVisible(h))return true;try{Thread.sleep(5);}catch(InterruptedException stopped){Thread.currentThread().interrupt();return false;}}return false;}
    long hwnd(){HWND h=window;return h==null?0:Pointer.nativeValue(h.getPointer());}
    Map<String,Long> diagnostics(){return Map.of("published",published.get(),"painted",painted.get(),"failures",failures.get(),"hwnd",hwnd(),"stage",stage.get(),"win32Error",nativeError.get(),"showAttempts",showAttempts.get());}
    private void run(){
        var api=User32.INSTANCE;String name="NexaPointer_"+UUID.randomUUID().toString().replace("-","");
        HINSTANCE instance=new HINSTANCE();instance.setPointer(Kernel32.INSTANCE.GetModuleHandle(null).getPointer());
        WinUser.WindowProc callback=(h,msg,w,l)->{
            if(msg==0x0084)return new LRESULT(-1); // HTTRANSPARENT; disabled window is also skipped by WindowFromPoint.
            if(msg==0x000F){paint(h);return new LRESULT(0);}
            return api.DefWindowProc(h,msg,w,l);
        };
        Pointer previousDpi=null;
        try{
            // Signed pointer-sized pseudo-handles: the int overload zero-extends on Win64.
            previousDpi=PaintApi.INSTANCE.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
            stage.set(1);var wc=new WinUser.WNDCLASSEX();wc.cbSize=wc.size();wc.hInstance=instance;wc.lpszClassName=name;wc.lpfnWndProc=callback;
            if(api.RegisterClassEx(wc).intValue()==0)throw new IllegalStateException("POINTER_CLASS_UNAVAILABLE");
            stage.set(2);window=api.CreateWindowEx(0x08000000|0x00080000|0x00000020|0x00000080,name,"NEXA pointer feedback",0x80000000,0,0,78,34,null,null,instance,null);
            if(window==null||!api.SetLayeredWindowAttributes(window,0,(byte)255,1))throw new IllegalStateException("POINTER_WINDOW_UNAVAILABLE");
            stage.set(3);PaintApi.INSTANCE.EnableWindow(window,false);
            var msg=new WinUser.MSG();var topmost=new HWND(Pointer.createConstant(-1L));
            stage.set(4);while(!closed){
                while(api.PeekMessage(msg,null,0,0,1)){api.TranslateMessage(msg);api.DispatchMessage(msg);}
                var frame=latest.get();boolean allowed=false;try{allowed=frame!=null&&frame.scope==scope&&permit.getAsBoolean()&&System.nanoTime()<frame.expires;}catch(RuntimeException ignored){}
                if(!allowed){if(api.IsWindowVisible(window))api.ShowWindow(window,0);}
                else{displayed=frame.event;showAttempts.incrementAndGet();if(!api.SetWindowPos(window,topmost,displayed.x-16,displayed.y-16,78,34,0x0010|0x0040))nativeError.set(Kernel32.INSTANCE.GetLastError());api.InvalidateRect(window,null,true);api.UpdateWindow(window);}
                Thread.sleep(16);
            }
        }catch(Exception|LinkageError unavailable){failures.incrementAndGet();nativeError.set(Kernel32.INSTANCE.GetLastError());}
        finally{HWND h=window;if(h!=null){api.ShowWindow(h,0);api.DestroyWindow(h);}window=null;api.UnregisterClass(name,instance);if(previousDpi!=null)PaintApi.INSTANCE.SetThreadDpiAwarenessContext(previousDpi);java.lang.ref.Reference.reachabilityFence(callback);}
    }
    private void paint(HWND h){
        try(var state=new Memory(128)){
            HDC dc=PaintApi.INSTANCE.BeginPaint(h,state);if(dc==null)return;
            HBRUSH black=null,white=null,green=null;HANDLE original=null;
            try{
                var d=Drawing.INSTANCE;black=d.CreateSolidBrush(0);white=d.CreateSolidBrush(0xFFFFFF);green=d.CreateSolidBrush(0xA2BD18);
                RECT rect=new RECT();rect.right=78;rect.bottom=34;PaintApi.INSTANCE.FillRect(dc,rect,black);
                original=GDI32.INSTANCE.SelectObject(dc,white);d.Ellipse(dc,3,3,29,29);
                GDI32.INSTANCE.SelectObject(dc,green);d.Ellipse(dc,5,5,27,27);
                if(!displayed.held){GDI32.INSTANCE.SelectObject(dc,black);d.Ellipse(dc,10,10,22,22);}
                d.SetBkMode(dc,1);d.SetTextColor(dc,0xFFFFFF);d.TextOutW(dc,34,9,new WString("NEXA"),4);painted.incrementAndGet();
            }finally{if(original!=null)GDI32.INSTANCE.SelectObject(dc,original);if(black!=null)GDI32.INSTANCE.DeleteObject(black);if(white!=null)GDI32.INSTANCE.DeleteObject(white);if(green!=null)GDI32.INSTANCE.DeleteObject(green);PaintApi.INSTANCE.EndPaint(h,state);}
        }catch(RuntimeException unavailable){failures.incrementAndGet();}
    }
    @Override public void close(){closed=true;clear();Thread t=thread;if(t!=null)try{t.join(1500);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}}
}
