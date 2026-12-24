package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class McpStdioClientTest {
    @TempDir Path directory;

    static McpConfiguration.Server server(Path directory, String mode) {
        String java = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        return new McpConfiguration.Server(List.of(java, "-cp", cp, FakeServer.class.getName(), mode,
                directory.resolve("calls.txt").toString()), directory, Map.of());
    }

    @Test void initializesListsToolsCallsAndReusesOneConnection() throws Exception {
        try (var client = new McpStdioClient(server(directory, "normal"))) {
            var args = AgentProtocol.mapper().createObjectNode().put("text", "synthetic");
            assertEquals("synthetic", McpStdioClient.text(client.call("echo", args, () -> true)));
            assertEquals("synthetic", McpStdioClient.text(client.call("echo", args, () -> true)));
        }
        assertEquals(List.of("echo", "echo"), Files.readAllLines(directory.resolve("calls.txt")));
    }

    @Test void toolErrorDoesNotRetryOrExposeServerText() throws Exception {
        try (var client = new McpStdioClient(server(directory, "normal"))) {
            var failed = assertThrows(ToolFailure.class, () -> client.call("error", AgentProtocol.mapper().createObjectNode(), () -> true));
            assertEquals(Error.NATIVE_ERROR, failed.code);
            assertFalse(failed.getMessage().contains("provider private detail"));
        }
        assertEquals(List.of("error"), Files.readAllLines(directory.resolve("calls.txt")));
    }

    @Test void cancellationAndTimeoutTerminatePendingCallWithoutRetry() throws Exception {
        try (var client = new McpStdioClient(server(directory, "normal"), Duration.ofSeconds(5))) {
            AtomicBoolean permitted = new AtomicBoolean(true);
            Thread canceller = Thread.ofVirtual().start(() -> {
                try {
                    while (!Files.exists(directory.resolve("calls.txt"))) Thread.sleep(10);
                    permitted.set(false);
                } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            });
            assertEquals(Error.CANCELLED, assertThrows(ToolFailure.class,
                    () -> client.call("wait", AgentProtocol.mapper().createObjectNode(), permitted::get)).code);
            canceller.join(1000);
        }
        assertEquals(List.of("wait"), Files.readAllLines(directory.resolve("calls.txt")));
    }

    @Test void rejectsOversizedResponseAndUnsupportedTool() {
        try (var client = new McpStdioClient(server(directory, "normal"))) {
            assertEquals(Error.UNSUPPORTED_TOOL, assertThrows(ToolFailure.class,
                    () -> client.call("not-listed", AgentProtocol.mapper().createObjectNode(), () -> true)).code);
        }
        try (var client = new McpStdioClient(server(directory, "normal"))) {
            assertEquals(Error.NATIVE_ERROR, assertThrows(ToolFailure.class,
                    () -> client.call("oversize", AgentProtocol.mapper().createObjectNode(), () -> true)).code);
        }
    }

    @Test void configurationDisabledByDefaultAndDeniesRelativeExecutables() {
        assertThrows(IllegalArgumentException.class,
                () -> new McpConfiguration.Server(List.of("node.exe"), directory, Map.of()));
        var empty = new McpConfiguration(Map.of());
        assertFalse(empty.enabled("playwright"));
        assertFalse(empty.enabled("fetch"));
    }

    public static class FakeServer {
        public static void main(String[] args) throws Exception {
            var json = AgentProtocol.mapper();
            try (var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = input.readLine()) != null) {
                    JsonNode frame = json.readTree(line);
                    String method = frame.path("method").asText();
                    if (!frame.has("id")) continue;
                    var result = json.createObjectNode();
                    if (method.equals("initialize")) {
                        result.put("protocolVersion", "2025-11-25").putObject("capabilities").putObject("tools");
                    } else if (method.equals("tools/list")) {
                        var tools = result.putArray("tools");
                        for (String name : List.of("echo", "error", "wait", "oversize", "browser_run_code_unsafe", "fetch")) {
                            var tool = tools.addObject().put("name", name);
                            tool.putObject("inputSchema").put("type", "object");
                        }
                    } else {
                        String name = frame.at("/params/name").asText();
                        Files.writeString(Path.of(args[1]), name + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                        if (name.equals("wait")) { Thread.sleep(30_000); continue; }
                        if (name.equals("oversize")) { System.out.println("x".repeat(1_048_577)); System.out.flush(); continue; }
                        String text = frame.at("/params/arguments/text").asText();
                        if (name.equals("error")) { result.put("isError", true); text = "provider private detail"; }
                        if (name.equals("fetch")) text = "Synthetic public article";
                        if (name.equals("browser_run_code_unsafe")) {
                            String code = frame.at("/params/arguments/code").asText();
                            if (code.contains("const items=await p.locator(")) {
                                text = "challenge".equals(args[0]) ? "{\"status\":202,\"challenge\":true,\"items\":[]}"
                                        : "{\"status\":200,\"challenge\":false,\"items\":[{\"url\":\"https://example.org/\",\"title\":\"Example Domain\",\"snippet\":\"Synthetic result\"}]}";
                            }
                            else if (code.contains("await p.close();return")) text = "{\"closed\":true}";
                            else if (code.contains("return {text}")) text = "{\"text\":\"Synthetic browser article\"}";
                            else text = "{\"url\":\"https://example.org/article\",\"title\":\"Synthetic article\",\"status\":200}";
                            text = "### Result\n" + text + "\n### Ran Playwright code\nredacted test code";
                        }
                        result.putArray("content").addObject().put("type", "text").put("text", text);
                    }
                    var reply = json.createObjectNode().put("jsonrpc", "2.0");
                    reply.set("id", frame.get("id")); reply.set("result", result);
                    System.out.println(json.writeValueAsString(reply)); System.out.flush();
                }
            }
        }
    }
}
