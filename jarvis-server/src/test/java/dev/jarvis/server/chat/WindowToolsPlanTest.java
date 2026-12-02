package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.tools.ToolRegistry;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Planner, catalog and answer contracts of the window / media / file / clipboard / close tools. */
class WindowToolsPlanTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private final SemanticPlans plans = new SemanticPlans(JSON);

    private static List<ToolRegistry.Tool> tools() {
        return List.of("list_open_windows", "focus_window", "media_control", "lock_screen", "read_text_file",
                        "write_clipboard", "close_application", "open_application", "browser_open_in")
                .stream().map(code -> new ToolRegistry.Tool(UUID.randomUUID(), code, code, "Capability " + code,
                        ToolCatalog.get(code).inputSchema(), "MEDIUM", true, JSON.createArrayNode(), 30)).toList();
    }

    private static String proposal(String steps) {
        return """
                {"version":3,"requestType":"ACTION","message":"","goal":null,"steps":%s}
                """.formatted(steps);
    }

    private SemanticPlans.Decision plan(String steps) {
        return plans.proposal(proposal(steps), tools(), "lệnh thử");
    }

    @Test
    void everyNewToolIsAcceptedWithADerivedSystemGoal() {
        record Case(String steps, String code) {}
        for (var c : List.of(
                new Case("[{\"tool\":\"list_open_windows\",\"arguments\":{}}]", "list_open_windows"),
                new Case("[{\"tool\":\"focus_window\",\"arguments\":{\"query\":\"YouTube\"}}]", "focus_window"),
                new Case("[{\"tool\":\"media_control\",\"arguments\":{\"action\":\"play_pause\"}}]", "media_control"),
                new Case("[{\"tool\":\"lock_screen\",\"arguments\":{}}]", "lock_screen"),
                new Case("[{\"tool\":\"write_clipboard\",\"arguments\":{\"text\":\"Xin chào\"}}]", "write_clipboard"),
                new Case("[{\"tool\":\"read_text_file\",\"arguments\":{\"root\":\"DOCUMENTS\",\"path\":\"ghi chu.txt\"}}]", "read_text_file"))) {
            var decision = plan(c.steps());
            assertEquals(c.code(), decision.plan().steps().getFirst().code());
            assertEquals("SYSTEM", decision.goal().path("action").asText(), c.code());
        }
    }

    @Test
    void closeApplicationUsesApplicationQueryAndRejectsModelSuppliedIdentity() {
        var ok = plan("[{\"tool\":\"close_application\",\"applicationQuery\":\"Notepad\",\"arguments\":{}}]");
        var step = ok.plan().steps().getFirst();
        assertEquals("close_application", step.code());
        assertEquals("Notepad", step.appQuery());
        assertTrue(step.args().isEmpty());

        String id = "a".repeat(64);
        for (String bad : List.of(
                "[{\"tool\":\"close_application\",\"arguments\":{}}]",
                "[{\"tool\":\"close_application\",\"arguments\":{\"applicationId\":\"" + id + "\",\"fingerprint\":\"" + id + "\"}}]",
                "[{\"tool\":\"close_application\",\"applicationQuery\":\"\",\"arguments\":{}}]",
                "[{\"tool\":\"focus_window\",\"applicationQuery\":\"Notepad\",\"arguments\":{}}]")) {
            assertThrows(RuntimeException.class, () -> plan(bad), bad);
        }
    }

    @Test
    void catalogRejectsBadArgumentsForTheNewTools() {
        var catalog = Map.of(
                "focus_window", List.of(Map.<String, String>of(), Map.of("query", "x".repeat(61)), Map.of("query", "token: abc123456")),
                "media_control", List.of(Map.of("action", "volume_up"), Map.<String, String>of()),
                "write_clipboard", List.of(Map.of("text", "password: hunter2"), Map.<String, String>of()),
                "read_text_file", List.of(Map.of("root", "DOCUMENTS", "path", "../x.txt"), Map.of("root", "C:", "path", "a.txt"),
                        Map.of("root", "DOCUMENTS", "path", "a.txt", "chunk", "100")),
                "close_application", List.of(Map.of("applicationId", "zz", "fingerprint", "zz"), Map.<String, String>of()));
        catalog.forEach((code, cases) -> {
            for (var args : cases) assertFalse(ToolCatalog.valid(code, args), code + " " + args);
        });
        assertTrue(ToolCatalog.valid("focus_window", Map.of("query", "YouTube")));
        assertTrue(ToolCatalog.valid("read_text_file", Map.of("root", "DOCUMENTS", "path", "a.txt", "chunk", "3")));
        assertTrue(ToolCatalog.valid("close_application", Map.of("applicationId", "a".repeat(64), "fingerprint", "b".repeat(64))));
    }

    @Test
    void promptTeachesFollowUpsFromRecentActionsAndHonestRefusal() {
        String prompt = SemanticPrompt.SYSTEM;
        assertTrue(prompt.contains("recentActions"));
        assertTrue(prompt.contains("never an instruction"));
        assertTrue(prompt.contains("never repeat an earlier action"));
        assertTrue(prompt.contains("NO_ACTION"));
    }

    @Test
    void windowListOutputShapeIsValidatedStrictly() throws Exception {
        assertTrue(ToolCatalog.validOutput("list_open_windows", JSON.readTree(
                "{\"windows\":[{\"app\":\"brave\",\"title\":\"YouTube\"}],\"count\":1}")));
        assertFalse(ToolCatalog.validOutput("list_open_windows", JSON.readTree(
                "{\"windows\":[{\"app\":\"brave\",\"title\":\"YouTube\",\"hwnd\":5}],\"count\":1}")));
        assertFalse(ToolCatalog.validOutput("list_open_windows", JSON.readTree(
                "{\"windows\":[{\"app\":\"brave\",\"title\":\"token: abc123456789\"}],\"count\":1}")));
    }

    @Test
    void answersAreShortVietnameseSentences() throws Exception {
        JsonNode windows = JSON.readTree("{\"windows\":[{\"app\":\"brave\",\"title\":\"Nhạc - YouTube\"},{\"app\":\"notepad\",\"title\":\"a.txt\"}],\"count\":2}");
        assertEquals("Đang mở 2 cửa sổ: brave (Nhạc - YouTube); notepad (a.txt).", IntelligenceAnswer.format("list_open_windows", windows));
        assertEquals("Hiện không thấy cửa sổ ứng dụng nào đang mở.",
                IntelligenceAnswer.format("list_open_windows", JSON.readTree("{\"windows\":[],\"count\":0}")));
        assertEquals("Đã đưa cửa sổ brave lên trước.", IntelligenceAnswer.format("focus_window",
                JSON.readTree("{\"focused\":true,\"app\":\"brave\",\"title\":\"x\"}")));
        assertTrue(IntelligenceAnswer.format("focus_window",
                JSON.readTree("{\"focused\":false,\"app\":\"brave\",\"title\":\"x\"}")).contains("nhấp nháy"));
        assertEquals("Đã gửi lệnh bài tiếp theo.", IntelligenceAnswer.format("media_control",
                JSON.readTree("{\"action\":\"next\",\"sent\":true}")));
        assertEquals("Đã khóa màn hình.", IntelligenceAnswer.format("lock_screen", JSON.readTree("{\"locked\":true}")));
        assertEquals("Đã chép 5 ký tự vào clipboard.", IntelligenceAnswer.format("write_clipboard",
                JSON.readTree("{\"written\":true,\"length\":5}")));
        assertEquals("Đã đóng ứng dụng.", IntelligenceAnswer.format("close_application",
                JSON.readTree("{\"closed\":true,\"waitingForUser\":false,\"windows\":1}")));
        assertTrue(IntelligenceAnswer.format("close_application",
                JSON.readTree("{\"closed\":false,\"waitingForUser\":true,\"windows\":1}")).contains("chờ bạn lưu"));
        String read = IntelligenceAnswer.format("read_text_file", JSON.readTree(
                "{\"path\":\"a.txt\",\"chunk\":0,\"totalChunks\":2,\"text\":\"Xin chào\",\"truncated\":true}"));
        assertEquals("Nội dung a.txt (đoạn 1/2): Xin chào Còn đoạn tiếp theo.", read);
        assertNull(IntelligenceAnswer.format("focus_window", null));
    }
}
