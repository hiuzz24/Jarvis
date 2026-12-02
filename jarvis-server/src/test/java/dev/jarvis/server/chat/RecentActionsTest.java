package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecentActionsTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");

    private static RecentActions.Row row(String tool, String result, int secondsAgo) throws Exception {
        return new RecentActions.Row(tool, JSON.readTree(result), JSON.readTree("{\"root\":\"DOCUMENTS\",\"path\":\"ghi chu.txt\"}"),
                NOW.minusSeconds(secondsAgo));
    }

    @Test
    void keepsOnlyAllowlistedShortFieldsAndAge() throws Exception {
        var out = RecentActions.build(List.of(
                row("close_application", "{\"closed\":false,\"waitingForUser\":true,\"windows\":2,\"app\":\"notepad\",\"secret\":\"x\"}", 30),
                row("set_system_volume", "{\"previousVolume\":10,\"currentVolume\":30,\"previousMuted\":false,\"muted\":false}", 90),
                row("media_control", "{\"action\":\"next\",\"sent\":true}", 120),
                row("read_text_file", "{\"path\":\"ghi chu.txt\",\"chunk\":1,\"totalChunks\":4,\"text\":\"nội dung dài không được gửi lại\",\"truncated\":true}", 200)),
                NOW, JSON);

        assertEquals(4, out.size());
        JsonNode first = out.get(0);
        assertEquals("close_application", first.path("tool").asText());
        assertEquals(30, first.path("ageSeconds").asInt());
        assertEquals("notepad", first.path("app").asText());
        assertTrue(first.path("waitingForUser").asBoolean());
        assertFalse(first.has("windows"));
        assertFalse(first.has("secret"));
        assertEquals(30, out.get(1).path("currentVolume").asInt());
        assertFalse(out.get(1).has("previousVolume"));
        assertEquals("next", out.get(2).path("action").asText());
        assertEquals(1, out.get(3).path("chunk").asInt());
        assertEquals("DOCUMENTS", out.get(3).path("root").asText());
        assertFalse(out.get(2).has("root"));
        assertFalse(out.toString().contains("nội dung dài"));
    }

    @Test
    void listsAtMostFiveAppNamesForOpenWindows() throws Exception {
        var windows = new StringBuilder("{\"count\":7,\"windows\":[");
        for (int i = 0; i < 7; i++) windows.append(i > 0 ? "," : "").append("{\"app\":\"app").append(i).append("\",\"title\":\"t").append(i).append("\"}");
        windows.append("]}");
        var out = RecentActions.build(List.of(row("list_open_windows", windows.toString(), 5)), NOW, JSON);
        assertEquals(5, out.get(0).path("apps").size());
        assertFalse(out.toString().contains("\"t0\""));
    }

    @Test
    void dropsUnknownToolsAndItemsThatLookLikeSecrets() throws Exception {
        var out = RecentActions.build(List.of(
                row("get_process_memory", "{\"processes\":[]}", 1),
                row("focus_window", "{\"focused\":true,\"app\":\"brave\",\"title\":\"token: abc123456789\"}", 2),
                row("focus_window", "{\"focused\":true,\"app\":\"brave\",\"title\":\"YouTube\"}", 3)), NOW, JSON);
        assertEquals(1, out.size());
        assertEquals("YouTube", out.get(0).path("title").asText());
    }

    @Test
    void keepsAtMostSixItemsAndStaysUnderTheByteBudget() throws Exception {
        var rows = new ArrayList<RecentActions.Row>();
        for (int i = 0; i < 20; i++) rows.add(row("media_control", "{\"action\":\"next\",\"sent\":true}", i));
        assertEquals(RecentActions.MAX_ITEMS, RecentActions.build(rows, NOW, JSON).size());

        var apps = new StringBuilder("{\"windows\":[");
        for (int i = 0; i < 5; i++) apps.append(i > 0 ? "," : "").append("{\"app\":\"").append(("a" + i).repeat(30)).append("\",\"title\":\"t\"}");
        apps.append("]}");
        var long_ = new ArrayList<RecentActions.Row>();
        for (int i = 0; i < 6; i++) long_.add(row("list_open_windows", apps.toString(), i));
        var out = RecentActions.build(long_, NOW, JSON);
        assertTrue(ChatText.bytes(out.toString()) <= RecentActions.MAX_BYTES, "bytes=" + ChatText.bytes(out.toString()));
        assertTrue(out.size() >= 1 && out.size() < 6, "size=" + out.size());
        assertEquals(0, RecentActions.build(List.of(), NOW, JSON).size());
    }

    @Test
    void trimsTextAndNeverGoesNegativeOnClockSkew() throws Exception {
        var out = RecentActions.build(List.of(row("open_application",
                "{\"name\":\"" + "n".repeat(200) + "\",\"started\":true}", -30)), NOW, JSON);
        assertEquals(60, out.get(0).path("name").asText().length());
        assertEquals(0, out.get(0).path("ageSeconds").asInt());
    }
}
