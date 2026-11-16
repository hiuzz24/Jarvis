package dev.jarvis.agent.voice;

import com.sun.management.OperatingSystemMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import javax.swing.JButton;
import javax.swing.JDialog;
import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.SystemTray;
import java.awt.Window;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_WINDOWS_UI", matches = "true")
class WakeWordTrayWindowsTest {
    @Test
    void fixtureOpensOneNonActivatingPopupAndReleasesCapture() throws Exception {
        assertTrue(SystemTray.isSupported(), "Interactive Windows desktop required");
        assertTrue(WindowsDesktop.unlocked(), "Unlocked Windows desktop required");
        int initialIcons = SystemTray.getSystemTray().getTrayIcons().length;
        var hit = new AtomicBoolean();
        var polls = new AtomicInteger();
        var releases = new AtomicInteger();
        var os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        try (var tray = WakeWordTray.start(true, WindowsDesktop::unlocked, allowed ->
                new WakeWordController.Capture() {
                    @Override public boolean detected(BooleanSupplier permitted) {
                        if (!permitted.getAsBoolean()) {
                            return false;
                        }
                        polls.incrementAndGet();
                        return hit.getAndSet(false);
                    }
                    @Override public void close() { releases.incrementAndGet(); }
                }, () -> fail("Unexpected tray exit"))) {
            await(() -> SystemTray.getSystemTray().getTrayIcons().length == initialIcons + 1);
            assertEquals(0, polls.get(), "Capture must be off at startup");
            EventQueue.invokeAndWait(() -> tray.setEnabled(true));
            await(() -> polls.get() > 0);
            long cpuStart = os.getProcessCpuTime();
            long idleStart = System.nanoTime();
            Thread.sleep(5_000);
            long idleWall = System.nanoTime() - idleStart;
            double cpu = (os.getProcessCpuTime() - cpuStart) * 100.0 / idleWall;
            long heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            long resident = workingSet();

            long hitAt = System.nanoTime();
            hit.set(true);
            await(() -> visiblePopups() == 1);
            long activationMillis = Duration.ofNanos(System.nanoTime() - hitAt).toMillis();
            assertEquals(1, releases.get(), "Close capture before popup activation");
            hit.set(true);
            Thread.sleep(100);
            assertEquals(1, visiblePopups());
            assertTrue(hit.get(), "Activation must not read another frame");
            EventQueue.invokeAndWait(() -> {
                JDialog popup = Arrays.stream(Window.getWindows()).filter(WakeWordTrayWindowsTest::visiblePopup)
                        .map(JDialog.class::cast).findFirst().orElseThrow();
                assertFalse(popup.isAutoRequestFocus());
                button(popup, "Mute Microphone").doClick(0);
            });
            await(() -> visiblePopups() == 0);
            System.out.printf(java.util.Locale.ROOT,
                    "Wake fixture: activation=%d ms, standbyCPU=%.2f%% of one core, standbyHeap=%d bytes, workingSet=%d bytes%n",
                    activationMillis, cpu, heap, resident);
        }
        await(() -> SystemTray.getSystemTray().getTrayIcons().length == initialIcons);
    }

    static long workingSet() throws Exception {
        String script = "(Get-Process -Id " + ProcessHandle.current().pid() + ").WorkingSet64";
        Process sampler = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
                .redirectErrorStream(true).start();
        try {
            assertTrue(sampler.waitFor(10, TimeUnit.SECONDS), "Working-set probe did not exit");
            assertEquals(0, sampler.exitValue());
            return Long.parseLong(new String(sampler.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip());
        } finally {
            if (sampler.isAlive()) {
                sampler.destroyForcibly();
            }
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() - deadline < 0) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }

    private static long visiblePopups() {
        return Arrays.stream(Window.getWindows()).filter(WakeWordTrayWindowsTest::visiblePopup).count();
    }

    private static boolean visiblePopup(Window window) {
        return window instanceof JDialog dialog && "NEXA".equals(dialog.getTitle()) && dialog.isShowing();
    }

    private static JButton button(Container parent, String label) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JButton button && label.equals(button.getText())) {
                return button;
            }
            if (child instanceof Container container) {
                JButton nested = button(container, label);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
