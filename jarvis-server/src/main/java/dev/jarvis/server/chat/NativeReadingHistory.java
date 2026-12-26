package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.io.IOException;
import java.util.*;

/** Compact, untrusted readings from this run only. Never a source of current targets or capability. */
final class NativeReadingHistory {
    private NativeReadingHistory() {}

    private record Source(String app, String title, String hostHash) {}
    private record Reading(int position, List<NativeMessage> pair, int bytes) {}

    static List<NativeMessage> select(List<NativeMessage> all, int user, int lastGroup,
                                      List<LoopStore.Call> calls, int slots, int bytes, ObjectMapper json) {
        if (slots < 2 || bytes <= 0 || lastGroup <= user + 1) return List.of();
        Map<String,LoopStore.Call> verified = new HashMap<>();
        for (var c : calls) {
            var r = c.result();
            if ("uia_snapshot".equals(c.code()) && "FINAL".equals(c.state()) && r != null
                    && "verified".equals(r.path("status").asText()) && "OK".equals(r.at("/data/status").asText())
                    && r.at("/data/texts").isArray()) verified.put(c.id(), c);
        }
        if (verified.isEmpty()) return List.of();

        // Keep only complete, standalone observation pairs with the exact result that was already in model history.
        // Newest first per source. Share space across sources even if one of them was scrolled many times.
        var sources = new LinkedHashMap<Source,Deque<Reading>>();
        var seen = new HashMap<Source,Set<String>>();
        for (int i = lastGroup - 2; i > user; i--) {
            var assistant = all.get(i);
            var tool = all.get(i + 1);
            if (!"assistant".equals(assistant.role()) || assistant.toolCalls().size() != 1
                    || !"tool".equals(tool.role()) || tool.content() == null) continue;
            var call = assistant.toolCalls().getFirst();
            if (!"uia_snapshot".equals(call.name()) || !call.id().equals(tool.toolCallId())) continue;
            var entry = verified.remove(call.id());
            if (entry == null || !entry.arguments().equals(call.arguments())) continue;
            try {
                if (!entry.result().equals(json.readTree(tool.content()))) continue;
            } catch (IOException invalid) { continue; }
            JsonNode data = entry.result().path("data");
            if (!ToolCatalog.validOutput("uia_snapshot", data)) continue;
            var key = new Source(data.path("app").asText(), data.path("title").asText(), data.path("pageHostHash").asText(""));
            var historical = json.createObjectNode().put("historicalObservation", true)
                    .put("ordinal", entry.ordinal()).put("title", key.title());
            var snippets = historical.putArray("texts");
            var known = seen.computeIfAbsent(key, ignored -> new HashSet<>());
            for (var row : data.path("texts")) if (known.add(row.textValue())) snippets.add(row.textValue());
            if (snippets.isEmpty()) continue;
            var pair = List.of(new NativeMessage("assistant", null, List.of(call), null),
                    NativeMessage.tool(call.id(), historical.toString()));
            int size = ChatText.bytes(NativeRunContext.write(json, pair));
            sources.computeIfAbsent(key, ignored -> new ArrayDeque<>()).add(new Reading(i, pair, size));
        }

        var selected = new TreeMap<Integer,List<NativeMessage>>();
        while (!sources.isEmpty() && slots >= 2 && bytes > 0) {
            for (var it = sources.values().iterator(); it.hasNext() && slots >= 2;) {
                var queue = it.next();
                var reading = queue.removeFirst();
                if (queue.isEmpty()) it.remove();
                if (reading.bytes() > bytes) continue;
                selected.put(reading.position(), reading.pair());
                bytes -= reading.bytes();
                slots -= 2;
            }
        }
        return selected.values().stream().flatMap(List::stream).toList();
    }
}
