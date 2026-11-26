package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Native;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase.FILETIME;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;

final class WindowsMetrics {
    JsonNode system() throws InterruptedException {
        var first = ticks();
        Thread.sleep(250);
        var last = ticks();
        var os = ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
        long total = os.getTotalMemorySize();
        long free = os.getFreeMemorySize();
        if (total <= 0 || free < 0 || free > total) throw new ToolFailure(Error.NATIVE_ERROR);
        String cpu = "Unknown";
        try {
            cpu = Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE,
                    "HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", "ProcessorNameString").strip();
        } catch (RuntimeException unavailable) {
            // Some Windows installations do not expose a processor marketing name.
        }
        return WindowsTools.JSON.objectNode().put("cpuPercent", cpuPercent(first, last))
                .put("logicalProcessors", os.getAvailableProcessors()).put("cpuModel", cpu)
                .put("totalBytes", total).put("availableBytes", free).put("usedBytes", total - free)
                .put("usedPercent", percent(total - free, total))
                .put("os", os.getName() + " " + os.getVersion() + " (" + os.getArch() + ")")
                .put("sampledAt", java.time.Instant.now().toString());
    }

    JsonNode disk(String drive) throws IOException {
        Path root = Path.of(drive + ":\\");
        if (Kernel32.INSTANCE.GetDriveType(root.toString()) != 3) throw new ToolFailure(Error.PATH_BLOCKED);
        var store = Files.getFileStore(root);
        long total = store.getTotalSpace();
        long usable = store.getUsableSpace();
        long used = total - store.getUnallocatedSpace();
        if (total <= 0 || used < 0 || used > total || usable < 0 || usable > total) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
        return WindowsTools.JSON.objectNode().put("drive", drive + ":").put("totalBytes", total)
                .put("usableBytes", usable).put("usedBytes", used).put("usedPercent", percent(used, total));
    }

    JsonNode battery() {
        var power = new PowerStatus();
        if (!SystemApi.INSTANCE.GetSystemPowerStatus(power)) throw new ToolFailure(Error.NATIVE_ERROR);
        int flags = Byte.toUnsignedInt(power.batteryFlags);
        boolean available = flags != 255 && (flags & 128) == 0;
        var output = WindowsTools.JSON.objectNode().put("available", available);
        output.putNull("reason").putNull("percent").putNull("charging").putNull("remainingSeconds")
                .putNull("acConnected").put("sampledAt", java.time.Instant.now().toString());
        int ac = Byte.toUnsignedInt(power.ac);
        if (ac == 0 || ac == 1) output.put("acConnected", ac == 1);
        if (!available) return output.put("reason", flags == 255 ? "UNKNOWN" : "NO_BATTERY");
        int charge = Byte.toUnsignedInt(power.percent);
        if (charge <= 100) output.put("percent", charge);
        output.put("charging", (flags & 8) != 0);
        if (power.secondsRemaining != -1 && power.ac != 1) {
            output.put("remainingSeconds", Integer.toUnsignedLong(power.secondsRemaining));
        }
        return output;
    }

    static double percent(long part, long total) { return Math.round(part * 1000.0 / total) / 10.0; }

    static double cpuPercent(Ticks first, Ticks last) {
        long total = last.total() - first.total();
        long idle = last.idle() - first.idle();
        if (total <= 0 || idle < 0 || idle > total) throw new ToolFailure(Error.NATIVE_ERROR);
        return percent(total - idle, total);
    }

    private static Ticks ticks() {
        var idle = new FILETIME();
        var kernel = new FILETIME();
        var user = new FILETIME();
        if (!SystemApi.INSTANCE.GetSystemTimes(idle, kernel, user)) throw new ToolFailure(Error.NATIVE_ERROR);
        return new Ticks(value(idle), value(kernel) + value(user));
    }

    private static long value(FILETIME time) {
        return (Integer.toUnsignedLong(time.dwHighDateTime) << 32) | Integer.toUnsignedLong(time.dwLowDateTime);
    }

    record Ticks(long idle, long total) {}

    public interface SystemApi extends StdCallLibrary {
        SystemApi INSTANCE = Native.load("kernel32", SystemApi.class);
        boolean GetSystemTimes(FILETIME idle, FILETIME kernel, FILETIME user);
        boolean GetSystemPowerStatus(PowerStatus power);
    }

    @Structure.FieldOrder({"ac", "batteryFlags", "percent", "systemStatus", "secondsRemaining", "secondsFull"})
    public static final class PowerStatus extends Structure {
        public byte ac;
        public byte batteryFlags;
        public byte percent;
        public byte systemStatus;
        public int secondsRemaining;
        public int secondsFull;
    }
}
