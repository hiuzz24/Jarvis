package dev.jarvis.agent.tools;

import com.sun.jna.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Arrays;

/** Scoped C ABI adapter. Native library owns DXGI/GPU; only the validated client crop reaches CPU memory. */
final class DxgiFrameSource implements ContinuousWindowCapture.Source {
    interface Api extends Library {
        long nexa_dxgi_open(long hwnd,int pid,long startedMs,int left,int top,int width,int height,int dpi);
        int nexa_dxgi_next(long id,Pointer destination,long bytes);
        void nexa_dxgi_close(long id);
    }
    interface DpiApi extends com.sun.jna.win32.StdCallLibrary {
        DpiApi INSTANCE=Native.load("user32",DpiApi.class);
        Pointer SetThreadDpiAwarenessContext(Pointer value);
    }
    static WindowObservation observation(BrowserWindowActivator.WindowInfo info) {
        Pointer old=DpiApi.INSTANCE.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L));
        if(old==null)throw new IllegalStateException("PER_MONITOR_DPI_UNAVAILABLE:"+Native.getLastError());
        try{return WindowObservation.read(info);}finally{DpiApi.INSTANCE.SetThreadDpiAwarenessContext(old);}
    }
    private final Api api;
    private final long id;
    private final WindowObservation observation;
    private final Memory pixels;
    static boolean configured(){String p=System.getProperty("nexa.capture.dxgi.library","");return !p.isBlank() && Path.of(p).isAbsolute() && Files.isRegularFile(Path.of(p));}
    DxgiFrameSource(WindowObservation observation) {
        if(!configured())throw new IllegalStateException("DXGI_NOT_CONFIGURED");
        this.observation=observation;
        var b=observation.client();
        long bytes=(long)b.width()*b.height()*4;
        if(bytes<4 || bytes>16_777_216)throw new IllegalArgumentException("DXGI_SCOPE_TOO_LARGE");
        api=Native.load(Path.of(System.getProperty("nexa.capture.dxgi.library")).toAbsolutePath().toString(),Api.class);
        id=api.nexa_dxgi_open(observation.hwnd(),observation.pid(),observation.started().toEpochMilli(),b.left(),b.top(),b.width(),b.height(),observation.display().dpi());
        if(id==0)throw new IllegalStateException("DXGI_SCOPE_UNAVAILABLE");
        pixels=new Memory(bytes);pixels.clear();
    }
    @Override public WindowsVisionCapture.CapturedFrame next() throws Exception {
        int status=api.nexa_dxgi_next(id,pixels,pixels.size());
        if(status==0)return null;
        if(status!=1)throw new IllegalStateException("DXGI_CAPTURE_LOST");
        int[] argb=null;BufferedImage image=null;
        try {
            int w=observation.client().width(),h=observation.client().height();
            argb=pixels.getIntArray(0,w*h);
            image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);image.setRGB(0,0,w,h,argb,0,w);
            return WindowsVisionCapture.encodeScopedFrame(image,observation);
        } finally {
            if(argb!=null)Arrays.fill(argb,0);pixels.clear();if(image!=null)WindowsVisionCapture.clearImage(image);
        }
    }
    @Override public void close(){try{api.nexa_dxgi_close(id);}finally{pixels.clear();pixels.close();}}
}
