package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ApplicationProtocol.Entry;
import dev.jarvis.shared.protocol.ToolProtocol;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.ptr.IntByReference;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class InstalledApplications {
    public static final InstalledApplications INSTANCE = new InstalledApplications();
    private volatile Map<String, Entry> entries = Map.of();
    private volatile Map<String, Entry> browserEntries = Map.of();
    private final Set<Process> discovery = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean stopping;
    private final Set<String> portable = new HashSet<>();
    private final Path portableSettings = Path.of(System.getenv().getOrDefault("JARVIS_AGENT_STATE_DIR",
            Path.of(System.getenv("LOCALAPPDATA"), "JARVIS").toString()), "portable-applications.json");
    private static final Set<String> BLOCKED = Set.of("cmd", "powershell", "pwsh", "wscript", "cscript", "mshta",
            "rundll32", "regsvr32", "regedit", "reg", "msiexec", "installutil", "schtasks", "taskkill", "control",
            "mmc", "conhost", "wt", "windowsterminal", "bash", "wsl", "python", "pythonw", "node", "java", "javaw");
    private InstalledApplications() {}

    public synchronized List<Entry> refresh(String portablePath) throws Exception {
        if (Files.isRegularFile(portableSettings, LinkOption.NOFOLLOW_LINKS)) {
            var stored = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(Files.readString(portableSettings));
            for (var value : stored) if (value.isTextual() && portable.size() < 30) portable.add(value.asText());
        }
        if (portablePath != null) {
            Path path = Path.of(portablePath);
            if (!path.isAbsolute() || !portablePath.toLowerCase(Locale.ROOT).endsWith(".exe") || !safePath(path)) {
                throw new IllegalArgumentException("Invalid portable executable");
            }
            portable.add(path.toRealPath().toString());
        }
        var found = new LinkedHashMap<String, Entry>();
        var digests = new HashMap<String, String>();
        var candidates = inspect(null);
        for (String path : portable) {
            for (JsonNode item : inspect(path)) candidates.add(item);
        }
        for (JsonNode raw : candidates) {
            try {
                var entry = describe(raw, digests, true);
                found.merge(entry.id(), entry, (old, next) -> !old.available() && next.available() ? next : old);
            } catch (Exception ignored) {
                // Invalid entries are isolated so one stale shortcut cannot invalidate the catalog.
            }
        }
        for (Entry packaged : List.copyOf(found.values())) {
            if (!packaged.mechanism().equals("AUMID")) continue;
            var relay = found.values().stream().filter(app -> app.mechanism().equals("EXE") && app.available()
                    && app.name().equalsIgnoreCase(packaged.name()) && app.publisher().contains("Microsoft")
                    && packaged.target().toLowerCase(Locale.ROOT).contains(Path.of(app.target()).getFileName()
                            .toString().toLowerCase(Locale.ROOT).replaceFirst("\\.exe$", ""))).findFirst();
            if (relay.isPresent()) {
                Entry nativeApp = relay.get();
                found.put(nativeApp.id(), new Entry(nativeApp.id(), packaged.name(), nativeApp.publisher(), nativeApp.target(),
                        nativeApp.mechanism(), nativeApp.source(), nativeApp.fingerprint(), nativeApp.available(),
                        nativeApp.autoEligible(), nativeApp.reason(), nativeApp.icon()));
                found.remove(packaged.id());
            }
        }
        entries = Map.copyOf(found);
        if (portablePath != null) {
            Files.createDirectories(portableSettings.getParent());
            Path pending = Files.createTempFile(portableSettings.getParent(), "portable-", ".tmp");
            try {
                Files.writeString(pending, dev.jarvis.shared.protocol.AgentProtocol.mapper().writeValueAsString(portable));
                Files.move(pending, portableSettings, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(pending); }
        }
        return entries.values().stream().sorted(Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    public List<Entry> refreshBrowsers() throws Exception {
        long started = System.nanoTime();
        var candidates = inspect(null, true);
        var found = new LinkedHashMap<String, Entry>();
        var digests = new HashMap<String, String>();
        for (var raw : candidates) {
            try {
                var entry = describe(raw, digests, false);
                found.merge(entry.id(), entry, (old, next) -> !old.autoEligible() && next.autoEligible() ? next : old);
            } catch (Exception invalid) {
                // A stale or unreadable registration must not block another browser.
            }
        }
        browserEntries = Map.copyOf(found);
        System.out.printf("JARVIS browser catalog candidates=%d hashes=%d entries=%d ms=%d%n",
                candidates.size(), digests.size(), found.size(), (System.nanoTime() - started) / 1_000_000);
        return List.copyOf(found.values());
    }

    private List<JsonNode> inspect(String portablePath) throws Exception {
        return inspect(portablePath, false);
    }

    private List<JsonNode> inspect(String portablePath, boolean browsersOnly) throws Exception {
        if (stopping) throw new java.io.IOException("Agent stopped");
        String script;
        try (var stream = InstalledApplications.class.getResourceAsStream("/applications-discovery.ps1")) {
            script = new String(Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8);
        }
        Path shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        var builder = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand",
                Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE)));
        builder.environment().put("PSModulePath", shell.getParent().resolve("Modules").toString());
        if (portablePath != null) builder.environment().put("JARVIS_DISCOVERY_PORTABLE", portablePath);
        else builder.environment().remove("JARVIS_DISCOVERY_PORTABLE");
        if (browsersOnly) builder.environment().put("JARVIS_DISCOVERY_BROWSERS", "1");
        else builder.environment().remove("JARVIS_DISCOVERY_BROWSERS");
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process process = builder.start();
        discovery.add(process);
        if (stopping) process.destroyForcibly();
        var output = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return process.getInputStream().readNBytes(2_000_001); }
            catch (java.io.IOException failed) { throw new java.io.UncheckedIOException(failed); }
        });
        try {
            if (!process.waitFor(browsersOnly ? 30 : 90, TimeUnit.SECONDS)) throw new java.io.IOException("Discovery timeout");
            byte[] bytes = output.get(5, TimeUnit.SECONDS);
            if (process.exitValue() != 0 || bytes.length > 2_000_000) throw new java.io.IOException("Discovery failed");
            var result = new ArrayList<JsonNode>();
            dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(bytes).forEach(result::add);
            return result;
        } finally { process.destroyForcibly(); discovery.remove(process); }
    }

    public void stopDiscovery() {
        stopping = true;
        discovery.forEach(Process::destroyForcibly);
    }

    private static Entry describe(JsonNode raw, Map<String, String> digests, boolean includeIcon) throws Exception {
        String mechanism = raw.path("mechanism").asText();
        String target = raw.path("target").asText();
        boolean exe = mechanism.equals("EXE");
        Path path = exe ? Path.of(target) : null;
        boolean available = !exe || safePath(path) && Files.isRegularFile(path) && target.toLowerCase(Locale.ROOT).endsWith(".exe");
        if (available && exe) target = path.toRealPath().toString();
        String base = exe ? Path.of(target).getFileName().toString().replaceFirst("(?i)\\.exe$", "") : target;
        boolean dangerous = BLOCKED.contains(base.toLowerCase(Locale.ROOT))
                || BLOCKED.contains(raw.path("original").asText().toLowerCase(Locale.ROOT).replaceFirst("\\.exe$", ""))
                || base.toLowerCase(Locale.ROOT).matches(".*(?:unins|setup|install|update|elevat|terminal|shell).*");
        boolean arguments = !raw.path("arguments").asText().isBlank();
        String reason = !available ? "Ứng dụng không còn khả dụng"
                : arguments ? "Shortcut có tham số, cần đăng ký executable riêng"
                : dangerous ? "Ứng dụng hệ thống hoặc thực thi mã bị chặn"
                : raw.path("elevation").asBoolean() ? "Ứng dụng có thể yêu cầu quyền quản trị"
                : !exe ? "Ứng dụng đóng gói cần phê duyệt"
                : !raw.path("signed").asBoolean() ? "Chữ ký nhà phát hành chưa được xác minh" : "";
        // Do not interpret or execute shortcut arguments, including URL/file arguments.
        available = available && !arguments && !dangerous;
        String identity = hash((mechanism + "|" + target.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
        String fingerprint;
        if (exe && available) {
            String key = target.toLowerCase(Locale.ROOT);
            fingerprint = digests.get(key);
            if (fingerprint == null) {
                fingerprint = fingerprint(Path.of(target));
                digests.put(key, fingerprint);
            }
        } else {
            fingerprint = hash(target.getBytes(StandardCharsets.UTF_8));
        }
        return new Entry(identity, truncate(raw.path("name").asText(), 140),
                truncate(raw.path("publisher").asText(), 180), target, mechanism, raw.path("source").asText(),
                fingerprint, available, available && exe && reason.isEmpty(), reason, includeIcon && exe && available ? icon(path) : "");
    }

    private static String icon(Path path) {
        try {
            var image = new java.awt.image.BufferedImage(24,24,java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            try {
                var icon = javax.swing.filechooser.FileSystemView.getFileSystemView().getSystemIcon(path.toFile());
                if (icon == null) return "";
                graphics.scale(24.0 / icon.getIconWidth(), 24.0 / icon.getIconHeight());
                icon.paintIcon(null, graphics, 0, 0);
            } finally { graphics.dispose(); }
            var output = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", output);
            String encoded = Base64.getEncoder().encodeToString(output.toByteArray());
            return encoded.length() <= 1800 ? encoded : "";
        } catch (Exception unavailable) { return ""; }
    }

    public JsonNode launch(String id, String expected, BooleanSupplier permit) throws Exception {
        Entry app = entries.get(id);
        if (app == null || !app.available()) throw new ToolFailure(ToolProtocol.Error.EXECUTABLE_UNAVAILABLE);
        if (!app.fingerprint().equals(expected)
                || dev.jarvis.shared.protocol.DesktopInteractionPolicy.runsCommands(app.name())
                || app.mechanism().equals("AUMID") && dev.jarvis.shared.protocol.DesktopInteractionPolicy.runsCommands(app.target()))
            throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        long pid;
        WindowsTools.check(permit);
        if (app.mechanism().equals("EXE")) {
            Path executable = Path.of(app.target());
            if (!safePath(executable) || !fingerprint(executable).equals(expected)) {
                throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
            }
            boolean browser = isBrowserExecutable(executable);
            Set<Long> before = browser ? BrowserWindowActivator.INSTANCE.snapshotHandles() : Set.of();
            try (var lock = Files.newByteChannel(executable, Set.of(StandardOpenOption.READ,
                    com.sun.nio.file.ExtendedOpenOption.NOSHARE_WRITE, com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE))) {
            if (!fingerprint(executable).equals(expected)) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
            pid = new ProcessBuilder(executable.toString()).directory(executable.getParent().toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().pid();
            }
            if (browser) BrowserWindowActivator.INSTANCE.bringToFront(executable, pid, before, permit);
        } else {
            pid = activate(app.target());
        }
        boolean visible=LaunchObservation.await(pid,permit);
        return WindowsTools.JSON.objectNode().put("applicationId", id).put("name", app.name())
                .put("started", true).put("processId", pid).put("windowVerified",visible);
    }

    /** The verified EXE of a cataloged application, for closing its windows. No process is started or hashed. */
    Path closableExecutable(String id, String expected) {
        Entry app = entries.get(id);
        if (app == null) app = browserEntries.get(id);
        if (app == null || !app.available() || !"EXE".equals(app.mechanism())) {
            throw new ToolFailure(ToolProtocol.Error.EXECUTABLE_UNAVAILABLE);
        }
        if (!app.fingerprint().equals(expected)) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        Path executable = Path.of(app.target());
        if (!safePath(executable)) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        return executable;
    }

    <T> T withBrowser(String id, String expected, String browser, BooleanSupplier permit,
            BrowserLaunch<T> launch) throws Exception {
        Entry app = browserEntries.get(id);
        if (app == null) app = entries.get(id);
        if (app == null || !app.available()) throw new ToolFailure(ToolProtocol.Error.EXECUTABLE_UNAVAILABLE);
        Path executable = Path.of(app.target());
        if (!app.autoEligible() || !"EXE".equals(app.mechanism())
                || !expected.equals(app.fingerprint()) || !safePath(executable)
                || !dev.jarvis.shared.protocol.ToolCatalog.browserIdentity(browser, app.target(), app.publisher()))
            throw new ToolFailure(ToolProtocol.Error.BROWSER_IDENTITY_CHANGED);
        try (var lock = Files.newByteChannel(executable, Set.of(StandardOpenOption.READ,
                com.sun.nio.file.ExtendedOpenOption.NOSHARE_WRITE, com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE))) {
            if (!fingerprint(executable).equals(expected)) throw new ToolFailure(ToolProtocol.Error.BROWSER_IDENTITY_CHANGED);
            WindowsTools.check(permit);
            return launch.open(executable);
        }
    }

    static boolean isBrowserExecutable(Path executable) {
        if (executable == null) return false;
        String target = executable.toString();
        for (String family : List.of("chrome", "edge", "brave", "firefox")) {
            if (dev.jarvis.shared.protocol.ToolCatalog.browserExecutable(family, target)) return true;
        }
        return false;
    }

    long openBrowser(String id, String expected, String family, String url, BooleanSupplier permit) throws Exception {
        var launchedExe = new java.util.concurrent.atomic.AtomicReference<Path>();
        var before = new java.util.concurrent.atomic.AtomicReference<Set<Long>>(Set.of());
        long pid = withBrowser(id, expected, family, permit, executable -> {
            launchedExe.set(executable);
            before.set(BrowserWindowActivator.INSTANCE.snapshotHandles());
            return new ProcessBuilder(BrowserProfiles.command(executable, family, url))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().pid();
        });
        BrowserWindowActivator.INSTANCE.bringToFront(launchedExe.get(), pid, before.get(), permit);
        return pid;
    }

    @FunctionalInterface
    interface BrowserLaunch<T> {
        T open(Path path) throws IOException;
    }

    private static long activate(String aumid) {
        if (!aumid.matches("[A-Za-z0-9._-]+![A-Za-z0-9._-]+")) throw new ToolFailure(ToolProtocol.Error.INVALID_ARGUMENTS);
        var ole = Ole32.INSTANCE;
        if (ole.CoInitializeEx(Pointer.NULL, 0).intValue() < 0) throw new ToolFailure(ToolProtocol.Error.NATIVE_ERROR);
        try {
            var pointer = new PointerByReference();
            int hr = ole.CoCreateInstance(new Guid.CLSID("45BA127D-10A8-46EA-8AB7-56EA9078943C"), null, 1,
                    new Guid.IID("2e941141-7f97-4756-ba1d-9decde894a3d"), pointer).intValue();
            if (hr < 0) {
                System.err.println("JARVIS application activation HRESULT " + Integer.toHexString(hr));
                throw new ToolFailure(ToolProtocol.Error.LAUNCH_FAILED);
            }
            var manager = new Activation(pointer.getValue());
            try { return manager.activate(aumid); } finally { manager.Release(); }
        } finally { ole.CoUninitialize(); }
    }

    private static final class Activation extends Unknown {
        Activation(Pointer pointer) { super(pointer); }
        long activate(String id) {
            var pid = new IntByReference();
            int result = _invokeNativeInt(3, new Object[]{getPointer(), new WString(id), null, 0, pid});
            if (result < 0) throw new ToolFailure(ToolProtocol.Error.LAUNCH_FAILED);
            return Integer.toUnsignedLong(pid.getValue());
        }
    }

    private static boolean safePath(Path path) {
        if (!path.isAbsolute() || path.toString().startsWith("\\\\")) return false;
        for (Path current = path; current != null; current = current.getParent()) {
            if (Files.isSymbolicLink(current)) return false;
            try {
                if ((Files.readAttributes(current, java.nio.file.attribute.DosFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS).isOther())) return false;
            } catch (Exception missing) { return false; }
        }
        return true;
    }

    private static String fingerprint(Path file) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int size; (size = stream.read(buffer)) != -1;) digest.update(buffer, 0, size);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static String hash(byte[] value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
    }
    private static String truncate(String value, int limit) { return value.substring(0, Math.min(value.length(), limit)); }
}
