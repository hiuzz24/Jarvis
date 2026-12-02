package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class WindowsApplicationLauncher {
    private static final Map<String, String> EXECUTABLES = Map.of("notepad", "notepad.exe", "calculator", "calc.exe",
            "chrome", "chrome.exe", "vscode", "Code.exe", "intellij", "idea64.exe");

    long launch(String key, Path document) {
        return launch(key, document, null);
    }

    long launch(String key, Path document, java.util.function.BooleanSupplier permit) {
        Path executable = resolve(key);
        var command = new ArrayList<>(List.of(executable.toString()));
        if (document != null) command.add(document.toString());
        boolean browser = InstalledApplications.isBrowserExecutable(executable);
        var before = browser ? BrowserWindowActivator.INSTANCE.snapshotHandles() : java.util.Set.<Long>of();
        try {
            long pid = new ProcessBuilder(command).directory(executable.getParent().toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start().pid();
            if (browser) BrowserWindowActivator.INSTANCE.bringToFront(executable, pid, before, permit);
            return pid;
        } catch (IOException | SecurityException failed) {
            throw new ToolFailure(Error.LAUNCH_FAILED);
        }
    }

    Path resolve(String key) {
        String name = EXECUTABLES.get(key);
        if (name == null) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        if (key.equals("notepad") || key.equals("calculator")) {
            Path system = systemDirectory();
            Path file = checked(system.resolve(name), name, List.of(system));
            if (file != null) return file;
            throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
        }
        var roots = new ArrayList<Path>();
        for (String variable : List.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
            String value = System.getenv(variable);
            if (value != null && !value.isBlank()) roots.add(Path.of(value));
        }
        String registry = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\" + name;
        for (var hive : List.of(WinReg.HKEY_LOCAL_MACHINE, WinReg.HKEY_CURRENT_USER)) {
            try {
                String raw = Advapi32Util.registryGetStringValue(hive, registry, "").strip();
                if (raw.length() > 1 && raw.startsWith("\"") && raw.endsWith("\"")) raw = raw.substring(1, raw.length() - 1);
                Path file = checked(Path.of(raw), name, roots);
                if (file != null) return file;
            } catch (RuntimeException unavailable) {
                // Continue with trusted installation locations.
            }
        }
        for (Path root : roots) {
            List<Path> candidates = switch (key) {
                case "chrome" -> List.of(root.resolve("Google/Chrome/Application").resolve(name));
                case "vscode" -> List.of(root.resolve("Microsoft VS Code").resolve(name),
                        root.resolve("Programs/Microsoft VS Code").resolve(name));
                case "intellij" -> ideaCandidates(root, name);
                default -> List.of();
            };
            for (Path candidate : candidates) {
                Path file = checked(candidate, name, roots);
                if (file != null) return file;
            }
        }
        if ("vscode".equals(key)) {
            Path portable = vsCodeOnPath();
            if (portable != null) return portable;
        }
        throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
    }

    private static Path vsCodeOnPath() {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String entry : path.split(";")) {
            try {
                Path bin = Path.of(entry.strip().replace("\"", ""));
                Path install = bin.getParent();
                if (install == null || install.getFileName() == null || !bin.isAbsolute()
                        || !"bin".equalsIgnoreCase(bin.getFileName().toString())
                        || !"Microsoft VS Code".equalsIgnoreCase(install.getFileName().toString())) continue;
                Path file = checked(install.resolve("Code.exe"), "Code.exe", List.of(install));
                if (file != null && WindowsSignature.trusted(file)) return file;
            } catch (RuntimeException | LinkageError unavailable) {
                // An untrusted or unsupported PATH entry cannot be used.
            }
        }
        return null;
    }

    private static List<Path> ideaCandidates(Path root, String name) {
        var candidates = new ArrayList<Path>();
        for (Path parent : List.of(root.resolve("JetBrains"), root.resolve("Programs"),
                root.resolve("JetBrains/Toolbox/apps"))) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var dirs = Files.list(parent)) {
                dirs.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).matches("(intellij|idea).*"))
                        .limit(30).forEach(path -> candidates.add(path.resolve("bin").resolve(name)));
            } catch (IOException unavailable) {
                // This installation location is inaccessible.
            }
        }
        return candidates;
    }

    static Path checked(Path candidate, String expected, List<Path> roots) {
        if (!candidate.isAbsolute() || candidate.toString().startsWith("\\\\") || candidate.getFileName() == null
                || !expected.equalsIgnoreCase(candidate.getFileName().toString())
                || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            Path real = candidate.toRealPath();
            if (!expected.equalsIgnoreCase(real.getFileName().toString())) return null;
            for (Path root : roots) {
                if (Files.isDirectory(root) && real.startsWith(root.toRealPath())) return real;
            }
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
        return null;
    }

    private static Path systemDirectory() {
        var kernel = Native.load("kernel32", SystemDirectories.class);
        char[] directory = new char[32_768];
        int length = kernel.GetSystemDirectoryW(directory, directory.length);
        if (length == 0 || length >= directory.length) throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
        return Path.of(Native.toString(directory));
    }

    private interface SystemDirectories extends StdCallLibrary {
        int GetSystemDirectoryW(char[] buffer, int size);
    }
}
