package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Owner-controlled process configuration. Tool arguments never supply executable paths or environment names. */
final class McpConfiguration {
    record Server(List<String> command, Path directory, Map<String, String> environment) {
        Server {
            command = List.copyOf(command);
            environment = Map.copyOf(environment);
            if (command.isEmpty() || !Path.of(command.getFirst()).isAbsolute()
                    || !Files.isRegularFile(Path.of(command.getFirst())) || !Files.isDirectory(directory)) {
                throw new IllegalArgumentException("Invalid MCP process configuration");
            }
        }
    }

    private final Map<String, Server> servers;
    private final String searchEngine;

    McpConfiguration(Map<String, Server> servers) { this(servers, "bing"); }
    McpConfiguration(Map<String, Server> servers, String searchEngine) {
        this.servers = Map.copyOf(servers);
        if (!List.of("bing", "duckduckgo").contains(searchEngine)) throw new IllegalArgumentException("Invalid search engine");
        this.searchEngine = searchEngine;
    }
    String searchEngine() { return searchEngine; }

    static McpConfiguration load() {
        String file = System.getProperty("nexa.mcp.config", System.getenv("NEXA_MCP_CONFIG"));
        if (file == null || file.isBlank()) return new McpConfiguration(Map.of());
        try {
            Path path = Path.of(file).toAbsolutePath().normalize();
            if (Files.size(path) > 32_768) throw new IOException();
            JsonNode root = AgentProtocol.mapper().readTree(Files.readString(path));
            Map<String, Server> servers = new LinkedHashMap<>();
            for (String name : List.of("playwright", "fetch")) {
                JsonNode entry = root.path(name);
                if (!entry.path("enabled").asBoolean(false)) continue;
                if (!entry.path("command").isArray()) throw new IOException();
                List<String> command = new ArrayList<>();
                for (JsonNode arg : entry.path("command")) {
                    if (!arg.isTextual() || arg.asText().contains("\u0000")) throw new IOException();
                    command.add(arg.asText());
                }
                Map<String, String> env = new LinkedHashMap<>();
                for (String variable : List.of("TEMP", "TMP", "PLAYWRIGHT_BROWSERS_PATH")) {
                    JsonNode value = entry.path("environment").path(variable);
                    if (value.isTextual()) {
                        if (!Path.of(value.asText()).isAbsolute()) throw new IOException();
                        env.put(variable, value.asText());
                    }
                }
                servers.put(name, new Server(command, Path.of(entry.path("cwd").asText()).toAbsolutePath(), env));
            }
            return new McpConfiguration(servers, root.path("searchEngine").asText("bing"));
        } catch (Exception invalid) {
            throw new IllegalStateException("MCP_CONFIGURATION_INVALID");
        }
    }

    Server server(String name) { return servers.get(name); }
    boolean enabled(String name) { return servers.containsKey(name); }
}
