package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** Validated machine plan. Contains no natural-language interpretation. */
record TaskPlan(List<Step> steps, boolean clarify, boolean deterministic, boolean continueAfterTools) {
    TaskPlan(List<Step> steps, boolean clarify, boolean deterministic) {
        this(steps,clarify,deterministic,false);
    }
    record Step(String code, JsonNode args, String appQuery) {}
}
