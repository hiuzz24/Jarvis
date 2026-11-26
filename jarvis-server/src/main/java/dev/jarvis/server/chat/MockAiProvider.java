package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.util.List;

/** Compatibility status only. No mock language-to-action routing is available in production. */
@Component
class MockAiProvider implements AiProvider {
    MockAiProvider(ObjectMapper json) {}
    @Override public Status status() { return new Status("mock", "mock-fixed", false, "SEMANTIC_PROVIDER_REQUIRED"); }
    @Override public Reply respond(List<ContextMessage> context, List<Function> functions) {
        throw new Failure("SEMANTIC_PROVIDER_REQUIRED");
    }
}
