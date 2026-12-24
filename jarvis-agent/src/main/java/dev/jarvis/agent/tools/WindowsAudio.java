package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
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

    private static final IID SESSION_MANAGER = new IID("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F");
    private static final IID SESSION_CONTROL = new IID("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D");
    private static final IID SESSION_VOLUME = new IID("87CE5498-68D6-44E5-9215-6DA47EF883D8");
    private static final CLSID POLICY_CLASS = new CLSID("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9");
    private static final IID POLICY_INTERFACE = new IID("F8679F50-850A-41CF-9C72-430F290290C8");
    private static final int RENDER = 0, CAPTURE = 1, MULTIMEDIA = 1;

    JsonNode control(java.util.Map<String, String> arguments, java.util.function.BooleanSupplier permit) {
        Runnable checkAccess = () -> {
            WindowsTools.check(permit);
            if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
        };
        checkAccess.run();
        var ole = Ole32.INSTANCE;
        checked(ole.CoInitializeEx(Pointer.NULL, 0).intValue());
        try {
            var pointer = new PointerByReference();
            checked(ole.CoCreateInstance(DEVICE_ENUMERATOR, null, IN_PROCESS, ENUMERATOR_INTERFACE, pointer).intValue());
            try (var enumerator = new Com(pointer.getValue())) {
                String action = arguments.get("action");
                return switch (action) {
                    case "list_devices" -> {
                        var names = new java.util.ArrayList<String>();
                        for (int flow : new int[]{RENDER, CAPTURE}) {
                            String prefix = flow == RENDER ? "Loa/tai nghe: " : "Micro: ";
                            for (var endpoint : endpoints(enumerator, flow)) {
                                if (names.size() == 8) break;
                                names.add(prefix + endpoint.name());
                            }
                        }
                        yield DesktopControlResult.receipt(action, true, String.join(", ", names), null);
                    }
                    case "set_output" -> {
                        var matches = endpoints(enumerator, RENDER).stream()
                                .filter(endpoint -> matchesEndpoint(arguments.get("query"), endpoint.name(), endpoint.form()))
                                .toList();
                        if (matches.size() != 1) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                        var endpoint = matches.getFirst();
                        checkAccess.run();
                        int created = ole.CoCreateInstance(POLICY_CLASS, null, IN_PROCESS, POLICY_INTERFACE, pointer).intValue();
                        if (created < 0) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
                        try (var policy = new Com(pointer.getValue())) {
                            // Windows exposes default endpoint selection through this versioned COM interface.
                            checkAccess.run();
                            checked(policy.call(13, new WString(endpoint.id()), MULTIMEDIA));
                        }
                        try (var current = defaultDevice(enumerator, RENDER)) {
                            yield DesktopControlResult.receipt(action, endpoint.id().equals(deviceId(current)), endpoint.name(), null);
                        }
                    }
                    case "mute_mic", "unmute_mic" -> {
                        try (var device = defaultDevice(enumerator, CAPTURE);
                             var volume = device.activate(ENDPOINT_VOLUME)) {
                            boolean requested = action.equals("mute_mic");
                            checkAccess.run();
                            checked(volume.call(14, requested ? 1 : 0, null));
                            yield DesktopControlResult.receipt(action, read(volume).muted() == requested, "", null);
                        }
                    }
                    case "app_volume" -> {
                        int percent = Integer.parseInt(arguments.get("percent"));
                        try (var device = defaultDevice(enumerator, RENDER)) {
                            boolean verified = appVolume(device, arguments.get("query"), percent, checkAccess);
                            yield DesktopControlResult.receipt(action, verified, WindowTools.clean(arguments.get("query")), percent);
                        }
                    }
                    default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
                };
            }
        } finally {
            ole.CoUninitialize();
        }
    }

    private static Com defaultDevice(Com enumerator, int flow) {
        var pointer = new PointerByReference();
        if (enumerator.call(4, flow, MULTIMEDIA, pointer) < 0) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
        return new Com(pointer.getValue());
    }

    private static String deviceId(Com device) {
        var pointer = new PointerByReference();
        checked(device.call(5, pointer));
        var id = pointer.getValue();
        try {
            return id.getWideString(0);
        } finally {
            Ole32.INSTANCE.CoTaskMemFree(id);
        }
    }

    private record Endpoint(String id, String name, int form) {}

    private static java.util.List<Endpoint> endpoints(Com enumerator, int flow) {
        var list = new java.util.ArrayList<Endpoint>();
        var pointer = new PointerByReference();
        checked(enumerator.call(3, flow, 1, pointer)); // DEVICE_STATE_ACTIVE
        try (var collection = new Com(pointer.getValue())) {
            var count = new IntByReference();
            checked(collection.call(3, count));
            for (int i = 0; i < Math.min(count.getValue(), 64); i++) {
                if (collection.call(4, i, pointer) < 0) continue;
                try (var device = new Com(pointer.getValue())) {
                    if (device.call(4, 0, pointer) < 0) continue; // STGM_READ
                    try (var properties = new Com(pointer.getValue())) {
                        String name = (String) property(properties, "A45C254E-DF1C-4EFD-8020-67D146A850E0", 14, true);
                        int form = (int) property(properties, "1DA5D803-D492-4EDD-8C23-E0C0FFEE7F0E", 0, false);
                        String safe = WindowTools.clean(name);
                        if (!safe.isBlank()) list.add(new Endpoint(deviceId(device), safe, form));
                    }
                }
            }
        }
        return list;
    }

    interface Props extends com.sun.jna.win32.StdCallLibrary {
        Props INSTANCE = com.sun.jna.Native.load("ole32", Props.class, com.sun.jna.win32.W32APIOptions.DEFAULT_OPTIONS);
        int PropVariantClear(Pointer value);
    }

    private static final class NativeBuffer extends Memory implements AutoCloseable {
        NativeBuffer(long size) { super(size); }
        @Override public void close() { dispose(); }
    }

    private static Object property(Com properties, String fmtid, int pid, boolean text) {
        try (var key = new NativeBuffer(20); var result = new NativeBuffer(24)) {
            var guid = new IID(fmtid);
            guid.write();
            key.write(0, guid.getPointer().getByteArray(0, 16), 0, 16);
            key.setInt(16, pid);
            result.clear();
            if (properties.call(5, key, result) < 0) return text ? "" : -1;
            try {
                if (text) return result.getShort(0) == 31 && result.getPointer(8) != null
                        ? result.getPointer(8).getWideString(0) : "";
                return result.getShort(0) == 19 ? result.getInt(8) : -1;
            } finally {
                Props.INSTANCE.PropVariantClear(result);
            }
        }
    }

    static boolean matchesEndpoint(String query, String name, int form) {
        return switch (query.strip().toLowerCase(java.util.Locale.ROOT)) {
            case "speakers" -> form == 1;
            case "headphones" -> form == 3 || form == 5;
            default -> name.equalsIgnoreCase(query.strip());
        };
    }

    private static boolean appVolume(Com endpoint, String app, int percent, Runnable checkAccess) {
        var pointer = new PointerByReference();
        var selected = new java.util.ArrayList<Com>();
        var original = new java.util.ArrayList<Float>();
        String executable = app.strip().toLowerCase(java.util.Locale.ROOT);
        if (!executable.endsWith(".exe")) executable += ".exe";
        String identity = null;
        try (var manager = endpoint.activate(SESSION_MANAGER)) {
            checked(manager.call(5, pointer));
            try (var sessions = new Com(pointer.getValue())) {
                var count = new IntByReference();
                checked(sessions.call(3, count));
                if (count.getValue() > 128) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                for (int i = 0; i < count.getValue(); i++) {
                    checkAccess.run();
                    if (sessions.call(4, i, pointer) < 0) continue;
                    try (var session = new Com(pointer.getValue())) {
                        if (session.call(0, SESSION_CONTROL, pointer) < 0) continue;
                        try (var control = new Com(pointer.getValue())) {
                            var pid = new IntByReference();
                            if (control.call(14, pid) != 0 || pid.getValue() <= 0) continue;
                            String path = ProcessHandle.of(pid.getValue()).flatMap(process -> process.info().command())
                                    .orElse("").toLowerCase(java.util.Locale.ROOT);
                            if (path.isEmpty() || !java.nio.file.Path.of(path).getFileName().toString().equals(executable)) continue;
                            if (identity != null && !path.equals(identity)) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                            identity = path;
                            if (control.call(0, SESSION_VOLUME, pointer) < 0) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                            var volume = new Com(pointer.getValue());
                            selected.add(volume);
                            original.add(sessionVolume(volume));
                        }
                    }
                }
            }
            if (selected.isEmpty()) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
            int written = 0;
            try {
                for (var volume : selected) {
                    checkAccess.run();
                    checked(volume.call(3, percent / 100.0f, null));
                    written++;
                }
            } catch (ToolFailure failure) {
                for (int i = 0; i < written; i++) selected.get(i).call(3, original.get(i), null);
                throw failure;
            }
            return selected.stream().allMatch(v -> Math.round(sessionVolume(v) * 100) == percent);
        } finally {
            selected.forEach(Com::close);
        }
    }

    private static float sessionVolume(Com session) {
        var scalar = new FloatByReference();
        checked(session.call(4, scalar));
        return scalar.getValue();
    }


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

        Com activate(IID iid) {
            var output = new PointerByReference();
            checked(call(3, iid, IN_PROCESS, null, output));
            return new Com(output.getValue());
        }

        int call(int index, Object... arguments) {
            Object[] parameters = new Object[arguments.length + 1];
            parameters[0] = getPointer();
            System.arraycopy(arguments, 0, parameters, 1, arguments.length);
            return _invokeNativeInt(index, parameters);
        }

        @Override public void close() { Release(); }
    }
}
