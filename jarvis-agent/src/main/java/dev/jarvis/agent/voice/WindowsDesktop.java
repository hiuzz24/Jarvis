package dev.jarvis.agent.voice;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Wtsapi32;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

public final class WindowsDesktop {
    private static final int CURRENT_SESSION = -1;
    private static final int CONNECT_STATE = 8;
    private static final int ACTIVE = 0;
    private static final int DESKTOP_READOBJECTS = 1;
    private static final int UOI_NAME = 2;

    private WindowsDesktop() {
    }

    public static boolean unlocked() {
        if (!activeSession()) {
            return false;
        }
        DesktopApi api = DesktopApi.INSTANCE;
        Pointer desktop = api.OpenInputDesktop(0, false, DESKTOP_READOBJECTS);
        if (desktop == null) {
            return false;
        }
        try {
            char[] name = new char[64];
            return api.GetUserObjectInformationW(desktop, UOI_NAME, name, name.length * Character.BYTES,
                    new IntByReference()) && "Default".equalsIgnoreCase(Native.toString(name));
        } finally {
            api.CloseDesktop(desktop);
        }
    }

    private static boolean activeSession() {
        Wtsapi32 wts = Wtsapi32.INSTANCE;
        var buffer = new PointerByReference();
        var bytes = new IntByReference();
        if (!wts.WTSQuerySessionInformation(null, CURRENT_SESSION, CONNECT_STATE, buffer, bytes)) {
            return false;
        }
        Pointer state = buffer.getValue();
        if (state == null) {
            return false;
        }
        try {
            return bytes.getValue() >= Integer.BYTES && state.getInt(0) == ACTIVE;
        } finally {
            wts.WTSFreeMemory(state);
        }
    }

    interface DesktopApi extends StdCallLibrary {
        DesktopApi INSTANCE = Native.load("user32", DesktopApi.class);

        Pointer OpenInputDesktop(int flags, boolean inherit, int access);
        boolean GetUserObjectInformationW(Pointer handle, int index, char[] name, int bytes, IntByReference required);
        boolean CloseDesktop(Pointer handle);
    }
}
