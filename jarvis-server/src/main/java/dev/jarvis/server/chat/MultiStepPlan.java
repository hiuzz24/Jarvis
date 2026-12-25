package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * G4 experiment, OFF by default: a model may propose a short chain (2..3) of routine
 * window_input_action steps on one observed window. EXECUTE_ONE stays the default contract.
 *
 * Every step still goes through the normal per-step path (fresh observation match, permit,
 * consequence tier, Approval, target lock, Stop fence). This class only decides, mechanically,
 * whether a chain may be accepted and whether the next step still points at the same control
 * after the coordinator observes the window again. Any doubt ends the chain and hands control
 * back to the model with a fresh observation; nothing here ever retries an input.
 *
 * General GUI only: no application name, selector or script appears here.
 */
final class MultiStepPlan {
    static final String FLAG_PROPERTY = "nexa.native.multistep";
    static final String FLAG_ENV = "NEXA_NATIVE_MULTISTEP";
    static final int MAX_STEPS = 3;
    /** Hidden self-check observations use this id prefix; model call ids may not. */
    static final String CHECK_PREFIX = "nxchk_";
    private static final Set<String> CHAIN_ACTIONS = Set.of("click", "double_click", "scroll");
    private static final Set<String> COORDINATE_KEYS = Set.of("x", "y", "x2", "y2");
    private static volatile Boolean testOverride;

    private MultiStepPlan() {}

    static boolean enabled() {
        Boolean forced = testOverride;
        if (forced != null) return forced;
        String p = System.getProperty(FLAG_PROPERTY);
        if (p != null) return "true".equalsIgnoreCase(p.trim());
        String e = System.getenv(FLAG_ENV);
        return e != null && "true".equalsIgnoreCase(e.trim());
    }

    /** Package-private for tests only; null restores the property/env value. */
    static void overrideForTest(Boolean value) { testOverride = value; }

    static boolean isCheckId(String callId) {
        return callId != null && callId.startsWith(CHECK_PREFIX);
    }

    static String checkId(UUID run, String stepId) {
        return CHECK_PREFIX + UUID.nameUUIDFromBytes((run + ":" + stepId).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
    }

    /**
     * Returns null when the batch is an acceptable chain on {@code observed}, otherwise a short
     * reason code. {@code observed} is the data of the latest verified uia_snapshot that every
     * step names by binding_id and snapshot_id.
     */
    static String rejection(List<NativeToolCall> batch, JsonNode observed) {
        if (batch == null || batch.size() < 2) return "CHAIN_TOO_SHORT";
        if (batch.size() > MAX_STEPS) return "CHAIN_TOO_LONG";
        if (observed == null || !"OK".equals(observed.path("status").asText())) return "CHAIN_NEEDS_OK_SNAPSHOT";
        if (observed.path("app").asText("").isBlank()) return "CHAIN_NEEDS_APP";
        if (hasConsequence(observed)) return "CHAIN_WINDOW_CONSEQUENCE";
        String bid = observed.path("bindingId").asText("");
        String sid = observed.path("snapshotId").asText("");
        for (var c : batch) {
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(c.name())) return "CHAIN_NON_INPUT_STEP";
            if (isCheckId(c.id())) return "CHAIN_RESERVED_ID";
            var a = c.arguments();
            if (!CHAIN_ACTIONS.contains(a.path("action").asText())) return "CHAIN_ACTION_NOT_ROUTINE";
            if (!"LOCAL_UI".equals(a.path("effect_class").asText())) return "CHAIN_EFFECT_NOT_LOCAL_UI";
            if (a.has("input_policy") && !"ROUTINE".equals(a.path("input_policy").asText())) return "CHAIN_POLICY_NOT_ROUTINE";
            if (a.has("consequence") && !"NONE".equals(a.path("consequence").asText())) return "CHAIN_STEP_CONSEQUENCE";
            for (String k : COORDINATE_KEYS) if (a.has(k)) return "CHAIN_COORDINATES";
            if (a.has("permit_id") || a.has("execution_mode")) return "CHAIN_SERVER_FIELD";
            if (!bid.equals(a.path("binding_id").asText()) || !sid.equals(a.path("snapshot_id").asText())) return "CHAIN_MIXED_OBSERVATION";
            var ref = uniqueRef(observed, a.path("ref").asText());
            if (ref == null) return "CHAIN_REF_NOT_UNIQUE";
            if (hasConsequence(ref)) return "CHAIN_REF_CONSEQUENCE";
            if (WindowInputSafety.classify(observed, a) != WindowInputSafety.Tier.ROUTINE) return "CHAIN_STEP_NOT_ROUTINE";
        }
        return null;
    }

    record Remap(String ref, String reason) {
        boolean ok() { return ref != null; }
    }

    /**
     * After the previous step, the coordinator observed the same window again. The next step may
     * continue only if the window still has the same app and title and exactly one control with
     * the same kind and name as the step's original ref, with no consequence.
     */
    static Remap remap(JsonNode original, JsonNode fresh, String originalRef) {
        if (fresh == null || !"OK".equals(fresh.path("status").asText())) return new Remap(null, "CHECK_SNAPSHOT_NOT_OK");
        if (!original.path("app").asText().equals(fresh.path("app").asText())) return new Remap(null, "CHECK_APP_CHANGED");
        if (!original.path("title").asText().equals(fresh.path("title").asText())) return new Remap(null, "CHECK_TITLE_CHANGED");
        if (hasConsequence(fresh)) return new Remap(null, "CHECK_WINDOW_CONSEQUENCE");
        var before = uniqueRef(original, originalRef);
        if (before == null) return new Remap(null, "CHECK_ORIGINAL_REF_LOST");
        String kind = before.path("k").asText();
        String name = before.path("n").asText();
        JsonNode match = null;
        int count = 0;
        for (var r : fresh.path("refs")) {
            if (kind.equals(r.path("k").asText()) && name.equals(r.path("n").asText())) {
                match = r;
                count++;
            }
        }
        if (count == 0) return new Remap(null, fresh.path("truncated").asBoolean(false) ? "CHECK_REF_MAYBE_TRUNCATED" : "CHECK_REF_GONE");
        if (count > 1) return new Remap(null, "CHECK_REF_AMBIGUOUS");
        if (hasConsequence(match)) return new Remap(null, "CHECK_REF_CONSEQUENCE");
        return new Remap(match.path("r").asText(), null);
    }

    /** The step's own arguments, pointed at the fresh observation. Nothing else changes. */
    static ObjectNode rebound(JsonNode stepArguments, JsonNode fresh, String ref) {
        var copy = (ObjectNode) stepArguments.deepCopy();
        copy.put("binding_id", fresh.path("bindingId").asText());
        copy.put("snapshot_id", fresh.path("snapshotId").asText());
        copy.put("ref", ref);
        return copy;
    }

    private static boolean hasConsequence(JsonNode node) {
        String c = node.path("consequence").asText("");
        return !c.isEmpty() && !"NONE".equals(c);
    }

    /** The ref with this id, only if its (kind, non-empty name) pair is unique in the snapshot. */
    private static JsonNode uniqueRef(JsonNode snapshot, String refId) {
        JsonNode found = null;
        for (var r : snapshot.path("refs")) if (refId.equals(r.path("r").asText())) found = r;
        if (found == null) return null;
        String kind = found.path("k").asText("");
        String name = found.path("n").asText("");
        if (kind.isBlank() || name.isBlank()) return null;
        int same = 0;
        for (var r : snapshot.path("refs")) {
            if (kind.equals(r.path("k").asText()) && name.equals(r.path("n").asText())) same++;
        }
        return same == 1 ? found : null;
    }
}
