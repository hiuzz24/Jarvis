package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.List;

/** A warning requires two fresh trees for the same unresolved input. Only the tail with
 * identical visible evidence counts. An image cannot stand in for a new target proof. */
record NativeReadCycle(int first, int last, int picture, int maxLimit, boolean citation) {
    static NativeReadCycle find(List<LoopStore.Call> calls,NativeFeedback feedback) {
        if (feedback==null || feedback.transition()!=WindowTransition.UNKNOWN || !feedback.needsRead()
                || feedback.before()==null || feedback.after()==null || !"uia_snapshot".equals(feedback.after().code())
                || (!"TRACKED".equals(feedback.action().result().at("/data/targetState").asText())
                    && !NativeFeedback.refusedPoint(feedback.action()))) return null;
        var latest=feedback.after();
        var view=latest.result().path("data");
        var selector=latest.arguments().path("app");
        if (selector.asText("").isBlank()) return null;
        // Legacy zero-effect refusals lack a window witness. Equal trees can justify
        // declining another identical read, never a new input or a successful result.
        if (NativeFeedback.refusedPoint(feedback.action()) && !view.has("reactionTo")) {
            var before=feedback.before();
            if (!selector.equals(before.arguments().path("app")) || view.path("title").asText("").isBlank()
                    || !view.path("title").equals(before.result().at("/data/title"))
                    || !view.path("pageHostHash").equals(before.result().at("/data/pageHostHash"))) return null;
        } else if (!"FOREGROUND".equals(view.at("/reactionTo/relation").asText())
                || !NativeFeedback.provesWindow(feedback.action(),view)) return null;
        int first=latest.ordinal(),last=first,picture=-1,maxLimit=0;
        boolean citation=false;
        for (var c:calls.reversed()) {
            if (c.ordinal()<=feedback.action().ordinal()) break;
            if (NativeNavigationCycle.blocked(c)) continue;
            if (c.request()==null && c.result()!=null && "FINAL".equals(c.state())
                    && ("NOT_EXECUTED".equals(c.result().path("code").asText())
                    || LoopCoordinator.UNCHANGED_OBSERVATION_PATH.equals(c.result().path("path").asText()))) continue;
            if (!NativeFeedback.verifiedRead(c) || !NativeFeedback.freshId(calls,c)
                    || !selector.equals(c.arguments().path("app"))) break;
            var data=c.result().path("data");
            if ("window_vision_read".equals(c.code())) {
                if (!data.path("app").equals(view.path("app")) || !data.path("title").equals(view.path("title"))) break;
                picture=Math.max(picture,c.ordinal());
                continue;
            }
            if (!view.path("reactionTo").equals(data.path("reactionTo"))
                    || !WindowTransition.sameVisibleState(view,data)) break;
            first=c.ordinal();
            maxLimit=Math.max(maxLimit,Math.max(c.arguments().path("limit").asInt(),data.path("refs").size()));
            citation|=c.arguments().hasNonNull("citation_for");
        }
        return first<last ? new NativeReadCycle(first,last,picture,maxLimit,citation) : null;
    }

    NativeNavigationCycle warning() {
        return new NativeNavigationCycle(NativeNavigationCycle.Kind.UNCHANGED_READBACK,first,last,1,List.of());
    }

    boolean repeats(String code,JsonNode proposal,LoopStore.Call latest) {
        if (!proposal.path("app").equals(latest.arguments().path("app"))) return false;
        // One independent image check and a fresh tree after it are useful. Rewording
        // the question alone is not evidence of progress on the outstanding operation.
        if ("window_vision_read".equals(code)) return picture>=first;
        if (!"uia_snapshot".equals(code) || picture>last) return false;
        var view=latest.result().path("data");
        if (proposal.path("offset").asInt()!=view.path("offset").asInt()) return false;
        if (!citation && proposal.hasNonNull("citation_for")) return false;
        return !view.path("truncated").asBoolean() || proposal.path("limit").asInt()<=maxLimit;
    }
}
