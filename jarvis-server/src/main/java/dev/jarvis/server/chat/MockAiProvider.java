package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

@Component
class MockAiProvider implements AiProvider {

    private final ObjectMapper json;

    MockAiProvider(ObjectMapper json) {
        this.json = json;
    }

    Reply notepad() {
        return new Reply(null, new Proposal(ToolProtocol.OPEN_APPLICATION,
                json.valueToTree(ToolProtocol.NOTEPAD_ARGUMENTS)), null);
    }

    @Override public Status status() {
        return new Status("mock", "mock-fixed", true, null);
    }

    @Override public Reply respond(List<ContextMessage> context, List<Function> functions) {
        String text = context.getLast().content();
        String lower = text.toLowerCase(Locale.ROOT);
        if (ChatText.opensNotepad(text)
                && functions.stream().anyMatch(tool -> tool.name().equals(ToolProtocol.OPEN_APPLICATION))) {
            return notepad();
        }
        if (lower.contains("xin chào")) {
            return new Reply("Xin chào! Đây là phản hồi thử nghiệm từ Mock Provider.", null, null);
        }
        if (lower.contains("hello") || lower.equals("hi")) {
            return new Reply("Hello! This is a test response from the Mock Provider.", null, null);
        }
        return new Reply(ChatText.vietnamese(text)
                ? "Mock Provider hỗ trợ lời chào và yêu cầu thử mở Notepad."
                : "The Mock Provider supports greetings and test requests to open Notepad.", null, null);
    }
}
