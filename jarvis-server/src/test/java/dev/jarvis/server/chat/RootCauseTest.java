package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class RootCauseTest {
    @Test void traceReportedInputsWithoutDispatch() throws Exception {
        var mapper = AgentProtocol.mapper();
        var traces = mapper.createArrayNode();
        for (String input : List.of("pin máy tôi đang có bao nhiêu %",
                "mở youtube ở brave tìm kênh trực tiếp game garrymod và bật 1 video bất kỳ",
                "Máy còn mấy phần trăm pin?", "Xem lượng RAM đang sử dụng.",
                "Mở YouTube ở Brave và tìm kiếm kênh Trực Tiếp Game Garrymod và mở video đầu tiên.",
                "Alo set âm lượng về 20% cho tôi.")) {
            var normalized = CommandLanguage.command(input);
            var task = TaskIntent.parse(input);
            var proposal = AdvancedIntents.match(input);
            var row = traces.addObject().put("input", input).put("normalized", normalized)
                    .put("evaluation", "PARSER_ONLY_NO_DISPATCH")
                    .put("localWithoutConsent", AdvancedIntents.local(input, true));
            row.set("system", mapper.valueToTree(SystemIntent.match(CommandLanguage.plain(normalized))));
            row.set("youtube", mapper.valueToTree(YouTubeIntent.parse(normalized)));
            row.set("task", mapper.valueToTree(task));
            row.set("direct", mapper.valueToTree(proposal));
            System.out.println("TRACE input=" + input + " normalized=" + normalized
                    + " task=" + task + " direct=" + proposal
                    + " localWithoutConsent=" + AdvancedIntents.local(input, true));
        }
        Files.writeString(Path.of("target/root-cause-raw.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(traces));
    }
}
