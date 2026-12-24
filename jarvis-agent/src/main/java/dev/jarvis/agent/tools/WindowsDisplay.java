package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class WindowsDisplay {
    private static final String PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize";
    private static final String APPS = "AppsUseLightTheme", SYSTEM = "SystemUsesLightTheme";

    interface DisplayMessages extends StdCallLibrary {
        DisplayMessages INSTANCE = Native.load("user32", DisplayMessages.class, W32APIOptions.DEFAULT_OPTIONS);
        boolean SendNotifyMessage(HWND window, int message, WPARAM parameter, LPARAM value);
    }

    JsonNode control(String action, String delta, BooleanSupplier permit) throws IOException, InterruptedException {
        Runnable checkAccess = () -> {
            WindowsTools.check(permit);
            if (!WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
        };
        checkAccess.run();
        return switch (action) {
            case "brightness" -> DesktopControlResult.receipt(action, true, "", brightness(checkedDelta(delta), checkAccess));
            case "dark", "light" -> DesktopControlResult.receipt(action, theme("light".equals(action), checkAccess), "", null);
            case "display_off" -> {
                var windows = new HWND(Pointer.createConstant(0xffff)); // HWND_BROADCAST
                checkAccess.run();
                if (!DisplayMessages.INSTANCE.SendNotifyMessage(windows, 0x0112, new WPARAM(0xf170), new LPARAM(2))) {
                    throw new ToolFailure(Error.NATIVE_ERROR);
                }
                // SC_MONITORPOWER acknowledges delivery, not the monitor's physical state.
                yield DesktopControlResult.receipt(action, false, "", null);
            }
            case "open_settings", "night_light_settings", "wifi_settings", "bluetooth_settings", "printer_settings", "energy_settings" -> {
                String uri = settingsUri(action);
                checkAccess.run();
                if (Shell32.INSTANCE.ShellExecute(null, "open", uri, null, null, 1).longValue() <= 32) {
                    throw new ToolFailure(Error.LAUNCH_FAILED);
                }
                yield DesktopControlResult.receipt(action, false, "", null);
            }
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        };
    }

    static String settingsUri(String action) {
        return switch (action) {
            case "open_settings" -> "ms-settings:display";
            case "night_light_settings" -> "ms-settings:nightlight";
            case "wifi_settings" -> "ms-settings:network-wifi";
            case "bluetooth_settings" -> "ms-settings:bluetooth";
            case "printer_settings" -> "ms-settings:printers";
            case "energy_settings" -> "ms-settings:powersleep";
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        };
    }

    private static boolean theme(boolean light, Runnable checkAccess) {
        var root = WinReg.HKEY_CURRENT_USER;
        if (!Advapi32Util.registryKeyExists(root, PERSONALIZE)) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
        boolean hadApps = Advapi32Util.registryValueExists(root, PERSONALIZE, APPS);
        int oldApps = hadApps ? Advapi32Util.registryGetIntValue(root, PERSONALIZE, APPS) : 1;
        int value = light ? 1 : 0;
        checkAccess.run();
        Advapi32Util.registrySetIntValue(root, PERSONALIZE, APPS, value);
        try {
            checkAccess.run();
            Advapi32Util.registrySetIntValue(root, PERSONALIZE, SYSTEM, value);
        } catch (RuntimeException failure) {
            if (hadApps) Advapi32Util.registrySetIntValue(root, PERSONALIZE, APPS, oldApps);
            else Advapi32Util.registryDeleteValue(root, PERSONALIZE, APPS);
            throw failure;
        }
        return Advapi32Util.registryGetIntValue(root, PERSONALIZE, APPS) == value
                && Advapi32Util.registryGetIntValue(root, PERSONALIZE, SYSTEM) == value;
    }

    static int checkedDelta(String value) {
        try {
            int delta = Integer.parseInt(value);
            if (delta != 0 && delta >= -100 && delta <= 100) return delta;
        } catch (NumberFormatException invalid) {
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        throw new ToolFailure(Error.INVALID_ARGUMENTS);
    }

    private static int brightness(int delta, Runnable checkAccess) throws IOException, InterruptedException {
        try (var script = WindowsDisplay.class.getResourceAsStream("/display-brightness.ps1")) {
            if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
            String code = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            var shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            var builder = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(code.getBytes(StandardCharsets.UTF_16LE)));
            builder.environment().put("PSModulePath", shell.getParent().resolve("Modules").toString());
            builder.environment().put("NEXA_BRIGHTNESS_DELTA", Integer.toString(delta));
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            checkAccess.run();
            var process = builder.start();
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                var ready = process.getInputStream();
                while (System.nanoTime() < deadline) {
                    checkAccess.run();
                    if (ready.available() > 0) {
                        if (ready.read() != 'R') throw new ToolFailure(Error.NATIVE_ERROR);
                        checkAccess.run();
                        if (System.nanoTime() >= deadline) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
                        try (var input = process.getOutputStream()) {
                            input.write("apply\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        while (System.nanoTime() < deadline) {
                            checkAccess.run();
                            if (process.waitFor(30, TimeUnit.MILLISECONDS)) {
                                if (process.exitValue() != 0) throw new ToolFailure(Error.NATIVE_ERROR);
                                String percent = new String(ready.readNBytes(8), StandardCharsets.US_ASCII).strip();
                                if (!percent.matches("[0-9]{1,2}|100")) throw new ToolFailure(Error.NATIVE_ERROR);
                                return Integer.parseInt(percent);
                            }
                        }
                        break;
                    }
                    if (process.waitFor(30, TimeUnit.MILLISECONDS)) {
                        throw new ToolFailure(process.exitValue() == 3 ? Error.UNSUPPORTED_TOOL : Error.NATIVE_ERROR);
                    }
                }
                throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
