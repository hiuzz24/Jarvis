package dev.jarvis.server.chat;

import java.util.List;

/** Server-only history type; never bind a client request to this record. */
record NativeMessage(String role, String content, List<NativeToolCall> toolCalls, String toolCallId,
                     @com.fasterxml.jackson.annotation.JsonIgnore boolean reportOnly) {
    NativeMessage(String role,String content,List<NativeToolCall> toolCalls,String toolCallId) {
        this(role,content,toolCalls,toolCallId,false);
    }
    static NativeMessage facts(String content,boolean reportOnly) {
        return new NativeMessage("user",content,List.of(),null,reportOnly);
    }
    NativeMessage { toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls); }
    static NativeMessage user(String content) { return new NativeMessage("user", content, List.of(), null); }
    static NativeMessage assistant(NativeReply reply) { return new NativeMessage("assistant", reply.rawContent(), reply.toolCalls(), null); }
    static NativeMessage tool(String callId, String filteredServerResult) { return new NativeMessage("tool", filteredServerResult, List.of(), callId); }
    @Override public String toString() { return "NativeMessage[redacted]"; }
}
