package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class YouTubeNaturalSearchTest {
    @Test void searchesUnqualifiedTextAndSelectsRandomVideoInRequestedBrowser() {
        for (String input : List.of(
                "mở youtube ở brave tìm kiếm trực tiếp game và phát video ngẫu nhiên",
                "Mở YouTube ở Brave và tìm kiếm trực tiếp game rồi phát một video ngẫu nhiên.",
                "mo youtube o brave tim kiem truc tiep game va phat video ngau nhien")) {
            var plan = TaskIntent.parse(input);
            assertNotNull(plan, input);
            assertFalse(plan.clarify(), input);
            assertEquals(List.of("youtube_entities", "browser_open_in"),
                    plan.steps().stream().map(TaskIntent.Step::code).toList(), input);
            var search = plan.steps().getFirst().args();
            assertEquals(input.startsWith("mo ") ? "truc tiep game" : "trực tiếp game", search.path("query").asText());
            assertFalse(search.has("channel"), "A search term must not become an assumed channel");
            var open = plan.steps().getLast().args();
            assertEquals("brave", open.path("browser").asText());
            assertEquals("random", open.path("_select").asText());
            assertTrue(open.path("_playbackRequested").asBoolean());
        }
    }

    @Test void randomSelectionOnlyUsesObservedResultsAndNeedsEvidence() throws Exception {
        var evidence = AgentProtocol.mapper().readTree("""
                {"status":"FOUND","videos":[
                  {"url":"https://www.youtube.com/watch?v=abcdefghijk"},
                  {"url":"https://www.youtube.com/watch?v=12345678901"}]}
                """);
        var allowed = List.of("https://www.youtube.com/watch?v=abcdefghijk",
                "https://www.youtube.com/watch?v=12345678901");
        for (int i = 0; i < 20; i++) assertTrue(allowed.contains(YouTubeSelection.resolve(evidence, "random")));
        assertNull(YouTubeSelection.resolve(null, "random"));
        assertNull(YouTubeSelection.resolve(AgentProtocol.mapper().readTree("{\"status\":\"FOUND\",\"videos\":[]}"), "random"));
        assertNull(YouTubeSelection.resolve(AgentProtocol.mapper().readTree("{\"status\":\"NOT_FOUND\",\"videos\":[]}"), "random"));
    }

    @Test void preservesNegationsQuestionsAndOtherSearchRoutes() {
        for (String input : List.of(
                "Đừng mở youtube ở brave tìm kiếm trực tiếp game và phát video ngẫu nhiên",
                "Hướng dẫn mở youtube ở brave tìm kiếm trực tiếp game và phát video ngẫu nhiên")) {
            assertNull(TaskIntent.parse(input), input);
        }
        var plan = TaskIntent.parse("Mở YouTube ở Brave và tìm kiếm trực tiếp game");
        assertTrue(plan == null || plan.steps().stream().noneMatch(step -> step.args() != null && step.args().has("_select")));
    }
}
