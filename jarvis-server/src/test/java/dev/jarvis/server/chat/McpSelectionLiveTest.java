package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in live model selection against synthetic history. No OS or browser action is dispatched here. */
@EnabledIfSystemProperty(named="nexa.mcp.selection.live", matches="true")
class McpSelectionLiveTest {
    @Test void selectsManagedOpenAndReadFromSyntheticVerifiedHistory() throws Exception {
        Path ledger = Path.of(System.getProperty("nexa.mcp.selection.ledger"));
        Files.createDirectories(ledger);
        Files.createFile(ledger.resolve("started.lock"));
        var json = AgentProtocol.mapper();
        var key = new DeepSeekSettings(System.getenv("DEEPSEEK_API_KEY"));
        assertTrue(key.configured(), "Approved DeepSeek credential must be configured");
        var provider = new DeepSeekCloudProvider(key,
                new AiSettings(new AiSettings.Limits(20, 16000, 1024, 30, 8, 0)), json);
        ReflectionTestUtils.setField(provider, "testRequestLimit", 2);
        var tools = Set.of("web_search", "browser_open_url", "browser_read_page");
        var user = NativeMessage.user("Kiểm thử giả lập. Mở trang https://example.org/ bằng trình duyệt NEXA.");
        Files.writeString(ledger.resolve("requests.txt"), "case=open started\n", StandardOpenOption.CREATE_NEW);
        NativeReply open = provider.requestNativeStreaming(List.of(user), tools, () -> true);
        assertEquals(1, open.toolCalls().size(), "Expected one managed navigation proposal");
        var call = open.toolCalls().getFirst();
        assertEquals("browser_open_url", call.name());
        assertNull(call.validationError());
        assertEquals("https://example.org/", call.arguments().path("url").asText());
        Files.writeString(ledger.resolve("results.txt"), "case=open PASS\n", StandardOpenOption.CREATE_NEW);
        String tab = "11111111-1111-4111-8111-111111111111";
        String receipt = "{\"status\":\"verified\",\"code\":\"AGENT_READBACK\",\"data\":{\"tabId\":\""+tab+"\",\"url\":\"https://example.org/\",\"title\":\"Example Domain\",\"status\":200}}";
        var history = List.of(user, NativeMessage.assistant(open), NativeMessage.tool(call.id(), receipt),
                NativeMessage.user("Đọc nội dung hiện tại của trang vừa mở rồi cho biết trang đó dùng làm gì."));
        Files.writeString(ledger.resolve("requests.txt"), "case=read started\n", StandardOpenOption.APPEND);
        NativeReply read = provider.requestNative(history, tools);
        assertEquals(1, read.toolCalls().size(), "Expected one observation before answering about current page");
        assertEquals("browser_read_page", read.toolCalls().getFirst().name());
        assertNull(read.toolCalls().getFirst().validationError());
        assertEquals(tab, read.toolCalls().getFirst().arguments().path("tabId").asText());
        Files.writeString(ledger.resolve("results.txt"), "case=read PASS\n", StandardOpenOption.APPEND);
        System.out.println("MCP_SELECTION_PASS requests=2 cases=open,read executions=0");
    }
}
