package dev.jarvis.agent.tools;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinGDI;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/** Exact client-DC pixels. Never feeds physical Win32 coordinates to AWT's scaled Robot space. */
final class Win32ClientCapture {
    static final long MAX_RAW_PIXELS = 16_777_216;
    private static final int WDA_NONE = 0;

    interface DisplayAffinity extends StdCallLibrary {
        DisplayAffinity INSTANCE = Native.load("user32", DisplayAffinity.class, W32APIOptions.DEFAULT_OPTIONS);
        boolean GetWindowDisplayAffinity(HWND window, IntByReference affinity);
    }

    /** Fail-closed: returns true if the window has capture protection or the query fails. */
    static boolean captureProtected(HWND hwnd) {
        return protection(hwnd) != null;
    }

    /** Null when WDA_NONE is confirmed; otherwise the refusal that names why pixels may not be taken. */
    static CaptureRefused protection(HWND hwnd) {
        if (hwnd == null) return new CaptureRefused(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN, "hwnd=0");
        try {
            var affinity = new IntByReference(-1);
            if (!DisplayAffinity.INSTANCE.GetWindowDisplayAffinity(hwnd, affinity)) {
                return new CaptureRefused(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN,
                        "GetWindowDisplayAffinity=false lastError=" + com.sun.jna.Native.getLastError());
            }
            return affinity.getValue() == WDA_NONE ? null
                    : new CaptureRefused(CaptureRefused.CAPTURE_PROTECTED, "affinity=0x" + Integer.toHexString(affinity.getValue()));
        } catch (Throwable failed) {
            return new CaptureRefused(CaptureRefused.DISPLAY_AFFINITY_UNKNOWN, "exception=" + failed.getClass().getSimpleName());
        }
    }

    static BufferedImage capture(WindowObservation observation) {
        return capture(observation, () -> false);
    }

    static BufferedImage capture(WindowObservation observation, BooleanSupplier stillValidAndUnoccluded) {
        if (observation.hwnd() == 0) throw new ToolFailure(Error.NATIVE_ERROR);
        var hwnd = new HWND(Pointer.createConstant(observation.hwnd()));
        return captureWithFallback(
                observation,
                () -> capturePixels(hwnd, observation.client().width(), observation.client().height(), 0, 0),
                Win32ClientCapture::captureDesktop,
                () -> protection(hwnd),
                stillValidAndUnoccluded);
    }

    static BufferedImage captureWithFallback(
            WindowObservation observation,
            Supplier<BufferedImage> clientGrabber,
            Function<WindowLayout.Bounds, BufferedImage> screenCropGrabber,
            BooleanSupplier isCaptureProtected,
            BooleanSupplier stillValidAndUnoccluded) {
        return captureWithFallback(observation, clientGrabber, screenCropGrabber,
                () -> isCaptureProtected.getAsBoolean()
                        ? new CaptureRefused(CaptureRefused.CAPTURE_PROTECTED, "legacy_probe") : null,
                stillValidAndUnoccluded);
    }

    static BufferedImage captureWithFallback(
            WindowObservation observation,
            Supplier<BufferedImage> clientGrabber,
            Function<WindowLayout.Bounds, BufferedImage> screenCropGrabber,
            Supplier<CaptureRefused> protection,
            BooleanSupplier stillValidAndUnoccluded) {
        BufferedImage image = clientGrabber.get();
        if (!isUniformBlack(image)) {
            return image;
        }
        WindowsVisionCapture.clearImage(image);
        // Never bypass capture protection (WDA_MONITOR / WDA_EXCLUDEFROMCAPTURE) or unknown affinity.
        var refused = protection.get();
        if (refused != null) {
            throw new CaptureRefused(refused.reason, "clientFrame=UNIFORM_BLACK " + refused.evidence);
        }
        // Only crop exact client bounds when target identity, geometry, DPI and non-occlusion are verified.
        if (!stillValidAndUnoccluded.getAsBoolean()) {
            throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        }
        BufferedImage cropped = screenCropGrabber.apply(observation.client());
        if (!stillValidAndUnoccluded.getAsBoolean()) {
            WindowsVisionCapture.clearImage(cropped);
            throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        }
        return cropped;
    }
    static boolean isUniformBlack(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int stepX = Math.max(1, w / 24), stepY = Math.max(1, h / 24);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                if ((image.getRGB(x, y) & 0x00FFFFFF) != 0) return false;
            }
        }
        return true;
    }
    static BufferedImage captureDesktop(dev.jarvis.agent.tools.WindowLayout.Bounds bounds){return capturePixels(null,bounds.width(),bounds.height(),bounds.left(),bounds.top());}
    private static BufferedImage capturePixels(HWND window,int width,int height,int sourceX,int sourceY){
        long pixels=(long)width*height;
        if(width<1||height<1||pixels>MAX_RAW_PIXELS)throw new ToolFailure(Error.NATIVE_ERROR);
        var api=GDI32.INSTANCE;
        HDC source=User32.INSTANCE.GetDC(window), target=null;
        HBITMAP bitmap=null;
        HANDLE original=null;
        if(source==null) throw new ToolFailure(Error.NATIVE_ERROR);
        try {
            target=api.CreateCompatibleDC(source);
            if(target==null) throw new ToolFailure(Error.NATIVE_ERROR);
            bitmap=api.CreateCompatibleBitmap(source,width,height);
            if(bitmap==null) throw new ToolFailure(Error.NATIVE_ERROR);
            original=api.SelectObject(target,bitmap);
            if(original==null || Pointer.nativeValue(original.getPointer())==-1) {original=null;throw new ToolFailure(Error.NATIVE_ERROR);}
            if(!api.BitBlt(target,0,0,width,height,source,sourceX,sourceY,0x00CC0020)) throw new ToolFailure(Error.NATIVE_ERROR);
            // GetDIBits requires the bitmap to be deselected from the memory DC.
            var restored=api.SelectObject(target,original);
            if(restored==null || Pointer.nativeValue(restored.getPointer())==-1) throw new ToolFailure(Error.NATIVE_ERROR);
            original=null;
            var info=new WinGDI.BITMAPINFO();
            info.bmiHeader.biSize=info.bmiHeader.size();
            info.bmiHeader.biWidth=width;info.bmiHeader.biHeight=-height;
            info.bmiHeader.biPlanes=1;info.bmiHeader.biBitCount=32;info.bmiHeader.biCompression=WinGDI.BI_RGB;
            try(var bytes=new Memory(pixels*4)) {
                try {
                    if(api.GetDIBits(target,bitmap,0,height,bytes,info,WinGDI.DIB_RGB_COLORS)!=height) throw new ToolFailure(Error.NATIVE_ERROR);
                    int[] rgb=bytes.getIntArray(0,(int)pixels);
                    try {
                        var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                        image.setRGB(0,0,width,height,rgb,0,width);
                        return image;
                    } finally {Arrays.fill(rgb,0);}
                } finally {bytes.clear();}
            }
        } finally {
            if(original!=null && target!=null) api.SelectObject(target,original);
            if(bitmap!=null) api.DeleteObject(bitmap);
            if(target!=null) api.DeleteDC(target);
            User32.INSTANCE.ReleaseDC(window,source);
        }
    }
    private Win32ClientCapture() {}
}