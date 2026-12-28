package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.InputInterruption;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static dev.jarvis.server.chat.RoutineRecovery.BLOCK;
import static dev.jarvis.server.chat.RoutineRecovery.Verdict;

/**
 * Fence a previously interrupted step across a user-initiated turn. It can only narrow
 * the ordinary policy. It never creates a run, a binding, text or a permit.
 */
record InterruptedRecovery(LoopStore.Call input, JsonNode before, int attempts) {
    private static final Set<String> EDIT=Set.of("type","type_and_submit");

    static InterruptedRecovery from(LoopStore.Run next, LoopStore loops, ChatStore chats) {
        UUID id=previous(next);
        if (id==null) return null;
        var current=chats.find(next.id()).orElse(null);
        if (current==null) return null;
        InterruptedRecovery fence=null;
        var visited=new java.util.HashSet<UUID>();
        while (id!=null && visited.add(id)) {
            var prior=loops.find(id).orElse(null);
            if (prior==null || !next.owner().equals(prior.owner()) || !java.util.Objects.equals(next.device(),prior.device())
                    || !TaskCarryover.sameScope(chats.find(id).orElse(null),current)) break;
            var calls=loops.calls(id);
            var last=lastInterrupted(calls);
            if (last==null) {
                // A clarification or a handoff while waiting for the old worker has
                // no input of its own. It must not erase an unresolved effect.
                if (calls.stream().anyMatch(InterruptedRecovery::dispatched)) break;
            } else {
                if (fence==null) fence=new InterruptedRecovery(last,LoopCoordinator.boundObservation(calls,last),1);
                else if (last.arguments().path("action").equals(fence.input().arguments().path("action")))
                    fence=new InterruptedRecovery(fence.input(),fence.before(),fence.attempts()+1);
                else break;
                if (fence.attempts()>RoutineRecovery.MAX_RETRIES) break;
            }
            id=previous(prior);
        }
        return fence;
    }

    private static UUID previous(LoopStore.Run r) {
        return r.supersededId()!=null ? r.supersededId() : r.resumedFromId();
    }
    private static boolean dispatched(LoopStore.Call c) {
        return ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code()) && c.request()!=null && "FINAL".equals(c.state())
                && c.result()!=null && (!c.result().path("effectOccurred").isBoolean()
                || c.result().path("effectOccurred").booleanValue());
    }

    static LoopStore.Call lastInterrupted(List<LoopStore.Call> calls) {
        for (var c:calls.reversed()) {
            if (!dispatched(c)) continue;
            var result=c.result();
            var data=result.path("data");
            if (InputInterruption.interrupted(data) || "unknown".equals(result.path("effectOccurred").asText())
                    && (!result.hasNonNull("data") || "waiting_user".equals(result.path("status").asText())
                    || "UNKNOWN".equals(data.path("status").asText()))) return c;
            return null;
        }
        return null;
    }

    boolean hasRead(List<LoopStore.Call> history) {
        return history.stream().anyMatch(read->NativeFeedback.verifiedRead(read)
                && NativeFeedback.freshId(history,read) && newer(read.result().path("data")));
    }

    private boolean newer(JsonNode view) {
        return !input.arguments().path("snapshot_id").equals(view.path("snapshotId"))
                && !input.arguments().path("binding_id").equals(view.path("bindingId"));
    }

    static RoutineRecovery.Decision decision(InterruptedRecovery fence,List<LoopStore.Call> history,JsonNode args) {
        var normal=RoutineRecovery.decision(history,args);
        if (fence==null || normal.verdict()==Verdict.BLOCK) return normal;
        return fence.restrict(history,args,normal);
    }

    private RoutineRecovery.Decision restrict(List<LoopStore.Call> history,JsonNode args,RoutineRecovery.Decision normal) {
        if (!hasRead(history)) return BLOCK;
        var old=input.arguments();
        String prior=old.path("action").asText(), offered=args.path("action").asText();
        if ("type_and_submit".equals(prior) && (EDIT.contains(offered)
                || "hotkey".equals(offered) && args.path("text").asText("").toLowerCase(java.util.Locale.ROOT).endsWith("enter")))
            return BLOCK;
        if (!("type".equals(prior) && EDIT.contains(offered) || "drag".equals(prior) && prior.equals(offered))) {
            if (prior.equals(offered) && !RoutineRecovery.routine(before,old)) return BLOCK;
            return normal;
        }
        if (!prior.equals(offered) || before==null || attempts>RoutineRecovery.MAX_RETRIES) return BLOCK;
        if ("drag".equals(prior) && old.hasNonNull("x") && args.hasNonNull("x")
                && samePoint(old,args)) return BLOCK;
        // A completed suffix is not another authorization to reinsert the original
        // draft. A new same-turn recovery must still pass its own fresh readback gate.
        long retried=history.stream().filter(InterruptedRecovery::dispatched)
                .filter(c->prior.equals(c.arguments().path("action").asText())).count();
        if (retried>0) {
            if (attempts+retried>RoutineRecovery.MAX_RETRIES || "type".equals(prior) && old.path("text").equals(args.path("text")))
                return BLOCK;
            return normal.verdict()==Verdict.RETRY ? normal : BLOCK;
        }

        for (var read:history.reversed()) {
            if (dispatched(read)) return BLOCK;
            if (!Set.of("uia_snapshot","window_vision_read").contains(read.code())) continue;
            if (!NativeFeedback.verifiedRead(read) || !NativeFeedback.freshId(history,read)) return BLOCK;
            var view=read.result().path("data");
            if (!newer(view) || !args.path("binding_id").equals(view.path("bindingId"))
                    || !args.path("snapshot_id").equals(view.path("snapshotId"))) return BLOCK;
            if ("drag".equals(prior)) {
                // A new image, not the old pair of coordinates. Exact on-device
                // window identity is checked again by the Agent before mouse-down.
                if (args.hasNonNull("x") != "window_vision_read".equals(read.code())
                        || old.hasNonNull("x") && !"IMAGE_PIXELS".equals(before.path("coordinateSpace").asText())
                        || !"LOCAL_UI".equals(old.path("effect_class").asText())
                        || !"LOCAL_UI".equals(args.path("effect_class").asText())
                        || WindowInputSafety.classify(before,old)!=WindowInputSafety.Tier.ROUTINE
                        || WindowInputSafety.classify(view,args)!=WindowInputSafety.Tier.ROUTINE
                        || !args.hasNonNull("x") && !sameWindow(view)) return BLOCK;
                return new RoutineRecovery.Decision(Verdict.RETRY,null);
            }
            if (!sameWindow(view) || !RoutineRecovery.routine(before,old) || !RoutineRecovery.routine(view,args)) return BLOCK;
            var proof=view.path("reactionTo");
            int n=proof.path("appended").asInt(-1);
            String requested=old.path("text").asText("");
            if (!proof.path("appended").isInt() || n<0 || n>=requested.length()
                    || n>0 && Character.isHighSurrogate(requested.charAt(n-1))
                    || !proof.path("appendRef").equals(args.path("ref"))
                    || !requested.substring(n).equals(args.path("text").textValue())) return BLOCK;
            return new RoutineRecovery.Decision(Verdict.RETRY,old.path("snapshot_id").asText());
        }
        return BLOCK;
    }

    /** Only structured progress. This is a hint, never an authorization. */
    String hint(List<LoopStore.Call> calls) {
        String action=input.arguments().path("action").asText();
        if (!("type".equals(action) || "drag".equals(action)) || calls.stream().anyMatch(InterruptedRecovery::dispatched))
            return "";
        int left=Math.max(0,1+RoutineRecovery.MAX_RETRIES-attempts);
        boolean ready=false;
        if (left>0 && !calls.isEmpty() && before!=null && hasRead(calls)) {
            var last=calls.getLast();
            if (NativeFeedback.verifiedRead(last) && NativeFeedback.freshId(calls,last)) {
                var view=last.result().path("data");
                var proof=view.path("reactionTo");
                ready=newer(view) && ("type".equals(action)
                        ? sameWindow(view) && RoutineRecovery.routine(before,input.arguments())
                            && proof.path("appendRef").isTextual() && proof.path("appended").isInt()
                            && proof.path("appended").intValue()>=0
                            && proof.path("appended").intValue()<input.arguments().path("text").asText("").length()
                        : "window_vision_read".equals(last.code()) || sameWindow(view));
            }
        }
        return ",\"interruptedAction\":\""+action+"\",\"routineRetriesLeft\":"+(ready?left:0);
    }

    @Override public String toString() { return "[interrupted input guard]"; }

    private boolean sameWindow(JsonNode view) {
        return "FOREGROUND".equals(view.at("/reactionTo/relation").asText())
                && input.arguments().path("snapshot_id").equals(view.at("/reactionTo/snapshotId"));
    }

    private static boolean samePoint(JsonNode old,JsonNode now) {
        return old.path("x").asInt(-1)==now.path("x").asInt(-1)
                && old.path("y").asInt(-1)==now.path("y").asInt(-1);
    }
}
