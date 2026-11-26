package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Native;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.BaseTSD.SIZE_T;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Tlhelp32;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.function.BooleanSupplier;

final class WindowsProcessMemory {
    private static final int QUERY_LIMITED_INFORMATION = 0x1000;

    JsonNode snapshot(int limit, String target, BooleanSupplier permit) {
        var api = Kernel32.INSTANCE;
        var handle = api.CreateToolhelp32Snapshot(Tlhelp32.TH32CS_SNAPPROCESS, new DWORD(0));
        if (handle == null || com.sun.jna.platform.win32.WinBase.INVALID_HANDLE_VALUE.equals(handle)) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
        var rows = new ArrayList<ProcessMemory>();
        int inaccessible = 0;
        try {
            var entry = new Tlhelp32.PROCESSENTRY32();
            if (!api.Process32First(handle, entry)) throw new ToolFailure(Error.NATIVE_ERROR);
            do {
                WindowsTools.check(permit);
                long pid = entry.th32ProcessID.longValue();
                String name = Native.toString(entry.szExeFile);
                if (pid == 0 || name.isBlank() || name.length() > 120
                        || dev.jarvis.shared.protocol.ToolCatalog.sensitive(name) || !matches(name, target)) continue;
                var process = api.OpenProcess(QUERY_LIMITED_INFORMATION, false, (int) pid);
                if (process == null) {
                    inaccessible++;
                    continue;
                }
                try {
                    var counters = new MemoryCounters();
                    if (ProcessApi.INSTANCE.K32GetProcessMemoryInfo(process, counters, counters.size())) {
                        rows.add(new ProcessMemory(pid, name, counters.workingSetSize.longValue()));
                    } else {
                        inaccessible++;
                    }
                } finally {
                    api.CloseHandle(process);
                }
            } while (api.Process32Next(handle, entry));
            if (api.GetLastError() != 18) throw new ToolFailure(Error.NATIVE_ERROR); // ERROR_NO_MORE_FILES
        } finally {
            api.CloseHandle(handle);
        }
        rows.sort(Comparator.comparingLong(ProcessMemory::bytes).reversed().thenComparingLong(ProcessMemory::pid));
        var result = WindowsTools.JSON.objectNode().put("metric", "WORKING_SET")
                .put("sampledAt", Instant.now().toString()).put("unreadableCount", inaccessible);
        var processes = result.putArray("processes");
        rows.stream().limit(limit).forEach(row -> processes.addObject().put("pid", row.pid())
                .put("name", row.name()).put("bytes", row.bytes()));
        return result;
    }

    private static boolean matches(String name, String target) {
        if (target == null) return true;
        String executable = name.toLowerCase(Locale.ROOT).replaceFirst("\\.exe$", "");
        return executable.equals(target.toLowerCase(Locale.ROOT).replaceFirst("\\.exe$", ""));
    }

    private record ProcessMemory(long pid, String name, long bytes) {}

    public interface ProcessApi extends StdCallLibrary {
        ProcessApi INSTANCE = Native.load("kernel32", ProcessApi.class);
        boolean K32GetProcessMemoryInfo(HANDLE process, MemoryCounters counters, int size);
    }

    @Structure.FieldOrder({"cb", "pageFaults", "peakWorkingSetSize", "workingSetSize",
            "quotaPeakPaged", "quotaPaged", "quotaPeakNonPaged", "quotaNonPaged", "pagefile", "peakPagefile"})
    public static final class MemoryCounters extends Structure {
        public int cb;
        public int pageFaults;
        public SIZE_T peakWorkingSetSize, workingSetSize, quotaPeakPaged, quotaPaged;
        public SIZE_T quotaPeakNonPaged, quotaNonPaged, pagefile, peakPagefile;
    }
}
