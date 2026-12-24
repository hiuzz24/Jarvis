package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in local Windows capture candidate verification (0 DeepSeek / 0 cloud outbound).
 * Mode "readonly_shell" emits ZERO mouse/keyboard input and captures the current DESKTOP_SHELL target
 * through production WindowsUiaInspector + WindowsVisionCapture into a local-only sink.
 */
@EnabledIfSystemProperty(named = "nexa.local.vision.capture", matches = "true")
class LocalVisionCaptureCandidateTest {
    @Test
    void capturesCurrentDesktopShellIntoLocalZeroOutboundSink() throws Exception {
        Path outDir = Path.of(System.getProperty("nexa.local.vision.dir",
                "D:\\jarvis\\.local\\nexa-vision-auto-approval-20261222\\capture"));
        Files.createDirectories(outDir);
        String ref = "pl_0123456789abcdef0123456789abcdef";
        var source = new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());
        var uia = new WindowsUiaInspector(source, new WindowsUiaInspector.PowerShellUiaBackend(),
                dev.jarvis.agent.voice.WindowsDesktop::unlocked, List::of, Clock.systemUTC(), ProcessHandle.current().pid());
        var sinkCalls = new AtomicInteger();
        var savedBytes = new AtomicReference<byte[]>();
        var vision = new WindowsVisionCapture(List::of, uia);
        vision.configureLocalSink((r, jpeg, permit) -> {
            sinkCalls.incrementAndGet();
            savedBytes.set(jpeg.clone());
            return new Descriptor(r, Kind.IMAGE, "image/jpeg", jpeg.length,
                    LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
        });
        JsonNode result = vision.capture("DESKTOP_SHELL", ref, () -> true, 0);
        Files.writeString(outDir.resolve("readonly-shell-result.json"), result.toPrettyString());
        assertEquals(1, sinkCalls.get(), "Expected exactly 1 local sink upload, 0 outbound HTTP: " + result);
        assertEquals("CAPTURED", result.path("status").asText(), "Capture result: " + result);
        assertTrue(ToolCatalog.validOutput("window_vision_read", result));
        byte[] jpeg = savedBytes.get();
        assertNotNull(jpeg);
        assertTrue(jpeg.length > 0);
        assertEquals((byte) 0xFF, jpeg[0]);
        assertEquals((byte) 0xD8, jpeg[1]);
        Files.write(outDir.resolve("readonly-shell.jpg"), jpeg);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertNotNull(decoded);
        int nonBlack = 0, total = 0;
        long sumLuma = 0;
        int stepX = Math.max(1, decoded.getWidth() / 64);
        int stepY = Math.max(1, decoded.getHeight() / 64);
        for (int y = 0; y < decoded.getHeight(); y += stepY) {
            for (int x = 0; x < decoded.getWidth(); x += stepX) {
                int rgb = decoded.getRGB(x, y);
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                int luma = (r * 299 + g * 587 + b * 114) / 1000;
                if (luma > 4) nonBlack++;
                sumLuma += luma;
                total++;
            }
        }
        String stats = "{\n"
                + "  \"mode\": \"readonly_shell\",\n"
                + "  \"inputEmitted\": false,\n"
                + "  \"cloudOutbound\": 0,\n"
                + "  \"app\": \"" + result.path("app").asText() + "\",\n"
                + "  \"title\": \"" + result.path("title").asText() + "\",\n"
                + "  \"width\": " + decoded.getWidth() + ",\n"
                + "  \"height\": " + decoded.getHeight() + ",\n"
                + "  \"jpegBytes\": " + jpeg.length + ",\n"
                + "  \"sampledPixels\": " + total + ",\n"
                + "  \"nonBlackPixels\": " + nonBlack + ",\n"
                + "  \"avgLuma\": " + String.format(java.util.Locale.ROOT, "%.2f", sumLuma / (double) Math.max(1, total)) + ",\n"
                + "  \"hasBinding\": " + result.has("bindingId") + "\n"
                + "}\n";
        Files.writeString(outDir.resolve("readonly-shell-stats.json"), stats);
        assertTrue(nonBlack > 0, "Captured frame must not be uniformly black: " + stats);
    }

    /**
     * Prepared local SearchHost "calculator" capture harness (0 DeepSeek / 0 cloud outbound).
     * ONLY run during an Owner-approved quiet window with -Dnexa.local.vision.capture=true
     * and -Dnexa.local.vision.mode=searchhost_calculator.
     */
    @Test
    @EnabledIfSystemProperty(named = "nexa.local.vision.mode", matches = "searchhost_calculator")
    void capturesLiveSearchHostWithCalculatorResultsIntoLocalSink() throws Exception {
        Path outDir = Path.of(System.getProperty("nexa.local.vision.dir",
                "D:\\jarvis\\.local\\nexa-vision-scope-20261222\\capture"));
        Files.createDirectories(outDir);
        var source = new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());
        long calcBefore = source.listTopLevelWindows().stream()
                .filter(w -> w.visible() && w.exePath() != null && w.exePath().toLowerCase(java.util.Locale.ROOT).contains("calculator"))
                .count();
        assertEquals(0L, calcBefore, "Expected 0 Calculator windows before SearchHost capture");

        var sender = new WindowInputController.Win32InputSender();
        var uia = new WindowsUiaInspector(source, new WindowsUiaInspector.PowerShellUiaBackend(),
                dev.jarvis.agent.voice.WindowsDesktop::unlocked, List::of, Clock.systemUTC(), ProcessHandle.current().pid());
        var sinkCalls = new AtomicInteger();
        var savedBytes = new AtomicReference<byte[]>();
        var vision = new WindowsVisionCapture(List::of, uia);
        vision.configureLocalSink((r, jpeg, permit) -> {
            sinkCalls.incrementAndGet();
            savedBytes.set(jpeg.clone());
            return new Descriptor(r, Kind.IMAGE, "image/jpeg", jpeg.length,
                    LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
        });

        try {
            sender.sendHotkey("win+s");
            long deadline = System.currentTimeMillis() + 4000L;
            WindowsUiaInspector.WindowCandidate searchWin = null;
            while (System.currentTimeMillis() < deadline) {
                long fg = source.foregroundHwnd();
                var fgWin = fg == 0 ? null : source.findWindow(fg).orElse(null);
                if (fgWin != null && source.desktopShellRole(fgWin) == WindowsUiaInspector.ShellRole.START_OR_SEARCH) {
                    searchWin = fgWin;
                    break;
                }
                Thread.sleep(150L);
            }
            assertNotNull(searchWin, "START_OR_SEARCH window did not appear after win+s");
            sender.typeUnicode("calculator");
            Thread.sleep(800L);

            String ref = "pl_abcdef0123456789abcdef0123456789";
            JsonNode result = vision.capture("DESKTOP_SHELL", ref, () -> true, 0);
            Files.writeString(outDir.resolve("searchhost-calculator-result.json"), result.toPrettyString());
            assertEquals(1, sinkCalls.get(), "Expected 1 local sink capture: " + result);
            assertEquals("CAPTURED", result.path("status").asText(), "Capture result: " + result);
            String app = result.path("app").asText();
            assertNotEquals("DESKTOP", app, "Must NOT capture full desktop");
            assertNotEquals("explorer", app.toLowerCase(java.util.Locale.ROOT), "Must NOT fall back to Taskbar/explorer");
            assertTrue(ToolCatalog.validOutput("window_vision_read", result));

            byte[] jpeg = savedBytes.get();
            assertNotNull(jpeg);
            assertTrue(jpeg.length > 0);
            Files.write(outDir.resolve("searchhost-calculator.jpg"), jpeg);
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
            assertNotNull(decoded);
            int nonBlack = 0, total = 0;
            long sumLuma = 0;
            int stepX = Math.max(1, decoded.getWidth() / 64);
            int stepY = Math.max(1, decoded.getHeight() / 64);
            for (int y = 0; y < decoded.getHeight(); y += stepY) {
                for (int x = 0; x < decoded.getWidth(); x += stepX) {
                    int rgb = decoded.getRGB(x, y);
                    int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                    int luma = (r * 299 + g * 587 + b * 114) / 1000;
                    if (luma > 4) nonBlack++;
                    sumLuma += luma;
                    total++;
                }
            }
            String stats = "{\n"
                    + "  \"mode\": \"searchhost_calculator\",\n"
                    + "  \"cloudOutbound\": 0,\n"
                    + "  \"calcBefore\": " + calcBefore + ",\n"
                    + "  \"app\": \"" + app + "\",\n"
                    + "  \"title\": \"" + result.path("title").asText() + "\",\n"
                    + "  \"width\": " + decoded.getWidth() + ",\n"
                    + "  \"height\": " + decoded.getHeight() + ",\n"
                    + "  \"jpegBytes\": " + jpeg.length + ",\n"
                    + "  \"sampledPixels\": " + total + ",\n"
                    + "  \"nonBlackPixels\": " + nonBlack + ",\n"
                    + "  \"avgLuma\": " + String.format(java.util.Locale.ROOT, "%.2f", sumLuma / (double) Math.max(1, total)) + ",\n"
                    + "  \"hasBinding\": " + result.has("bindingId") + "\n"
                    + "}\n";
            Files.writeString(outDir.resolve("searchhost-calculator-stats.json"), stats);
            assertTrue(nonBlack > 0, "Captured SearchHost frame must not be uniformly black: " + stats);
        } finally {
            try { sender.sendHotkey("escape"); } catch (Exception ignored) {}
            sender.releaseHeldInputs();
        }
        long calcAfter = source.listTopLevelWindows().stream()
                .filter(w -> w.visible() && w.exePath() != null && w.exePath().toLowerCase(java.util.Locale.ROOT).contains("calculator"))
                .count();
        assertEquals(0L, calcAfter, "Expected 0 Calculator windows after SearchHost capture");
    }
}
