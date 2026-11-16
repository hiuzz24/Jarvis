package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid.CLSID;
import com.sun.jna.platform.win32.Guid.IID;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.FloatByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

final class WindowsAudio {
    private static final CLSID DEVICE_ENUMERATOR = new CLSID("BCDE0395-E52F-467C-8E3D-C4579291692E");
    private static final IID ENUMERATOR_INTERFACE = new IID("A95664D2-9614-4F35-A746-DE8DB63617E6");
    private static final IID ENDPOINT_VOLUME = new IID("5CDF2C82-841E-4546-9722-0CF74078229A");
    private static final int IN_PROCESS = 1;

    JsonNode volume(Integer target, Integer delta, String muteMode) {
        var ole = Ole32.INSTANCE;
        checked(ole.CoInitializeEx(Pointer.NULL, 0).intValue());
        try {
            var pointer = new PointerByReference();
            checked(ole.CoCreateInstance(DEVICE_ENUMERATOR, null, IN_PROCESS, ENUMERATOR_INTERFACE, pointer).intValue());
            try (var enumerator = new Com(pointer.getValue())) {
                int endpoint = enumerator.call(4, 0, 1, pointer); // eRender, eMultimedia
                if (endpoint == 0x80070490) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                checked(endpoint);
                try (var device = new Com(pointer.getValue())) {
                    checked(device.call(3, ENDPOINT_VOLUME, IN_PROCESS, null, pointer));
                    try (var volume = new Com(pointer.getValue())) {
                        var previous = read(volume);
                        if (target != null || delta != null) {
                            int percent = target != null ? target : adjusted(previous.percent(), delta);
                            checked(volume.call(7, percent / 100.0f, null));
                        }
                        if (muteMode != null) {
                            boolean mute = switch (muteMode) {
                                case "mute" -> true;
                                case "unmute" -> false;
                                case "toggle" -> !previous.muted();
                                default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
                            };
                            checked(volume.call(14, mute ? 1 : 0, null));
                        }
                        var current = read(volume);
                        return WindowsTools.JSON.objectNode().put("previousVolume", previous.percent())
                                .put("currentVolume", current.percent()).put("previousMuted", previous.muted())
                                .put("muted", current.muted());
                    }
                }
            }
        } finally {
            ole.CoUninitialize();
        }
    }

    static int adjusted(int before, int delta) { return Math.clamp(before + delta, 0, 100); }

    private static State read(Com volume) {
        var scalar = new FloatByReference();
        var muted = new IntByReference();
        checked(volume.call(9, scalar));
        checked(volume.call(15, muted));
        if (!Float.isFinite(scalar.getValue()) || scalar.getValue() < 0 || scalar.getValue() > 1) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
        return new State(Math.round(scalar.getValue() * 100), muted.getValue() != 0);
    }

    private static void checked(int result) {
        if (result < 0) throw new ToolFailure(Error.NATIVE_ERROR);
    }

    private record State(int percent, boolean muted) {}

    private static final class Com extends Unknown implements AutoCloseable {
        Com(Pointer pointer) { super(pointer); }

        int call(int index, Object... arguments) {
            Object[] parameters = new Object[arguments.length + 1];
            parameters[0] = getPointer();
            System.arraycopy(arguments, 0, parameters, 1, arguments.length);
            return _invokeNativeInt(index, parameters);
        }

        @Override public void close() { Release(); }
    }
}
