package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;

/** A syntactically valid provider call. validationError never authorizes dispatch. */
record NativeToolCall(String id, String name, String argumentsRaw, JsonNode arguments, String validationError) {
    NativeToolCall { arguments = arguments.deepCopy(); }
    @Override public JsonNode arguments() { return arguments.deepCopy(); }
    @Override public String toString() { return "NativeToolCall[redacted]"; }
}
