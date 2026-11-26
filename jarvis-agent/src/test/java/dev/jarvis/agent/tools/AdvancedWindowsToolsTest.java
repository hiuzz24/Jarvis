package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AdvancedWindowsToolsTest {
    @Test
    void preservesLegacyAndStructuredSocketResults() throws Exception {
        var json = AgentProtocol.mapper();
        var legacy = new ToolProtocol.Result(UUID.randomUUID(), new ToolProtocol.Output("notepad", true, 123), null);
        String frame = json.writeValueAsString(legacy);
        assertFalse(frame.contains("\"data\""));
        assertEquals(legacy, json.readValue(frame, AgentProtocol.Message.class));
        var data = json.createObjectNode().put("previousVolume", 30).put("currentVolume", 35)
                .put("previousMuted", false).put("muted", false);
        var result = new ToolProtocol.Result(UUID.randomUUID(), new ToolProtocol.Output(data), null);
        assertEquals(result, json.readValue(json.writeValueAsBytes(result), AgentProtocol.Message.class));
        assertTrue(ToolCatalog.validOutput("adjust_system_volume", data));
        data.put("muted", "false");
        assertFalse(ToolCatalog.validOutput("adjust_system_volume", data));
    }

    @Test
    void validatesTypesAndRejectsPathsAndPrivateDestinations() throws Exception {
        var json = AgentProtocol.mapper();
        assertEquals(Map.of("percent", "30"), ToolCatalog.arguments("set_system_volume", json.readTree("{\"percent\":30}")));
        assertNull(ToolCatalog.arguments("set_system_volume", json.readTree("{\"percent\":\"30\"}")));
        assertTrue(ToolCatalog.valid("set_system_volume", Map.of("percent", "0")));
        assertTrue(ToolCatalog.valid("set_system_volume", Map.of("percent", "100")));
        assertFalse(ToolCatalog.valid("set_system_volume", Map.of("percent", "101")));
        for (String value : List.of("../secret.txt", "C:/file.txt", "foo/CON.txt", "file.txt:stream",
                "folder/.ssh", "folder/passwords.txt", "folder//file.txt")) {
            assertFalse(ToolCatalog.valid("open_file", Map.of("root", "DOCUMENTS", "path", value)), value);
        }
        assertTrue(ToolCatalog.valid("open_file", Map.of("root", "DOCUMENTS", "path", "Projects/Report.txt")));
        assertFalse(ToolCatalog.valid("open_application", Map.of("appKey", "chrome", "command", "anything")));
        assertTrue(ToolCatalog.https("https://example.com/"));
        for (String url : List.of("file:///C:/secret", "http://example.com", "https://127.0.0.1/",
                "https://foo.localhost/", "https://owner@example.com/", "https://example.com:8443/",
                "https://example.com/?token=secret-value")) assertFalse(ToolCatalog.https(url), url);
        for (String address : List.of("127.0.0.1", "10.0.0.1", "169.254.169.254", "100.100.100.200",
                "192.168.0.1", "198.18.0.1", "224.0.0.1", "::1")) {
            assertFalse(PublicBrowserProxy.publicAddress(InetAddress.getByName(address)), address);
        }
        assertTrue(PublicBrowserProxy.publicAddress(InetAddress.getByName("93.184.216.34")));
    }

    @Test
    void clampsVolumeAndComputesCpuFromTwoSamples() {
        assertEquals(100, WindowsAudio.adjusted(93, 12));
        assertEquals(0, WindowsAudio.adjusted(3, -10));
        assertEquals(35, WindowsAudio.adjusted(30, 5));
        assertEquals(60, WindowsMetrics.cpuPercent(new WindowsMetrics.Ticks(10, 20), new WindowsMetrics.Ticks(50, 120)));
        assertThrows(ToolFailure.class,
                () -> WindowsMetrics.cpuPercent(new WindowsMetrics.Ticks(10, 20), new WindowsMetrics.Ticks(10, 20)));
    }

    @Test
    void filtersAdsAndPrioritizesStandardVideosUnlessShortsExplicitlyRequested() throws Exception {
        var json = AgentProtocol.mapper();
        var records = json.readTree("""
                [
                  {"id":"adVideo0001","title":"Sponsored Product Ad","ad":true,"shortVideo":false},
                  {"id":"shortVid001","title":"Quick Clip","ad":false,"shortVideo":true},
                  {"id":"watchVid001","title":"Full Ghost of Tsushima Livestream","ad":false,"shortVideo":false},
                  {"id":"watchVid002","title":"Part 2 Gameplay","ad":false,"shortVideo":false}
                ]
                """);
        var standard = YouTubeEntities.filterVideos(records, null, "trực tiếp game ghost of tsushima");
        assertEquals(2, standard.size());
        assertEquals("watchVid001", standard.getFirst().path("id").asText());
        assertEquals("watchVid002", standard.get(1).path("id").asText());

        var withShorts = YouTubeEntities.filterVideos(records, null, "ghost of tsushima shorts");
        assertEquals(3, withShorts.size());
        assertEquals("shortVid001", withShorts.getFirst().path("id").asText());

        var payload = WindowsTools.JSON.objectNode()
                .put("provider", "YOUTUBE_BROWSER").put("order", "relevance").put("status", "FOUND")
                .put("sampledAt", java.time.Instant.now().toString());
        payload.putObject("channel");
        payload.putArray("channels");
        var arr = payload.putArray("videos");
        standard.forEach(arr::add);
        assertTrue(ToolCatalog.validOutput("youtube_entities", payload));

        // Genuine empty search page vs sign-in gate vs unreadable extraction failure
        var emptyPromo = json.readTree("{\"diagnostics\":{\"hasSearchRenderer\":true,\"hasBrowseRenderer\":false,\"hasSignInPromo\":false,\"estimatedResults\":\"0\",\"domWatchCount\":0}}");
        assertDoesNotThrow(() -> YouTubeEntities.validateExtraction(emptyPromo, 0, 0, "search"));

        var ageGate = json.readTree("{\"diagnostics\":{\"hasSearchRenderer\":true,\"hasBrowseRenderer\":false,\"hasSignInPromo\":true,\"estimatedResults\":\"0\",\"domWatchCount\":0}}");
        assertEquals(ToolProtocol.Error.CONTENT_NOT_READY,
                assertThrows(ToolFailure.class, () -> YouTubeEntities.validateExtraction(ageGate, 0, 0, "search")).code);

        var missedDom = json.readTree("{\"diagnostics\":{\"hasSearchRenderer\":true,\"hasBrowseRenderer\":false,\"hasSignInPromo\":false,\"estimatedResults\":\"100\",\"domWatchCount\":4}}");
        assertEquals(ToolProtocol.Error.CONTENT_NOT_READY,
                assertThrows(ToolFailure.class, () -> YouTubeEntities.validateExtraction(missedDom, 0, 0, "search")).code);

        var badShell = json.readTree("{\"diagnostics\":{\"hasSearchRenderer\":false,\"hasBrowseRenderer\":false,\"hasSignInPromo\":false,\"estimatedResults\":\"\",\"domWatchCount\":0}}");
        assertEquals(ToolProtocol.Error.CONTENT_NOT_READY,
                assertThrows(ToolFailure.class, () -> YouTubeEntities.validateExtraction(badShell, 0, 0, "search")).code);
    }
}
