package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.KeyboardChord;
import java.util.*;

/** Advisory only. Refreshed observations have new IDs even when the same path has been traversed. */
record NativeNavigationCycle(Kind kind, int firstOrdinal, int repeatOrdinal, int period, List<String> recentInputs) {
    NativeNavigationCycle {
        recentInputs = List.copyOf(recentInputs);
    }
    enum Kind { OBSERVED_VIEWS, INPUT_SEQUENCE }
    private record Visit(String title, String host) {}
    private record Step(String action, String argument, int scrollDirection) {
        // This is the only projection of a step into fresh runtime facts. No argument strings,
        // coordinates, titles or control labels are copied, even for a keyboard shortcut.
        String category() {
            return switch (action) {
                case "hotkey" -> "ctrl+c".equals(argument) ? "copy_shortcut" : "hotkey";
                case "click", "double_click", "type", "type_and_submit", "scroll" -> action;
                default -> throw new IllegalStateException("Unclassified navigation action");
            };
        }

        @Override public String toString() { return "Step[redacted]"; }
    }

    static NativeNavigationCycle detect(List<LoopStore.Call> calls) {
        var visits = new ArrayList<Visit>();
        var visitIds = new ArrayList<Integer>();
        var actions = new ArrayList<Step>();
        var actionIds = new ArrayList<Integer>();
        String app = "";
        boolean moved = false;
        Visit currentView = null;
        int sameViewStart = 0;
        for (var c : calls) {
            var result = c.result();
            if (!"FINAL".equals(c.state()) || result == null) return null;
            var data = result.path("data");
            if ("window_vision_read".equals(c.code()) && "verified".equals(result.path("status").asText())) continue;
            if ("uia_snapshot".equals(c.code()) && "verified".equals(result.path("status").asText())
                    && "OK".equals(data.path("status").asText()) && !data.path("app").asText("").isBlank()) {
                String observed = data.path("app").asText();
                if (!observed.equals(app)) {
                    visits.clear(); visitIds.clear(); actions.clear(); actionIds.clear();
                    app = observed;
                    moved = false;
                }
                var place = new Visit(data.path("title").asText("").strip(), data.path("pageHostHash").asText(""));
                if (!place.equals(currentView)) {
                    currentView = place;
                    sameViewStart = actions.size();
                }
                if (!place.title().isEmpty() && (visits.isEmpty() || moved && !place.equals(visits.getLast()))) {
                    visits.add(place);
                    visitIds.add(c.ordinal());
                    moved = false;
                }
                continue;
            }
            if (ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code()) && !app.isEmpty()) {
                var step = issued(c.arguments(), result, data);
                // A draft is not a navigation step. Keep only a complete-field replacement pair.
                if (step != null && "type".equals(step.action()) &&
                        (actions.isEmpty() || !selectAll(actions.getLast()))) step = null;
                if (step != null) {
                    actions.add(step);
                    actionIds.add(c.ordinal());
                    moved = true;
                    continue;
                }
            }
            // A refusal, private surface, interrupted operation or unrelated tool breaks the pattern.
            app = "";
            currentView = null;
            visits.clear(); visitIds.clear(); actions.clear(); actionIds.clear();
            moved = false;
        }
        int n = visits.size();
        for (int width = 2; width * 2 <= n; width++) {
            if (repeats(visits, width))
                return hint(Kind.OBSERVED_VIEWS, visitIds, width, actions);
        }
        n = actions.size();
        for (int width = 2; width * 2 <= n; width++) {
            if (!repeats(actions, width)) continue;
            var last = actions.subList(n-width,n);
            if (width == 2 && sameViewStart <= n - 4 && currentView != null && !currentView.title().isEmpty()
                    && selectAll(last.getFirst()) && "type".equals(last.getLast().action()))
                return hint(Kind.INPUT_SEQUENCE, actionIds, width, actions);
            if (last.stream().anyMatch(step -> "type_and_submit".equals(step.action()))
                    && last.stream().anyMatch(step -> "click".equals(step.action()) || "double_click".equals(step.action())))
                return hint(Kind.INPUT_SEQUENCE, actionIds, width, actions);
        }
        return null;
    }

    private static NativeNavigationCycle hint(Kind kind, List<Integer> ids, int period, List<Step> actions) {
        // Ordinals identify the repeat in receipts, but may not be visible in model history.
        int n = ids.size();
        var trail = actions.subList(Math.max(0, actions.size() - 8), actions.size()).stream()
                .map(Step::category).toList();
        return new NativeNavigationCycle(kind, ids.get(n - 2 * period), ids.get(n - period), period, trail);
    }

    private static boolean repeats(List<?> items, int width) {
        int end = items.size();
        return items.subList(end - 2 * width, end - width).equals(items.subList(end - width, end));
    }

    private static boolean selectAll(Step step) {
        return "hotkey".equals(step.action()) && KeyboardChord.isSelectAll(step.argument());
    }

    private static Step issued(JsonNode args, JsonNode result, JsonNode data) {
        if (args == null || result.path("stop").asBoolean(false) || result.path("effectOccurred").isBoolean()
                && !result.path("effectOccurred").asBoolean()) return null;
        String status = result.path("status").asText();
        String receipt = data.path("status").asText();
        if (!(("verified".equals(status) && "VERIFIED".equals(receipt))
                || ("unknown".equals(status) && "SENT_UNVERIFIED".equals(receipt)))) return null;
        String action = args.path("action").asText();
        String text = args.path("text").asText("");
        return switch (action) {
            case "type" -> !text.isBlank() && (!data.has("typedStatus") || "COMPLETE".equals(data.path("typedStatus").asText()))
                    ? new Step(action,text,0) : null;
            case "type_and_submit" -> !text.isBlank() && "COMPLETE".equals(data.path("typedStatus").asText())
                    && "SENT".equals(data.path("submitStatus").asText()) ? new Step(action,text,0) : null;
            case "hotkey" -> new Step(action,text.toLowerCase(Locale.ROOT),0);
            case "click", "double_click" -> new Step(action,"",0);
            case "scroll" -> new Step(action,text,Integer.signum(args.path("steps").asInt()));
            default -> null;
        };
    }
}
