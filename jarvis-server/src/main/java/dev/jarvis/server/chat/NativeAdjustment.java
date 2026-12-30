package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.SliderTarget;
import dev.jarvis.shared.protocol.WindowTransition;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Advisory numeric evidence and a per-goal correction bound. Never selects a control or dispatches an action. */
final class NativeAdjustment {
    static final String FIELD="adjust_to";
    static final int MAX_ATTEMPTS=6;
    static final int MAX_NON_DECREASING_STREAK=2;
    private static final Pattern DECLARATION=Pattern.compile(
            "(range:[1-8]|seconds:[1-8]|vertical:u[1-9][0-9]{0,3}|horizontal:u[1-9][0-9]{0,3}|clock)=(-?(?:0|[1-9][0-9]{0,9})(?:[.][0-9]{1,5})?)");
    private static final String TIME="(?:[0-9]{1,3}:)?[0-5]?[0-9]:[0-5][0-9]";
    private static final Pattern TIMER=Pattern.compile("("+TIME+")\\s*/\\s*("+TIME+")");
    private static final BigDecimal TWO=BigDecimal.valueOf(2);

    private record Goal(String kind,String key,BigDecimal target) {
        boolean timed() { return "seconds".equals(kind) || "clock".equals(kind); }
        boolean scroll() { return "vertical".equals(kind) || "horizontal".equals(kind); }
        String axis() { return kind+"Percent"; }
    }

    /** Position is identified from the measured range, never from an index alone on readback. */
    private record Sample(String name,String role,BigDecimal low,BigDecimal high,BigDecimal value) {
        boolean sameScale(Sample other) {
            return other!=null && name.equals(other.name) && role.equals(other.role)
                    && low.compareTo(other.low)==0 && high.compareTo(other.high)==0;
        }
        boolean contains(BigDecimal n) { return low.compareTo(n)<=0 && high.compareTo(n)>=0; }
        @Override public String toString() { return "[local numeric observation]"; }
    }

    static boolean valid(String value) { return parse(value)!=null; }

    private static Goal parse(String value) {
        if (value==null || value.length()>48) return null;
        var m=DECLARATION.matcher(value);
        if (!m.matches()) return null;
        String[] k=m.group(1).split(":");
        var goal=new Goal(k[0],k.length==2 ? k[1] : "",new BigDecimal(m.group(2)));
        if (goal.timed() && goal.target().signum()<0) return null;
        if (goal.scroll() && (goal.target().signum()<0 || goal.target().compareTo(BigDecimal.valueOf(100))>0))
            return null;
        return goal;
    }

    static JsonNode deviceArgs(String code,JsonNode args) {
        return ToolCatalog.WINDOW_INPUT_ACTION.equals(code) && args!=null && args.isObject() && args.has(FIELD)
                ? ((ObjectNode)args.deepCopy()).without(FIELD) : args;
    }

    /** Only project a target onto the exact visible range. The model cannot supply the permit field. */
    static String bindTrack(List<LoopStore.Call> calls,ObjectNode args,String declaration) {
        if (args.hasNonNull("x")) return null;
        var view=source(calls,args);
        if (view==null) return null;
        var ref=args.path("ref").textValue();
        if ("hotkey".equals(args.path("action").textValue())) {
            var target=SliderTarget.parse(declaration);
            if (target==null) return null;
            var selected=view.path("sliders").path(target.index()-1);
            if (!selected.hasNonNull("ref")) return null; // Spinner or legacy evidence, no bound slider to probe.
            for (var row:view.path("sliders")) {
                if (row.hasNonNull("ref") && row.path("ref").asText().equals(ref) && !selected.equals(row))
                    return "$.adjust_to:measure_the_target_slider";
            }
            if (!target.matches(selected,selected.path("ref").textValue())) return "$.adjust_to:read_unique_range_before_adjusting";
            args.put(SliderTarget.FIELD,declaration);
            return null;
        }
        for (var row:view.path("sliders")) {
            if (!row.hasNonNull("ref") || !row.path("ref").asText().equals(ref)) continue;
            if ("hover".equals(args.path("action").textValue()))
                return null;
            if (row.path("adPlaying").asBoolean()) return "$.adjust_to:ad_playing_do_not_seek";
            var target=SliderTarget.parse(declaration);
            if (!"click".equals(args.path("action").textValue()) || target==null
                    || !target.matches(view.path("sliders").path(target.index()-1),ref))
                return "$.adjust_to:click_matching_visible_slider_ref_with_range_or_seconds";
            args.put(SliderTarget.FIELD,declaration);
            return null;
        }
        return null;
    }
    static final String ALTERNATIVE="NO_EFFECT. Do not repeat this key in the same state. Try a track click, then focus the player, then inspect a permitted image.";

    static void keyEvidence(ObjectNode receipt) {
        var data=receipt.path("data");
        if (!"hotkey".equals(data.path("action").textValue())) return;
        String state=data.at("/rangeReadback/state").asText("");
        if ("STALE_TARGET".equals(data.path("status").textValue())) {
            state=switch (data.path("reason").asText("")) {
                case "NO_EFFECT" -> "NO_EFFECT";
                case "SLIDER_HIDDEN_OR_CHANGED" -> "UNKNOWN";
                default -> "";
            };
        }
        if (state.isEmpty()) return;
        receipt.put("keyEffect",state).put("goalVerified",false);
        if ("NO_EFFECT".equals(state)) receipt.put("nextStep",ALTERNATIVE);
        if ("UNKNOWN".equals(state)) receipt.put("nextStep","Range unmeasured. Reveal the track and read again. Do not infer a change or replay blindly.");
    }

    /** Early refusal only on a proven same-window read, the same focus and the same measurement.
     * The device also checks the live RuntimeId, value and focus immediately before input. */
    static boolean repeatedKey(List<LoopStore.Call> calls,JsonNode args) {
        if (!"hotkey".equals(args.path("action").textValue())) return false;
        var view=source(calls,args);
        if (view==null || !view.path("refs").isArray()) return false;
        for (int i=calls.size()-1;i>=0;i--) {
            var action=calls.get(i);
            if (action.request()==null || !ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())) continue;
            if (!delivered(action) || !"hotkey".equals(action.arguments().path("action").textValue())
                    || !NativeFeedback.provesWindow(action,view)) return false;
            var first=source(calls.subList(0,i),action.arguments());
            var goal=parse(action.result().at("/adjustment/intent").asText(
                    action.arguments().path(SliderTarget.FIELD).textValue()));
            if (first==null || !sameView(first,view)
                    || !method(first,action.arguments()).equals(method(view,args))
                    || !first.path("webWindowKey").equals(view.path("webWindowKey"))
                    || !first.path("focus").equals(view.path("focus"))
                    || !sameFocus(first,view)) return false;
            if (goal==null) {
                for (int j=i+1;j<calls.size();j++) {
                    var observation=calls.get(j);
                    if (!freshTree(calls,observation) || !NativeFeedback.provesWindow(action,data(observation))) continue;
                    return "NO_EFFECT".equals(observation.result().path("keyEffect").textValue())
                            && WindowTransition.sameVisibleState(first,view)
                            && WindowTransition.sameVisibleState(first,data(observation));
                }
                return false;
            }
            var before=reading(goal,first,null);
            var now=before==null?null:reading(goal,view,before);
            var measured=data(action).at("/rangeReadback/after");
            if (!"NO_EFFECT".equals(action.result().path("keyEffect").textValue())) {
                // A scroll percentage, elapsed clock or legacy range is measured in the independent
                // reaction, never via an unrelated document or a cached reading on the input receipt.
                for (int j=i+1;j<calls.size();j++) {
                    var read=calls.get(j);
                    if (!freshTree(calls,read) || !NativeFeedback.provesWindow(action,data(read))) continue;
                    if (!"NO_EFFECT".equals(read.result().path("keyEffect").textValue())) return false;
                    measured=read.result().at("/measurement/value");
                    break;
                }
            }
            return now!=null && measured.isNumber() && now.value().compareTo(measured.decimalValue())==0;
        }
        return false;
    }

    private static boolean sameFocus(JsonNode first,JsonNode view) {
        JsonNode a=null,b=null;
        for (var row:first.path("refs")) if (row.path("f").asBoolean()) {
            if (a!=null) return false;
            a=row;
        }
        for (var row:view.path("refs")) if (row.path("f").asBoolean()) {
            if (b!=null) return false;
            b=row;
        }
        return a!=null && b!=null && a.path("k").equals(b.path("k")) && a.path("n").equals(b.path("n"));
    }

    private static BigDecimal seconds(String value) {
        long n=0;
        for (String part:value.split(":")) n=n*60+Integer.parseInt(part);
        return BigDecimal.valueOf(n);
    }

    private static Sample timer(JsonNode view) {
        Sample current=null;
        for (var row:view.path("texts")) {
            var m=TIMER.matcher(row.asText("").strip());
            if (!m.matches()) continue;
            var limit=seconds(m.group(2));
            var value=seconds(m.group(1));
            if (current!=null || limit.signum()<=0 || limit.compareTo(value)<0) return null;
            current=new Sample("","clock",BigDecimal.ZERO,limit,value);
        }
        return current;
    }

    private static Sample reading(Goal goal,JsonNode view,Sample previous) {
        if ("clock".equals(goal.kind())) {
            var now=timer(view);
            return previous==null || previous.sameScale(now) ? now : null;
        }
        JsonNode rows=goal.scroll() ? view.path("refs") : view.path("sliders");
        if (!rows.isArray()) return null;
        Sample chosen=previous;
        if (chosen==null) {
            for (int i=0;i<rows.size();i++) {
                var row=rows.get(i);
                if (goal.scroll() ? goal.key().equals(row.path("r").asText()) : i+1==Integer.parseInt(goal.key())) {
                    chosen=sample(goal,row);
                    break;
                }
            }
        }
        if (chosen==null) return null;
        Sample result=null;
        for (var row:rows) {
            var candidate=sample(goal,row);
            if (!chosen.sameScale(candidate)) continue;
            if (result!=null) return null;
            result=candidate;
        }
        return result;
    }

    private static Sample sample(Goal goal,JsonNode row) {
        if (goal.scroll()) {
            var pct=row.path("scroll").path(goal.axis());
            if (!pct.isNumber() || !(pct.asDouble()>=0 && pct.asDouble()<=100)) return null;
            return new Sample(row.path("n").asText(), row.path("k").asText(),BigDecimal.ZERO,
                    BigDecimal.valueOf(100),pct.decimalValue());
        }
        if (!ToolCatalog.validSliderRange(row) || row.path("adPlaying").asBoolean()) return null;
        return new Sample(row.path("name").asText(""),"range",row.path("min").decimalValue(),
                row.path("max").decimalValue(),row.path("value").decimalValue());
    }

    private static JsonNode data(LoopStore.Call call) { return call.result().path("data"); }
    private static boolean freshTree(List<LoopStore.Call> calls,LoopStore.Call read) {
        return "uia_snapshot".equals(read.code()) && NativeFeedback.verifiedRead(read) && NativeFeedback.freshId(calls,read);
    }

    private static boolean sameView(JsonNode previous,JsonNode current) {
        return !previous.path("app").asText("").isBlank() && previous.path("app").equals(current.path("app"))
                && previous.path("title").equals(current.path("title"))
                && previous.path("pageHostHash").equals(current.path("pageHostHash"))
                && previous.path("surfaceRole").equals(current.path("surfaceRole"));
    }

    private static JsonNode source(List<LoopStore.Call> calls,JsonNode args) {
        LoopStore.Call picture=null;
        for (var c:calls.reversed()) {
            if (!"FINAL".equals(c.state()) || c.request()==null) continue;
            if (!NativeFeedback.verifiedRead(c) || !NativeFeedback.freshId(calls,c)) return null;
            var view=data(c);
            if (picture==null && !(view.path("bindingId").equals(args.path("binding_id"))
                    && view.path("snapshotId").equals(args.path("snapshot_id")))) return null;
            if ("uia_snapshot".equals(c.code()) && "OK".equals(view.path("status").asText())) {
                if (picture!=null && (!data(picture).path("app").equals(view.path("app"))
                        || !data(picture).path("title").equals(view.path("title"))
                        || !picture.arguments().path("app").equals(c.arguments().path("app")))) return null;
                return view;
            }
            // A single picture may supply the geometry. Only the numeric observation supplies the value.
            if (picture!=null || !"window_vision_read".equals(c.code())
                    || !"VERIFIED".equals(view.path("status").asText())
                    || !"IMAGE_PIXELS".equals(view.path("coordinateSpace").asText())
                    || !"u1".equals(args.path("ref").asText())
                    || !args.hasNonNull("x") || !args.hasNonNull("y")) return null;
            picture=c;
        }
        return null;
    }

    private record Method(String mode,String action,String subject) {
        @Override public String toString() { return "[local adjustment method]"; }
    }

    private record Progress(int attempts,int nonDecreasingStreak,boolean switchMethodRequired,
                            boolean exhaustedByStall,Set<Method> stalledMethods) {
        boolean exhausted() { return attempts>=MAX_ATTEMPTS || exhaustedByStall; }
        int remainingAttempts() { return exhausted() ? 0 : Math.max(0,MAX_ATTEMPTS-attempts); }
        Progress record(boolean errorDecreased,Method used) {
            if (errorDecreased) return new Progress(attempts+1,0,false,exhaustedByStall,Set.of());
            if (switchMethodRequired) return new Progress(attempts+1,nonDecreasingStreak+1,true,true,stalledMethods);
            var nextFailed=new HashSet<>(stalledMethods);
            nextFailed.add(used);
            int streak=nonDecreasingStreak+1;
            return new Progress(attempts+1,streak,streak>=MAX_NON_DECREASING_STREAK,false,Set.copyOf(nextFailed));
        }
    }

    private static Method method(JsonNode view,JsonNode args) {
        String action=args.path("action").asText("");
        if (args.hasNonNull("x") && args.hasNonNull("y")) return new Method("image",action,"point");
        if ("hotkey".equals(action)) {
            String chord;
            try {
                int[] keys=KeyboardChord.parse(args.path("text").asText(""));
                chord=keys==null ? "" : Arrays.toString(keys);
            } catch (IllegalArgumentException invalid) {
                chord="invalid";
            }
            return new Method("uia","hotkey",chord);
        }
        if ("scroll".equals(action)) {
            String dir=args.path("direction").asText(args.path("text").asText("")).strip().toLowerCase(Locale.ROOT);
            String axis=Set.of("up","down","left","right").contains(dir) ? dir : Integer.toString(Integer.signum(args.path("steps").asInt()));
            return new Method("uia","scroll",axis);
        }
        String subject="";
        if (view!=null) {
            for (var ref:view.path("refs")) {
                if (ref.path("r").equals(args.path("ref"))) {
                    subject=ref.path("k").asText("")+"|"+ref.path("n").asText("").strip();
                    break;
                }
            }
        }
        return new Method("uia",action,subject);
    }

    private static Sample afterReading(List<LoopStore.Call> calls,int actionIndex,int limitExclusive,
                                       LoopStore.Call action,Goal old,JsonNode previous,Sample beforeSample) {
        for (int j=actionIndex+1;j<limitExclusive;j++) {
            var r=calls.get(j);
            if (ToolCatalog.WINDOW_INPUT_ACTION.equals(r.code()) && delivered(r)
                    || Set.of("open_application","browser_open_in").contains(r.code())) return null;
            if ("uia_snapshot".equals(r.code()) && freshTree(calls,r)) {
                var rv=data(r);
                if (sameView(previous,rv) && NativeFeedback.provesWindow(action,rv)) {
                    var after=reading(old,rv,beforeSample);
                    return after!=null && after.contains(old.target()) ? after : null;
                }
            }
        }
        return null;
    }

    private static Progress progress(List<LoopStore.Call> calls,Goal goal,JsonNode view,Sample observed,int upToExclusive) {
        var p=new Progress(0,0,false,false,Set.of());
        for (int i=0;i<upToExclusive;i++) {
            var c=calls.get(i);
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code()) || !delivered(c)) continue;
            var old=parse(c.result().at("/adjustment/intent").textValue());
            if (old==null || old.target().compareTo(goal.target())!=0) continue;
            var previous=source(calls.subList(0,i),c.arguments());
            if (previous==null || !sameView(view,previous)) continue;
            if (goal.scroll()!=old.scroll() || goal.scroll() && !goal.kind().equals(old.kind())) continue;
            var beforeSample=reading(old,previous,null);
            if (!observed.sameScale(beforeSample)) continue;
            var afterSample=afterReading(calls,i,upToExclusive,c,old,previous,beforeSample);
            BigDecimal errBefore=old.target().subtract(beforeSample.value()).abs();
            boolean decreased=afterSample!=null && old.target().subtract(afterSample.value()).abs().compareTo(errBefore)<0;
            p=p.record(decreased,method(previous,c.arguments()));
        }
        return p;
    }

    private record Planned(Goal goal,Sample sample,Progress progress,Method method) {
        int attempt() { return progress.attempts()+1; }
        boolean mustSwitchMethod() { return progress.switchMethodRequired() && progress.stalledMethods().contains(method); }
    }

    private static Planned plan(List<LoopStore.Call> calls,JsonNode args,String declaration) {
        var goal=parse(declaration);
        if (goal==null) return null;
        var view=source(calls,args);
        if (view==null) return null;
        var observed=reading(goal,view,null);
        if (observed==null || !observed.contains(goal.target())) return null;
        return new Planned(goal,observed,progress(calls,goal,view,observed,calls.size()),method(view,args));
    }

    private static boolean delivered(LoopStore.Call c) {
        return c.result()!=null && c.request()!=null && "FINAL".equals(c.state())
                && ("SENT_UNVERIFIED".equals(c.result().path("code").asText())
                || "verified".equals(c.result().path("status").asText())
                && c.result().path("effectOccurred").asBoolean());
    }

    static String rejection(List<LoopStore.Call> calls,JsonNode args,String declaration) {
        var goal=parse(declaration);
        var view=source(calls,args);
        if (view!=null && goal!=null && !goal.scroll()) {
            for (var row:view.path("sliders")) if (row.path("adPlaying").asBoolean())
                return "$.adjust_to:ad_playing_do_not_seek";
        }
        var plan=plan(calls,args,declaration);
        if (plan==null) return "$.adjust_to:read_unique_range_before_adjusting";
        if (plan.progress().exhausted()) return "$.adjust_to:limit_report_remaining";
        if (goal.timed() && "hotkey".equals(args.path("action").textValue())
                && goal.target().subtract(plan.sample().value()).abs().compareTo(BigDecimal.valueOf(30))>0)
            return "$.adjust_to:click_track_for_long_seek";
        if (plan.mustSwitchMethod()) return "$.adjust_to:switch_method_after_two_stalls";
        if (within(plan.goal(),plan.sample().value())) return "$.adjust_to:already_at_target_check_state";
        return null;
    }

    static void dispatched(List<LoopStore.Call> calls,LoopStore.Call action,String declaration,ObjectNode receipt) {
        if (declaration==null || declaration.isBlank()) return;
        var plan=plan(calls,action.arguments(),declaration);
        if (plan==null || plan.progress().exhausted() || plan.mustSwitchMethod()) return;
        receipt.putObject("adjustment").put("intent",declaration).put("attempt",plan.attempt())
                .put("before",plan.sample().value()).put("target",plan.goal().target())
                .put("min",plan.sample().low()).put("max",plan.sample().high());
    }

    private static boolean within(Goal goal,BigDecimal value) {
        return goal.target().subtract(value).abs().compareTo(goal.timed()?TWO:BigDecimal.ZERO)<=0;
    }

    /** An adjusted value is a substep. No result here can verify the goal, the media identity or pause state. */
    static void readback(List<LoopStore.Call> completed,LoopStore.Call read,ObjectNode result) {
        readback(completed,read,result,"");
    }

    private static final Pattern TIME_OR_PERCENT=Pattern.compile("(?<![0-9])(?:"+TIME+"(?![0-9])|[0-9]{1,3}\\s*%)");

    // An earlier provider sometimes omitted adjust_to on a bare document shortcut.
    // Without a bound goal never select a track, infer the key's meaning or claim a result.
    // Only veto an exact repetition when the entire visible measured state is identical.
    private static void undeclaredKey(String owner,LoopStore.Call prior,JsonNode before,JsonNode view,ObjectNode result) {
        if (owner==null || !TIME_OR_PERCENT.matcher(owner).find() || !sameFocus(before,view)
                || !WindowTransition.sameVisibleState(before,view)
                || !prior.arguments().path("text").asText("").matches("[a-zA-Z0-9]")) return;
        boolean document=false;
        for (var ref:before.path("refs")) if (ref.path("f").asBoolean()
                && "document".equals(ref.path("k").textValue())
                && ref.path("r").equals(prior.arguments().path("ref"))) document=true;
        if (!document) return;
        for (var row:before.path("sliders")) if (row.hasNonNull("ref")
                && !row.path("adPlaying").asBoolean() && ToolCatalog.validSliderRange(row)) {
            result.put("keyEffect","NO_EFFECT").put("nextStep",ALTERNATIVE);
            return;
        }
    }

    static void readback(List<LoopStore.Call> completed,LoopStore.Call read,ObjectNode result,String owner) {
        for (int i=completed.size()-1;i>=0;i--) {
            var prior=completed.get(i);
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(prior.code())) {
                if (Set.of("open_application","browser_open_in").contains(prior.code())) return;
                continue;
            }
            if (!delivered(prior)) return;
            var key=prior.result().path("keyEffect").asText("");
            if (!key.isEmpty()) result.put("keyEffect",key);
            if ("NO_EFFECT".equals(key)) result.put("nextStep",ALTERNATIVE);
            if ("UNKNOWN".equals(key)) {
                // The key's immediate sample was unavailable. Keep UNKNOWN and the usual same-window
                // read gate so a fresh hover or click is possible, never certify a stale measurement.
                result.put("rangeUnobserved",true);
                return;
            }
            var intent=prior.result().path("adjustment");
            var goal=parse(intent.path("intent").textValue());
            var before=source(completed.subList(0,i),prior.arguments());
            var view=result.path("data");
            if (before==null || !freshTree(completed,read) || !sameView(before,view)
                    || read.ordinal()<=prior.ordinal() || !NativeFeedback.provesWindow(prior,view)) return;
            if (goal==null) {
                if (key.isEmpty() && "hotkey".equals(prior.arguments().path("action").textValue())
                        && completed.subList(i+1,completed.size()).stream().noneMatch(c -> c.request()!=null))
                    undeclaredKey(owner,prior,before,view,result);
                return;
            }
            var initial=reading(goal,before,null);
            var now=initial==null ? null : reading(goal,view,initial);
            boolean adjustmentKey="hotkey".equals(prior.arguments().path("action").textValue());
            if (now==null || !now.contains(goal.target())) {
                if (adjustmentKey) result.put("keyEffect","UNKNOWN").put("rangeUnobserved",true)
                        .put("nextStep","Reveal the measured control and read again. Do not infer an unchanged value.");
                else result.put("measurementUnavailable",true);
                return;
            }
            if (adjustmentKey && key.isEmpty()) {
                boolean changed=initial.value().compareTo(now.value())!=0;
                result.put("keyEffect",changed ? "CHANGED" : "NO_EFFECT");
                if (!changed) result.put("nextStep",ALTERNATIVE);
            }
            var priorProgress=progress(completed,goal,before,initial,i);
            BigDecimal errBefore=goal.target().subtract(initial.value()).abs();
            BigDecimal errAfter=goal.target().subtract(now.value()).abs();
            boolean errorDecreased=errAfter.compareTo(errBefore)<0;
            var updated=priorProgress.record(errorDecreased,method(before,prior.arguments()));
            int attempt=Math.max(intent.path("attempt").asInt(),updated.attempts());
            boolean inTol=within(goal,now.value());
            BigDecimal delta=now.value().subtract(initial.value());
            BigDecimal error=goal.target().subtract(now.value());
            boolean changedAsRequested=delta.signum()!=0 && delta.signum()==goal.target().compareTo(initial.value());
            var evidence=result.putObject("measurement").put("unit",goal.kind()).put("attempt",attempt)
                    .put("value",now.value()).put("remaining",error).put("change",delta)
                    .put("requestedDirection",changedAsRequested).put("inTolerance",inTol)
                    .put("remainingAttempts",updated.remainingAttempts())
                    .put("errorDecreased",errorDecreased)
                    .put("nonDecreasingStreak",updated.nonDecreasingStreak())
                    .put("switchMethodRequired",updated.switchMethodRequired() && !updated.exhausted() && !inTol)
                    .put("stalled",updated.exhaustedByStall());
            if (goal.timed()) {
                long gap=gap(result,goal,now);
                evidence.put("samePositionGapMs",gap).put("samePositionFor2s",gap>=2000);
            }
            return;
        }
    }

    /** A time goal may include another control action after seeking. Checking the last
     * click's receipt or seeing the target pass once cannot prove that the position held.
     * This is only a veto on an otherwise exact single goal, never an identity or ad check. */
    static boolean timeConditionMet(List<LoopStore.Call> calls,int lastRead) {
        var latest=calls.get(lastRead);
        for (int i=lastRead-1;i>=0;i--) {
            var step=calls.get(i);
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(step.code()) || !delivered(step)) continue;
            var goal=parse(step.result().at("/adjustment/intent").textValue());
            if (goal==null || !goal.timed()) continue;
            var first=source(calls.subList(0,i),step.arguments());
            var now=data(latest);
            if (first==null || !sameView(first,now)) return false;
            var previous=reading(goal,first,null);
            var sample=previous==null ? null : reading(goal,now,previous);
            return sample!=null && within(goal,sample.value()) && gap(latest.result(),goal,sample)>=2000;
        }
        return true;
    }

    private static long gap(JsonNode result,Goal goal,Sample sample) {
        if ("clock".equals(goal.kind())) return result.at("/unchangedSamplesMs/clock").asLong();
        var rows=result.at("/data/sliders");
        for (int n=0;n<rows.size();n++)
            if (sample.sameScale(sample(goal,rows.get(n))))
                return result.path("unchangedSamplesMs").path("range:"+(n+1)).asLong();
        return 0;
    }

    private static long endCeiling(OffsetDateTime end) {
        return end.toInstant().toEpochMilli() + (end.getNano()%1_000_000==0 ? 0 : 1);
    }

    /** A pause is often a separate step after a seek. Only report which ranges stayed
     * at the same position. A volume control or a stalled clock does not prove pause. */
    static void sampleRanges(List<LoopStore.Call> completed,LoopStore.Call read,ObjectNode result,
                             OffsetDateTime dispatchedAt,OffsetDateTime finishedAt) {
        if (dispatchedAt==null || finishedAt==null || finishedAt.isBefore(dispatchedAt)
                || !freshTree(completed,read)) return;
        var current=data(read);
        // lastInput in the Agent may outlive a run. Never join timing evidence to another run.
        LoopStore.Call action=null;
        for (var step:completed.reversed()) {
            if ("uia_snapshot".equals(step.code()) || "window_vision_read".equals(step.code())) continue;
            if (ToolCatalog.WINDOW_INPUT_ACTION.equals(step.code())) action=step;
            break;
        }
        if (action==null || !delivered(action) || read.ordinal()<=action.ordinal()
                || !NativeFeedback.provesWindow(action,current)) return;
        var rows=current.path("sliders");
        if (!rows.isArray() && timer(current)==null) return;
        result.put("rangeReadEndMs",endCeiling(finishedAt));
        long now=dispatchedAt.toInstant().toEpochMilli();
        var stable=result.objectNode();
        for (int n=0;n<=Math.min(8,rows.size());n++) {
            var scale=new Goal(n==0?"clock":"range",Integer.toString(n),BigDecimal.ZERO);
            var value=reading(scale,current,null);
            if (value==null) continue;
            long elapsed=0;
            for (var c:completed.reversed()) {
                if (!"uia_snapshot".equals(c.code()) || !NativeFeedback.verifiedRead(c) || !sameView(current,data(c))
                        || current.path("snapshotId").equals(data(c).path("snapshotId"))
                        || !current.at("/reactionTo/snapshotId").equals(data(c).at("/reactionTo/snapshotId"))
                        || !Set.of("FOREGROUND","BACKGROUND").contains(data(c).at("/reactionTo/relation").asText())) break;
                long end=c.result().path("rangeReadEndMs").asLong(-1);
                var measured=reading(scale,data(c),value);
                if (measured==null || measured.value().compareTo(value.value())!=0 || end<=0 || end>now) break;
                elapsed=now-end;
            }
            if (elapsed>=2000) stable.put(n==0?"clock":"range:"+n,elapsed);
        }
        if (!stable.isEmpty()) result.set("unchangedSamplesMs",stable);
    }

    private NativeAdjustment() {}
}
