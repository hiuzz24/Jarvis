package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Server-only evidence. A goal can narrow the success condition, never grant a capability. */
final class NativeGoal {
    private static final Set<String> INITIAL = Set.of(
            "uia_snapshot", "window_vision_read", "open_application", "browser_open_in");
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]{0,9})(?:[.][0-9]{1,5})?");
    static final String FIELD = "goal_check";

    static boolean accepts(String tool) { return INITIAL.contains(tool); }

    static boolean valid(String value) {
        if (value==null || value.length()>140 || !value.equals(value.strip())
                || value.codePoints().anyMatch(Character::isISOControl) || ChatText.containsCredential(value)) return false;
        if ("open".equals(value)) return true;
        int at=value.indexOf(':');
        if (at<1 || value.substring(at+1).isBlank()) return false;
        String expected=value.substring(at+1);
        if (!expected.equals(expected.strip())) return false;
        return switch(value.substring(0,at)) {
            case "text","title" -> true;
            case "range" -> {
                int index=expected.lastIndexOf('=');
                yield index>0 && index<=60 && !expected.substring(0,index).isBlank()
                        && NUMBER.matcher(expected.substring(index+1)).matches();
            }
            default -> false;
        };
    }

    /** Only the original provider message stores the declaration. The tool never receives it. */
    static JsonNode toolArgs(String tool,JsonNode args) {
        if (!accepts(tool) || args==null || !args.isObject() || !args.has(FIELD)) return args;
        return ((ObjectNode)args.deepCopy()).without(FIELD);
    }

    static boolean reached(String declaration,List<LoopStore.Call> calls,int lastEffect,int lastRead) {
        if (!valid(declaration) || "open".equals(declaration) || lastEffect<0 || lastRead<=lastEffect
                || lastRead!=calls.size()-1 || NativeNavigationCycle.readOnly(calls)) return false;
        var effect=calls.get(lastEffect);
        var look=calls.get(lastRead);
        if (!"FINAL".equals(effect.state()) || effect.request()==null || effect.result()==null
                || !("SENT_UNVERIFIED".equals(effect.result().path("code").asText())
                || "verified".equals(effect.result().path("status").asText()) && effect.result().path("effectOccurred").asBoolean())
                || !"uia_snapshot".equals(look.code()) || look.request()==null || !"FINAL".equals(look.state())
                || look.ordinal()<=effect.ordinal() || look.result()==null
                || !"verified".equals(look.result().path("status").asText())
                || !"AGENT_READBACK".equals(look.result().path("code").asText())) return false;
        var current=look.result().path("data");
        if (!"OK".equals(current.path("status").asText()) || current.path("app").asText("").isBlank()
                || !current.path("bindingId").asText().matches("win_[0-9a-f]{16}")
                || !current.path("snapshotId").asText().matches("uia_[0-9a-f]{16}")
                || !matches(declaration,current)) return false;
        String selector=LoopCoordinator.actedOn(effect,calls);
        if (selector==null || selector.isBlank() || !selector.equalsIgnoreCase(look.arguments().path("app").asText())) return false;
        if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(effect.code())) {
            return ("browser_open_in".equals(effect.code()) || "open_application".equals(effect.code()))
                    && look.id().startsWith(LoopCoordinator.LOOK_PREFIX);
        }
        // A matching app name and text in a *different* window are not goal evidence.
        var receipt=effect.result().path("data");
        if (receipt.has("targetState") || current.has("reactionTo")) {
            var proof=current.path("reactionTo");
            if (!WindowTransition.consistent(receipt)
                    || !Set.of("FOREGROUND","BACKGROUND").contains(proof.path("relation").asText())
                    || !proof.path("snapshotId").equals(effect.arguments().path("snapshot_id"))
                    || !receipt.path("snapshotId").equals(effect.arguments().path("snapshot_id"))
                    || !receipt.path("bindingId").equals(effect.arguments().path("binding_id"))
                    || !receipt.path("ref").equals(effect.arguments().path("ref"))
                    || !receipt.path("action").equals(effect.arguments().path("action"))
                    || Set.of("GONE","OWNED_MODAL").contains(receipt.path("targetState").asText())) return false;
        }
        for (int i=lastEffect-1;i>=0;i--) {
            var before=calls.get(i);
            if (before.result()==null || before.request()==null || !"FINAL".equals(before.state())
                    || !Set.of("uia_snapshot","window_vision_read").contains(before.code())
                    || !"verified".equals(before.result().path("status").asText())
                    || !"AGENT_READBACK".equals(before.result().path("code").asText())) continue;
            var data=before.result().path("data");
            if (data.path("bindingId").asText("-").equals(effect.arguments().path("binding_id").asText())
                    && data.path("snapshotId").asText("-").equals(effect.arguments().path("snapshot_id").asText())) {
                return ("uia_snapshot".equals(before.code()) && "OK".equals(data.path("status").asText())
                        || before.equals(LoopCoordinator.boundImage(effect,calls)))
                        && data.path("app").asText().equalsIgnoreCase(current.path("app").asText())
                        && !data.path("snapshotId").equals(current.path("snapshotId"))
                        && !matches(declaration,data);
            }
        }
        return false;
    }

    private static boolean matches(String declaration,JsonNode view) {
        String value=declaration.substring(declaration.indexOf(':')+1);
        if (declaration.startsWith("title:")) return value.equals(view.path("title").textValue());
        if (declaration.startsWith("text:")) {
            for (var line:view.path("texts")) if (value.equals(line.textValue())) return true;
            return false;
        }
        if (!declaration.startsWith("range:")) return false;
        int at=value.lastIndexOf('=');
        var target=new BigDecimal(value.substring(at+1));
        int count=0;
        for (var slider:view.path("sliders")) if (value.substring(0,at).equals(slider.path("name").textValue())) {
            if (!ToolCatalog.validSliderRange(slider)
                    || slider.path("value").decimalValue().compareTo(target)!=0) return false;
            count++;
        }
        return count==1;
    }
    private NativeGoal() {}
}
