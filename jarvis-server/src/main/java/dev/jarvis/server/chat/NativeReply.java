package dev.jarvis.server.chat;

import java.util.List;

record NativeReply(String content, List<NativeToolCall> toolCalls, AiProvider.Usage usage, String finishReason,String brief,String rawContent) {
    NativeReply(String content,List<NativeToolCall> calls,AiProvider.Usage usage,String finish){this(content,calls,usage,finish,null,content);}
    static NativeReply presented(String raw,List<NativeToolCall> calls,AiProvider.Usage usage,String finish,com.fasterxml.jackson.databind.ObjectMapper json){
        if(!calls.isEmpty())return new NativeReply(raw,calls,usage,finish);
        var p=ReplyPresentation.decode(raw,json);return new NativeReply(p.content(),calls,usage,finish,p.brief(),raw);
    }
    NativeReply { toolCalls = List.copyOf(toolCalls); }
    // Mixed responses are never a speech source. Final action claims still require the execution ledger.
    String speechContent() { return toolCalls.isEmpty() ? (brief==null?content:brief) : null; }
    @Override public String toString() { return "NativeReply[redacted]"; }
}
