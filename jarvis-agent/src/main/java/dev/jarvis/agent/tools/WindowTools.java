package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.BrowserWindowActivator.NativeWindows;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Window, media, lock and clipboard tools. Everything is injectable so it can be tested without a desktop. */
final class WindowTools {
    static final String PROPERTY_ENABLED = "jarvis.window.focus";
    static final int MAX_WINDOWS = 10;
    static final int TEXT_LIMIT = 60;
    /** Never closed or listed: the shell and NEXA's own processes. */
    private static final Set<String> PROTECTED = Set.of("explorer.exe", "dwm.exe", "winlogon.exe", "csrss.exe",
            "lsass.exe", "services.exe", "svchost.exe", "java.exe", "javaw.exe", "jarvis.exe", "nexa.exe");
    private static final Map<String, Integer> MEDIA_KEYS = Map.of("play_pause", 0xB3, "next", 0xB0,
            "previous", 0xB1, "stop", 0xB2);

    static final WindowTools INSTANCE = new WindowTools(new BrowserWindowActivator.Win32NativeWindows(),
            WindowsDesktop::unlocked, () -> !"false".equalsIgnoreCase(System.getProperty(PROPERTY_ENABLED)),
            ProcessHandle.current().pid(), 5000L, 200L, text -> {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            });

    interface Clipboard { void write(String text) throws Exception; }

    private final NativeWindows natives;
    private final BooleanSupplier unlocked;
    private final BooleanSupplier focusEnabled;
    private final long ownPid;
    private final long closeWaitMs;
    private final long closePollMs;
    private final Clipboard clipboard;
    private final BrowserWindowActivator activator;

    WindowTools(NativeWindows natives, BooleanSupplier unlocked, BooleanSupplier focusEnabled, long ownPid,
                long closeWaitMs, long closePollMs, Clipboard clipboard) {
        this.natives = natives;
        this.unlocked = unlocked;
        this.focusEnabled = focusEnabled;
        this.ownPid = ownPid;
        this.closeWaitMs = closeWaitMs;
        this.closePollMs = closePollMs;
        this.clipboard = clipboard;
        this.activator = new BrowserWindowActivator(natives, unlocked, focusEnabled, 0L, 0L, 0L, 25L, pid -> false);
    }

    private record Candidate(WindowInfo window, String app, String title) {}

    private List<Candidate> candidates() {
        if (!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        var result = new ArrayList<Candidate>();
        for (WindowInfo win : natives.listTopLevelWindows()) {
            if (win == null || !win.visible() || win.toolWindow() || win.owned() || win.pid() == ownPid) continue;
            String app = appName(win.exePath());
            if (app.isEmpty() || PROTECTED.contains(app + ".exe")) continue;
            String title = clean(win.title());
            if (title.isEmpty()) continue;
            result.add(new Candidate(win, app, title));
        }
        return result;
    }

    JsonNode list(BooleanSupplier permit) {
        WindowsTools.check(permit);
        var windows = WindowsTools.JSON.arrayNode();
        for (Candidate c : candidates()) {
            if (windows.size() >= MAX_WINDOWS) break;
            windows.addObject().put("app", c.app()).put("title", c.title());
        }
        var out = WindowsTools.JSON.objectNode();
        out.set("windows", windows);
        out.put("count", windows.size());
        return out;
    }

    JsonNode focus(String query, BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!focusEnabled.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        Candidate match = null;
        List<Candidate> all = candidates();
        for (Candidate c : all) {
            if (c.title().toLowerCase(Locale.ROOT).contains(needle)) { match = c; break; }
        }
        if (match == null) {
            for (Candidate c : all) {
                if (c.app().toLowerCase(Locale.ROOT).contains(needle)) { match = c; break; }
            }
        }
        if (match == null) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        boolean focused = activator.activate(match.window(), permit);
        return WindowsTools.JSON.objectNode().put("focused", focused).put("app", match.app()).put("title", match.title());
    }

    JsonNode media(String action, BooleanSupplier permit) {
        WindowsTools.check(permit);
        Integer key = MEDIA_KEYS.get(action);
        if (key == null) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        if (!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        boolean sent = natives.mediaKey(key);
        return WindowsTools.JSON.objectNode().put("action", action).put("sent", sent);
    }

    JsonNode lock(BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (unlocked.getAsBoolean() && !natives.lockWorkstation()) throw new ToolFailure(Error.NATIVE_ERROR);
        return WindowsTools.JSON.objectNode().put("locked", true);
    }

    JsonNode writeClipboard(String text, BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (text == null || text.isBlank() || text.length() > 240 || ToolCatalog.sensitive(text)) {
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }
        try {
            clipboard.write(text);
        } catch (Exception | LinkageError unavailable) {
            throw new ToolFailure(Error.CLIPBOARD_UNAVAILABLE);
        }
        return WindowsTools.JSON.objectNode().put("written", true).put("length", text.length());
    }

    /**
     * Graceful close of every window of one verified executable. No key injection and no process kill:
     * an app with unsaved work shows its own "Save?" prompt and stays open, which is reported as waitingForUser.
     */
    JsonNode close(Path executable, BooleanSupplier permit) throws InterruptedException {
        WindowsTools.check(permit);
        if (executable == null || PROTECTED.contains(String.valueOf(executable.getFileName()).toLowerCase(Locale.ROOT))) {
            throw new ToolFailure(Error.ACCESS_DENIED);
        }
        if (!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        List<WindowInfo> targets = windowsOf(executable);
        if (targets.isEmpty()) throw new ToolFailure(Error.APP_NOT_RUNNING);
        int initial = targets.size();
        for (WindowInfo win : targets) {
            WindowsTools.check(permit);
            natives.closeWindow(win.hwnd());
        }
        long deadline = System.nanoTime() + closeWaitMs * 1_000_000L;
        List<WindowInfo> remaining = targets;
        while (!remaining.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(Math.max(1L, closePollMs));
            WindowsTools.check(permit);
            remaining = windowsOf(executable);
        }
        return WindowsTools.JSON.objectNode().put("closed", remaining.isEmpty())
                .put("waitingForUser", !remaining.isEmpty()).put("windows", initial)
                .put("app", appName(executable.toString()));
    }

    private List<WindowInfo> windowsOf(Path executable) {
        var result = new ArrayList<WindowInfo>();
        for (WindowInfo win : natives.listTopLevelWindows()) {
            if (win == null || !win.visible() || win.toolWindow() || win.owned() || win.pid() == ownPid) continue;
            if (BrowserWindowActivator.sameExecutable(win.exePath(), executable)) result.add(win);
        }
        return result;
    }

    static String appName(String exePath) {
        if (exePath == null || exePath.isBlank()) return "";
        String name = exePath.replace('/', '\\');
        name = name.substring(name.lastIndexOf('\\') + 1);
        if (name.toLowerCase(Locale.ROOT).endsWith(".exe")) name = name.substring(0, name.length() - 4);
        name = name.strip();
        return name.length() > 40 ? name.substring(0, 40) : name;
    }

    /** One short line: control characters removed, secrets masked, cut to 60 chars, never leaves a secret behind. */
    static String clean(String raw) {
        if (raw == null) return "";
        String text = ToolCatalog.redact(raw.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip());
        if (text.length() > TEXT_LIMIT) text = text.substring(0, TEXT_LIMIT).strip();
        return ToolCatalog.sensitive(text) ? "" : text;
    }
}
