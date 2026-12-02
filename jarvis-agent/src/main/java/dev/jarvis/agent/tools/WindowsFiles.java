package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.KnownFolders;
import com.sun.jna.platform.win32.Shell32Util;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

final class WindowsFiles {
    private static final int REPARSE_POINT = 0x400;
    private static final int HIDDEN_OR_SYSTEM = 0x6;
    private static final int MAX_VISITED = 2048;
    private static final int MAX_DEPTH = 4;
    private static final Map<String, GUID> ROOTS = Map.of("DOCUMENTS", KnownFolders.FOLDERID_Documents,
            "DOWNLOADS", KnownFolders.FOLDERID_Downloads, "DESKTOP", KnownFolders.FOLDERID_Desktop);
    private static final Set<String> TEXT = Set.of("txt", "md", "csv");
    private final WindowsApplicationLauncher applications;
    private final AllowedFolderSettings settings = new AllowedFolderSettings();

    WindowsFiles(WindowsApplicationLauncher applications) { this.applications = applications; }

    JsonNode listRoots() throws IOException { return settings.list(); }

    JsonNode registerRoot(Map<String, String> args, BooleanSupplier permit) throws IOException {
        return settings.register(args.get("root"), args.get("absolutePath"), permit);
    }

    JsonNode list(Map<String, String> args, BooleanSupplier permit) throws IOException {
        return scan(args, permit, false);
    }

    JsonNode find(Map<String, String> args, BooleanSupplier permit) throws IOException {
        return scan(args, permit, true);
    }

    private JsonNode scan(Map<String, String> args, BooleanSupplier permit, boolean recursive) throws IOException {
        Path root = root(args);
        Path parent = checked(root, args.get("path"));
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) throw new NoSuchFileException("directory");
        var entries = WindowsTools.JSON.arrayNode();
        int limit = Integer.parseInt(args.getOrDefault("limit", "8"));
        String query = args.getOrDefault("query", "").toLowerCase(Locale.ROOT);
        String extension = args.getOrDefault("extension", "").toLowerCase(Locale.ROOT);
        var scan = new Scan(entries, limit, query, extension, recursive, permit);
        scan.visit(root, parent, 0);
        var result = WindowsTools.JSON.objectNode().put("truncated", scan.truncated);
        result.set("entries", entries);
        return result;
    }

    JsonNode open(Map<String, String> args, BooleanSupplier permit) throws IOException {
        Path root = root(args);
        Path file = checked(root, args.get("path"));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !TEXT.contains(extension(file))) {
            throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        }
        WindowsTools.check(permit);
        file = checked(root, args.get("path"));
        long pid = applications.launch("notepad", file);
        return WindowsTools.JSON.objectNode().put("path", relative(root, file)).put("started", true).put("processId", pid);
    }

    JsonNode readText(Map<String, String> args, BooleanSupplier permit) throws IOException {
        Path root = root(args);
        Path file = checked(root, args.get("path"));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !TEXT.contains(extension(file))) {
            throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        }
        WindowsTools.check(permit);
        file = checked(root, args.get("path"));
        return TextChunks.read(file, relative(root, file), Integer.parseInt(args.getOrDefault("chunk", "0")));
    }

    JsonNode create(Map<String, String> args, BooleanSupplier permit) throws IOException {
        Path root = root(args);
        Path parent = checked(root, args.get("path"));
        String name = args.get("folderName");
        if (!ToolCatalog.safeName(name)) throw new ToolFailure(Error.PATH_BLOCKED);
        Path folder = parent.resolve(name);
        if (folder.toString().length() >= 260) throw new ToolFailure(Error.PATH_BLOCKED);
        WindowsTools.check(permit);
        checked(root, args.get("path"));
        Files.createDirectory(folder);
        return WindowsTools.JSON.objectNode().put("path", relative(root, folder)).put("created", true);
    }

    private Path root(Map<String, String> args) throws IOException {
        GUID folder = ROOTS.get(args.get("root"));
        if (folder == null) return settings.get(args.get("root"));
        Path root = Path.of(Shell32Util.getKnownFolderPath(folder)).normalize();
        if (!root.isAbsolute() || root.toString().startsWith("\\\\") || root.toString().length() >= 260
                || Kernel32.INSTANCE.GetDriveType(root.getRoot().toString()) != 3) {
            throw new ToolFailure(Error.PATH_BLOCKED);
        }
        Path component = root.getRoot();
        for (Path part : root) {
            component = component.resolve(part);
            if (!plain(component)) throw new ToolFailure(Error.PATH_BLOCKED);
        }
        return root.toRealPath();
    }

    static Path checked(Path root, String relative) throws IOException {
        if (relative == null) return root;
        Path current = root;
        for (String name : relative.split("[/\\\\]", -1)) {
            if (!ToolCatalog.safeName(name)) throw new ToolFailure(Error.PATH_BLOCKED);
            current = current.resolve(name);
            if (current.toString().length() >= 260) throw new ToolFailure(Error.PATH_BLOCKED);
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.readAttributes(current, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            }
            if (!plain(current)) throw new ToolFailure(Error.PATH_BLOCKED);
        }
        Path real = current.toRealPath();
        if (!real.startsWith(root)) throw new ToolFailure(Error.PATH_BLOCKED);
        return real;
    }

    static boolean plain(Path path) {
        int flags = Kernel32.INSTANCE.GetFileAttributes(path.toString());
        return flags != -1 && (flags & (REPARSE_POINT | HIDDEN_OR_SYSTEM)) == 0 && !Files.isSymbolicLink(path);
    }

    private static String extension(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }

    private static String relative(Path root, Path path) { return root.relativize(path).toString().replace('\\', '/'); }

    private static final class Scan {
        private final ArrayNode entries;
        private final int limit;
        private final String query;
        private final String extension;
        private final boolean recursive;
        private final BooleanSupplier permit;
        private int visited;
        private int resultBytes;
        private boolean truncated;

        Scan(ArrayNode entries, int limit, String query, String extension, boolean recursive, BooleanSupplier permit) {
            this.entries = entries;
            this.limit = limit;
            this.query = query;
            this.extension = extension;
            this.recursive = recursive;
            this.permit = permit;
        }

        void visit(Path root, Path directory, int depth) throws IOException {
            try (var paths = Files.newDirectoryStream(directory)) {
                for (Path path : paths) {
                    WindowsTools.check(permit);
                    if (++visited > MAX_VISITED || entries.size() >= limit) {
                        truncated = true;
                        return;
                    }
                    String name = path.getFileName().toString();
                    String relative = relative(root, path);
                    if (relative.length() > 240 || !ToolCatalog.safeName(name) || !plain(path)) continue;
                    boolean folder = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
                    if (!recursive || (!folder && name.toLowerCase(Locale.ROOT).contains(query)
                            && (extension.isEmpty() || extension.equals(extension(path))))) {
                        resultBytes += relative.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 40;
                        if (resultBytes > 3000) {
                            truncated = true;
                            return;
                        }
                        entries.addObject().put("path", relative).put("directory", folder);
                    }
                    if (recursive && folder && depth < MAX_DEPTH) {
                        try {
                            visit(root, checked(root, relative), depth + 1);
                        } catch (java.nio.file.AccessDeniedException | NoSuchFileException skipped) {
                            truncated = true;
                        }
                    } else if (recursive && folder) {
                        truncated = true;
                    }
                }
            }
        }
    }
}
