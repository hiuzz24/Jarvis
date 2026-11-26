package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TaskIntentTest {
    @Test void recognizesYoutubeSearchShorthandAndKeepsConjunctionsInQuery() {
        for (String input : List.of("Mở YouTube ở Edge và tra Java.", "Mo youtube o edge va tra Java.",
                "Mở YouTube bằng Edge rồi tìm Java.", "Mở Edge vào YouTube và tìm kiếm Java.")) {
            var steps = TaskIntent.parse(input).steps();
            assertEquals(List.of("browser_open_in"), steps.stream().map(TaskIntent.Step::code).toList());
            assertEquals("edge", steps.getFirst().args().path("browser").asText());
            assertEquals("https://www.youtube.com/results?search_query=Java", steps.getFirst().args().path("url").asText());
        }
        assertEquals("https://www.youtube.com/results?search_query=Java%20v%C3%A0%20Kotlin",
                TaskIntent.parse("Tìm Java và Kotlin trên YouTube.").steps().getFirst().args().path("url").asText());
        var brave = TaskIntent.parse("Mở YouTube ở Brave và tìm Trực Tiếp Game.").steps().getFirst().args();
        assertEquals("brave", brave.path("browser").asText());
        assertEquals("https://www.youtube.com/results?search_query=Tr%E1%BB%B1c%20Ti%E1%BA%BFp%20Game", brave.path("url").asText());
        assertEquals("https://www.google.com/search?q=Spring%20Boot",
                TaskIntent.parse("Tìm Spring Boot bằng Google ở Brave.").steps().getFirst().args().path("url").asText());
        assertEquals("https://www.youtube.com/results?search_query=Java",
                TaskIntent.parse("Mở Brave rồi tìm Java trên YouTube.").steps().getFirst().args().path("url").asText());
    }
    @Test void resolvesBrowserBeforeApplicationFallback() {
        for (String input : List.of("Mở YouTube bằng Brave.", "Mở Brave ở YouTube.",
                "Mở YouTube ở Brave cho tôi.", "Mo Brave roi vao YouTube")) {
            var step = TaskIntent.parse(input).steps().getFirst();
            assertEquals("browser_open_in", step.code());
            assertEquals("brave", step.args().path("browser").asText());
            assertEquals("https://www.youtube.com/", step.args().path("url").asText());
        }
        assertNull(TaskIntent.parse("Mở Brave"));
        assertNull(TaskIntent.parse("Mở YouTube"));
    }

    @Test void plansOrderedActionsAndPreservesSearchText() {
        assertEquals(List.of("browser_open_url", "youtube_find", "youtube_media"),
                codes("Mở YouTube và bật 1 video tùy chọn."));
        assertEquals(List.of("browser_open_in", "youtube_find"),
                codes("Mở Brave, vào YouTube và tìm video Spring Boot."));
        assertEquals(List.of("youtube_find", "youtube_media"), codes("Tìm một video hướng dẫn Angular rồi phát."));
        assertEquals("Java và Kotlin", TaskIntent.parse("Tìm video Java và Kotlin").steps().getFirst().args().path("query").asText());
        assertEquals(List.of("open_application","get_system_metrics"), codes("Mở IntelliJ rồi kiểm tra RAM."));
        assertEquals(List.of("get_system_metrics"), codes("Kiểm tra RAM và CPU."));
    }

    @Test void rejectsNegatedQuestionsAndPartialPlans() {
        for (String input : List.of("Đừng mở YouTube.", "Không cần mở Brave.",
                "Tại sao JARVIS không mở được YouTube?", "Hướng dẫn tôi cách mở YouTube.",
                "Giải thích lệnh mở trình duyệt hoạt động thế nào.")) {
            assertNull(TaskIntent.parse(input));
        }
        assertTrue(TaskIntent.parse("Mở IntelliJ rồi tóm tắt dữ liệu tùy ý.").clarify());
        assertEquals("pause", TaskIntent.parse("Dừng video đang phát.").steps().getFirst().args().path("action").asText());
    }

    @Test void opensYoutubeSearchForNamedAccessInYoutubeContext() {
        for (String input : List.of("mở youtube ở brave và truy cập trực tiếp game",
                "mo youtube o brave va truy cap trực tiếp game")) {
            var steps = TaskIntent.parse(input).steps();
            assertEquals(1, steps.size());
            assertEquals("browser_open_in", steps.getFirst().code());
            assertEquals("brave", steps.getFirst().args().path("browser").asText());
            assertEquals("https://www.youtube.com/results?search_query=tr%E1%BB%B1c%20ti%E1%BA%BFp%20game",
                    steps.getFirst().args().path("url").asText());
        }
        assertEquals(List.of("youtube_entities", "browser_open_in"), codes("Mở YouTube ở Brave và truy cập kênh Trực Tiếp Game."));
        var address = TaskIntent.parse("Mở YouTube ở Brave và truy cập https://example.org.").steps();
        assertEquals(2, address.size());
        assertEquals("https://example.org", address.getLast().args().path("url").asText());
        assertNull(TaskIntent.parse("Đừng mở YouTube ở Brave và truy cập Trực Tiếp Game."));
    }
    private static List<String> codes(String input) {
        return TaskIntent.parse(input).steps().stream().map(TaskIntent.Step::code).toList();
    }

    @Test void cloudProposalCannotAddDropReorderOrInventActions() {
        String input = "Kiểm tra RAM rồi mở YouTube";
        var proposed = TaskIntent.cloudPlan(input, """
                {"steps":["Kiểm tra RAM","mở YouTube"]}
                """);
        assertFalse(proposed.clarify());
        assertFalse(proposed.deterministic());
        for (String response : List.of(
                "{\"steps\":[\"mở YouTube\",\"Kiểm tra RAM\"]}",
                "{\"steps\":[\"Kiểm tra RAM\"]}",
                "{\"steps\":[\"Kiểm tra RAM\",\"mở https://evil.example/\"]}",
                "{\"steps\":[\"Kiểm tra RAM\",\"mở YouTube\"],\"approve\":true}"))
            assertTrue(TaskIntent.cloudPlan(input, response).clarify());
    }
}
