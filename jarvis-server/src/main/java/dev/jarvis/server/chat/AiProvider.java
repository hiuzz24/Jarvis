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

    record Usage(int inputTokens, int outputTokens, Integer cacheHitTokens, Integer cacheMissTokens) {
        Usage(int inputTokens, int outputTokens) { this(inputTokens,outputTokens,null,null); }
    }

    record Reply(String text, Proposal proposal, Usage usage, String finishReason) {
        Reply(String text, Proposal proposal, Usage usage) { this(text, proposal, usage, "unknown"); }
    }

    record Truncation(int responseBytes, Integer input, Integer output, Integer hit, Integer miss,
                      Integer toolCalls, Integer argumentChars, Integer contentChars) {}

    final class Failure extends RuntimeException {
        private final transient Truncation truncation;
        // Only the structural sentence-limit failure can carry a local, non-serializable draft.
        private final transient ReplyPresentation.Draft draft;
        private final transient Usage rejectedUsage;
        private final String code;
        private final String diagnostic;

        Failure(String code) { this(code, null); }
        Failure(String code, String diagnostic) {
            this(code, diagnostic, null);
        }

        Failure(String code, String diagnostic, Truncation truncation) {
            this(code, diagnostic, truncation, null, null);
        }

        static Failure sentenceLimit(ReplyPresentation.Draft draft, Usage usage) {
            return new Failure("PROVIDER_RESPONSE_INVALID", "REPLY_SENTENCE_LIMIT", null, draft, usage);
        }

        private Failure(String code, String diagnostic, Truncation truncation, ReplyPresentation.Draft draft, Usage usage) {
            super(code);
            this.draft = draft;
            this.rejectedUsage = usage;
            this.truncation = truncation;
            this.code = code;
            this.diagnostic = diagnostic;
        }

        ReplyPresentation.Draft draft() { return draft; }
        Usage rejectedUsage() { return rejectedUsage; }
        Truncation truncation() { return truncation; }

        String diagnostic() { return diagnostic; }
        String code() {
            return code;
        }
    }
}
