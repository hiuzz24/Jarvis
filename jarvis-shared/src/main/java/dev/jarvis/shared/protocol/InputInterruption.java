package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/**
 * Bounded local emission evidence. Acceptance belongs to tool.accepted and verification
 * requires a later observation. Counts are Unicode code points, never editor offsets.
 * Neither a count nor an up event grants replay authority.
 */
public final class InputInterruption {
    public enum Edge { YES, NO, UNKNOWN }
    private InputInterruption() {}

    public static ObjectNode text(int sent, boolean exact) {
        if (sent < 0 || sent > 262144) throw new IllegalArgumentException("Invalid emitted length");
        return JsonNodeFactory.instance.objectNode().put("charactersSent",sent).put("exact",exact);
    }
    public static ObjectNode drag(Edge down, Edge up) {
        if (down == Edge.NO && up != Edge.NO) throw new IllegalArgumentException("Unpaired release");
        return JsonNodeFactory.instance.objectNode().put("buttonPressed",down.name()).put("buttonReleased",up.name());
    }

    private static boolean edge(JsonNode value) {
        return value.isTextual() && Set.of("YES","NO","UNKNOWN").contains(value.textValue());
    }
    public static boolean valid(JsonNode progress) {
        if (progress==null || !progress.isObject() || progress.size()!=2) return false;
        JsonNode count=progress.path("charactersSent");
        if (count.isInt()) return count.intValue()>=0 && count.intValue()<=262144 && progress.path("exact").isBoolean();
        var down=progress.path("buttonPressed");
        var up=progress.path("buttonReleased");
        return edge(down) && edge(up) && (!"NO".equals(down.textValue()) || "NO".equals(up.textValue()));
    }

    public static boolean matches(JsonNode progress, String action, String requested) {
        if (!valid(progress)) return false;
        if (progress.has("buttonPressed")) return "drag".equals(action);
        return ("type".equals(action) || "type_and_submit".equals(action)) && requested!=null
                && progress.path("charactersSent").intValue()<=characters(requested);
    }

    /** CRLF is a single typed line break. UIA readback offsets remain UTF-16 indices. */
    public static int characters(String text) {
        String normalized=text.replace("\r\n","\n");
        return normalized.codePointCount(0,normalized.length());
    }

    public static boolean bound(JsonNode output, String action, String requested) {
        if (!matches(output.get("interruption"),action,requested)) return false;
        if ("drag".equals(action)) return true;
        var progress=output.get("interruption");
        int sent=progress.path("charactersSent").intValue();
        return switch (output.path("typedStatus").asText("")) {
            case "COMPLETE" -> sent==characters(requested);
            case "PARTIAL" -> sent<characters(requested) || !progress.path("exact").asBoolean();
            default -> true;
        };
    }

    public static boolean interrupted(JsonNode out) {
        return out!=null && (out.has("interruption") || "PARTIAL".equals(out.path("typedStatus").asText()));
    }

    static boolean consistent(JsonNode out) {
        if (!interrupted(out)) return true;
        if (!"UNKNOWN".equals(out.path("status").textValue())
                || !"unknown".equals(out.path("effectOccurred").textValue())
                || !"NONE".equals(out.path("verification").textValue())
                || out.has("errorDetail") || out.has("linkTransition") || out.has("targetState")) return false;
        String action=out.path("action").asText("");
        if ("drag".equals(action)) {
            return !out.has("typedStatus") && !out.has("submitStatus")
                    && matches(out.get("interruption"),action,"");
        }
        if (!Set.of("type","type_and_submit").contains(action)) return false;
        String typed=out.path("typedStatus").asText("");
        if (out.has("submitStatus") && (!"type_and_submit".equals(action)
                || !"COMPLETE".equals(typed) && !"NOT_SENT".equals(out.path("submitStatus").textValue()))) return false;
        if (!out.has("interruption")) return "PARTIAL".equals(typed); // older Agent
        var progress=out.get("interruption");
        if (!valid(progress) || !progress.has("charactersSent")) return false;
        int count=progress.get("charactersSent").intValue();
        boolean exact=progress.get("exact").booleanValue();
        return switch(typed) {
            case "NOT_SENT" -> count==0 && exact;
            case "PARTIAL" -> count>0;
            case "COMPLETE" -> count>0 && exact;
            default -> !out.has("typedStatus") && count==0 && !exact;
        };
    }
}
