package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.util.List;

/** The few memories sent to the planner: newest first, never more than 8 or 1200 bytes. Data, not instructions. */
final class MemoryContext {
    static final int MAX_ITEMS = 8;
    static final int MAX_BYTES = 1200;

    private MemoryContext() {}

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
                break;
            }
        }
        return out;
    }
}
