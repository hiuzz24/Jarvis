package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="nexa.mcp.live", matches="true")
class McpWebLiveTest {
    @Test void guardedMcpBrowserStillOpensPublicPage() throws Exception {
        var config=McpConfiguration.load();
        assertTrue(config.enabled("playwright"));
        try(var legacy=new ManagedBrowser();var tools=new McpWebTools(config,legacy,new PublicWebSearch())) {
            var page=tools.open("https://example.org/",true,()->true);
            assertEquals(200,page.path("status").asInt());
            assertTrue(page.path("title").asText().contains("Example Domain"));
            assertTrue(tools.closeTab(page.path("tabId").asText(),()->true).path("closed").asBoolean());
        }
        System.out.println("MCP_GUARDED_NAVIGATION_PASS public synthetic reference only; no AI");
    }

    @Test void installedMcpServersThroughNormalAgentDispatch() {
        System.setProperty("jarvis.input.guard", "false");
        assertNotNull(System.getProperty("nexa.mcp.config"));
        try (var tools = new WindowsTools()) {
            var opened = execute(tools, "browser_open_url", Map.of("url", "https://example.org/"));
            String id = opened.path("tabId").asText();
            assertTrue(id.matches("[a-f0-9-]{36}"));
            assertTrue(execute(tools, "browser_list_tabs", Map.of()).path("tabs").size() >= 1);
            var article = execute(tools, "browser_read_page", Map.of("tabId", id));
            assertTrue(article.path("text").asText().contains("Example Domain"), "Public article should be read by Fetch MCP");
            assertTrue(execute(tools, "browser_close_tab", Map.of("tabId", id)).path("closed").asBoolean());
            var blocked = tools.run(request("browser_open_url", Map.of("url", "https://127.0.0.1/")), () -> true);
            assertEquals(ToolProtocol.Error.URL_BLOCKED, blocked.errorCode());
            System.out.println("MCP_LIVE_PASS open,list,fetch-read,close,private-url-blocked; AI requests=0");
        } finally { System.clearProperty("jarvis.input.guard"); }
    }

    @Test
    @EnabledIfSystemProperty(named="nexa.mcp.search.live", matches="true")
    void keylessSearchMustReturnObservedResults() {
        System.setProperty("jarvis.input.guard", "false");
        try (var tools = new WindowsTools()) {
            var search = execute(tools, "web_search", Map.of("query", "OpenAI official website", "limit", "3"));
            assertEquals("playwright_mcp", search.path("provider").asText());
            assertTrue(search.path("results").size() > 0, "Browser search must observe an actual result");
            boolean canonical=false;
            for(var result:search.path("results")) {
                String host=java.net.URI.create(result.path("url").asText()).getHost();
                if("openai.com".equals(host)||"www.openai.com".equals(host))canonical=true;
            }
            assertTrue(canonical,"Observed result must link to the actual public source, not an engine tracking URL");
            System.out.println("MCP_SEARCH_LIVE_PASS canonical openai.com result observed; API key not used; AI requests=0");
        } finally { System.clearProperty("jarvis.input.guard"); }
    }
    private static com.fasterxml.jackson.databind.JsonNode execute(WindowsTools tools, String name, Map<String,String> args) {
        var result = tools.run(request(name, args), () -> true);
        assertNull(result.errorCode(), "Agent error for " + name + ": " + result.errorCode());
        assertNotNull(result.output());
        assertTrue(ToolCatalog.validOutput(name, result.output().data()), "NEXA output contract for " + name);
        return result.output().data();
    }
    private static ToolProtocol.Execute request(String name, Map<String,String> args) {
        return new ToolProtocol.Execute(UUID.randomUUID(), name, args, Instant.now().plusSeconds(60).toString());
    }
}
