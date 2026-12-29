package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** A typed value whose Enter the Agent explicitly withheld. No authority, replay or retry token. */
final class EntryCorrection {
    private EntryCorrection() {}

    private static JsonNode field(JsonNode view,JsonNode args) {
        if (view==null || !view.path("bindingId").equals(args.path("binding_id"))
                || !view.path("snapshotId").equals(args.path("snapshot_id"))) return null;
        JsonNode found=null;
        for (var row:view.path("refs")) if (row.path("r").equals(args.path("ref"))) {
            if (found!=null) return null;
            found=row;
        }
        return found!=null && Set.of("edit","combo","document").contains(found.path("k").asText()) ? found : null;
    }

    private static boolean ordinary(JsonNode view, JsonNode args) {
        return NativeFeedback.noPixelCoordinates(args)
                && !args.hasNonNull("link_kind") && !args.hasNonNull("chain_from") && !args.hasNonNull("retry_of")
                && "LOCAL_UI".equals(args.path("effect_class").textValue())
                && WindowInputSafety.classify(view,args)==WindowInputSafety.Tier.ROUTINE;
    }

    static boolean mark(JsonNode view,JsonNode dispatched,ObjectNode envelope) {
        var out=envelope.path("data");
        if (!WindowTransition.withheldEntry(out) || !ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out)
                || !"unknown".equals(envelope.path("status").textValue()) || !"UNKNOWN".equals(envelope.path("code").textValue())
                || !"DRIVE".equals(dispatched.path("execution_mode").textValue())
                || !"ROUTINE".equals(dispatched.path("input_policy").textValue())
                || !out.path("action").equals(dispatched.path("action"))
                || !out.path("ref").equals(dispatched.path("ref"))
                || !out.path("bindingId").equals(dispatched.path("binding_id"))
                || !out.path("snapshotId").equals(dispatched.path("snapshot_id"))
                || !ordinary(view,dispatched)) return false;
        var origin=field(view,dispatched);
        if (origin==null) return false;
        boolean spent=origin.hasNonNull("repairOf");
        envelope.put("entryWithheld",true).put("goalVerified",false).put("entryCorrectionsLeft",spent?0:1)
                .put("nextObservation","uia_snapshot").put("nextStep",spent
                        ? "Enter was NOT sent. No more corrections for this field. Observe and choose another permitted method."
                        : "Enter was NOT sent. Observe the same window. For one correction use the fresh repairOf field, Ctrl+A if needed, observe, then type_and_submit. No bare Enter.");
        return true;
    }

    static boolean withheld(LoopStore.Call action) {
        return action!=null && action.request()!=null && "FINAL".equals(action.state()) && action.result()!=null
                && ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())
                && action.result().path("entryWithheld").asBoolean() && !action.result().path("stop").asBoolean()
                && WindowTransition.withheldEntry(action.result().path("data")) && NativeFeedback.matchesReceipt(action);
    }

    // A ref annotated by the Agent ties the new UIA identity to the original field in this run.
    // This is only a candidate. Schema, URL authority, consequences, live focus and a new permit still apply.
    static RoutineRecovery.Decision decision(List<LoopStore.Call> history, NativeFeedback feedback,JsonNode next) {
        String action=next.path("action").asText(),text=next.path("text").asText();
        boolean select="hotkey".equals(action) && KeyboardChord.isSelectAll(text);
        boolean submitting="type_and_submit".equals(action);
        if (!select && !submitting && !"type".equals(action) && !PublicNavigation.enter(action,text)) return null;
        if (history.stream().noneMatch(EntryCorrection::withheld)) return null;
        LoopStore.Call read=null;
        for (var c:history.reversed()) {
            if ("uia_snapshot".equals(c.code()) && "FINAL".equals(c.state())) {read=c;break;}
        }
        if (read==null || !NativeFeedback.verifiedRead(read) || !NativeFeedback.freshId(history,read))
            return RoutineRecovery.BLOCK;
        var view=read.result().path("data");
        var editor=field(view,next);
        // A click/selection must not launder a lost editor binding into an unrestricted next write.
        // A successful correction, on the other hand, settles that particular pending repair.
        if (feedback!=null && feedback.action()!=null && feedback.before()!=null) {
            var last=feedback.action().arguments();
            var previous=field(feedback.before().result().path("data"),last);
            if (previous!=null && previous.hasNonNull("repairOf") && !withheld(feedback.action())
                    && (feedback.selectionOnly() || "click".equals(last.path("action").textValue())
                    || "hotkey".equals(last.path("action").textValue())
                        && KeyboardChord.isSelectAll(last.path("text").asText()))
                    && (editor==null || !previous.path("repairOf").equals(editor.path("repairOf"))))
                return RoutineRecovery.BLOCK;
        }
        if (editor==null || !editor.hasNonNull("repairOf")) {
            if (feedback!=null && withheld(feedback.action())) return RoutineRecovery.BLOCK;
            return null;
        }
        if ((!select && !submitting) || !editor.path("repairSpent").isBoolean() || editor.path("repairSpent").asBoolean()
                || !ordinary(view,next) || feedback==null || !Objects.equals(feedback.after(),read)
                || !NativeFeedback.provesWindow(feedback.action(),view)
                || !"FOREGROUND".equals(view.at("/reactionTo/relation").textValue())
                || "OTHER_PROCESS".equals(view.path("focus").textValue())
                || select && (!editor.path("f").asBoolean() || feedback.mayRepeatLast(next))
                || feedback.selectionOnly() && (!select || !next.path("ref").equals(view.at("/reactionTo/editorRef")))
                || feedback.needsRead() && !feedback.mayMoveOn()) return RoutineRecovery.BLOCK;

        String origin=editor.path("repairOf").asText();
        LoopStore.Call initial=null;
        for (var c:history) {
            if (c.ordinal()>=read.ordinal() || !ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code())) continue;
            if (origin.equals(c.arguments().path("snapshot_id").textValue()) && withheld(c)) {
                if (initial!=null) return RoutineRecovery.BLOCK;
                initial=c;
            } else if (initial!=null && c.request()!=null && "type_and_submit".equals(c.arguments().path("action").textValue())) {
                var target=field(OwnerWebLaunch.boundWindow(c,history),c.arguments());
                if (target!=null && origin.equals(target.path("repairOf").textValue())
                        && (c.result()==null || !WindowTransition.unselectedEntry(c.result().path("data"))
                            && !WindowTransition.occluded(c.result().path("data")))) return RoutineRecovery.BLOCK;
            }
        }
        if (initial==null || initial.result().path("entryCorrectionsLeft").asInt()!=1
                || !Objects.equals(initial.target(),read.target())) return RoutineRecovery.BLOCK;
        var before=OwnerWebLaunch.boundWindow(initial,history);
        var original=field(before,initial.arguments());
        if (original==null || !original.path("k").equals(editor.path("k"))
                || !before.path("app").equals(view.path("app"))
                || !before.path("pageHostHash").equals(view.path("pageHostHash"))
                || !ordinary(before,initial.arguments())) return RoutineRecovery.BLOCK;
        return RoutineRecovery.NORMAL;
    }
}
