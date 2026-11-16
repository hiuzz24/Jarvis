package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.platform.win32.Kernel32;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class AllowedFolderSettings {
    private static final int LIMIT = 8;

    Path get(String id) throws IOException {
        String value = read().get(id);
        if (value == null) throw new ToolFailure(Error.PATH_BLOCKED);
        return allowed(Path.of(value));
    }

    JsonNode register(String id, String rawPath, BooleanSupplier permit) throws IOException {
        if (!id.startsWith("CUSTOM_") || !ToolCatalog.localAbsolutePath(rawPath)) {
            throw new ToolFailure(Error.PATH_BLOCKED);
        }
        Path root = allowed(Path.of(rawPath));
        var values = read();
        if (values.containsKey(id)) throw new ToolFailure(Error.ALREADY_EXISTS);
        if (values.size() >= LIMIT) throw new ToolFailure(Error.PATH_BLOCKED);
        WindowsTools.check(permit);
        allowed(root);
        values.put(id, root.toString());
        save(values);
        return WindowsTools.JSON.objectNode().put("root", id).put("registered", true);
    }

    JsonNode list() throws IOException {
        var result = WindowsTools.JSON.objectNode();
        var roots = result.putArray("roots");
        for (String id : List.of("DOCUMENTS", "DOWNLOADS", "DESKTOP")) roots.add(id);
        read().keySet().forEach(roots::add);
        return result;
    }

    private static Path allowed(Path path) throws IOException {
        if (!ToolCatalog.localAbsolutePath(path.toString())
                || Kernel32.INSTANCE.GetDriveType(path.getRoot().toString()) != 3) {
            throw new ToolFailure(Error.PATH_BLOCKED);
        }
        Path current = path.getRoot();
        for (Path part : path) {
            current = current.resolve(part);
            if (!WindowsFiles.plain(current)) throw new ToolFailure(Error.PATH_BLOCKED);
        }
        Path real = path.toRealPath();
        if (!Files.isDirectory(real)) throw new ToolFailure(Error.PATH_BLOCKED);
        for (String variable : List.of("SystemRoot", "ProgramFiles", "ProgramFiles(x86)", "ProgramData",
                "APPDATA", "LOCALAPPDATA", "USERPROFILE")) {
            String configured = System.getenv(variable);
            if (configured == null || configured.isBlank()) continue;
            Path protectedPath = Path.of(configured).toAbsolutePath().normalize();
            boolean userHome = variable.equals("USERPROFILE");
            if (protectedPath.startsWith(real) || (!userHome && real.startsWith(protectedPath))) {
                throw new ToolFailure(Error.PATH_BLOCKED);
            }
        }
        return real;
    }

    private static Path file() {
        String profile = System.getenv("JARVIS_AGENT_STATE_DIR");
        if (profile == null || profile.isBlank()) {
            String appData = System.getenv("LOCALAPPDATA");
            if (appData == null || appData.isBlank()) throw new ToolFailure(Error.PATH_BLOCKED);
            profile = Path.of(appData, "JARVIS").toString();
        }
        return Path.of(profile).resolve("approved-folders.json");
    }

    private static Map<String, String> read() throws IOException {
        Path file = file();
        var result = new LinkedHashMap<String, String>();
        if (!Files.exists(file)) return result;
        if (!WindowsFiles.plain(file) || Files.size(file) > 8192) throw new ToolFailure(Error.PATH_BLOCKED);
        var input = AgentProtocol.mapper().readTree(Files.readAllBytes(file));
        if (input == null || !input.isObject() || input.size() > LIMIT) throw new ToolFailure(Error.PATH_BLOCKED);
        var fields = input.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (!entry.getKey().matches("CUSTOM_[A-Z0-9_]{1,20}") || !entry.getValue().isTextual()
                    || !ToolCatalog.localAbsolutePath(entry.getValue().asText())) throw new ToolFailure(Error.PATH_BLOCKED);
            result.put(entry.getKey(), entry.getValue().asText());
        }
        return result;
    }

    private static void save(Map<String, String> values) throws IOException {
        Path destination = file();
        Files.createDirectories(destination.getParent());
        Path pending = Files.createTempFile(destination.getParent(), "folders-", ".tmp");
        try {
            Files.write(pending, AgentProtocol.mapper().writeValueAsBytes(values));
            Files.move(pending, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
