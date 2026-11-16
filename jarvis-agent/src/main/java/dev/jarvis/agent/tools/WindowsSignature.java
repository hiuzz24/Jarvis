package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.win32.StdCallLibrary;

import java.nio.file.Path;

final class WindowsSignature {
    private static final GUID AUTHENTICODE = new GUID("00AAC56B-CD44-11D0-8CC2-00C04FC295EE");

    private WindowsSignature() {}

    static boolean trusted(Path path) {
        var file = new FileInfo();
        file.size = file.size();
        file.path = new WString(path.toString());
        file.write();
        var data = new TrustData();
        data.size = data.size();
        data.uiChoice = 2;
        data.unionChoice = 1;
        data.file = file.getPointer();
        data.flags = 0x1000;
        return TrustApi.INSTANCE.WinVerifyTrust(null, AUTHENTICODE, data) == 0;
    }

    public interface TrustApi extends StdCallLibrary {
        TrustApi INSTANCE = Native.load("wintrust", TrustApi.class);
        int WinVerifyTrust(Pointer window, GUID action, TrustData data);
    }

    @Structure.FieldOrder({"size", "path", "handle", "subject"})
    public static final class FileInfo extends Structure {
        public int size;
        public WString path;
        public Pointer handle;
        public Pointer subject;
    }

    @Structure.FieldOrder({"size", "policy", "client", "uiChoice", "revocation", "unionChoice",
            "file", "stateAction", "state", "url", "flags", "uiContext", "signatureSettings"})
    public static final class TrustData extends Structure {
        public int size;
        public Pointer policy;
        public Pointer client;
        public int uiChoice;
        public int revocation;
        public int unionChoice;
        public Pointer file;
        public int stateAction;
        public Pointer state;
        public Pointer url;
        public int flags;
        public int uiContext;
        public Pointer signatureSettings;
    }
}
