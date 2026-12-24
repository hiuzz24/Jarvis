package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.util.List;

/** The few memories sent to the planner: relevance then recency, never more than 8 or 1200 bytes. Data, not instructions. */
final class MemoryContext {
    static final int MAX_ITEMS = 8;
    static final int MAX_BYTES = 1200;

    private MemoryContext() {}

    // Rank Owner entries by token overlap, with newest first for ties. No intent routing.
    static ArrayNode relevant(List<MemoryStore.Item> saved, String request, ObjectMapper json) {
        var tokens=terms(request);
        var ranked=new java.util.ArrayList<MemoryStore.Item>();
        var seen=new java.util.HashSet<String>();
        var scores=new java.util.HashMap<MemoryStore.Item,Integer>();
        for(var item:saved){
            try{MemoryRules.clean(item.kind(),item.content());}catch(IllegalArgumentException unsafe){continue;}
            if(!seen.add(item.content().strip().toLowerCase(java.util.Locale.ROOT)))continue;
            var words=terms(item.content());
            words.retainAll(tokens);
            int score=words.stream().mapToInt(s->Math.min(10,s.length())).sum();
            if(score==0&&!List.of("PREFERENCE","ADDRESS","HABIT").contains(item.kind()))continue;
            scores.put(item,score);
            ranked.add(item);
        }
        ranked.sort(java.util.Comparator.<MemoryStore.Item>comparingInt(scores::get).reversed());
        return build(ranked,json);
    }

    private static java.util.Set<String> terms(String value){
        var words=new java.util.HashSet<String>();
        if(value!=null)for(var s:java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFC)
                .toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+"))if(s.length()>1)words.add(s);
        return words;
    }

    static ArrayNode build(List<MemoryStore.Item> newestFirst, ObjectMapper json) {
        var out = json.createArrayNode();
        for (var item : newestFirst) {
            if (out.size() >= MAX_ITEMS) break;
            try {
                MemoryRules.clean(item.kind(), item.content());
            } catch (IllegalArgumentException unsafe) {
                continue; // anything that would not pass today's rules is not sent
            }
            out.addObject().put("kind", item.kind()).put("content", item.content());
            if (ChatText.bytes(out.toString()) > MAX_BYTES) {
                out.remove(out.size() - 1);
            }
        }
        return out;
    }
}
