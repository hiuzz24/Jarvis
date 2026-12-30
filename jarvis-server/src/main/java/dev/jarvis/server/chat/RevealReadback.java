package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.RevealTarget;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.Set;

/** Keep motion receipts separate from visual proof of a revealed control. */
final class RevealReadback {
    private RevealReadback() {}

    static boolean hover(LoopStore.Call action) {
        return action != null && ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())
                && "hover".equals(action.arguments().path("action").textValue());
    }

    static boolean observeMiss(LoopStore.Call action, JsonNode result) {
        if (!hover(action) || !"failed".equals(result.path("status").textValue())
                || !result.path("retryable").asBoolean() || !result.path("effectOccurred").isBoolean()
                || result.path("effectOccurred").booleanValue()) return false;
        var data=result.path("data");
        return WindowTransition.refusedBeforeInput(data) && "hover".equals(data.path("action").textValue())
                && data.path("bindingId").equals(action.arguments().path("binding_id"))
                && data.path("snapshotId").equals(action.arguments().path("snapshot_id"))
                && data.path("ref").equals(action.arguments().path("ref"));
    }

    static boolean confirmed(LoopStore.Call step, JsonNode current) {
        var data=step.result().path("data");
        if (!hover(step) || !"SENT_UNVERIFIED".equals(data.path("status").textValue())
                || !"unknown".equals(data.path("effectOccurred").textValue())
                || !"UNVERIFIED".equals(data.path("verification").textValue())
                || !Set.of("HOVER_VIRTUAL_REVEALED","HOVER_WINDOWS_REVEALED").contains(data.path("reason").asText(""))
                || !NativeFeedback.provesWindow(step,current)
                || !"FOREGROUND".equals(current.at("/reactionTo/relation").textValue())) return false;
        var requested=RevealTarget.parse(step.arguments().path("text").textValue());
        if (requested == null) return false;
        if (requested.slider()) {
            for (var slider:current.path("sliders"))
                if (ToolCatalog.validSliderRange(slider) && requested.matches(slider.path("name").textValue())) return true;
        } else {
            for (var ref:current.path("refs"))
                if ("button".equals(ref.path("k").textValue()) && !ref.path("noBounds").asBoolean()
                        && requested.matches(ref.path("n").textValue())) return true;
        }
        return false;
    }

    static boolean afterVirtualMiss(NativeFeedback f, JsonNode next) {
        if (f == null || f.needsRead() || f.after()==null || !hover(f.action())
                || f.transition()!=WindowTransition.NO_CHANGE || !"hover".equals(next.path("action").textValue())
                || !"LOCAL_UI".equals(next.path("effect_class").textValue())
                || !"HOVER_VIRTUAL_STILL_HIDDEN".equals(f.action().result().at("/data/reason").textValue())) return false;
        var wanted=RevealTarget.parse(next.path("text").textValue());
        return wanted!=null && wanted.equals(RevealTarget.parse(f.action().arguments().path("text").textValue()));
    }
}
