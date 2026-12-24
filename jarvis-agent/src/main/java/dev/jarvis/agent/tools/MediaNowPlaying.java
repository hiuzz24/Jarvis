package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class MediaNowPlaying {
    private MediaNowPlaying() {}

    private static void check(BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
    }

    static JsonNode read(BooleanSupplier permit) throws Exception { return run("read", permit); }

    static JsonNode control(String action, BooleanSupplier permit) throws Exception {
        if (!java.util.Set.of("pause","resume","stop").contains(action)) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        return run(action,permit);
    }

    static JsonNode controlResult(String action, JsonNode payload) {
        var out = WindowsTools.JSON.objectNode().put("action", action)
                .put("sent", payload.path("sent").asBoolean())
                .put("verified", payload.path("verified").asBoolean())
                .put("playbackStatus", payload.path("playbackStatus").asText("Unknown"));
        if (!ToolCatalog.validOutput("media_control", out)) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
        return out;
    }

    private static JsonNode run(String action,BooleanSupplier permit) throws Exception {
        check(permit);
        var shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        try (var script = MediaNowPlaying.class.getResourceAsStream("/media-now-playing.ps1")) {
            if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
            String command = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            var builder = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(command.getBytes(StandardCharsets.UTF_16LE)));
            builder.environment().put("PSModulePath", shell.getParent().resolve("Modules").toString());
            builder.environment().put("NEXA_MEDIA_ACTION",action);
            var process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                while (!process.waitFor(50, TimeUnit.MILLISECONDS)) {
                    WindowsTools.check(permit);
                    if (System.nanoTime() >= deadline) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
                }
                check(permit);
                if (process.exitValue() != 0) throw new ToolFailure(Error.AUDIO_UNAVAILABLE);
                var payload = AgentProtocol.mapper().readTree(process.getInputStream().readNBytes(2048));
                if (!"read".equals(action)) {
                    return controlResult(action, payload);
                }
                return WindowsTools.JSON.objectNode()
                        .put("title", ToolCatalog.shortPrivateLabel(payload.path("title").asText()))
                        .put("artist", ToolCatalog.shortPrivateLabel(payload.path("artist").asText()))
                        .put("playbackStatus", payload.path("playbackStatus").asText("Unknown"));
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
