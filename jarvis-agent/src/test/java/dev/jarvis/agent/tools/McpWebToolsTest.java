package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class McpWebToolsTest {
    @TempDir Path directory;

    @Test void mapsOwnedManagedTabThroughPlaywrightAndFetch() throws Exception {
        var process = McpStdioClientTest.server(directory, "normal");
        var config = new McpConfiguration(Map.of("playwright", process, "fetch", process));
        try (var legacy = new ManagedBrowser(); var tools = new McpWebTools(config, legacy, new PublicWebSearch(), host -> java.net.InetAddress.getAllByName("93.184.216.34"))) {
            var opened = tools.open("https://example.org/article", true, () -> true);
            assertEquals(200, opened.path("status").asInt());
            String id = opened.path("tabId").asText();
            assertTrue(id.matches("[a-f0-9-]{36}"));
            var read = tools.read(id, () -> true);
            assertEquals("Synthetic public article", read.path("text").asText());
            assertEquals(id, read.path("tabId").asText());
            assertTrue(tools.closeTab(id, () -> true).path("closed").asBoolean());
        }
    }

    @Test void normalizesSearchSourcesAndReportsCaptchaWithoutFalseEmptySuccess() throws Exception {
        for (String mode : java.util.List.of("normal", "challenge")) {
            var config = new McpConfiguration(Map.of("playwright", McpStdioClientTest.server(directory, mode)));
            try (var legacy = new ManagedBrowser(); var tools = new McpWebTools(config, legacy, new PublicWebSearch(),
                    host -> java.net.InetAddress.getAllByName("93.184.216.34"))) {
                if (mode.equals("normal")) {
                    var result = tools.search("synthetic", 3, () -> true);
                    assertEquals("S1", result.path("results").get(0).path("sourceId").asText());
                    assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("web_search", result));
                } else {
                    assertEquals(Error.CONTENT_NOT_READY, assertThrows(ToolFailure.class,
                            () -> tools.search("synthetic", 3, () -> true)).code);
                }
            }
        }
    }
    @Test void keepsExistingMediaControlsOnTheirOriginalManagedBrowser() {
        String encoded=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("https://example.org/".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("https://example.org/",McpWebTools.searchDestination("https://www.bing.com/ck/a?u=a1"+encoded));
        assertTrue(McpWebTools.legacyMediaRoute("https://www.youtube.com/watch?v=synthetic"));
        assertTrue(McpWebTools.legacyMediaRoute("https://youtu.be/synthetic"));
        assertFalse(McpWebTools.legacyMediaRoute("https://youtube.com.example.org/"));
        assertThrows(IllegalArgumentException.class, () -> new McpConfiguration(Map.of(), "arbitrary"));
    }
    @Test void rejectsPrivateDestinationsBeforeStartingMcpAndHonorsCancellation() {
        var config = new McpConfiguration(Map.of("playwright", McpStdioClientTest.server(directory, "normal")));
        try (var legacy = new ManagedBrowser(); var tools = new McpWebTools(config, legacy, new PublicWebSearch(), host -> java.net.InetAddress.getAllByName("93.184.216.34"))) {
            assertEquals(Error.URL_BLOCKED, assertThrows(ToolFailure.class,
                    () -> tools.open("https://127.0.0.1/private", true, () -> true)).code);
            assertEquals(Error.CANCELLED, assertThrows(ToolFailure.class,
                    () -> tools.open("https://example.org/article", true, () -> false)).code);
            assertFalse(java.nio.file.Files.exists(directory.resolve("calls.txt")));
        }
    }

    @Test void managedMcpGetsDownloadDisabledContextAndCleansUpItsConfig() throws Exception {
        var process=McpStdioClientTest.server(directory,"normal");
        Path guard;
        try(var legacy=new ManagedBrowser();var tools=new McpWebTools(new McpConfiguration(Map.of("playwright",process)),
                legacy,new PublicWebSearch(),host->java.net.InetAddress.getAllByName("93.184.216.34"))) {
            tools.open("https://example.org/article",true,()->true);
            try(var files=java.nio.file.Files.list(directory)) {
                guard=files.filter(f->f.getFileName().toString().startsWith("nexa-download-guard-")).findFirst().orElseThrow();
            }
            var data=dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(java.nio.file.Files.readString(guard));
            assertTrue(data.at("/browser/contextOptions/acceptDownloads").isBoolean());
            assertFalse(data.at("/browser/contextOptions/acceptDownloads").asBoolean());
        }
        assertFalse(java.nio.file.Files.exists(guard));
    }

    @Test void readsOwnedYoutubeDomWithoutSendingItThroughFetch() throws Exception {
        var legacy=new ManagedBrowser();
        String id=java.util.UUID.randomUUID().toString();
        var metadata=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode()
            .put("tabId",id).put("url","https://www.youtube.com/results").put("title","YouTube")
            .put("text","Synthetic movie results").put("truncated",false);
        var page=(com.microsoft.playwright.Page)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{com.microsoft.playwright.Page.class},(proxy,method,args)->switch(method.getName()) {
            case "isClosed" -> false; case "url" -> "https://www.youtube.com/results?search_query=synthetic";
            case "title" -> "YouTube"; case "evaluate" -> "Synthetic movie results";
            default -> throw new UnsupportedOperationException(method.getName());
        });
        var field=ManagedBrowser.class.getDeclaredField("pages");field.setAccessible(true);
        @SuppressWarnings("unchecked") var pages=(java.util.Map<String,com.microsoft.playwright.Page>)field.get(legacy);pages.put(id,page);
        var config=new McpConfiguration(Map.of("fetch",McpStdioClientTest.server(directory,"normal")));
        try(var tools=new McpWebTools(config,legacy,new PublicWebSearch())) {
            assertEquals(metadata,tools.read(id,()->true));
            assertFalse(java.nio.file.Files.exists(directory.resolve("calls.txt")));
        }
    }
}
