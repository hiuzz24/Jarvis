package dev.jarvis.agent.tools;

import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.ptr.IntByReference;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;

/** Read window ownership only. Never inspect camera contents, window text or screenshots. */
final class LaunchObservation {
    private LaunchObservation() {}
    private static long owner(HWND window) {
        var id=new IntByReference();
        User32.INSTANCE.GetWindowThreadProcessId(window,id);
        return Integer.toUnsignedLong(id.getValue());
    }
    private static boolean visible(long pid) {
        var windows=User32.INSTANCE;
        boolean[] found={false};
        windows.EnumWindows((frame,ignored)->{
            if(!windows.IsWindowVisible(frame) || (windows.GetWindowLong(frame,com.sun.jna.platform.win32.WinUser.GWL_STYLE) & 0x20000000)!=0)return true;
            if(owner(frame)==pid)found[0]=true;
            else {
                // Some packaged apps are hosted by a separate ApplicationFrameHost process.
                windows.EnumChildWindows(frame,(child,data)->{
                    if(owner(child)==pid && windows.IsWindowVisible(child))found[0]=true;
                    return !found[0];
                },null);
            }
            return !found[0];
        },null);
        return found[0];
    }
    static boolean await(long pid,BooleanSupplier permit) throws InterruptedException {
        if(pid<=0)return false;
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        int consecutive=0;
        while(System.nanoTime()<end) {
            WindowsTools.check(permit);
            if(!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false))return false;
            consecutive=visible(pid)?consecutive+1:0;
            if(consecutive>=3)return true;
            Thread.sleep(200);
        }
        return false;
    }
}
