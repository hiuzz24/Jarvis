package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Set;

/** An input receipt and the observed reaction are distinct. A reaction cannot grant permission. */
public enum WindowTransition {
    EXPECTED, NO_CHANGE, PAGE_CHANGED, FOCUS_LOST, DIALOG, WINDOW_GONE, UNKNOWN;

    public static final String OCCLUDED = "UIA_REF_OCCLUDED";

    private static final Set<String> LOST_FOCUS = Set.of(
            "FOREGROUND_CHANGED", "FOREGROUND_ACTIVATION_FAILED", "APPROVAL_FOCUS_RETURN_FAILED");

    /** Only a same-device observation can set targetState. Ignore the claimed transition, recompute it. */
    public static WindowTransition receipt(JsonNode output) {
        if (output==null || !output.isObject() || InputInterruption.interrupted(output)) return UNKNOWN;
        String status=output.path("status").asText("");
        if ("FOCUS_CHANGED".equals(status) && LOST_FOCUS.contains(output.path("reason").asText("")))
            return FOCUS_LOST;
        if (!Set.of("SENT_UNVERIFIED","VERIFIED").contains(status)) return UNKNOWN;
        return switch (output.path("targetState").asText("")) {
            case "GONE" -> WINDOW_GONE;
            case "OWNED_MODAL" -> DIALOG;
            case "LOST_FOREGROUND" -> FOCUS_LOST;
            default -> {
                JsonNode link=output.path("linkTransition");
                if (link.path("from").isTextual() && link.path("actual").isTextual()
                        && !BrowserLinkPolicy.sameHost(link.path("from").asText(),link.path("actual").asText()))
                    yield PAGE_CHANGED;
                if ("VERIFIED".equals(status) && "true".equals(output.path("effectOccurred").asText())
                        && Set.of("UIA_STATE_CHANGED","APP_STATE_CHANGED").contains(output.path("verification").asText()))
                    yield EXPECTED;
                yield UNKNOWN;
            }
        };
    }

    /** A completed SDK invocation is distinct from a timeout, takeover or lost connection.
     * This only permits observation. A fresh window witness is separately required for any retry. */
    public static boolean settledUnknown(JsonNode out) {
        return out!=null && !InputInterruption.interrupted(out) && "UNKNOWN".equals(out.path("status").asText())
                && "CUA_ACTION_FAILED".equals(out.path("reason").asText())
                && "unknown".equals(out.path("effectOccurred").asText());
    }

    /** A refused operation can retain an observation witness, never an input permit.
     * Both the effect and any component statuses must explicitly exclude delivery. */
    public static boolean refusedBeforeInput(JsonNode out) {
        return out != null && Set.of("STALE_TARGET", "FOCUS_CHANGED", "TARGET_MISMATCH")
                .contains(out.path("status").asText(""))
                && "false".equals(out.path("effectOccurred").textValue())
                && "NONE".equals(out.path("verification").textValue())
                && !out.has("targetState") && !out.has("linkTransition") && !InputInterruption.interrupted(out)
                && (!out.has("typedStatus") || "NOT_SENT".equals(out.path("typedStatus").textValue()))
                && (!out.has("submitStatus") || "NOT_SENT".equals(out.path("submitStatus").textValue()))
                && (!"ENTRY_NOT_SELECTED".equals(out.path("reason").asText()) || unselectedEntry(out));
    }

    /** Strictly pre-dispatch. Never infer a missing hit area from a generic stale or unknown receipt. */
    public static boolean noPointRefusal(JsonNode out) {
        return out!=null && "STALE_TARGET".equals(out.path("status").asText())
                && "UIA_REF_NO_BOUNDS".equals(out.path("reason").asText())
                && "false".equals(out.path("effectOccurred").textValue())
                && "NONE".equals(out.path("verification").textValue())
                && Set.of("click","double_click","right_click","hover","scroll").contains(out.path("action").asText());
    }

    /** A live point hit another HWND before dispatch. It is never permission to click that HWND. */
    public static boolean missedLink(JsonNode out) {
        return out!=null && "UIA_REF_WINDOW_MISMATCH".equals(out.path("reason").textValue())
                && "click".equals(out.path("action").textValue()) && "STALE_TARGET".equals(out.path("status").textValue())
                && "false".equals(out.path("effectOccurred").textValue()) && "NONE".equals(out.path("verification").textValue())
                && !out.has("targetState") && !out.has("linkTransition") && !InputInterruption.interrupted(out);
    }

    /** The editor may have gained focus. Neither typing nor submission ran. */
    public static boolean unselectedEntry(JsonNode out) {
        return out!=null && "ENTRY_NOT_SELECTED".equals(out.path("reason").textValue())
                && "TARGET_MISMATCH".equals(out.path("status").textValue())
                && "type_and_submit".equals(out.path("action").textValue())
                && "NOT_SENT".equals(out.path("typedStatus").textValue())
                && "NOT_SENT".equals(out.path("submitStatus").textValue())
                && "false".equals(out.path("effectOccurred").textValue()) && "NONE".equals(out.path("verification").textValue())
                && !out.has("targetState") && !out.has("linkTransition") && !InputInterruption.interrupted(out);
    }

    /** Only an element click (including a focus click) can prove that occlusion prevented all input. */
    public static boolean occluded(JsonNode out) {
        if (!refusedBeforeInput(out) || !OCCLUDED.equals(out.path("reason").textValue())
                || out.has("errorDetail") || out.has("interruption")) return false;
        return switch (out.path("action").asText("")) {
            case "click","right_click","double_click" -> "STALE_TARGET".equals(out.path("status").textValue())
                    && !out.has("typedStatus") && !out.has("submitStatus");
            case "type","type_and_submit" -> "TARGET_MISMATCH".equals(out.path("status").textValue())
                    && "NOT_SENT".equals(out.path("typedStatus").textValue())
                    && "NOT_SENT".equals(out.path("submitStatus").textValue());
            default -> false;
        };
    }

    /** Typing has occurred. This permits another observation, never a replay or a bare Enter. */
    public static boolean withheldEntry(JsonNode out) {
        if (out==null || !"UNKNOWN".equals(out.path("status").textValue())
                || !"LOCAL_UI".equals(out.path("effectClass").textValue())
                || !"type_and_submit".equals(out.path("action").textValue())
                || !"COMPLETE".equals(out.path("typedStatus").textValue())
                || !"NOT_SENT".equals(out.path("submitStatus").textValue())
                || !"unknown".equals(out.path("effectOccurred").textValue())
                || !"NONE".equals(out.path("verification").textValue())
                || out.has("interruption") || out.has("errorDetail") || out.has("linkTransition")
                || out.has("targetState")) return false;
        String reason=out.path("reason").asText("");
        return switch (out.path("entryDifference").asText("")) {
            case "EMPTY","MISSING_SUFFIX","EXTRA_SUFFIX","DIFFERENT" -> "ENTRY_VALUE_MISMATCH".equals(reason);
            case "FOCUS_LOST" -> "FOCUS_LOST_BEFORE_SUBMIT".equals(reason)
                    || "CONTROL_LOST_FOCUS_BEFORE_SUBMIT".equals(reason)
                    || "EDITABLE_FOCUS_NOT_VERIFIED".equals(reason);
            default -> false;
        };
    }

    public static boolean consistent(JsonNode out) {
        if (out!=null && out.has("entryDifference") && !withheldEntry(out)) return false;
        if (out!=null && OCCLUDED.equals(out.path("reason").textValue()) && !occluded(out)) return false;
        if (!InputInterruption.consistent(out)) return false;
        if (out.has("targetState") && (!out.path("targetState").isTextual()
                || !Set.of("GONE","OWNED_MODAL","LOST_FOREGROUND","TRACKED","UNAVAILABLE").contains(out.path("targetState").asText())
                || !Set.of("VERIFIED","SENT_UNVERIFIED").contains(out.path("status").asText()) || !out.has("transition"))) return false;
        return !out.has("transition") || out.path("transition").isTextual()
                && receipt(out).name().equals(out.path("transition").textValue());
    }

    /** Identifiers change on each observation. Compare only the evidence, never untrusted labels as instructions. */
    public static boolean sameVisibleState(JsonNode a, JsonNode b) {
        for (String k : List.of("app","status","title","pageHostHash","texts","sliders","surfaceRole",
                "truncated","offset","nextOffset","foreground","focus","consequence"))
            if (!a.path(k).equals(b.path(k))) return false;
        var left=a.path("refs");
        var right=b.path("refs");
        if (!left.isArray() || !right.isArray() || left.size()!=right.size()) return false;
        for (int i=0;i<left.size();i++) {
            if (!left.get(i).isObject() || !right.get(i).isObject()
                    || !withoutId(left.get(i)).equals(withoutId(right.get(i)))) return false;
        }
        return true;
    }
    private static JsonNode withoutId(JsonNode node) {
        return ((ObjectNode)node.deepCopy()).without("r");
    }

    /** A late vertical axis can be reconciled only on one focused, named public
     * document. No ordinal, child scrollbar or screen coordinate is an identity. */
    public static JsonNode focusedDocument(JsonNode view,String ref) {
        if (ref==null || ref.isBlank() || !"OK".equals(view.path("status").asText())
                || !"MATCHED".equals(view.path("focus").asText()) || view.has("surfaceRole")
                || !"HTTPS".equals(view.path("webSafety").asText())
                || !LargePayloadProtocol.validSha256(view.path("pageHostHash").asText(""))
                || view.path("truncated").asBoolean(true) || view.path("offset").asInt()!=0) return null;
        JsonNode doc=null;
        for (var row:view.path("refs")) {
            if (!row.path("f").asBoolean()) continue;
            if (doc!=null || !ref.equals(row.path("r").textValue()) || !"document".equals(row.path("k").textValue())
                    || row.path("n").asText("").isBlank() || row.path("n").asText("").contains("[đã ẩn]")) return null;
            doc=row;
        }
        if (doc!=null) for (var p:doc.path("p")) if ("scroll".equals(p.textValue())) return doc;
        return null;
    }

    public static boolean validVerticalWitness(JsonNode after) {
        var proof=after.path("reactionTo");
        if (!"FOREGROUND".equals(proof.path("relation").textValue())) return false;
        var doc=focusedDocument(after,proof.path("scrollRef").textValue());
        if (doc==null) return false;
        var start=proof.path("verticalFrom");
        var now=doc.at("/scroll/verticalPercent");
        return start.isNumber() && start.asDouble()>=0 && start.asDouble()<=100
                && now.isNumber() && now.asDouble()>=0 && now.asDouble()<=100
                && Math.abs(now.asDouble()-start.asDouble())>0.01;
    }
}
