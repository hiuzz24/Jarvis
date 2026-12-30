package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.WindowInputSafety;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Owner 2026-12-28. A fresh proposal gets a new permit, never the previous operation or permit. */
final class RoutineRecovery {
    private RoutineRecovery() {}
    static final int MAX_RETRIES = 2;
    enum Verdict { NORMAL, RETRY, BLOCK }
    record Decision(Verdict verdict, String appendAfter) {}
    static final Decision NORMAL = new Decision(Verdict.NORMAL,null);
    static final Decision BLOCK = new Decision(Verdict.BLOCK,null);

    // This narrows retry eligibility only. It never converts a REVIEW to routine or issues an Approval.
    private static final Pattern COMMIT = Pattern.compile(
            "(?iu)(?:^|[^\\p{L}\\p{N}])(?:send|post|publish|share|delete|remove|erase|trash|discard|"
            +"pay|purchase|buy|checkout|order|transfer|install|uninstall|submit|confirm|upload|grant|"
            +"gửi|đăng|chia sẻ|xóa|xoá|gỡ|thanh toán|mua|đặt hàng|chuyển tiền|cài đặt|nộp|xác nhận|tải lên|cấp quyền)"
            +"(?:$|[^\\p{L}\\p{N}])");
    static boolean routine(JsonNode view, JsonNode args) {
        if (view==null || args==null || !"OK".equals(view.path("status").asText())
                || WindowInputSafety.classify(view,args)!=WindowInputSafety.Tier.ROUTINE
                || args.hasNonNull("x") || "SENSITIVE".equals(args.path("link_kind").asText())) return false;
        String action=args.path("action").asText("");
        if (!"type".equals(action) && !"LOCAL_UI".equals(args.path("effect_class").asText())) return false;
        if ("hotkey".equals(action)) {
            int[] keys;
            try { keys=KeyboardChord.parse(args.path("text").asText()); }
            catch (IllegalArgumentException invalid) { return false; }
            if (keys==null || keys.length==0) return false;
            // Enter, Delete, Space, accelerators and arbitrary macros can commit a form or remove content.
            int key=keys[keys.length-1];
            if (!(keys.length==1 && (key>=0x21 && key<=0x28 || key==0x09 || key==0x1b)
                    || keys.length==2 && keys[0]==0x11 && (key=='L' || key=='F' || key=='A'))) return false;
        } else if (!Set.of("click","double_click","right_click","hover","scroll","drag","type").contains(action)) return false;
        JsonNode ref=target(view,args);
        if (ref==null || ref.path("noBounds").asBoolean() && !Set.of("type","hotkey","scroll").contains(action)) return false;
        if ("type".equals(action)) return ref.path("f").asBoolean() && !args.path("text").asText("").isBlank()
                && Set.of("edit","document","combo").contains(ref.path("k").asText(""));
        if ("scroll".equals(action) || "hover".equals(action) || "hotkey".equals(action)) return true;
        if (isToggle(ref) && !ref.path("toggled").isBoolean())return false;
        String name=ref.path("n").asText("").strip();
        return !name.isEmpty() && !name.startsWith("[") && !COMMIT.matcher(name).find()
                && !"submit".equalsIgnoreCase(ref.path("k").asText());
    }

    private static boolean isToggle(JsonNode ref) {
        if(ref==null)return false;
        if(Set.of("checkbox","switch","toggle").contains(ref.path("k").asText()))return true;
        for(var pattern:ref.path("p")) if("toggle".equals(pattern.asText()))return true;
        return false;
    }

    private static JsonNode target(JsonNode view,JsonNode args) {
        if (args==null || view==null || !view.path("bindingId").equals(args.path("binding_id"))
                || !view.path("snapshotId").equals(args.path("snapshot_id"))) return null;
        JsonNode found=null;
        for (var ref:view.path("refs")) if (ref.path("r").equals(args.path("ref"))) {
            if (found!=null) return null;
            found=ref;
        }
        return found;
    }

    static boolean mayObserveFailure(JsonNode result) {
        return result.path("routineRecovery").asBoolean(false) && WindowTransition.settledUnknown(result.path("data"));
    }

    static boolean permits(NativeFeedback feedback,String code,boolean limited) {
        return feedback==null || feedback.permits(code)
                || !limited && feedback.transition()==WindowTransition.WINDOW_GONE
                && ("open_application".equals(code) || "browser_open_in".equals(code));
    }

    static boolean launchNeedsObservation(List<LoopStore.Call> calls) {
        for (int i=calls.size()-1;i>=0;i--) {
            var launch=calls.get(i);
            if (!"FINAL".equals(launch.state()) || launch.result()==null
                    || !Set.of("open_application","browser_open_in").contains(launch.code()))continue;
            if (!launch.result().path("recoverWindow").asBoolean())return false;
            String expected=LoopCoordinator.actedOn(launch,calls);
            if (expected==null || expected.isBlank())return true;
            for(int j=i+1;j<calls.size();j++) {
                var read=calls.get(j);
                if (!"uia_snapshot".equals(read.code()) || !NativeFeedback.verifiedRead(read)
                        || !NativeFeedback.freshId(calls,read))continue;
                String selector=read.arguments().path("app").asText("");
                String observed=data(read).path("app").asText("");
                if (!observed.isBlank() && (expected.equalsIgnoreCase(selector)
                        || expected.equalsIgnoreCase(observed)))return false;
            }
            return true;
        }
        return false;
    }

    // Count dispatches, not reads, refused proposals, expired permits or model turns.
    static int attempts(List<LoopStore.Call> calls,NativeFeedback feedback) {
        if (feedback==null || feedback.before()==null || NativeFeedback.occluded(feedback.action())) return 0;
        int count=1;
        var current=feedback;
        while (count<=MAX_RETRIES) {
            int end=calls.indexOf(current.action());
            if (end<1) break;
            var prior=NativeFeedback.latest(calls.subList(0,end));
            if (prior==null || prior.before()==null || prior.after()==null || !ready(prior)
                    || !WindowTransition.sameVisibleState(data(prior.after()),data(current.before()))) break;
            count++;
            current=prior;
        }
        return count;
    }

    private static JsonNode data(LoopStore.Call c) { return c.result().path("data"); }

    // A draft can change its value while every control and the document remain
    // the same. The Agent attests the original prefix and the exact suffix length.
    static boolean partialDraft(LoopStore.Call input,JsonNode before,JsonNode after) {
        if(input==null || before==null || after==null || !input.result().path("routineRecovery").asBoolean()
                || !"type".equals(input.arguments().path("action").asText()) || !routine(before,input.arguments())
                || !NativeFeedback.provesWindow(input,after)
                || !"FOREGROUND".equals(after.at("/reactionTo/relation").asText()))return false;
        var proof=after.path("reactionTo");
        int n=proof.path("appended").asInt(-1);
        var text=input.arguments().path("text").asText();
        if(!proof.path("appended").isInt() || n<=0 || n>=text.length()
                || Character.isHighSurrogate(text.charAt(n-1)))return false;
        var editor=target(before,input.arguments());
        int matches=0;
        for (var ref:after.path("refs")) if (ref.path("r").equals(proof.path("appendRef"))
                && ref.path("k").equals(editor.path("k")) && ref.path("f").asBoolean()
                && ref.path("n").equals(editor.path("n"))) matches++;
        if(matches!=1 || !before.isObject() || !after.isObject())return false;
        var left=((com.fasterxml.jackson.databind.node.ObjectNode)before).deepCopy();
        var right=((com.fasterxml.jackson.databind.node.ObjectNode)after).deepCopy();
        left.remove("texts");right.remove("texts");
        return WindowTransition.sameVisibleState(left,right);
    }

    private static boolean unchanged(NativeFeedback f) {
        return checked(f,false);
    }

    private static boolean checked(NativeFeedback f,boolean partial) {
        if (f==null || f.before()==null || f.after()==null || f.needsRead()
                || !(partial && f.transition()==WindowTransition.EXPECTED)
                    && !Set.of(WindowTransition.UNKNOWN,WindowTransition.NO_CHANGE).contains(f.transition())
                || !NativeFeedback.verifiedRead(f.before()) || !NativeFeedback.verifiedRead(f.after())
                || !"uia_snapshot".equals(f.before().code()) || !"uia_snapshot".equals(f.after().code())
                || !f.action().result().path("routineRecovery").asBoolean()
                || f.action().result().path("stop").asBoolean()
                || !NativeFeedback.provesWindow(f.action(),data(f.after()))) return false;
        var first=data(f.before());
        var next=data(f.after());
        if (first.path("bindingId").equals(next.path("bindingId")) || first.path("snapshotId").equals(next.path("snapshotId"))
                || !"FOREGROUND".equals(next.at("/reactionTo/relation").asText())
                || first.path("app").asText("").isBlank()
                || !(partial ? partialDraft(f.action(),first,next) : WindowTransition.sameVisibleState(first,next))) return false;
        var out=data(f.action());
        if (!(WindowTransition.settledUnknown(out) || "SENT_UNVERIFIED".equals(out.path("status").asText())
                || "VERIFIED".equals(out.path("status").asText()))) return false;
        var args=f.action().arguments();
        if (!routine(first,args)) return false;
        var selected=target(first,args);
        int matching=0;
        for (var r:next.path("refs")) if (r.path("k").equals(selected.path("k"))
                && r.path("n").equals(selected.path("n"))) matching++;
        return matching==1;
    }

    static boolean ready(NativeFeedback feedback) {
        if(!unchanged(feedback) && !checked(feedback,true))return false;
        if (!"type".equals(feedback.action().arguments().path("action").asText()))return true;
        var proof=data(feedback.after()).path("reactionTo");
        int n=proof.path("appended").asInt(-1);
        return proof.path("appendRef").isTextual() && proof.path("appended").isInt()
                && n>=0 && n<feedback.action().arguments().path("text").asText().length();
    }

    static Decision decision(List<LoopStore.Call> history,JsonNode next) {
        return decision(history,NativeFeedback.latest(history),next);
    }

    static Decision decision(List<LoopStore.Call> history,NativeFeedback f,JsonNode next) {
        if (next==null) return NORMAL;
        var correction=EntryCorrection.decision(history,f,next);
        if (correction!=null) return correction;
        if (f==null) return NORMAL;
        if (f.selectionOnly()) {
            var current=data(f.after());
            // No retry permit. Ctrl+A is a separate normal step bound to the new focused field.
            return "hotkey".equals(next.path("action").asText())
                    && dev.jarvis.shared.protocol.KeyboardChord.isSelectAll(next.path("text").asText(""))
                    && next.path("binding_id").equals(current.path("bindingId"))
                    && next.path("snapshot_id").equals(current.path("snapshotId"))
                    && next.path("ref").equals(current.at("/reactionTo/editorRef"))
                    && !next.hasNonNull("y") && !next.hasNonNull("x2") && !next.hasNonNull("y2")
                    && !next.hasNonNull("link_kind") && !next.hasNonNull("chain_from")
                    && !next.hasNonNull("retry_of") && NativeFeedback.freshId(history,f.after())
                    && routine(current,next) ? NORMAL : BLOCK;
        }
        if (f.mayMoveOn()) {
            if (!NativeFeedback.freshId(history,f.after()) || f.mayRepeatLast(next)) return BLOCK;
            // This is neither a retry nor a capability. Normal checks still apply to
            // links, query submission and steps which require an Approval.
            return NORMAL;
        }
        var prev=f.action().arguments();
        String previous=prev.path("action").asText(), action=next.path("action").asText();
        boolean typed="type".equals(previous) && Set.of("type","type_and_submit").contains(action);
        boolean replay=f.repeats(next);
        if ("click".equals(previous) && Set.of("click","double_click").contains(action)
                && f.before()!=null && f.after()!=null && f.transition()!=WindowTransition.PAGE_CHANGED) {
            var oldTarget=target(data(f.before()),prev);
            var offered=target(data(f.after()),next);
            if (isToggle(oldTarget) && (next.hasNonNull("x") || offered!=null
                    && oldTarget.path("n").equals(offered.path("n")))) {
                // Unknown is never the same as off. Re-click only the exact unchanged named state.
                if(!unchanged(f) || offered==null || !oldTarget.path("toggled").isBoolean()
                        || !oldTarget.path("toggled").equals(offered.path("toggled")))return BLOCK;
            }
        }
        if (typed && f.after()!=null && f.before()!=null && !f.needsRead()
                && f.transition()==WindowTransition.EXPECTED) {
            // A change elsewhere on the screen does not prove a draft was appended once.
            var now=data(f.after());
            var target=target(now,next);
            var oldTarget=target(data(f.before()),prev);
            var proof=now.path("reactionTo");
            if (target!=null && "EMPTY_TO_EXACT".equals(proof.path("editorChange").asText())
                    && target.path("r").equals(proof.path("editorRef"))
                    && prev.path("text").asText().endsWith(next.path("text").asText())) return BLOCK;
            if (target!=null && oldTarget!=null && oldTarget.path("n").equals(target.path("n"))
                    && oldTarget.path("k").equals(target.path("k"))
                    && prev.path("text").equals(next.path("text")))return BLOCK;
        }
        boolean partial=typed && checked(f,true);
        if (!partial && f.transition()!=WindowTransition.NO_CHANGE && f.transition()!=WindowTransition.UNKNOWN)
            return replay ? BLOCK : NORMAL;
        if (f.needsRead() || f.after()==null) return BLOCK;
        var now=data(f.after());
        // A second request is a different transport. Require a fresh, scoped observation and
        // let the Agent re-check absence, foreground and budget before any system movement.
        if (RevealReadback.afterVirtualMiss(f,next) && NativeFeedback.freshId(history,f.after())) {
            if (next.hasNonNull("x") ? latestWindowImage(history,f,next)
                    : next.path("binding_id").equals(now.path("bindingId"))
                      && next.path("snapshot_id").equals(now.path("snapshotId")) && routine(now,next))
                return new Decision(Verdict.RETRY,null);
            return BLOCK;
        }
        if (RevealReadback.hover(f.action()) && "hover".equals(action)
                && java.util.Objects.equals(dev.jarvis.shared.protocol.RevealTarget.parse(prev.path("text").textValue()),
                        dev.jarvis.shared.protocol.RevealTarget.parse(next.path("text").textValue()))) return BLOCK;
        boolean unchanged=partial || unchanged(f);
        boolean related=replay || typed || sameIntent(prev,next) && !NativeFeedback.refusedPoint(f.action());
        boolean image=unchanged && next.hasNonNull("x") && "click".equals(previous)
                && "click".equals(action) && "LOCAL_UI".equals(next.path("effect_class").asText())
                && !prev.hasNonNull("link_kind") && !now.hasNonNull("pageHostHash")
                && latestWindowImage(history,f,next);
        if (!unchanged || !NativeFeedback.freshId(history,f.after()) || !image && !routine(now,next))
            return related ? BLOCK : NORMAL;
        if (attempts(history,f)>MAX_RETRIES) {
            // Exhausting the retries does not make the entire window read-only. A
            // different navigation step gets normal validation, never a retry permit.
            if(related || image || repeatsAttempt(history,f,next))return BLOCK;
            return NORMAL;
        }
        if (typed) {
            var proof=now.path("reactionTo");
            int n=proof.path("appended").asInt(-1);
            String requested=prev.path("text").asText("");
            if (!"type".equals(action) || !proof.path("appendRef").equals(next.path("ref"))
                    || !proof.path("appended").isInt() || n<0 || n>=requested.length()
                    || n>0 && Character.isHighSurrogate(requested.charAt(n-1))
                    || !requested.substring(n).equals(next.path("text").textValue())) return BLOCK;
            return new Decision(Verdict.RETRY,prev.path("snapshot_id").asText());
        }
        return new Decision(Verdict.RETRY,null);
    }

    private static boolean repeatsAttempt(List<LoopStore.Call> history,NativeFeedback latest,JsonNode next) {
        var proposed=target(data(latest.after()),next);
        if(proposed==null)return true;
        var previous=latest;
        for(int i=0;i<=MAX_RETRIES;i++) {
            if(previous==null || previous.before()==null)return true;
            var args=previous.action().arguments();
            var prior=target(data(previous.before()),args);
            if(prior==null || args.path("action").equals(next.path("action"))
                    || prior.path("n").equals(proposed.path("n")) && prior.path("k").equals(proposed.path("k")))
                return true;
            int end=history.indexOf(previous.action());
            if(end<=0)return true;
            previous=NativeFeedback.latest(history.subList(0,end));
        }
        return false;
    }

    private static boolean latestWindowImage(List<LoopStore.Call> history,NativeFeedback f,JsonNode next) {
        var probe=new LoopStore.Call("probe",Integer.MAX_VALUE,"window_input_action",next,
                "probe",f.action().target(),"PENDING",null,null);
        var vision=LoopCoordinator.boundImage(probe,history);
        if(vision==null || vision.ordinal()<=f.after().ordinal() || !NativeFeedback.freshId(history,vision))return false;
        var image=data(vision);
        var checked=data(f.after());
        return image.path("app").equals(checked.path("app"))
                && !checked.path("title").asText("").isBlank() && image.path("title").equals(checked.path("title"))
                && !image.path("bindingId").equals(checked.path("bindingId"))
                && WindowInputSafety.classify(image,next)==WindowInputSafety.Tier.ROUTINE;
    }

    private static boolean sameIntent(JsonNode before,JsonNode next) {
        return before.path("action").equals(next.path("action")) && before.path("text").equals(next.path("text"))
                && (before.hasNonNull("x") || next.hasNonNull("x") || before.path("ref").equals(next.path("ref")));
    }
}
