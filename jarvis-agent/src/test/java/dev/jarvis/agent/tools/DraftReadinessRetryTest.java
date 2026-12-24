package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import static org.junit.jupiter.api.Assertions.*;
class DraftReadinessRetryTest {
    @Test void readinessRetriesWithPauses() throws Exception { var probes=new AtomicInteger(); var pauses=new AtomicInteger(); assertTrue(WindowsApplicationLauncher.waitForDraftEditor(()->true,()->probes.incrementAndGet()==3,pauses::incrementAndGet)); assertEquals(3,probes.get()); assertEquals(2,pauses.get()); }
    @Test void exhaustionIsBounded() throws Exception { var probes=new AtomicInteger(); var pauses=new AtomicInteger(); assertFalse(WindowsApplicationLauncher.waitForDraftEditor(()->true,()->{probes.incrementAndGet();return false;},pauses::incrementAndGet)); assertEquals(3,probes.get()); assertEquals(2,pauses.get()); }
    @Test void transientFailureIsRetriedAndLastFailurePropagates() throws Exception { var probes=new AtomicInteger(); var pauses=new AtomicInteger(); var failure=new ToolFailure(Error.NATIVE_ERROR); assertTrue(WindowsApplicationLauncher.waitForDraftEditor(()->true,()->{if(probes.incrementAndGet()==1)throw failure;return true;},pauses::incrementAndGet)); assertEquals(1,pauses.get()); assertSame(failure,assertThrows(ToolFailure.class,()->WindowsApplicationLauncher.waitForDraftEditor(()->true,()->{throw failure;},()->{}))); }
    @Test void revocationStopsBeforePause() { var permit=new AtomicBoolean(true); var probes=new AtomicInteger(); var pauses=new AtomicInteger(); assertThrows(ToolFailure.class,()->WindowsApplicationLauncher.waitForDraftEditor(permit::get,()->{probes.incrementAndGet();permit.set(false);return false;},pauses::incrementAndGet)); assertEquals(1,probes.get()); assertEquals(0,pauses.get()); }
    @Test void interruptedPauseRestoresInterrupt() { Thread.currentThread().interrupt(); try { assertThrows(IOException.class,WindowsApplicationLauncher::pauseDraft); assertTrue(Thread.currentThread().isInterrupted()); } finally { Thread.interrupted(); } }
    @Test void blockedSnapshotFailsWithoutRetry() throws Exception { for(var status:java.util.List.of("PRIVATE","UAC_SECURE_DESKTOP")) { var snapshot=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("status",status); var probes=new AtomicInteger(); var pauses=new AtomicInteger(); var failure=assertThrows(ToolFailure.class,()->WindowsApplicationLauncher.waitForDraftEditor(()->true,()->{probes.incrementAndGet();return WindowsApplicationLauncher.draftEditorReady(snapshot,"NEXA_DRAFT_");},pauses::incrementAndGet)); assertEquals(Error.ACCESS_DENIED,failure.code); assertEquals(1,probes.get()); assertEquals(0,pauses.get()); } }
    @Test void onlyOkMatchingEditorIsReady() { var snapshot=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(); var ref=snapshot.putArray("refs").addObject().put("k","edit").put("n","NEXA_DRAFT_test_A.txt"); snapshot.put("status","NOT_FOUND"); assertFalse(WindowsApplicationLauncher.draftEditorReady(snapshot,"NEXA_DRAFT_test")); snapshot.put("status","OK"); assertTrue(WindowsApplicationLauncher.draftEditorReady(snapshot,"NEXA_DRAFT_test")); assertFalse(WindowsApplicationLauncher.draftEditorReady(snapshot,"other")); ref.put("k","tab"); assertFalse(WindowsApplicationLauncher.draftEditorReady(snapshot,"NEXA_DRAFT_test")); ref.put("k","edit"); snapshot.put("status","AMBIGUOUS"); assertFalse(WindowsApplicationLauncher.draftEditorReady(snapshot,"NEXA_DRAFT_test")); }
    @Test void inspectorPipelineWaitsForEditor() throws Exception {
        String query = "NEXA_DRAFT_123456789abc";
        var candidate = new WindowsUiaInspector.WindowCandidate(101L, 4001, 1000L, "C:\\Apps\\Code.exe", query + " - Visual Studio Code", true, false, false, false, false);
        var source = new WindowsUiaInspector.WindowSource() { public java.util.List<WindowsUiaInspector.WindowCandidate> listTopLevelWindows() { return java.util.List.of(candidate); } public java.util.Optional<WindowsUiaInspector.WindowCandidate> findWindow(long hwnd) { return hwnd == 101L ? java.util.Optional.of(candidate) : java.util.Optional.empty(); } public long foregroundHwnd() { return 101L; } };
        var calls = new AtomicInteger();
        var backend = new WindowsUiaInspector.UiaBackend() { public WindowsUiaInspector.SnapshotResult readSnapshot(WindowsUiaInspector.WindowCandidate target, java.util.function.BooleanSupplier permit) { var refs = calls.incrementAndGet() == 1 ? java.util.List.<WindowsUiaInspector.RawRef>of() : java.util.List.of(new WindowsUiaInspector.RawRef("1,2", "edit", query + "_A.txt", java.util.List.of("value"))); return new WindowsUiaInspector.SnapshotResult(WindowsUiaInspector.SnapshotState.OK, refs, false); } public WindowsUiaInspector.InvokeState invoke(WindowsUiaInspector.WindowCandidate target, String runtimeId, String pattern, java.util.function.BooleanSupplier permit) { return WindowsUiaInspector.InvokeState.VERIFIED; } };
        var inspector = new WindowsUiaInspector(source, backend, () -> true, java.util.List::of, java.time.Clock.systemUTC(), 9999L);
        var pauses = new AtomicInteger();
        assertTrue(WindowsApplicationLauncher.waitForDraftEditor(() -> true, () -> WindowsApplicationLauncher.draftEditorReady(inspector.snapshot(query, () -> true), query), pauses::incrementAndGet));
        assertEquals(2, calls.get());
        assertEquals(1, pauses.get());
    }
    @Test @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void installationProbeDoesNotCreateOrHoldTheMutex() {
        var k=com.sun.jna.platform.win32.Kernel32.INSTANCE;
        String name="NexaTest"+java.util.UUID.randomUUID();
        assertFalse(WindowsApplicationLauncher.mutexPresent(name));
        var owned=k.CreateMutex(null,false,name);
        assertNotNull(owned);
        try { assertTrue(WindowsApplicationLauncher.mutexPresent(name)); }
        finally { k.CloseHandle(owned); }
        assertFalse(WindowsApplicationLauncher.mutexPresent(name));
    }
}
