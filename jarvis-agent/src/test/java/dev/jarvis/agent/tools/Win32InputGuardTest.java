package dev.jarvis.agent.tools;

import dev.jarvis.agent.system.Platform;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies real Win32InputGuard hook startup/shutdown lifecycle and ToolRunner emergency-stop wiring.
 */
class Win32InputGuardTest {

    @Test
    void win32InputGuardStartsAndClosesCleanlyOnWindows() {
        Assumptions.assumeTrue("Windows".equals(Platform.current()));
        var arbiter = new EmergencyStopArbiter();
        try (var guard = new Win32InputGuard(arbiter)) {
            assertTrue(guard.start(), "WH_KEYBOARD_LL / WH_MOUSE_LL guard must install on Windows");
            assertTrue(guard.isActive());
        }
        // After close(), guard must be cleanly unhooked
        var guard2 = new Win32InputGuard(arbiter);
        assertTrue(guard2.start());
        guard2.close();
        assertFalse(guard2.isActive());
    }

    @Test
    void windowsToolsStartsGuardAndTriggersEmergencyStopCallbackOnDoubleEscape() throws Exception {
        Assumptions.assumeTrue("Windows".equals(Platform.current()));
        var triggered = new CompletableFuture<String>();
        try (var tools = new WindowsTools(triggered::complete)) {
            assertTrue(tools.inputGuardActive());
            var arbiter = tools.emergencyStopArbiter();
            arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1000L);
            arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 1050L);
            arbiter.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 1200L);
            assertEquals("DOUBLE_ESCAPE_EMERGENCY_STOP", triggered.get(1, TimeUnit.SECONDS));
            assertTrue(arbiter.isStopped());
            tools.prepareForApprovedRequest(new dev.jarvis.shared.protocol.ToolProtocol.ExecutionTask(java.util.UUID.randomUUID(),java.time.Instant.now().toString()));
            assertFalse(arbiter.isStopped());
        }
    }
}
