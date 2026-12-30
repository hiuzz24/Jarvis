package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.*;

/** Closed diagnostic vocabulary; no model text, unknown field names or argument values are persisted. */
final class FailureDetails {
    private static final Set<String> CODES = Set.of("JSON_SYNTAX", "PROPOSAL_SHAPE", "UNKNOWN_FIELD", "UNKNOWN_TOOL",
            "TOOL_ARGUMENTS", "JAVA_OWNED_ARGUMENT", "GOAL_BROWSER", "GOAL_AMBIGUOUS", "GOAL_SCOPE_CHANGED", "GOAL_SHAPE", "GOAL_REQUIRED", "GOAL_FIELD",
            "GOAL_CONTRADICTION", "VIDEO_NOT_REQUESTED", "PLAYBACK_NOT_REQUESTED", "SEARCH_SCOPE",
            "BROWSER_NOT_PINNED", "BROWSER_IDENTITY_CONFLICT", "BROWSER_FALLBACK_FORBIDDEN", "SEARCH_DESTINATION",
            "CHANNEL_SCOPE_CONFLICT", "CURRENT_GOAL_CONTRACT_REQUIRED", "DEPENDENCY", "NEXA_CONTROL_SCOPE",
            "PRIVATE_RESULT_SCOPE", "REFERENCE_KIND", "REFERENCE_WITH_LITERAL_URL", "STEP_ID", "TYPE", "VERSION",
            "REFERENCE_SOURCE", "RESULT_REFERENCE_REQUIRED", "RESULT_REFERENCE_INVALID", "CAPABILITY_UNSUPPORTED", "TASK_TOOL_UNAVAILABLE",
            "STRICT_ARGUMENTS", "STRICT_SCHEMA", "TRANSPORT_PROPOSAL", "FINISH_LENGTH", "FINISH_REASON", "MODEL_IDENTITY", "CHOICES_SHAPE",
            "CONTENT_TYPE_OR_SIZE", "CONTENT_EMPTY", "RESPONSE_JSON", "ERROR_ENVELOPE", "BODY_SIZE", "UNEXPECTED_TOOL_CALLS",
            "MISSING_REQUESTTYPE","MISSING_MESSAGE","MISSING_STEPS","MISSING_TOOL","MISSING_ARGUMENTS","MISSING_SOURCE",
            "NO_STEPS","TOO_MANY_STEPS","NON_ACTION_STEPS","MISSING_REPLY","ARGUMENTS_TYPE");
    // Exact wire and reply validation codes. A provider may also supply free-form text.
    private static final Set<String> NATIVE_CAUSES = Set.of(
            "NATIVE_HISTORY_ROLE", "NATIVE_TOOL_RELATIONSHIP", "NATIVE_CALL_ID_OR_TOOL", "NATIVE_ARGUMENTS_JSON",
            "NATIVE_CONTENT", "NATIVE_INCOMPLETE_EXCHANGE", "NATIVE_ENVELOPE", "NATIVE_MESSAGE_FIELDS",
            "EMPTY_REPLY", "TOO_MANY_CALLS", "CALLS_FINISH_MISMATCH", "CALLS_TYPE", "CALL_INDEX", "NATIVE_CALL_ID", "NATIVE_TOOL_NOT_ALLOWED", "BODY_SIZE", "RESPONSE_JSON",
            "CHOICES_SHAPE", "FINISH_REASON", "REPLY_FIELD_SET_INVALID", "REPLY_BRIEF_TYPE_INVALID",
            "REPLY_DETAILS_TYPE_INVALID", "REPLY_BOUNDS_INVALID", "REPLY_SENTENCE_LIMIT", "REPLY_JSON_INVALID",
            "STREAM_EOF", "FINISH_LENGTH");

    static String nativeCause(String value) {
        return value != null && NATIVE_CAUSES.contains(value) ? value : "OTHER_DIAGNOSTIC";
    }

    private FailureDetails() {}
    static String diagnostic(String value) {
        if (value == null || value.isBlank()) return null;
        var parts = value.split("@", 2);
        if (!CODES.contains(parts[0])) return "OTHER_DIAGNOSTIC";
        if (parts.length == 1) return parts[0];
        // Unknown pointer names can contain personal text. Retain structural positions only.
        return parts[0] + (parts[1].matches("/(?:steps/[0-4](?:/(?:arguments|resultReference(?:/source)?|tool|applicationQuery|playbackRequested|dependsOn))?|goal(?:/(?:action|browser|searchTarget|searchContext|output|allowOpenVideo|allowPlayback|ambiguous))?|version|requestType|message|steps|continueAfterTools)") ? "@" + parts[1] : "");
    }
    static String fingerprint(String value) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    static String tools(JsonNode shape) {
        if (shape == null) return "";
        var result = new TreeSet<String>();
        for (var step : shape.path("steps")) {
            String code = step.path("tool").asText();
            if (ToolCatalog.get(code) != null && result.size() < 5) result.add(code);
        }
        return String.join(",", result);
    }
}
