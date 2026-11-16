package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

interface AiProvider {
    Status status();

    Reply respond(List<ContextMessage> context, List<Function> functions) throws InterruptedException;

    record Status(String id, String model, boolean available, String reason, Observation lastCheck) {
        Status(String id, String model, boolean available, String reason) {
            this(id, model, available, reason, null);
        }
    }

    record Observation(java.time.Instant at, Integer httpStatus, long latencyMs, Usage usage, String errorCode) {
    }

    record ContextMessage(String role, String content) {
    }

    record Function(String name, String description, JsonNode parameters) {
    }

    record Proposal(String code, JsonNode arguments) {
    }

    record Usage(int inputTokens, int outputTokens) {
    }

    record Reply(String text, Proposal proposal, Usage usage) {
    }

    final class Failure extends RuntimeException {
        private final String code;

        Failure(String code) {
            super(code);
            this.code = code;
        }

        String code() {
            return code;
        }
    }
}
