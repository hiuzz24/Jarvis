package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

final class BrowserTabSelector {
    static final Set<String> BROWSERS = Set.of("brave", "chrome", "msedge");
    private static final long TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    private BrowserTabSelector() {}

    static com.fasterxml.jackson.databind.JsonNode titles(List<WindowInfo> windows, Runnable checkAccess)
            throws IOException, InterruptedException {
        checkAccess.run();
        var result = WindowsTools.JSON.objectNode();
        var titles = result.putArray("titles");
        if (windows.isEmpty()) return result;
        var builder = command(windows, "/read-browser-tab-titles.ps1");
        var process = builder.start();
        try {
            long deadline = System.nanoTime() + TIMEOUT_NANOS;
            while (!process.waitFor(25, TimeUnit.MILLISECONDS)) {
                checkAccess.run();
                if (System.nanoTime() >= deadline) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            }
            checkAccess.run();
            if (process.exitValue() != 0) throw new ToolFailure(Error.NATIVE_ERROR);
            var values = dev.jarvis.shared.protocol.AgentProtocol.mapper()
                    .readTree(process.getInputStream().readNBytes(4608));
            if (!values.isArray() || values.size() > 8) throw new ToolFailure(Error.NATIVE_ERROR);
            for (var value : values) {
                String title = dev.jarvis.shared.protocol.ToolCatalog.shortPrivateLabel(value.asText());
                if (!title.isBlank()) titles.add(title);
            }
            return result;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static ProcessBuilder command(List<WindowInfo> windows, String resource) throws IOException {
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null) throw new ToolFailure(Error.NATIVE_ERROR);
        try (var script = BrowserTabSelector.class.getResourceAsStream(resource)) {
            if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
            String command = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            var shell = Path.of(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            var builder = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(command.getBytes(StandardCharsets.UTF_16LE)));
            builder.environment().put("PSModulePath", shell.getParent().resolve("Modules").toString());
            builder.environment().put("JARVIS_TAB_WINDOWS", windows.stream()
                    .map(w -> w.hwnd() + "," + w.pid()).collect(Collectors.joining(";")));
            return builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        }
    }

    static long select(List<WindowInfo> windows, String query, Runnable checkAccess) {
        checkAccess.run();
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        Process process = null;
        try {
            var builder = command(windows, "/select-browser-tab.ps1");
            builder.environment().put("JARVIS_TAB_QUERY", query);
            process = builder.start();

            // The helper waits for a final access check before selecting the tab.
            var reply = new StringBuilder();
            var output = process.getInputStream();
            boolean complete = false;
            while (System.nanoTime() < deadline) {
                checkAccess.run();
                if (output.available() > 0) {
                    int value = output.read();
                    if (value == '\n') {
                        complete = true;
                        break;
                    }
                    if (value == '\r') continue;
                    if (value < '0' || value > '9' || reply.length() == 19) {
                        throw new ToolFailure(Error.NATIVE_ERROR);
                    }
                    reply.append((char) value);
                } else if (!process.isAlive()) {
                    if (process.exitValue() == 4) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
                    if (process.exitValue() == 3) return 0;
                    throw new ToolFailure(Error.NATIVE_ERROR);
                } else {
                    Thread.sleep(20);
                }
            }
            if (!complete || System.nanoTime() >= deadline) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            long hwnd = Long.parseLong(reply.toString());
            if (windows.stream().noneMatch(w -> w.hwnd() == hwnd)) throw new ToolFailure(Error.NATIVE_ERROR);
            checkAccess.run();
            try (var input = process.getOutputStream()) {
                input.write("select\n".getBytes(StandardCharsets.US_ASCII));
            }
            while (System.nanoTime() < deadline) {
                checkAccess.run();
                if (process.waitFor(20, TimeUnit.MILLISECONDS)) {
                    if (process.exitValue() == 4) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
                    if (process.exitValue() != 0) throw new ToolFailure(Error.NATIVE_ERROR);
                    return hwnd;
                }
            }
            throw new ToolFailure(Error.DEADLINE_EXCEEDED);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ToolFailure(Error.CANCELLED);
        } catch (IOException | NumberFormatException failure) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
