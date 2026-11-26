package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.YouTubeChannelQuery;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandDiagnosisTest {
    @Test void explainsActualRouteAndKeepsSlotBoundaries() throws Exception {
        var rows = new ArrayList<Object>();
        for(String input : List.of("Pin máy tôi đang có bao nhiêu %?",
                "Máy còn mấy phần trăm pin?", "Xem lượng RAM đang sử dụng.",
                "Mở YouTube ở Brave tìm kênh Trực Tiếp Game Garrymod và bật 1 video bất kỳ",
                "Đừng mở Brave.", "Mở app đó", "Alo set âm lượng về 20% cho tôi.")) {
            var diagnostic = CommandDiagnosis.inspect(input);
            rows.add(java.util.Map.of("input",input,"diagnostic",diagnostic,"evaluation","PARSER_ONLY_NO_DISPATCH"));
            if (input.startsWith("Pin") || input.startsWith("Máy")) {
                assertEquals("TOOL", diagnostic.route());
                assertEquals("get_battery_information", diagnostic.action().code());
            }
            if (input.startsWith("Mở YouTube")) {
                assertEquals("TASK",diagnostic.route());
                var args=diagnostic.task().steps().getFirst().args();
                assertEquals("Trực Tiếp Game Garrymod",args.path("channel").asText());
                assertFalse(args.has("query"),"Boundary must be verified from actual channel title");
                var navigation=diagnostic.task().steps().getLast().args();
                assertEquals("any",navigation.path("_select").asText());
                assertTrue(navigation.path("_playbackRequested").asBoolean());
            }
            if (input.startsWith("Đừng")) {
                assertEquals("NO_ACTION",diagnostic.route());
                assertNull(diagnostic.action());
                assertNull(diagnostic.task());
            }
        }
        Files.writeString(Path.of("target/root-cause-after.json"),AgentProtocol.mapper()
                .writerWithDefaultPrettyPrinter().writeValueAsString(rows));
    }

    @Test void splitsOnlyAgainstObservedWholeChannelName() {
        assertEquals("garrymod",YouTubeChannelQuery.topic("Trực Tiếp Game Garrymod","Trực Tiếp Game"));
        assertEquals("tối ưu java",YouTubeChannelQuery.topic("Inside Java tối ưu Java","Inside Java"));
        assertNull(YouTubeChannelQuery.topic("Inside JavaScript","Inside Java"));
        assertNull(YouTubeChannelQuery.topic("Trực Tiếp Game Garrymod","Game"));
        assertEquals("",YouTubeChannelQuery.topic("Inside Java","Inside Java"));
        assertEquals("Garry's Mod",YouTubeChannelQuery.searchTopic("garrymod"));
    }

    @Test void selectionAnyRequiresRealResultsAndDiffersFromUnspecified() throws Exception {
        var mapper=AgentProtocol.mapper();
        var result=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree("""
                {"status":"FOUND","videos":[{"url":"https://www.youtube.com/watch?v=abcdefghijk"},
                {"url":"https://www.youtube.com/watch?v=12345678901"}]}
                """);
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk",YouTubeSelection.resolve(result,"any"));
        assertNull(YouTubeSelection.resolve(result,"single"));
        assertNull(YouTubeSelection.resolve(result,"latest"));
        assertNull(YouTubeSelection.resolve(null,"any"));
        result.put("status","NOT_FOUND");
        assertNull(YouTubeSelection.resolve(result,"any"));
    }

    @Test void untrustedCloudProposalCannotInventOrDropIntent() {
        for(String bad:List.of("{not json", "{\"steps\":[\"set âm lượng về 100%\"]}",
                "{\"steps\":[\"Kiểm tra RAM\"],\"allow\":true}")) {
            assertTrue(TaskIntent.cloudPlan("Kiểm tra RAM rồi mở YouTube",bad).clarify());
        }
        assertTrue(TaskIntent.cloudPlan("Đừng chỉnh âm lượng","{\"steps\":[\"chỉnh âm lượng\"]}").clarify());
    }
}
