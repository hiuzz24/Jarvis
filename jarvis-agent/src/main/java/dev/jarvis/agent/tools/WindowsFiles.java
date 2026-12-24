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

    JsonNode preview(Map<String,String> args,BooleanSupplier permit)throws IOException {
        return FileChangePreview.prepare(root(args),args.get("root"),args.get("changes"),permit);
    }

    JsonNode readText(Map<String, String> args, BooleanSupplier permit) throws IOException {
        return readTextAtRoot(root(args), args, permit);
    }

    /** Reads from an already resolved Owner-authorized root. */
    static JsonNode readTextAtRoot(Path root, Map<String, String> args, BooleanSupplier permit) throws IOException {
        WindowsTools.check(permit);
        Path file = checked(root, args.get("path"));
        boolean table="table".equals(args.get("view"));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !(table?Set.of("csv","xlsx"):TEXT).contains(extension(file))) {
            throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        }
        WindowsTools.check(permit);
        file = checked(root, args.get("path"));
        int chunk=Integer.parseInt(args.getOrDefault("chunk","0"));
        JsonNode result;
        if(table){String text=TabularText.read(file,extension(file),Integer.parseInt(args.getOrDefault("sheet","1")),permit);result=TextChunks.chunk(relative(root,file),text,chunk);
            ((com.fasterxml.jackson.databind.node.ObjectNode)result).put("dataTruncated",dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(text).path("truncated").asBoolean());
        }else result=TextChunks.read(file,relative(root,file),chunk);
        WindowsTools.check(permit);
        return result;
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

    JsonNode control(Map<String, String> args, BooleanSupplier permit) throws IOException {
        String action = args.get("action");
        if (!ToolCatalog.valid("file_control", args)) throw new ToolFailure(Error.PATH_BLOCKED);
        Path configured = root(args);
        return controlAtRoot(action, configured, args.get("path"), permit);
    }

    static JsonNode controlAtRoot(String action, Path root, String path, BooleanSupplier permit) throws IOException {
        Runnable check = () -> {
            WindowsTools.check(permit);
            if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked()) throw new ToolFailure(Error.ACCESS_DENIED);
        };
        check.run();
        Path resolved = checked(root, path);
        var result = WindowsTools.JSON.objectNode().put("action", action).put("opened", false)
                .putNull("fileName").putNull("modifiedAt").putNull("sizeBytes");
        switch (action) {
            case "open_folder", "open_document" -> {
                boolean directory = "open_folder".equals(action);
                if (!directory && !ToolCatalog.documentAllowed(path)) throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
                check.run();
                resolved = checked(root, path);
                if (directory ? !Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)
                        : !Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) throw new ToolFailure(Error.PATH_BLOCKED);
                if (com.sun.jna.platform.win32.Shell32.INSTANCE.ShellExecute(null, directory ? "explore" : "open",
                        resolved.toString(), null, null, 1).longValue() <= 32) throw new ToolFailure(Error.LAUNCH_FAILED);
                result.put("opened", true);
            }
            case "recent_download", "folder_size" -> {
                if (!Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) throw new ToolFailure(Error.PATH_BLOCKED);
                var stats = new BoundedFileScan(root, check, "folder_size".equals(action));
                stats.visit(resolved, 0);
                if ("folder_size".equals(action)) result.put("sizeBytes", stats.bytes);
                else if (stats.latest != null) result.put("fileName", ToolCatalog.shortPrivateLabel(stats.latest))
                        .put("modifiedAt", stats.modified.toInstant().toString());
            }
            default -> throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        return result;
    }

    private static final class BoundedFileScan {
        private final Path root;
        private final Runnable check;
        private final boolean recursive;
        private final long start = System.nanoTime();
        private int count;
        private long bytes;
        private String latest;
        private java.nio.file.attribute.FileTime modified;

        private BoundedFileScan(Path root, Runnable check, boolean recursive) {
            this.root = root;
            this.check = check;
            this.recursive = recursive;
        }

        private void visit(Path directory, int depth) throws IOException {
            if (depth > 16) throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            directory = directory.equals(root) ? checked(root, null) : checked(root, relative(root, directory));
            try (var entries = Files.newDirectoryStream(directory)) {
                for (Path child : entries) {
                    check.run();
                    if (++count > 4000 || System.nanoTime() - start >= java.time.Duration.ofSeconds(3).toNanos())
                        throw new ToolFailure(Error.DEADLINE_EXCEEDED);
                    if (!ToolCatalog.safeName(child.getFileName().toString()) || !plain(child)) continue;
                    var safe = checked(root, relative(root, child));
                    var attributes = Files.readAttributes(safe, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (recursive && attributes.isDirectory()) visit(safe, depth + 1);
                    if (!attributes.isRegularFile()) continue;
                    bytes = Math.addExact(bytes, attributes.size());
                    if (modified == null || attributes.lastModifiedTime().compareTo(modified) > 0) {
                        modified = attributes.lastModifiedTime();
                        latest = safe.getFileName().toString();
                    }
                }
            }
        }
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
