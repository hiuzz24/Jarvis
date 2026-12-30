package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** A physical scroll changes the meaning of old image coordinates, not who owns
 * the task. UIA actions already resolve their control against the current view. */
final class PointerViews {
    private static final Set<String> PRECISE = Set.of("click","double_click","right_click","drag","hover");
    private record View(String binding, String snapshot) {}
    private final Map<View,Long> frames = new LinkedHashMap<>();
    private final EmergencyStopArbiter guard;

    PointerViews(EmergencyStopArbiter guard) { this.guard = guard; }

    synchronized void capture(JsonNode output, long started) {
        if (output == null || !"CAPTURED".equals(output.path("status").textValue())) return;
        String binding = output.path("bindingId").textValue(), snapshot = output.path("snapshotId").textValue();
        if (binding == null || snapshot == null) return;
        frames.put(new View(binding,snapshot),started);
        if (frames.size() > 32) frames.remove(frames.keySet().iterator().next());
    }

    private static boolean usesPixels(Map<String,String> args) {
        return args.containsKey("x") && args.containsKey("y") && PRECISE.contains(args.get("action"));
    }

    synchronized boolean current(Map<String,String> args) {
        if (!usesPixels(args)) return true;
        long now = guard.scrollEpoch();
        return now == 0 || frames.getOrDefault(new View(args.get("binding_id"),args.get("snapshot_id")),-1L) == now;
    }

    BooleanSupplier untilDispatch(Map<String,String> args, BooleanSupplier permit) {
        return usesPixels(args) ? () -> permit.getAsBoolean() && current(args) : permit;
    }

    static JsonNode stale(Map<String,String> args) {
        return WindowsTools.JSON.objectNode().put("bindingId",args.get("binding_id"))
                .put("snapshotId",args.get("snapshot_id")).put("ref",args.get("ref"))
                .put("action",args.get("action")).put("effectClass",args.get("effect_class"))
                .put("status","STALE_TARGET").put("reason","VIEW_SCROLLED_REOBSERVE")
                .put("verification","NONE").put("effectOccurred","false");
    }
}
