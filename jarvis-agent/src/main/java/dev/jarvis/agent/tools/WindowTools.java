package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.BrowserWindowActivator.NativeWindows;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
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
    interface BrowserTabs {
        long select(List<WindowInfo> windows, String query, Runnable checkAccess);
    }

    private final NativeWindows natives;
    private final BooleanSupplier unlocked;
    private final BooleanSupplier focusEnabled;
    private final long ownPid;
    private final long closeWaitMs;
    private final long closePollMs;
    private final Clipboard clipboard;
    private final BrowserTabs tabs;
    private final BrowserWindowActivator activator;

    WindowTools(NativeWindows natives, BooleanSupplier unlocked, BooleanSupplier focusEnabled, long ownPid,
                long closeWaitMs, long closePollMs, Clipboard clipboard) {
        this(natives, unlocked, focusEnabled, ownPid, closeWaitMs, closePollMs, clipboard, BrowserTabSelector::select);
    }

    WindowTools(NativeWindows natives, BooleanSupplier unlocked, BooleanSupplier focusEnabled, long ownPid,
                long closeWaitMs, long closePollMs, Clipboard clipboard, BrowserTabs tabs) {
        this.tabs = tabs;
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

    JsonNode list(BooleanSupplier permit) { return list(permit,w->true); }
    JsonNode list(BooleanSupplier permit,java.util.function.Predicate<WindowInfo> scope) {
        WindowsTools.check(permit);
        var windows = WindowsTools.JSON.arrayNode();
        for (Candidate c : candidates()) {
            if(!scope.test(c.window()))continue;
            if (windows.size() >= MAX_WINDOWS) break;
            var item = windows.addObject().put("app", c.app()).put("title", c.title());
            if (natives.hung(c.window().hwnd())) item.put("hung", true);
        }
        var out = WindowsTools.JSON.objectNode();
        out.set("windows", windows);
        out.put("count", windows.size());
        return out;
    }

    JsonNode tabTitles(BooleanSupplier permit) throws IOException, InterruptedException {
        Runnable checkAccess = () -> {
            WindowsTools.check(permit);
            if (!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        };
        checkAccess.run();
        var browsers = candidates().stream().filter(c -> BrowserTabSelector.BROWSERS.contains(c.app()))
                .map(Candidate::window).limit(12).toList();
        return BrowserTabSelector.titles(browsers, checkAccess);
    }

    JsonNode focus(String query, BooleanSupplier permit) {
        WindowsTools.check(permit);
        if (!focusEnabled.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        List<Candidate> all = candidates();
        Candidate match = unique(all.stream().filter(c -> c.app().equalsIgnoreCase(needle)).toList());
        if (match == null) match = unique(all.stream().filter(c -> c.title().equalsIgnoreCase(needle)).toList());
        if (match == null) match = unique(all.stream()
                .filter(c -> c.title().toLowerCase(Locale.ROOT).contains(needle)).toList());
        if (match == null && !BrowserTabSelector.BROWSERS.contains(needle)) {
            var browsers = all.stream().filter(c -> BrowserTabSelector.BROWSERS.contains(c.app()))
                    .map(Candidate::window).toList();
            long selected = browsers.isEmpty() ? 0 : tabs.select(browsers, query.strip(), () -> {
                WindowsTools.check(permit);
                if (!unlocked.getAsBoolean() || !focusEnabled.getAsBoolean()) {
                    throw new ToolFailure(Error.ACCESS_DENIED);
                }
            });
            if (selected != 0) {
                WindowInfo original = browsers.stream().filter(w -> w.hwnd() == selected)
                        .findFirst().orElseThrow(() -> new ToolFailure(Error.WINDOW_NOT_FOUND));
                match = candidates().stream().filter(c -> sameProcessWindow(original, c.window()))
                        .findFirst().orElseThrow(() -> new ToolFailure(Error.WINDOW_NOT_FOUND));
            }
        }
        if (match == null) {
            match = unique(all.stream().filter(c -> c.app().toLowerCase(Locale.ROOT).contains(needle)).toList());
        }
        if (match == null) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        Candidate target = match;
        BooleanSupplier stillAllowed = () -> {
            WindowsTools.check(permit);
            if (!focusEnabled.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
            if (candidates().stream().noneMatch(c -> sameProcessWindow(target.window(), c.window())
                    && target.window().title().equals(c.window().title()))) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
            return true;
        };
        boolean focused = activator.activate(target.window(), stillAllowed);
        stillAllowed.getAsBoolean();
        return WindowsTools.JSON.objectNode().put("focused", focused).put("app", match.app()).put("title", match.title());
    }

    private static Candidate unique(List<Candidate> matches) {
        if (matches.size() > 1) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static boolean sameProcessWindow(WindowInfo expected, WindowInfo current) {
        return expected.hwnd() == current.hwnd() && expected.pid() == current.pid()
                && expected.exePath().equals(current.exePath());
    }

    JsonNode assist(String action, String query, BooleanSupplier permit) throws InterruptedException {
        Runnable access = () -> {
            WindowsTools.check(permit);
            if (!unlocked.getAsBoolean() || !focusEnabled.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        };
        access.run();
        boolean inspect="inspect_surface".equals(action);
        var target = assistWindow(query,inspect);
        try (var share = "focus_editor".equals(action) ? null : NativeShare.open(target, () -> {
            access.run();
            return true;
        })) {
            Runnable recheck = () -> {
                access.run();
                var now = assistWindow(query,inspect);
                if (!sameProcessWindow(target, now) || !target.title().equals(now.title()))
                    throw new ToolFailure(Error.WINDOW_NOT_FOUND);
                if (share != null) share.verify();
            };
            return inspect ? ComputerControl.inspectSurface(target,query,recheck) : ComputerControl.assist(target,action,recheck);
        }
    }

    private WindowInfo assistWindow(String query,boolean inspect) {
        var matches = candidates().stream().filter(c -> inspect?ComputerControl.surface(c.app(),query):ComputerControl.matches(c.app(),query)).toList();
        if (matches.size()!=1 || matches.getFirst().window().iconic()) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        return matches.getFirst().window();
    }

    JsonNode layout(String action, String query, BooleanSupplier permit) throws InterruptedException {
        Runnable checkAccess = () -> {
            WindowsTools.check(permit);
            if (!unlocked.getAsBoolean() || !focusEnabled.getAsBoolean()) {
                throw new ToolFailure(Error.ACCESS_DENIED);
            }
        };
        checkAccess.run();
        var all = candidates();
        long foreground = natives.foregroundWindow();
        if ("minimize_all".equals(action)) {
            int verified = 0;
            for (var candidate : all) {
                if (candidate.window().iconic() || WindowLayout.apply(candidate.window(), "minimize", checkAccess)) {
                    verified++;
                }
            }
            return layoutResult(action, all.size() == verified, verified);
        }
        if ("previous".equals(action)) {
            var previous = all.stream().filter(c -> c.window().hwnd() != foreground).findFirst()
                    .orElseThrow(() -> new ToolFailure(Error.WINDOW_NOT_FOUND));
            checkAccess.run();
            boolean verified = activator.activate(previous.window(), permit);
            return layoutResult(action, verified, verified ? 1 : 0);
        }
        List<Candidate> matches;
        if (ToolCatalog.windowPattern(action)) {
            matches = all.stream().filter(c -> ComputerControl.matches(c.app(), query)).toList();
        } else if (query == null) {
            matches = all.stream().filter(c -> c.window().hwnd() == foreground).toList();
        } else {
            String needle = query.strip().toLowerCase(Locale.ROOT);
            matches = all.stream().filter(c -> c.title().toLowerCase(Locale.ROOT).contains(needle)
                    || c.app().equalsIgnoreCase(needle)).toList();
        }
        if (matches.size() != 1) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
        if (ToolCatalog.windowPattern(action)) {
            var target = matches.getFirst().window();
            if (query == null || query.isBlank()) throw new ToolFailure(Error.INVALID_ARGUMENTS);
            boolean changed = ComputerControl.apply(target, action, () -> {
                checkAccess.run();
                if (candidates().stream().noneMatch(c -> c.window().hwnd()==target.hwnd()
                        && c.window().pid()==target.pid() && !c.window().iconic()
                        && target.exePath().equals(c.window().exePath()) && target.title().equals(c.window().title())))
                    throw new ToolFailure(Error.WINDOW_NOT_FOUND);
            });
            return layoutResult(action, changed, changed ? 1 : 0);
        }
        return layoutResult(action, WindowLayout.apply(matches.getFirst().window(), action, checkAccess), 1);
    }

    private static JsonNode layoutResult(String action, boolean verified, int count) {
        return WindowsTools.JSON.objectNode().put("action", action).put("changed", verified).put("count", count);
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
