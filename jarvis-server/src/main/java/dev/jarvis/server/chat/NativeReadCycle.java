package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.List;

/** A repeated tree needs matching visible evidence. Consecutive image questions on a
 * pending input are a different case: they do not prove the pictures are identical. */
record NativeReadCycle(int first, int last, int picture, int maxLimit, boolean citation,
                       NativeNavigationCycle.Kind kind) {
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
        if (first<last) return new NativeReadCycle(first,last,picture,maxLimit,citation,
                NativeNavigationCycle.Kind.UNCHANGED_READBACK);
        if (picture<=last || !"TRACKED".equals(feedback.action().result().at("/data/targetState").asText())
                || view.path("title").asText("").isBlank() || view.path("app").asText("").isBlank()) return null;
        return repeatedPhotos(calls,latest);
    }

    /** A new tree ends this sequence even when its only change is document text.
     * A continuous observation request has different semantics from a still capture. */
    private static NativeReadCycle repeatedPhotos(List<LoopStore.Call> calls,LoopStore.Call latest) {
        var view=latest.result().path("data");
        LoopStore.Call newer=null;
        for (var c:calls.reversed()) {
            if (c.ordinal()<=latest.ordinal()) break;
            if (NativeNavigationCycle.blocked(c)) continue;
            if (!"window_vision_read".equals(c.code()) || !NativeFeedback.verifiedRead(c)
                    || !NativeFeedback.freshId(calls,c) || c.arguments().path("observe_ms").asInt()!=0
                    || !latest.arguments().path("app").equals(c.arguments().path("app"))) break;
            var photo=c.result().path("data");
            if (!photo.path("app").equals(view.path("app")) || !photo.path("title").equals(view.path("title"))
                    || photo.path("width").asInt()<=0 || photo.path("height").asInt()<=0) break;
            if (newer!=null) {
                var other=newer.result().path("data");
                if (!photo.path("width").equals(other.path("width")) || !photo.path("height").equals(other.path("height")))
                    break;
                return new NativeReadCycle(c.ordinal(),newer.ordinal(),newer.ordinal(),0,false,
                        NativeNavigationCycle.Kind.IMAGES_WITHOUT_READBACK);
            }
            newer=c;
        }
        return null;
    }

    NativeNavigationCycle warning() {
        return new NativeNavigationCycle(kind,first,last,1,List.of());
    }

    boolean repeats(String code,JsonNode proposal,LoopStore.Call latest) {
        if (!proposal.path("app").equals(latest.arguments().path("app"))) return false;
        if (kind==NativeNavigationCycle.Kind.IMAGES_WITHOUT_READBACK)
            return "window_vision_read".equals(code) && proposal.path("observe_ms").asInt()==0;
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
