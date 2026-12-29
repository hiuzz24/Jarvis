package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.InvokeState;
import dev.jarvis.agent.tools.WindowsUiaInspector.RawRef;
import dev.jarvis.agent.tools.WindowsUiaInspector.SnapshotResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.SnapshotState;
import dev.jarvis.agent.tools.WindowsUiaInspector.UiaBackend;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowSource;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class WindowsUiaInspectorTest {
    @Test void boundBrowserHostIsRecheckedWithoutReturningTheAddress() {
        var host = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("Docs.example.com");
        var args = java.util.Map.of("expected_host_hash",host,"binding_id","win_0123456789abcdef",
                "snapshot_id","uia_0123456789abcdef","ref","u1","action","click","effect_class","LOCAL_UI");
        var unchanged = new SnapshotResult(SnapshotState.OK,List.of(),false,"",host);
        assertNull(WindowsUiaInspector.domainRefusal(args,unchanged));
        var different = new SnapshotResult(SnapshotState.OK,List.of(),false,"","b".repeat(64));
        var refusal = WindowsUiaInspector.domainRefusal(args,different);
        assertEquals("BROWSER_DOMAIN_CHANGED",refusal.path("reason").asText());
        assertEquals("false",refusal.path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",refusal),refusal.toString());
        assertFalse(refusal.toString().contains(host));
        assertEquals("BROWSER_DOMAIN_UNVERIFIED",WindowsUiaInspector.domainRefusal(args,null).path("reason").asText());
        for (var state : List.of(SnapshotState.ELEVATED,SnapshotState.PRIVATE,SnapshotState.STALE))
            assertNotNull(WindowsUiaInspector.domainRefusal(args,new SnapshotResult(state,List.of(),false,"",host)));
        var out = WindowsUiaInspector.pack(args.get("binding_id"),args.get("snapshot_id"),"browser","T",
                WindowsUiaInspector.ShellRole.NONE,unchanged,0,ref -> true).out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out),out.toString());
        assertEquals(host,out.path("pageHostHash").asText());
        assertFalse(ToolCatalog.validOutput("uia_snapshot",out.put("pageHostHash","https://docs.example.com/private")));
    }


    private static final BooleanSupplier PERMIT = () -> true;

    @Test
    void packsAndValidatesOptionalScrollPercentagesOnlyForScrollRefs() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(208L, 5010, 1000L, "reader.exe", "Document"));
        source.fg.set(208L);
        var refs = List.of(
                new RawRef("42,101", "document", "Content", List.of("scroll"), false, "", "", 0.0, 37.5),
                new RawRef("42,102", "document", "Overview", List.of("scroll")),
                new RawRef("42,103", "edit", "Find", List.of("value"), true, "", "", null, 100.0));
        var inspector = new WindowsUiaInspector(source, okBackend(refs, new AtomicReference<>()),
                () -> true, List::of, new MutableClock(Instant.parse("2026-12-16T09:00:00Z")), 9999L);

        JsonNode snapshot = inspector.snapshot("reader", PERMIT);
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snapshot));
        var packed = snapshot.path("refs");
        var scrollable = (ObjectNode) packed.get(0);
        var scroll = (ObjectNode) scrollable.get("scroll");
        assertEquals(0.0, scroll.path("horizontalPercent").asDouble());
        assertEquals(37.5, scroll.path("verticalPercent").asDouble());
        assertFalse(packed.get(1).has("scroll"));
        assertFalse(packed.get(2).has("scroll"));

        scroll.remove("horizontalPercent");
        scroll.put("verticalPercent", 100);
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snapshot));
        scroll.put("verticalPercent", -1);
        assertFalse(ToolCatalog.validOutput("uia_snapshot", snapshot));
        scroll.put("verticalPercent", "37.5");
        assertFalse(ToolCatalog.validOutput("uia_snapshot", snapshot));
        scroll.removeAll();
        assertFalse(ToolCatalog.validOutput("uia_snapshot", snapshot));
        scroll.put("depthPercent", 5);
        assertFalse(ToolCatalog.validOutput("uia_snapshot", snapshot));
        scrollable.remove("scroll");
        ((ObjectNode) packed.get(2)).putObject("scroll").put("verticalPercent", 25);
        assertFalse(ToolCatalog.validOutput("uia_snapshot", snapshot));
    }

    private static final class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { this.now = start; }
        void advanceSeconds(long s) { now = now.plusSeconds(s); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final class FakeWindowSource implements WindowSource {
        final List<WindowCandidate> windows = new ArrayList<>();
        final AtomicLong fg = new AtomicLong(0L);
        final java.util.Map<Long,WindowsUiaInspector.ShellRole> shellRoles=new java.util.HashMap<>();
        @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate w){return shellRoles.getOrDefault(w.hwnd(),WindowsUiaInspector.ShellRole.NONE);}

        @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(windows); }
        @Override public Optional<WindowCandidate> findWindow(long hwnd) {
            return windows.stream().filter(w -> w.hwnd() == hwnd).findFirst();
        }
        @Override public long foregroundHwnd() { return fg.get(); }
    }

    private static WindowCandidate win(long hwnd, int pid, long startMs, String exe, String title) {
        return new WindowCandidate(hwnd, pid, startMs, exe, title, true, false, false, false, false);
    }

    private static UiaBackend okBackend(List<RawRef> refs, AtomicReference<String> invokedOut) {
        return new UiaBackend() {
            @Override
            public SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) {
                return new SnapshotResult(SnapshotState.OK, refs, false);
            }
            @Override
            public InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) {
                if (invokedOut != null) invokedOut.set(runtimeId + ":" + pattern);
                return InvokeState.VERIFIED;
            }
        };
    }

    @Test void nativeObservationAlsoPinsTheActualWindowAndNeverTransfersToASibling() throws Exception {
        var windows = new FakeWindowSource();
        var inspector = new WindowsUiaInspector(windows, okBackend(List.of(), null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-27T04:00:00Z")), 9999L);
        var backend = new NexaNativeDesktopBackend(inspector,null,null,null);
        var scope = new ExistingWindowScope(java.util.UUID.randomUUID());
        inspector.restrictWindows(scope::matches);
        windows.windows.add(win(501,4001,1000,"C:\\Apps\\Reader.exe","Private"));
        var first = inspector.snapshot("Reader",PERMIT);
        assertEquals("OK",first.path("status").asText());
        scope.observe(first, backend);
        windows.windows.add(win(502,4001,1000,"C:\\Apps\\Reader.exe","Private"));
        windows.fg.set(502);
        var second = inspector.snapshot("Reader",PERMIT);
        assertEquals("OK",second.path("status").asText());
        scope.observe(second,backend);
        assertEquals(501,backend.observedWindow(second.path("bindingId").asText(),second.path("snapshotId").asText()).hwnd());
        windows.windows.removeFirst();
        assertEquals("NOT_FOUND",inspector.snapshot("Reader",PERMIT).path("status").asText());
        assertThrows(ToolFailure.class,()->scope.observe(second,backend));
    }

    @Test
    void snapshotReturnsNotFoundAndAmbiguousWithSanitizedCandidates() throws Exception {
        var source = new FakeWindowSource();
        var clock = new MutableClock(Instant.parse("2026-12-16T09:00:00Z"));
        var inspector = new WindowsUiaInspector(source, okBackend(List.of(), null), () -> true, List::of, clock, 9999L);

        JsonNode empty = inspector.snapshot("Notepad", PERMIT);
        assertEquals("NOT_FOUND", empty.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", empty));

        source.windows.add(win(101L, 4001, 1000L, "C:\\Windows\\System32\\notepad.exe", "notes.txt - Notepad"));
        source.windows.add(win(102L, 4002, 2000L, "C:\\Windows\\System32\\notepad.exe", "todo.txt - Notepad"));

        JsonNode amb = inspector.snapshot("Notepad", PERMIT);
        assertEquals("AMBIGUOUS", amb.path("status").asText());
        assertEquals(2, amb.path("candidates").size());
        assertEquals("", amb.path("bindingId").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", amb));
    }

    @Test
    void executableEvidenceBeatsSpoofedWindowTitle() throws Exception {
        var source = new FakeWindowSource();
        // Spoofed window whose title says "Notepad" but executable is evil.exe
        source.windows.add(win(201L, 5001, 1000L, "C:\\Temp\\spoof.exe", "Notepad - Important"));
        // Real Notepad window
        source.windows.add(win(202L, 5002, 1000L, "C:\\Windows\\System32\\notepad.exe", "Untitled"));
        source.fg.set(202L);

        var refs = List.of(new RawRef("42,100", "button", "Save", List.of("invoke")));
        var invoked = new AtomicReference<String>();
        var inspector = new WindowsUiaInspector(
                source, okBackend(refs, invoked), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-16T09:00:00Z")), 9999L);

        JsonNode snap = inspector.snapshot("Notepad", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        assertEquals("notepad", snap.path("app").asText().toLowerCase());
        assertEquals("Untitled", snap.path("title").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snap));

        JsonNode inv = inspector.invoke(snap.path("bindingId").asText(), snap.path("snapshotId").asText(), "u1", "invoke", PERMIT);
        assertEquals("VERIFIED", inv.path("status").asText());
        assertTrue(inv.path("applied").asBoolean());
        assertEquals("42,100:invoke", invoked.get());
        assertTrue(ToolCatalog.validOutput("uia_invoke", inv));
    }

    @Test void observationFilterKeepsAuthenticatedBindings() throws Exception {
        var source=new FakeWindowSource();source.windows.add(win(299L,6000,1000L,"C:/Apps/editor.exe","draft"));source.fg.set(299L);
        var refs=List.of(new RawRef("1","button","Close",List.of("invoke")),new RawRef("2","edit","draft",List.of("value")));
        var inspector=new WindowsUiaInspector(source,okBackend(refs,null),()->true,List::of,Clock.systemUTC(),9999L);
        inspector.restrictRefs((window,ref)->ref.kind().equals("edit"));var snap=inspector.snapshot("editor",PERMIT);
        assertEquals(1,snap.path("refs").size());assertEquals("draft",snap.path("refs").get(0).path("n").asText());
        assertEquals("VERIFIED",inspector.invoke(snap.path("bindingId").asText(),snap.path("snapshotId").asText(),"u1","value",PERMIT).path("status").asText());
    }
    @Test
    void pairedBrowserUsesSameUiaObservationPath() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(301L, 6001, 1000L, "C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe", "YouTube - Brave"));
        var inspector = new WindowsUiaInspector(
                source, okBackend(List.of(), null), () -> true, () -> List.of("brave"),
                new MutableClock(Instant.parse("2026-12-16T09:00:00Z")), 9999L);

        JsonNode snap = inspector.snapshot("Brave", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        assertFalse(snap.has("reason"));
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snap));
    }

    @Test
    void passwordFieldAndLockedOrElevatedDesktopReturnHandoffStatus() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(401L, 7001, 1000L, "C:\\Apps\\vault.exe", "Vault Login"));
        var unlocked = new AtomicBoolean(true);
        UiaBackend passwordBackend = new UiaBackend() {
            @Override public SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) {
                return new SnapshotResult(SnapshotState.PRIVATE, List.of(), false);
            }
            @Override public InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) {
                return InvokeState.PRIVATE;
            }
        };
        var inspector = new WindowsUiaInspector(
                source, passwordBackend, unlocked::get, List::of,
                new MutableClock(Instant.parse("2026-12-16T09:00:00Z")), 9999L);

        JsonNode priv = inspector.snapshot("vault", PERMIT);
        assertEquals("PRIVATE", priv.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", priv));

        unlocked.set(false);
        JsonNode locked = inspector.snapshot("vault", PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", locked.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", locked));

        unlocked.set(true);
        source.windows.set(0, new WindowCandidate(401L, 7001, 1000L, "C:\\Apps\\admin.exe", "Admin Tool", true, false, false, false, true));
        JsonNode elev = inspector.snapshot("admin", PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", elev.path("status").asText());
        assertEquals("ELEVATED_WINDOW", elev.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", elev));
    }

    @Test
    void invokeRejectsFocusChangedHwndRecycleProcessRestartAndExpiredTtl() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(501L, 8001, 1000L, "C:\\Windows\\System32\\calc.exe", "Calculator"));
        source.fg.set(501L);
        var clock = new MutableClock(Instant.parse("2026-12-16T09:00:00Z"));
        var refs = List.of(new RawRef("42,7", "button", "Seven", List.of("invoke")));
        var inspector = new WindowsUiaInspector(source, okBackend(refs, null), () -> true, List::of, clock, 9999L);

        JsonNode snap = inspector.snapshot("Calculator", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        String bid = snap.path("bindingId").asText();
        String sid = snap.path("snapshotId").asText();

        // Focus shifted to another window
        source.fg.set(999L);
        JsonNode focusChanged = inspector.invoke(bid, sid, "u1", "invoke", PERMIT);
        assertEquals("FOCUS_CHANGED", focusChanged.path("status").asText());
        assertFalse(focusChanged.path("applied").asBoolean());
        assertTrue(ToolCatalog.validOutput("uia_invoke", focusChanged));

        // Restore focus, then simulate PID/startTime recycle on same HWND
        source.fg.set(501L);
        source.windows.set(0, win(501L, 8001, 9999L, "C:\\Windows\\System32\\calc.exe", "Calculator"));
        JsonNode recycled = inspector.invoke(bid, sid, "u1", "invoke", PERMIT);
        assertEquals("STALE_TARGET", recycled.path("status").asText());
        assertFalse(recycled.path("applied").asBoolean());
        assertTrue(ToolCatalog.validOutput("uia_invoke", recycled));

        // Fresh snapshot stays valid past 60s and expires after 180s
        JsonNode snap2 = inspector.snapshot("Calculator", PERMIT);
        String bid2 = snap2.path("bindingId").asText();
        String sid2 = snap2.path("snapshotId").asText();
        clock.advanceSeconds(61);
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(bid2, sid2, "u1").status());
        clock.advanceSeconds(118); // 179s total
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(bid2, sid2, "u1").status());
        clock.advanceSeconds(2); // 181s total
        JsonNode expired = inspector.invoke(bid2, sid2, "u1", "invoke", PERMIT);
        assertEquals("STALE_TARGET", expired.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_invoke", expired));
    }

    @Test
    void bindingCacheRetains48EntriesAndEvictsOldestOn49th() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(701L, 8101, 1000L, "C:\\Apps\\Multi.exe", "Multi"));
        source.fg.set(701L);
        var clock = new MutableClock(Instant.parse("2026-12-23T01:00:00Z"));
        var refs = List.of(new RawRef("42,1", "button", "OK", List.of("invoke")));
        var inspector = new WindowsUiaInspector(source, okBackend(refs, null), () -> true, List::of, clock, 9999L);

        List<String[]> created = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            clock.advanceSeconds(1);
            JsonNode snap = inspector.snapshot("Multi", PERMIT);
            assertEquals("OK", snap.path("status").asText());
            created.add(new String[]{snap.path("bindingId").asText(), snap.path("snapshotId").asText()});
        }
        // All 48 remain cached
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(created.getFirst()[0], created.getFirst()[1], "u1").status());
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(created.getLast()[0], created.getLast()[1], "u1").status());

        // 49th evicts oldest
        clock.advanceSeconds(1);
        JsonNode snap49 = inspector.snapshot("Multi", PERMIT);
        assertEquals("OK", snap49.path("status").asText());
        assertEquals(WindowsUiaInspector.ResolveStatus.STALE_TARGET, inspector.resolveForInput(created.getFirst()[0], created.getFirst()[1], "u1").status());
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(created.get(1)[0], created.get(1)[1], "u1").status());
        assertEquals(WindowsUiaInspector.ResolveStatus.OK, inspector.resolveForInput(snap49.path("bindingId").asText(), snap49.path("snapshotId").asText(), "u1").status());
    }

    @Test
    void snapshotMatchesExeSuffixAndIncludesEditValueAndScrollPatterns() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(601L, 9101, 1000L, "D:\\jarvis\\.local\\fixture\\Fixture.exe", "NEXA Acceptance Fixture 1075"));
        var refs = List.of(
                new RawRef("42,10", "button", "Count 0", List.of("invoke")),
                new RawRef("42,11", "edit", "Input Field", List.of("value")),
                new RawRef("42,12", "checkbox", "Enable Mode", List.of("invoke", "toggle")),
                new RawRef("42,13", "edit", "Log Box", List.of("value", "scroll")));
        var inspector = new WindowsUiaInspector(
                source, okBackend(refs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-17T03:00:00Z")), 9999L);

        // Regression for Turn 1 bug: "Fixture.exe" with .exe suffix must match Fixture.exe
        JsonNode snap = inspector.snapshot("Fixture.exe", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        assertEquals("Fixture", snap.path("app").asText());
        assertEquals(4, snap.path("refs").size());
        assertEquals("edit", snap.path("refs").get(1).path("k").asText());
        assertEquals("value", snap.path("refs").get(1).path("p").get(0).asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snap));
    }

    @Test
    void snapshotAndBindingFailClosedOnDuplicateTitleCloseReopenAndHwndReuse() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(701L, 9201, 1000L, "D:\\apps\\toolA.exe", "Shared Report"));
        source.windows.add(win(702L, 9202, 1000L, "D:\\apps\\toolB.exe", "Shared Report"));
        var clock = new MutableClock(Instant.parse("2026-12-17T03:00:00Z"));
        var refs = List.of(new RawRef("42,1", "button", "Count 0", List.of("invoke")));
        var inspector = new WindowsUiaInspector(source, okBackend(refs, null), () -> true, List::of, clock, 9999L);

        // Duplicate title across different executables -> AMBIGUOUS (fail-closed)
        JsonNode dupTitle = inspector.snapshot("Shared Report", PERMIT);
        assertEquals("AMBIGUOUS", dupTitle.path("status").asText());
        assertEquals(2, dupTitle.path("candidates").size());
        assertEquals("", dupTitle.path("bindingId").asText());

        // Single target resolved cleanly
        source.windows.remove(1);
        source.fg.set(701L);
        JsonNode snap = inspector.snapshot("toolA.exe", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        String bid = snap.path("bindingId").asText();
        String sid = snap.path("snapshotId").asText();

        // Window closed -> STALE_TARGET (WINDOW_CLOSED)
        source.windows.clear();
        var closedRes = inspector.resolveForInput(bid, sid, "u1");
        assertEquals(WindowsUiaInspector.ResolveStatus.STALE_TARGET, closedRes.status());
        assertEquals("WINDOW_CLOSED", closedRes.reason());

        // Reopen with same HWND recycled by a different exe -> STALE_TARGET (WINDOW_RECYCLED_OR_CHANGED)
        source.windows.add(win(701L, 9201, 1000L, "D:\\apps\\toolA.exe", "Shared Report"));
        JsonNode snap2 = inspector.snapshot("toolA.exe", PERMIT);
        source.windows.set(0, win(701L, 9300, 2000L, "D:\\apps\\other.exe", "Other Window"));
        var recycled = inspector.resolveForInput(snap2.path("bindingId").asText(), snap2.path("snapshotId").asText(), "u1");
        assertEquals(WindowsUiaInspector.ResolveStatus.STALE_TARGET, recycled.status());
        assertEquals("WINDOW_RECYCLED_OR_CHANGED", recycled.reason());
    }

    @Test
    void desktopShellObservesStartTaskbarPureGuiAndBlocksElevatedOrLocked() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(901L, 4001, 1000L,
                "C:\\Windows\\SystemApps\\Microsoft.Windows.StartMenuExperienceHost_cw5n1h2txyewy\\StartMenuExperienceHost.exe",
                "Start"));
        var refs = List.of(new RawRef("10,1", "edit", "Search apps", List.of("value")));
        var inspector = new WindowsUiaInspector(
                source, okBackend(refs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-21T06:00:00Z")), 9999L);

        source.shellRoles.put(901L,WindowsUiaInspector.ShellRole.START_OR_SEARCH);
        JsonNode snap = inspector.snapshot("desktop_shell", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snap));
        assertEquals(1, snap.path("refs").size());

        // Locked / UAC desktop must fail closed
        var lockedInspector = new WindowsUiaInspector(
                source, okBackend(refs, null), () -> false, List::of,
                new MutableClock(Instant.parse("2026-12-21T06:00:00Z")), 9999L);
        JsonNode locked = lockedInspector.snapshot("desktop_shell", PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", locked.path("status").asText());

        // Elevated shell surface must fail closed
        source.windows.set(0, new WindowCandidate(901L, 4001, 1000L,
                "C:\\Windows\\explorer.exe", "Taskbar", true, false, false, false, true));
        JsonNode elev = inspector.snapshot("desktop_shell", PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", elev.path("status").asText());
    }

    @Test
    void snapshotPropagatesContextualConsequenceWithoutFlaggingOrdinaryControls() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(910L, 4100, 1000L, "C:\\Apps\\MailClient.exe", "Compose Email Message"));
        var refs = List.of(
                new RawRef("1,1", "edit", "To: team@example.com", List.of("value")),
                new RawRef("1,2", "button", "Send", List.of("invoke")),
                new RawRef("1,3", "button", "Cancel", List.of("invoke")),
                new RawRef("1,4", "button", "Save Draft", List.of("invoke")));
        var inspector = new WindowsUiaInspector(
                source, okBackend(refs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-22T09:00:00Z")), 9999L);

        JsonNode snap = inspector.snapshot("MailClient", PERMIT);
        assertEquals("OK", snap.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snap));
        assertEquals("", snap.path("refs").get(0).path("consequence").asText(""));
        assertEquals("EXTERNAL_DISCLOSURE", snap.path("refs").get(1).path("consequence").asText(""));
        assertEquals("", snap.path("refs").get(2).path("consequence").asText(""));
        assertEquals("", snap.path("refs").get(3).path("consequence").asText(""));
    }

    @Test
    void snapshotPreventsSelfEscalationAndUnrelatedControlPoisoningWhilePreservingRealContext() throws Exception {
        var source = new FakeWindowSource();
        source.windows.add(win(911L, 4101, 1000L, "C:\\Apps\\CustomStudio.exe", "Ordinary Workspace"));
        var selfMatchRefs = List.of(
                new RawRef("2,1", "button", "Permanently delete", List.of("invoke")),
                new RawRef("2,2", "button", "Pay checkout total amount", List.of("invoke")),
                new RawRef("2,3", "button", "Send public post", List.of("invoke")),
                new RawRef("2,4", "button", "Turn off Windows Defender firewall", List.of("invoke")),
                new RawRef("2,5", "button", "Cancel", List.of("invoke")));
        var inspector = new WindowsUiaInspector(
                source, okBackend(selfMatchRefs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-22T09:00:00Z")), 9999L);
        JsonNode selfSnap = inspector.snapshot("CustomStudio", PERMIT);
        assertEquals("OK", selfSnap.path("status").asText());
        for (int i = 0; i < 5; i++) {
            assertEquals("", selfSnap.path("refs").get(i).path("consequence").asText(""),
                    "Self-matching label without independent peer must stay NONE at index " + i);
        }

        // Unrelated document/listitem/distant peer (>4) must not escalate ordinary button
        var poisonedRefs = List.of(
                new RawRef("3,1", "document", "Permanently delete cannot be undone", List.of("value")),
                new RawRef("3,2", "button", "Delete", List.of("invoke")),
                new RawRef("3,3", "listitem", "Windows Defender Firewall", List.of("select")),
                new RawRef("3,4", "button", "Disable", List.of("invoke")),
                new RawRef("3,5", "edit", "Note 1", List.of("value")),
                new RawRef("3,6", "edit", "Note 2", List.of("value")),
                new RawRef("3,7", "edit", "Note 3", List.of("value")),
                new RawRef("3,8", "edit", "Note 4", List.of("value")),
                new RawRef("3,9", "edit", "Permanently delete cannot be undone", List.of("value")));
        var poisonedInspector = new WindowsUiaInspector(
                source, okBackend(poisonedRefs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-22T09:00:00Z")), 9999L);
        JsonNode poisonedSnap = poisonedInspector.snapshot("CustomStudio", PERMIT);
        assertEquals("", poisonedSnap.path("refs").get(1).path("consequence").asText(""));
        assertEquals("", poisonedSnap.path("refs").get(3).path("consequence").asText(""));

        // Container-scoped peer isolates panelA from panelB even when adjacent
        var scopedRefs = List.of(
                new RawRef("4,1", "edit", "Permanently delete cannot be undone", List.of("value"), false, "", "panelA"),
                new RawRef("4,2", "button", "Confirm", List.of("invoke"), false, "", "panelB"),
                new RawRef("4,3", "button", "Confirm", List.of("invoke"), false, "", "panelA"));
        var scopedInspector = new WindowsUiaInspector(
                source, okBackend(scopedRefs, null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-22T09:00:00Z")), 9999L);
        JsonNode scopedSnap = scopedInspector.snapshot("CustomStudio", PERMIT);
        assertEquals("", scopedSnap.path("refs").get(1).path("consequence").asText(""));
        assertEquals("DESTRUCTIVE", scopedSnap.path("refs").get(2).path("consequence").asText(""));

        // readSnapshotPage preserves root consequence
        UiaBackend rootRiskBackend = new UiaBackend() {
            @Override public SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) {
                return new SnapshotResult(SnapshotState.OK, List.of(new RawRef("5,1", "button", "OK", List.of("invoke"))), false, "FINANCIAL");
            }
            @Override public InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) {
                return InvokeState.VERIFIED;
            }
        };
        var rootInspector = new WindowsUiaInspector(
                source, rootRiskBackend, () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-22T09:00:00Z")), 9999L);
        JsonNode rootSnap = rootInspector.snapshot("CustomStudio", PERMIT);
        assertEquals("FINANCIAL", rootSnap.path("consequence").asText(""));
    }
    @Test void shellIdentityDoesNotDependOnEnglishTitlesOrAdmitFakeExplorer() throws Exception {
        var root=java.nio.file.Path.of("C:/Windows");
        var taskbar=new WindowCandidate(44,4000,1000,"C:/Windows/explorer.exe","",true,false,true,false,false);
        assertEquals(WindowsUiaInspector.ShellRole.TASKBAR,WindowsUiaInspector.classifyShell(taskbar,44,45,99,root));
        var fake=win(44,4000,1000,"D:/apps/explorer.exe","Taskbar");
        assertEquals(WindowsUiaInspector.ShellRole.NONE,WindowsUiaInspector.classifyShell(fake,44,45,44,root));
        var arbitrary=win(99,4000,1000,"C:/Windows/explorer.exe","Taskbar");
        assertEquals(WindowsUiaInspector.ShellRole.NONE,WindowsUiaInspector.classifyShell(arbitrary,44,45,99,root));
        var search=win(88,4001,1000,"C:/Windows/SystemApps/Search/SearchHost.exe","Tìm kiếm");
        assertEquals(WindowsUiaInspector.ShellRole.START_OR_SEARCH,WindowsUiaInspector.classifyShell(search,44,45,88,root));
        assertEquals(WindowsUiaInspector.ShellRole.NONE,WindowsUiaInspector.classifyShell(search,44,45,99,root));
        var source=new FakeWindowSource();source.windows.add(taskbar);source.shellRoles.put(44L,WindowsUiaInspector.ShellRole.TASKBAR);
        var inspector=new WindowsUiaInspector(source,okBackend(List.of(new RawRef("1","button","Start",List.of("invoke"))),null),()->true,List::of,new MutableClock(Instant.parse("2026-12-21T06:00:00Z")),9999);
        assertEquals("OK",inspector.snapshot("DESKTOP_SHELL",PERMIT).path("status").asText());
        assertEquals("OK",inspector.snapshot("explorer",PERMIT).path("status").asText(),"Tool and dialog windows remain observable");
    }
    @Test void pagingReadsBeyondFortyRefsWithoutLosingControls()throws Exception{
        var source=new FakeWindowSource();source.windows.add(win(77,88,99,"C:/Apps/View.exe","Window"));
        var refs=new ArrayList<RawRef>();for(int i=0;i<150;i++)refs.add(new RawRef("runtime"+i,"button","Control "+i,List.of("invoke")));
        var inspector=new WindowsUiaInspector(source,okBackend(refs,null),()->true,List::of,Clock.systemUTC(),9999);var names=new java.util.HashSet<String>();int offset=0,pages=0;
        do{var page=inspector.snapshot("View",offset,17,PERMIT);assertTrue(ToolCatalog.validOutput("uia_snapshot",page));for(var ref:page.path("refs"))assertTrue(names.add(ref.path("n").asText()));int next=page.path("nextOffset").asInt();if(next>=0)assertTrue(next>offset);offset=next;pages++;}while(offset>=0&&pages<20);
        assertEquals(150,names.size());assertEquals(-1,offset);
    }
    @Test void unavailableUiaProducesNonBlockingObservationButCancellationStillStops()throws Exception{
        var source=new FakeWindowSource();source.windows.add(win(77,88,99,"C:/Apps/Canvas.exe","Canvas"));
        UiaBackend missing=new UiaBackend(){public SnapshotResult readSnapshot(WindowCandidate w,BooleanSupplier p){throw new IllegalStateException("No accessibility provider");}public InvokeState invoke(WindowCandidate w,String r,String p,BooleanSupplier b){throw new AssertionError("No mutation");}};
        var inspector=new WindowsUiaInspector(source,missing,()->true,List::of,Clock.systemUTC(),9999);
        var out=inspector.snapshot("Canvas",PERMIT);assertEquals("UNAVAILABLE",out.path("status").asText());assertEquals("UIA_UNAVAILABLE_USE_VISION",out.path("reason").asText());assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        assertThrows(ToolFailure.class,()->inspector.snapshot("Canvas",()->false));
    }

    @Test void titleLookupToleratesDisplaySpacingOnlyInsideAContiguousName() {
        for (String gap : List.of("\u200B ", " \u200B", "  ", "\u00A0", "\u202F")) {
            var target = win(501, 4001, 1000, "C:/Apps/bv.exe", "Draft - Blue" + gap + "Viewer");
            assertEquals(List.of(target), WindowsUiaInspector.matchByTitle(List.of(target), "blue viewer"));
        }
        var regular = win(502, 4001, 1000, "C:/Apps/bv.exe", "Blue Viewer");
        assertEquals(List.of(regular), WindowsUiaInspector.matchByTitle(List.of(regular), "blue  viewer"));
        assertEquals(List.of(regular), WindowsUiaInspector.matchByTitle(List.of(regular), "view"),
                "preserve existing literal substring lookup");
    }

    @Test void spacingDoesNotAllowFuzzyTitlesOrRecoveryOfRedactedLabels() {
        for (String title : List.of("BlueViewer", "Blue-Viewer", "Blue New Viewer", "Viewer Blue",
                "DeepBlue  Viewer", "Blue  ViewerPro", "Blue  Viewer_2", "Blue  Viewer\u0301", "Blüe  Viewer",
                "https://blue.example/Viewer", "other ".repeat(11) + "Blue  Viewer")) {
            var windows = List.of(win(501, 4001, 1000, "C:/Apps/bv.exe", title));
            for (String query : List.of("blue viewer", "", "   ", "\u00A0"))
                assertTrue(WindowsUiaInspector.matchByTitle(windows, query).isEmpty(), title + " / " + query);
        }
        var redacted = win(502, 4001, 1000, "C:/Apps/bv.exe", "Blue  https://private.invalid/word");
        assertTrue(WindowsUiaInspector.matchByTitle(List.of(redacted), "blue https://private.invalid/word").isEmpty());
    }

    @Test void nativeSnapshotPreservesAmbiguityAndExactExecutablePrecedenceWithSpacing() throws Exception {
        var source = new FakeWindowSource();
        var inspector = new WindowsUiaInspector(source, okBackend(List.of(), null), () -> true, List::of,
                Clock.systemUTC(), 9999L);
        source.windows.add(win(501, 4001, 1000, "C:/Apps/bv.exe", "Draft - Blue\u200B Viewer"));
        source.windows.add(win(502, 4001, 1000, "C:/Apps/bv.exe", "Blue Viewer"));
        assertEquals("AMBIGUOUS", inspector.snapshot("Blue Viewer", PERMIT).path("status").asText());
        source.windows.add(win(503, 4002, 2000, "C:/Apps/Blue Viewer.exe", "Exact"));
        var exact = inspector.snapshot("Blue Viewer", PERMIT);
        assertEquals("OK", exact.path("status").asText());
        assertEquals("Exact", exact.path("title").asText());
    }

    @Test void pinnedNativeReadFollowsTheVerifiedRootOnlyWithinTheCurrentTask() throws Exception {
        var windows = new FakeWindowSource();
        var inspector = new WindowsUiaInspector(windows, okBackend(List.of(), null), () -> true, List::of,
                new MutableClock(Instant.parse("2026-12-27T04:00:00Z")), 9999L);
        var backend = new NexaNativeDesktopBackend(inspector,null,null,null);
        var scope = new ExistingWindowScope(java.util.UUID.randomUUID());
        var filter = new ExistingWindowScope.Filter(w -> true, scope);
        inspector.restrictWindows(filter);
        windows.windows.add(win(501,4001,1000,"C:\\Apps\\Reader.exe","Draft - Blue Viewer"));
        var first = inspector.snapshot("Blue Viewer",PERMIT);
        assertEquals("OK",first.path("status").asText());
        scope.observe(first, backend, "Blue Viewer");
        var root = win(501,4001,1000,"C:\\Apps\\Reader.exe","Renamed");
        windows.windows.set(0, root);
        var later = inspector.snapshot("Blue Viewer",PERMIT);
        assertEquals("OK", later.path("status").asText());
        assertEquals("Renamed", later.path("title").asText());
        assertNotEquals(first.path("snapshotId"), later.path("snapshotId"));
        var other = win(502,4001,1000,"C:\\Apps\\Reader.exe","Blue Viewer");
        assertEquals(2, filter.includeRoot("blue viewer",List.of(root,other),List.of(other)).size());
        assertEquals("NOT_FOUND",inspector.snapshot("Viewer",PERMIT).path("status").asText());
        inspector.restrictWindows(new ExistingWindowScope.Filter(w -> false, scope));
        assertEquals("NOT_FOUND",inspector.snapshot("Blue Viewer",PERMIT).path("status").asText());
        var next = new ExistingWindowScope(java.util.UUID.randomUUID());
        inspector.restrictWindows(new ExistingWindowScope.Filter(w -> true, next));
        assertEquals("NOT_FOUND",inspector.snapshot("Blue Viewer",PERMIT).path("status").asText());
    }
}
