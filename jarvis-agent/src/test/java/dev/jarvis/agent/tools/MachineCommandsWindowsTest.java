package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named = "NEXA_BATCH4_WINDOWS_SMOKE", matches = "1")
class MachineCommandsWindowsTest {
    @Test void readsWindowsMetricsAndReturnsOnlyAllowlistedNetworkData() throws Exception {
        var metrics = new WindowsMetrics();
        assertTrue(metrics.info(Map.of("action", "uptime"), () -> true).path("uptimeSeconds").asLong() > 0);
        assertTrue(ToolCatalog.validOutput("system_info", metrics.info(Map.of("action", "configuration"), () -> true)));
        assertTrue(ToolCatalog.validOutput("system_info", metrics.info(Map.of("action", "top_cpu", "limit", "5"), () -> true)));
        assertTrue(ToolCatalog.validOutput("network_info", NetworkInfo.read("online", () -> true)));
        assertTrue(ToolCatalog.validOutput("network_info", NetworkInfo.read("local_ip", () -> true)));
    }

    @Test void wifiExposesOnlyAnOptionalShortenedName() throws Exception {
        try {
            var output = NetworkInfo.read("wifi", () -> true);
            assertTrue(ToolCatalog.validOutput("network_info", output));
            System.out.println(output.path("ssid").isNull() ? "Wi-Fi label unavailable" : "Wi-Fi label validated without display");
        } catch (ToolFailure unavailable) {
            if (unavailable.code != dev.jarvis.shared.protocol.ToolProtocol.Error.ACCESS_DENIED) throw unavailable;
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "Windows restricted Wi-Fi metadata");
        }
    }

    @Test void opensOnlyDisposableFolderAndImageThroughTheWindowsShell() throws Exception {
        Path root = Path.of(System.getenv("NEXA_BATCH4_WINDOWS_ROOT")).toRealPath();
        assertTrue(root.startsWith(Path.of("D:/jarvis/.local")));
        String image = "sample.png";
        Files.write(root.resolve(image), java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aWmQAAAAASUVORK5CYII="));
        assertThrows(ToolFailure.class, () -> WindowsFiles.controlAtRoot("open_document", root, "test.lnk", () -> true));
        assertThrows(ToolFailure.class, () -> WindowsFiles.controlAtRoot("open_folder", root, "..", () -> true));
        assertTrue(WindowsFiles.controlAtRoot("folder_size", root, null, () -> true).path("sizeBytes").asLong() > 0);
        assertTrue(WindowsFiles.controlAtRoot("open_folder", root, null, () -> true).path("opened").asBoolean());
        assertTrue(WindowsFiles.controlAtRoot("open_document", root, image, () -> true).path("opened").asBoolean());
    }
}
