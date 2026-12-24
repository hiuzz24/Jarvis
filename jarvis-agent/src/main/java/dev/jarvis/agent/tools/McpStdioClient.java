package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Bounded MCP stdio transport. A failed/cancelled call is never retried. */
final class McpStdioClient implements AutoCloseable {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final int MAX_FRAME_BYTES = 1_048_576;
    private static final Set<String> PROTOCOLS = Set.of("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    private final McpConfiguration.Server config;
    private final Duration timeout;
    private volatile Process process;
    private volatile BufferedWriter writer;
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final Set<String> tools = new HashSet<>();
    private long nextId;
    private boolean ready;

    McpStdioClient(McpConfiguration.Server config) { this(config, Duration.ofSeconds(30)); }
    McpStdioClient(McpConfiguration.Server config, Duration timeout) {
        this.config = config;
        this.timeout = timeout;
    }

    synchronized JsonNode call(String name, ObjectNode arguments, BooleanSupplier permit) {
        WindowsTools.check(permit);
        try {
            if (!ready) start(permit);
            if (!tools.contains(name)) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
            ObjectNode params = JSON.createObjectNode().put("name", name);
            params.set("arguments", arguments);
            JsonNode result = request("tools/call", params, permit);
            if (!result.isObject() || result.path("isError").asBoolean(false)) throw new ToolFailure(Error.NATIVE_ERROR);
            WindowsTools.check(permit);
            return result;
        } catch (ToolFailure failure) {
            close();
            throw failure;
        } catch (Exception failure) {
            close();
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw new ToolFailure(Error.CANCELLED);
            }
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
    }

    private void start(BooleanSupplier permit) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(config.command()).directory(config.directory().toFile());
        Map<String, String> inherited = new HashMap<>(builder.environment());
        builder.environment().clear();
        for (String name : List.of("SystemRoot", "WINDIR", "PATH", "PATHEXT", "COMSPEC", "TEMP", "TMP",
                "USERPROFILE", "APPDATA", "LOCALAPPDATA", "PROGRAMFILES", "PROGRAMFILES(X86)", "HOME")) {
            inherited.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .forEach(e -> builder.environment().put(e.getKey(), e.getValue()));
        }
        builder.environment().putAll(config.environment());
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        process = builder.start();
        writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        Process started = process;
        Thread.ofVirtual().name("nexa-mcp-reader").start(() -> read(started));
        ObjectNode initialize = JSON.createObjectNode().put("protocolVersion", "2025-11-25");
        initialize.putObject("capabilities");
        initialize.putObject("clientInfo").put("name", "nexa-agent").put("version", "1");
        JsonNode negotiated = request("initialize", initialize, permit);
        if (!PROTOCOLS.contains(negotiated.path("protocolVersion").asText())
                || !negotiated.path("capabilities").has("tools")) throw new IOException("MCP initialization rejected");
        send(JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "notifications/initialized"));
        String cursor = null;
        for (int page = 0; page < 16; page++) {
            ObjectNode params = JSON.createObjectNode();
            if (cursor != null) params.put("cursor", cursor);
            JsonNode listing = request("tools/list", params, permit);
            if (!listing.path("tools").isArray()) throw new IOException("Invalid MCP tool list");
            for (JsonNode tool : listing.path("tools")) {
                if (!tool.path("name").isTextual() || !tool.path("inputSchema").isObject()) throw new IOException();
                tools.add(tool.path("name").asText());
                if (tools.size() > 256) throw new IOException();
            }
            cursor = listing.path("nextCursor").asText(null);
            if (cursor == null) { ready = true; return; }
        }
        throw new IOException("MCP tool listing exceeded limit");
    }

    private JsonNode request(String method, ObjectNode params, BooleanSupplier permit) throws Exception {
        long id = ++nextId;
        CompletableFuture<JsonNode> response = new CompletableFuture<>();
        pending.put(id, response);
        try {
            ObjectNode frame = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
            frame.set("params", params);
            send(frame);
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                WindowsTools.check(permit);
                try { return response.get(50, TimeUnit.MILLISECONDS); }
                catch (TimeoutException waiting) { /* Recheck cancellation while waiting for stdout. */ }
            }
            System.err.println("NEXA MCP request timed out at " + method);
            throw new ToolFailure(Error.DEADLINE_EXCEEDED);
        } finally { pending.remove(id); }
    }

    private synchronized void send(ObjectNode frame) throws IOException {
        writer.write(JSON.writeValueAsString(frame));
        writer.newLine();
        writer.flush();
    }

    private void read(Process owner) {
        try (InputStream input = owner.getInputStream()) {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int b;
            while ((b = input.read()) != -1) {
                if (b != '\n') {
                    if (line.size() >= MAX_FRAME_BYTES) throw new IOException("MCP frame exceeded limit");
                    line.write(b);
                    continue;
                }
                JsonNode frame = JSON.readTree(line.toByteArray());
                line.reset();
                if (frame == null || !"2.0".equals(frame.path("jsonrpc").asText())) throw new IOException();
                if (frame.has("method")) {
                    // This client does not grant sampling, elicitation, filesystem roots or other server callbacks.
                    if (frame.has("id")) throw new IOException("Unsupported MCP server request");
                    continue;
                }
                CompletableFuture<JsonNode> response = pending.get(frame.path("id").asLong(-1));
                if (response == null) throw new IOException("Unexpected MCP response");
                if (frame.has("error") || !frame.has("result")) response.completeExceptionally(new IOException("MCP request failed"));
                else response.complete(frame.get("result"));
            }
            throw new EOFException();
        } catch (Exception failure) {
            if (process == owner) pending.values().forEach(f -> f.completeExceptionally(new IOException("MCP transport closed")));
        }
    }

    static String text(JsonNode result) {
        StringBuilder text = new StringBuilder();
        for (JsonNode block : result.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                if (!text.isEmpty()) text.append('\n');
                text.append(block.path("text").asText());
            }
        }
        return text.toString();
    }

    @Override public void close() {
        ready = false;
        tools.clear();
        Process old = process;
        process = null;
        if (old != null) {
            var children = old.descendants().toList();
            try {
                // EOF lets stdio servers release their working directory and files cleanly.
                old.getOutputStream().close();
                if (!old.waitFor(1, TimeUnit.SECONDS)) old.destroyForcibly();
                children.forEach(ProcessHandle::destroyForcibly);
                old.waitFor(2, TimeUnit.SECONDS);
                for (var child : children) {
                    try { child.onExit().get(2, TimeUnit.SECONDS); }
                    catch (ExecutionException | TimeoutException ignored) { }
                }
            } catch (IOException ignored) {
                children.forEach(ProcessHandle::destroyForcibly);
                old.destroyForcibly();
            } catch (InterruptedException interrupted) {
                children.forEach(ProcessHandle::destroyForcibly);
                old.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                try { old.getInputStream().close(); } catch (IOException ignored) { }
                try { old.getErrorStream().close(); } catch (IOException ignored) { }
            }
        }
        pending.values().forEach(f -> f.completeExceptionally(new IOException("MCP closed")));
    }
}
