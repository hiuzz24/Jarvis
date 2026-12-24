package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.BrowserWindowActivator.NativeWindows;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class WindowToolsTest {
    private static final long OWN_PID = 4242;
    private static final String BRAVE = "C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe";
    private static final String NOTEPAD = "C:\\Windows\\System32\\notepad.exe";

    private static WindowInfo win(long hwnd, int pid, String exe, String title) {
        return new WindowInfo(hwnd, pid, true, false, false, false, exe, title);
    }

    private static final class Fake implements NativeWindows {
        final List<WindowInfo> windows = new ArrayList<>();
        final List<String> calls = new ArrayList<>();
        final Set<Long> closeable = new java.util.HashSet<>();
        long foreground;
        boolean lockResult = true;

        @Override public boolean hung(long hwnd) { return hwnd == 1; }
        @Override public List<WindowInfo> listTopLevelWindows() { return List.copyOf(windows); }
        @Override public long foregroundWindow() { return foreground; }
        @Override public int windowThreadId(long hwnd) { return 1; }
        @Override public int currentThreadId() { return 2; }
        @Override public void showRestore(long hwnd) { calls.add("restore:" + hwnd); }
        @Override public void allowSetForeground(int pid) { }
        @Override public boolean attachThreadInput(int a, int b, boolean f) { return true; }
        @Override public boolean setForegroundWindow(long hwnd) { foreground = hwnd; calls.add("fg:" + hwnd); return true; }
        @Override public void bringWindowToTop(long hwnd) { }
        @Override public void pulseAltKey() { }
        @Override public void flashWindowTray(long hwnd) { calls.add("flash:" + hwnd); }
        @Override public boolean closeWindow(long hwnd) {
            calls.add("close:" + hwnd);
            if (closeable.contains(hwnd)) windows.removeIf(w -> w.hwnd() == hwnd);
            return true;
        }
        @Override public boolean mediaKey(int vk) { calls.add("media:" + Integer.toHexString(vk)); return true; }
        @Override public boolean lockWorkstation() { calls.add("lock"); return lockResult; }
    }

    private final Fake natives = new Fake();
    private boolean unlocked = true;
    private boolean focusEnabled = true;
    private String clipboardText;
    private boolean clipboardFails;
    private boolean replaceWindow;
    private long selectedTabWindow;
    private boolean cancelDuringTabSearch;
    private boolean lockDuringTabSearch;
    private boolean cancelled;
    private final List<String> tabQueries = new ArrayList<>();
    private final WindowTools tools = new WindowTools(natives, () -> unlocked, () -> focusEnabled, OWN_PID,
            30L, 1L, text -> {
                if (clipboardFails) throw new IllegalStateException("busy");
                clipboardText = text;
            }, (windows, query, checkAccess) -> {
                assertEquals(List.of(2L), windows.stream().map(WindowInfo::hwnd).toList());
                tabQueries.add(query);
                if (cancelDuringTabSearch) cancelled = true;
                if (lockDuringTabSearch) unlocked = false;
                checkAccess.run();
                if (replaceWindow) natives.windows.set(0, win(2, 333, BRAVE, "New Tab"));
                return selectedTabWindow;
            });
    private static final java.util.function.BooleanSupplier PERMIT = () -> true;

    @Test
    void listsOnlyUserWindowsWithShortMaskedTitlesThatPassOutputValidation() {
        natives.windows.add(win(1, 100, BRAVE, "Nhạc lofi - YouTube - Brave"));
        natives.windows.add(win(2, 101, NOTEPAD, "token: abc123secret - ghi chú.txt"));
        natives.windows.add(win(3, (int) OWN_PID, "C:\\x\\java.exe", "NEXA agent"));
        natives.windows.add(new WindowInfo(4, 102, true, true, false, false, NOTEPAD, "tool window"));
        natives.windows.add(new WindowInfo(5, 103, true, false, true, false, NOTEPAD, "owned"));
        natives.windows.add(win(6, 104, "C:\\Windows\\explorer.exe", "File Explorer"));
        natives.windows.add(win(7, 105, NOTEPAD, ""));
        natives.windows.add(win(8, 106, NOTEPAD, "x".repeat(200)));

        JsonNode out = tools.list(PERMIT);

        assertEquals(3, out.path("count").asInt());
        assertEquals("brave", out.path("windows").get(0).path("app").asText());
        assertEquals("Nhạc lofi - YouTube - Brave", out.path("windows").get(0).path("title").asText());
        assertFalse(out.toString().contains("abc123secret"));
        assertTrue(out.path("windows").get(1).path("title").asText().contains("[đã ẩn]"));
        assertEquals(60, out.path("windows").get(2).path("title").asText().length());
        assertTrue(ToolCatalog.validOutput("list_open_windows", out));
        var item = (com.fasterxml.jackson.databind.node.ObjectNode)out.path("windows").get(0);
        assertTrue(item.path("hung").asBoolean());
        item.put("hung","untrusted");
        assertFalse(ToolCatalog.validOutput("list_open_windows", out));
        assertFalse(out.toString().contains("NEXA agent"));
        assertFalse(out.toString().contains("File Explorer"));
    }

    @Test
    void limitsTheListToTenWindows() {
        for (int i = 1; i <= 15; i++) natives.windows.add(win(i, 100 + i, NOTEPAD, "Doc " + i));
        JsonNode out = tools.list(PERMIT);
        assertEquals(10, out.path("count").asInt());
        assertTrue(ToolCatalog.validOutput("list_open_windows", out));
    }

    @Test
    void refusesAmbiguousTitlesAndPrioritizesExactAppOverMisleadingTitle() {
        natives.windows.add(win(1, 100, NOTEPAD, "Brave tutorial"));
        natives.windows.add(win(2, 101, BRAVE, "another tutorial"));
        assertEquals(Error.WINDOW_NOT_FOUND, assertThrows(ToolFailure.class, () -> tools.focus("tutorial", PERMIT)).code);
        assertTrue(natives.calls.isEmpty());
        tools.focus("Brave", PERMIT);
        assertEquals(2, natives.foreground);
        natives.windows.add(win(3, 102, BRAVE, "news"));
        assertThrows(ToolFailure.class, () -> tools.focus("Brave", PERMIT));
    }

    @Test
    void rejectsReusedHandleAfterTabSearch() {
        natives.windows.add(win(2, 101, BRAVE, "New Tab"));
        selectedTabWindow=2;
        replaceWindow=true;
        assertEquals(Error.WINDOW_NOT_FOUND, assertThrows(ToolFailure.class, () -> tools.focus("background", PERMIT)).code);
        assertTrue(natives.calls.isEmpty());
    }

    @Test
    void focusPrefersTitleMatchThenAppNameAndBringsThatWindowToFront() {
        natives.windows.add(win(1, 100, NOTEPAD, "ghi chú - Notepad"));
        natives.windows.add(win(2, 101, BRAVE, "Nhạc lofi - YouTube - Brave"));
        JsonNode out = tools.focus("youtube", PERMIT);
        assertTrue(out.path("focused").asBoolean());
        assertEquals("brave", out.path("app").asText());
        assertEquals(2, natives.foreground);
        assertTrue(ToolCatalog.validOutput("focus_window", out));

        natives.foreground = 0;
        tools.focus("NOTEPAD", PERMIT);
        assertEquals(1, natives.foreground);
    }

    @Test
    void focusesTheWindowOfASelectedBackgroundTabWithoutChangingTheCurrentBraveTabByName() {
        natives.windows.add(win(1, 100, NOTEPAD, "ghi chú"));
        natives.windows.add(win(2, 101, BRAVE, "New Tab"));
        selectedTabWindow = 2;
        assertTrue(tools.focus("YouTube [live]", PERMIT).path("focused").asBoolean());
        assertEquals(2, natives.foreground);
        assertEquals(List.of("YouTube [live]"), tabQueries);
        tools.focus("Brave", PERMIT);
        assertEquals(1, tabQueries.size());
    }

    @Test
    void checksCancellationAndLockAgainBeforeSelectingATab() {
        natives.windows.add(win(2, 101, BRAVE, "New Tab"));
        cancelDuringTabSearch = true;
        assertEquals(Error.CANCELLED,
                assertThrows(ToolFailure.class, () -> tools.focus("YouTube", () -> !cancelled)).code);
        cancelDuringTabSearch = false;
        lockDuringTabSearch = true;
        assertEquals(Error.ACCESS_DENIED,
                assertThrows(ToolFailure.class, () -> tools.focus("YouTube", PERMIT)).code);
        assertTrue(natives.calls.isEmpty());
    }

    @Test
    void focusFailsClosedWhenMissingDisabledOrLocked() {
        natives.windows.add(win(1, 100, NOTEPAD, "ghi chú"));
        assertEquals(Error.WINDOW_NOT_FOUND, assertThrows(ToolFailure.class, () -> tools.focus("zalo", PERMIT)).code);
        focusEnabled = false;
        assertEquals(Error.ACCESS_DENIED, assertThrows(ToolFailure.class, () -> tools.focus("ghi", PERMIT)).code);
        focusEnabled = true;
        unlocked = false;
        assertEquals(Error.ACCESS_DENIED, assertThrows(ToolFailure.class, () -> tools.focus("ghi", PERMIT)).code);
        unlocked = true;
        assertEquals(Error.CANCELLED, assertThrows(ToolFailure.class, () -> tools.focus("ghi", () -> false)).code);
        assertTrue(natives.calls.isEmpty());
    }

    @Test
    void mediaSendsOnlyTheFourKnownKeys() {
        assertEquals("media:b3", send("play_pause"));
        assertEquals("media:b0", send("next"));
        assertEquals("media:b1", send("previous"));
        assertEquals("media:b2", send("stop"));
        assertEquals(Error.INVALID_ARGUMENTS, assertThrows(ToolFailure.class, () -> tools.media("volume_up", PERMIT)).code);
        unlocked = false;
        assertEquals(Error.ACCESS_DENIED, assertThrows(ToolFailure.class, () -> tools.media("next", PERMIT)).code);
    }

    private String send(String action) {
        natives.calls.clear();
        JsonNode out = tools.media(action, PERMIT);
        assertTrue(ToolCatalog.validOutput("media_control", out));
        return natives.calls.getLast();
    }

    @Test
    void lockCallsWindowsOnceAndIsIdempotentWhenAlreadyLocked() {
        assertTrue(tools.lock(PERMIT).path("locked").asBoolean());
        assertEquals(List.of("lock"), natives.calls);
        unlocked = false;
        natives.calls.clear();
        assertTrue(tools.lock(PERMIT).path("locked").asBoolean());
        assertTrue(natives.calls.isEmpty());
        unlocked = true;
        natives.lockResult = false;
        assertEquals(Error.NATIVE_ERROR, assertThrows(ToolFailure.class, () -> tools.lock(PERMIT)).code);
    }

    @Test
    void clipboardRejectsSecretsAndReportsFailures() {
        JsonNode out = tools.writeClipboard("Xin chào NEXA", PERMIT);
        assertEquals("Xin chào NEXA", clipboardText);
        assertTrue(ToolCatalog.validOutput("write_clipboard", out));
        assertEquals(Error.INVALID_ARGUMENTS,
                assertThrows(ToolFailure.class, () -> tools.writeClipboard("password: hunter2", PERMIT)).code);
        assertEquals(Error.INVALID_ARGUMENTS, assertThrows(ToolFailure.class, () -> tools.writeClipboard(" ", PERMIT)).code);
        clipboardFails = true;
        assertEquals(Error.CLIPBOARD_UNAVAILABLE,
                assertThrows(ToolFailure.class, () -> tools.writeClipboard("ok", PERMIT)).code);
    }

    @Test
    void closeOnlyTouchesWindowsOfTheVerifiedExecutableAndNeverKills() throws Exception {
        natives.windows.add(win(1, 100, NOTEPAD, "a - Notepad"));
        natives.windows.add(win(2, 100, NOTEPAD, "b - Notepad"));
        natives.windows.add(win(3, 101, BRAVE, "YouTube - Brave"));
        natives.closeable.addAll(Set.of(1L, 2L));

        JsonNode out = tools.close(Path.of(NOTEPAD), PERMIT);

        assertTrue(out.path("closed").asBoolean());
        assertFalse(out.path("waitingForUser").asBoolean());
        assertEquals(2, out.path("windows").asInt());
        assertEquals("notepad", out.path("app").asText());
        assertEquals(List.of("close:1", "close:2"), natives.calls);
        assertTrue(ToolCatalog.validOutput("close_application", out));
        assertEquals(1, natives.windows.size());
    }

    @Test
    void closeReportsWaitingForUserWhenTheAppKeepsItsWindowForASavePrompt() throws Exception {
        natives.windows.add(win(1, 100, NOTEPAD, "*chưa lưu - Notepad"));
        // not closeable: the app shows "Save changes?" and stays open
        JsonNode out = tools.close(Path.of(NOTEPAD), PERMIT);
        assertFalse(out.path("closed").asBoolean());
        assertTrue(out.path("waitingForUser").asBoolean());
        assertEquals(List.of("close:1"), natives.calls);
    }

    @Test
    void closeRefusesProtectedAppsNotRunningAndLockedDesktop() {
        natives.windows.add(win(1, 100, "C:\\Windows\\explorer.exe", "Explorer"));
        assertEquals(Error.ACCESS_DENIED,
                assertThrows(ToolFailure.class, () -> tools.close(Path.of("C:\\Windows\\explorer.exe"), PERMIT)).code);
        assertEquals(Error.APP_NOT_RUNNING, assertThrows(ToolFailure.class, () -> tools.close(Path.of(NOTEPAD), PERMIT)).code);
        natives.windows.add(win(2, (int) OWN_PID, NOTEPAD, "own process"));
        assertEquals(Error.APP_NOT_RUNNING, assertThrows(ToolFailure.class, () -> tools.close(Path.of(NOTEPAD), PERMIT)).code);
        unlocked = false;
        assertEquals(Error.ACCESS_DENIED, assertThrows(ToolFailure.class, () -> tools.close(Path.of(NOTEPAD), PERMIT)).code);
        assertTrue(natives.calls.isEmpty());
    }

    @Test
    void cleanRemovesControlCharactersAndSecrets() {
        assertEquals("a b", WindowTools.clean("a\u0007\n b"));
        assertEquals("", WindowTools.clean(null));
        assertFalse(ToolCatalog.sensitive(WindowTools.clean("Bearer abcdef123456 trong tiêu đề")));
    }
    @Test void scopedDiscoveryFiltersBeforeOutputWithoutChangingTheDefault(){
        natives.windows.add(win(1,100,"D:/fixture/Allowed.exe","Allowed fixture"));natives.windows.add(win(2,101,"D:/fixture/Other.exe","Unrelated window"));
        var limited=tools.list(()->true,w->w.pid()==100);assertEquals(1,limited.path("count").asInt());assertEquals("Allowed fixture",limited.path("windows").get(0).path("title").asText());assertEquals(2,tools.list(()->true).path("count").asInt());
    }
}
