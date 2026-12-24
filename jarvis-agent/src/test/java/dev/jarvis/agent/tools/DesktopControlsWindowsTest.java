package dev.jarvis.agent.tools;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.ptr.IntByReference;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named = "NEXA_DESKTOP_NATIVE_SMOKE", matches = "1")
class DesktopControlsWindowsTest {
    @Test
    void readsActualAudioEndpointsWithoutChangingWindowsAudio() {
        assumeTrue(dev.jarvis.agent.voice.WindowsDesktop.unlocked());
        var receipt = new WindowsAudio().control(Map.of("action", "list_devices"), () -> true);
        assertTrue(ToolCatalog.validOutput("audio_control", receipt));
        assertTrue(receipt.path("verified").asBoolean());
        System.out.println("Native audio list: verified, has endpoint labels=" + !receipt.path("detail").asText().isBlank());
    }

    @Test
    void minimizesAndRestoresOnlyADisposableWindow() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var title = "NEXA native window fixture " + UUID.randomUUID();
        var fixture = new AtomicReference<JFrame>();
        SwingUtilities.invokeAndWait(() -> {
            var frame = new JFrame(title);
            frame.setFocusableWindowState(false);
            frame.setBounds(100, 100, 320, 180);
            frame.setVisible(true);
            fixture.set(frame);
        });
        try {
            var hwnd = User32.INSTANCE.FindWindow(null, title);
            assertNotNull(hwnd);
            var pid = new IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
            assertEquals(ProcessHandle.current().pid(), pid.getValue());
            var window = new WindowInfo(Pointer.nativeValue(hwnd.getPointer()), pid.getValue(), true,
                    false, false, false, "", title);
            assertTrue(WindowLayout.apply(window, "minimize", () -> {}));
            assertTrue(WindowLayout.apply(window, "restore", () -> {}));
        } finally {
            SwingUtilities.invokeAndWait(() -> fixture.get().dispose());
        }
    }
}
