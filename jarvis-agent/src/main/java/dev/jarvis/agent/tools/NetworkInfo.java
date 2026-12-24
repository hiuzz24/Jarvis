package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class NetworkInfo {
    private NetworkInfo() {}

    static JsonNode read(String action, BooleanSupplier permit) throws IOException, InterruptedException {
        check(permit);
        var result = WindowsTools.JSON.objectNode().put("action", action).putNull("online").putNull("ssid");
        var addresses = result.putArray("addresses");
        switch (action) {
            case "online", "wifi" -> {
                var profile = profile(action, permit);
                if ("online".equals(action) && profile.path("online").isBoolean())
                    result.set("online", profile.get("online"));
                if ("wifi".equals(action) && profile.path("ssid").isTextual()) {
                    String name = ToolCatalog.wifiLabel(profile.path("ssid").asText());
                    if (!name.isBlank()) result.put("ssid", name);
                }
            }
            case "local_ip" -> {
                var interfaces = NetworkInterface.getNetworkInterfaces();
                var found = new java.util.TreeSet<String>();
                while (interfaces != null && interfaces.hasMoreElements()) {
                    check(permit);
                    var adapter = interfaces.nextElement();
                    if (!adapter.isUp() || adapter.isLoopback()) continue;
                    for (var address : java.util.Collections.list(adapter.getInetAddresses())) {
                        if (address instanceof Inet4Address && ToolCatalog.privateIpv4(address.getHostAddress()))
                            found.add(address.getHostAddress());
                    }
                }
                found.stream().limit(4).forEach(addresses::add);
            }
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        check(permit);
        return result;
    }

    private static void check(BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
    }

    private static JsonNode profile(String action, BooleanSupplier permit) throws IOException, InterruptedException {
        var shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        try (var script = NetworkInfo.class.getResourceAsStream("/network-info.ps1")) {
            if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
            String command = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            var builder = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(command.getBytes(StandardCharsets.UTF_16LE)));
            builder.environment().put("PSModulePath", shell.getParent().resolve("Modules").toString());
            builder.environment().put("NEXA_NETWORK_ACTION", action);
            var child = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!child.waitFor(50, TimeUnit.MILLISECONDS)) {
                    check(permit);
                    if (System.nanoTime() >= end) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
                }
                if (child.exitValue() != 0) throw new ToolFailure(Error.ACCESS_DENIED);
                return AgentProtocol.mapper().readTree(child.getInputStream().readNBytes(2048));
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }
        }
    }
}
