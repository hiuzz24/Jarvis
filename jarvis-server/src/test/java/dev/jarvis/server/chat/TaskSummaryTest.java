package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class TaskSummaryTest {
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = AgentProtocol.mapper();

    private static AgentTasks.StepView step(int position, String code, String state, String result) throws Exception {
        JsonNode verified = result == null ? null : JSON.readTree(result);
        return new AgentTasks.StepView(UUID.randomUUID(), position, code, JSON.createObjectNode(), null, state,
                null, null, verified, null, null, null);
    }

    private static List<String> summary(List<AgentTasks.StepView> steps) {
        return AgentTasks.successSummary(steps, s -> s.code().equals("youtube_entities")
                ? IntelligenceAnswer.format(s.code(), s.verifiedResult())
                : IntelligenceAnswer.browserNavigation(s.verifiedResult()));
    }

    // Values are fixtures shaped like the reproduced task (search, then open the first video in Brave).
    private static final String LOOKUP = """
            {"status":"FOUND","order":"relevance","videos":[
              {"id":"aaaaaaaaaaa","url":"https://www.youtube.com/watch?v=aaaaaaaaaaa","title":"Video one"},
              {"id":"bbbbbbbbbbb","url":"https://www.youtube.com/watch?v=bbbbbbbbbbb","title":"Video two"}]}
            """;
    private static final String OPENED = """
            {"url":"https://www.youtube.com/watch?v=aaaaaaaaaaa","browser":"brave","launchPid":1,"_selectedTitle":"Video one"}
            """;

    @Test void openingASelectedVideoReportsOnlyThatVideo() throws Exception {
        var parts = summary(List.of(step(0, "youtube_entities", "SUCCEEDED", LOOKUP),
                step(1, "browser_open_in", "SUCCEEDED", OPENED)));
        assertEquals(List.of("Đã gửi video “Video one” tới Brave."), parts);
        assertFalse(String.join("\n", parts).contains("bbbbbbbbbbb"));
    }

    @Test void failedOpenKeepsCandidateList() throws Exception {
        var parts = summary(List.of(step(0, "youtube_entities", "SUCCEEDED", LOOKUP),
                step(1, "browser_open_in", "FAILED", null)));
        assertEquals(1, parts.size());
        assertTrue(parts.getFirst().contains("bbbbbbbbbbb"));
    }

    @Test void searchResultsPageWithoutSelectionIsUnaffected() throws Exception {
        var parts = summary(List.of(step(0, "browser_open_in", "SUCCEEDED", """
                {"url":"https://www.youtube.com/results?search_query=garrymod","browser":"brave","launchPid":1}
                """)));
        assertEquals(List.of("Đã gửi trang tìm kiếm YouTube với từ khóa ‘garrymod’ tới Brave."), parts);
    }
}
