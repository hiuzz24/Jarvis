package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.KeyboardChord;
import java.util.*;

/** Warn on a repeated path. Block only an attempted repetition against unchanged observations. */
record NativeNavigationCycle(Kind kind, int firstOrdinal, int repeatOrdinal, int period, List<String> recentInputs) {
    NativeNavigationCycle {
        recentInputs = List.copyOf(recentInputs);
    }
    enum Kind { OBSERVED_VIEWS, INPUT_SEQUENCE, UNCHANGED_READBACK, IMAGES_WITHOUT_READBACK }
    private record Visit(String title, String host) {}
    private record Step(String action, String argument, int scrollDirection) {
        // This is the only projection of a step into fresh runtime facts. No argument strings,
        // coordinates, titles or control labels are copied, even for a keyboard shortcut.
        String category() {
            return switch (action) {
                case "hotkey" -> "ctrl+c".equals(argument) ? "copy_shortcut" : "hotkey";
                case "click", "double_click", "type", "type_and_submit", "scroll" -> action;
                default -> throw new IllegalStateException("Unclassified navigation action");
            };
        }

        @Override public String toString() { return "Step[redacted]"; }
    }

    static final String BLOCKED = "LOOP_BLOCKED";
    static final String PARTIAL = "NATIVE_LOOP_BLOCKED";
    static final int MAX_BLOCKS = 3;

    static boolean blocked(LoopStore.Call call) {
        return call.request()==null && "FINAL".equals(call.state())
                && Set.of(ToolCatalog.WINDOW_INPUT_ACTION,"uia_snapshot","window_vision_read").contains(call.code())
                && call.result()!=null
                && BLOCKED.equals(call.result().path("code").asText())
                && call.result().path("effectOccurred").isBoolean() && !call.result().path("effectOccurred").booleanValue();
    }

    /** Count approaches, never rejected proposal ids. This key is transient and is never
     * logged, serialized or sent to the provider. Wording and renewed observation ids
     * are not new approaches. A control, shortcut or route change can be. */
    private record Method(String kind,String operation,String subject,String direction) {
        @Override public String toString() { return "Method[redacted]"; }
    }

    static String methodKey(List<LoopStore.Call> calls,String tool,JsonNode args) {
        var m=method(calls,new LoopStore.Call("",Integer.MAX_VALUE,tool,args,"","","",null,null));
        // No raw method data is logged or persisted.
        return FailureDetails.fingerprint(String.join("\0",m.kind(),m.operation(),m.subject(),m.direction()));
    }

    private static Method method(List<LoopStore.Call> calls,LoopStore.Call step) {
        var args=step.arguments();
        if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(step.code())) {
            return new Method(step.code(),"read",args.path("app").asText().strip().toLowerCase(Locale.ROOT),
                    "window_vision_read".equals(step.code()) ? (args.path("observe_ms").asInt()>0?"motion":"still")
                            : String.valueOf(args.path("offset").asInt(0)));
        }
        String action=args.path("action").asText("");
        String detail="";
        if ("hotkey".equals(action)) {
            try {
                int[] chord=KeyboardChord.parse(args.path("text").asText(""));
                if(chord!=null) detail=Arrays.toString(chord);
            } catch(IllegalArgumentException malformed) { detail="invalid"; }
        } else if("scroll".equals(action)) {
            String direction=args.path("direction").asText(args.path("text").asText("")).toLowerCase(Locale.ROOT);
            detail=Set.of("up","down","left","right").contains(direction) ? direction
                    : Integer.toString(Integer.signum(args.path("steps").asInt()));
        }
        if (args.hasNonNull("x"))return new Method("image",action,"point",detail);
        String subject="";
        for(var read:calls.reversed()) {
            if (read.ordinal()>=step.ordinal() || !"uia_snapshot".equals(read.code()) || read.result()==null)continue;
            var data=read.result().path("data");
            if(!data.path("snapshotId").equals(args.path("snapshot_id")) ||
                    !data.path("bindingId").equals(args.path("binding_id")))continue;
            for(var ref:data.path("refs")) if(ref.path("r").equals(args.path("ref"))) {
                subject=ref.path("k").asText()+"|"+ref.path("n").asText().strip();
                break;
            }
            break;
        }
        return new Method("input",action,subject,detail);
    }

    private static Set<Method> stalled(List<LoopStore.Call> calls) {
        var methods=new HashSet<Method>();
        for(int i=0;i<calls.size();i++) {
            var c=calls.get(i);
            if(blocked(c)) { methods.add(method(calls,c));continue; }
            if (!methods.isEmpty() && provedProgress(calls,i)) methods.clear();
        }
        return methods;
    }

    // A new id, a reread, a receipt without a changed screen, a cycle and prose are not progress.
    private static boolean provedProgress(List<LoopStore.Call> calls,int i) {
        var c=calls.get(i);
        if (!"uia_snapshot".equals(c.code()) || !NativeFeedback.verifiedRead(c)) return false;
        var history=calls.subList(0,i+1);
        var feedback=NativeFeedback.latest(history);
        return feedback!=null && feedback.after()==c && !feedback.needsRead()
                && feedback.transition()==dev.jarvis.shared.protocol.WindowTransition.EXPECTED
                && NativeFeedback.provesWindow(feedback.action(),c.result().path("data"))
                && feedback.before()!=null && !sameVisibleState(feedback.before().result().path("data"),c.result().path("data"))
                && detect(history)==null;
    }

    static int progressAfter(List<LoopStore.Call> calls,int watermark) {
        for (int i=calls.size()-1;i>=0 && calls.get(i).ordinal()>watermark;i--) {
            if (!provedProgress(calls,i)) continue;
            var proof=NativeFeedback.latest(calls.subList(0,i+1));
            // A new tree of an already proven result must not refresh the retry allowance.
            int first=i;
            for(int j=i-1;j>=0 && calls.get(j).ordinal()>proof.action().ordinal();j--)
                if (provedProgress(calls,j))first=j;
            return calls.get(first).ordinal()>watermark ? calls.get(first).ordinal():-1;
        }
        return -1;
    }

    static boolean readOnly(List<LoopStore.Call> calls,LoopStore.Run run) {
        return NativeRecovery.report(run) || readOnly(calls);
    }

    static int blocks(List<LoopStore.Call> calls) { return stalled(calls).size(); }

    static int including(List<LoopStore.Call> calls,LoopStore.Call rejected) {
        var methods=stalled(calls);
        methods.add(method(calls,rejected));
        return methods.size();
    }

    static boolean lastTurn(List<LoopStore.Call> calls,int alreadySent,int toolCalls) {
        return (alreadySent>=LoopStore.MAX_MODEL_REQUESTS-1 || toolCalls>=LoopStore.MAX_TOOL_CALLS)
                && blocks(calls)>0;
    }

    static boolean readOnly(List<LoopStore.Call> calls) {
        return blocks(calls)>=MAX_BLOCKS || ignoredWarnings(calls)>=MAX_IGNORED;
    }

    // Independent of MAX_BLOCKS: four rejected proposals can all be the same method.
    static final int MAX_IGNORED = 4;
    private record Section(String app,String title,String host,int offset) {}
    private static final java.util.regex.Pattern COUNTER =
            java.util.regex.Pattern.compile("\\(\\s*\\d+\\s*\\)|\\[\\s*\\d+\\s*]|\\d+");

    static int ignoredWarnings(List<LoopStore.Call> calls) {
        int n=0;
        var seen=new HashSet<Section>();
        for (var c:calls) {
            if (blocked(c)) { n++; continue; }
            if (OwnerWebLaunch.deliveredStep(c)) { n=0; continue; }
            if (!"uia_snapshot".equals(c.code()) || !NativeFeedback.verifiedRead(c)
                    || !NativeFeedback.freshId(calls,c)) continue;
            var view=c.result().path("data");
            // Remember every visited section across the run, even after a delivered step.
            String title=COUNTER.matcher(view.path("title").asText("")).replaceAll("").strip();
            var section=new Section(view.path("app").asText(),title,
                    view.path("pageHostHash").asText(),view.path("offset").asInt());
            if (seen.add(section)) n=0;
        }
        return n;
    }

    /** Check only a step of a cycle already included in the model's runtime facts.
     * The snapshot and its target must match the earlier visit, except for renewable opaque IDs.
     * A different visible paragraph, scroll percentage, focus, range, control or page is progress. */
    static boolean wouldRepeat(List<LoopStore.Call> history, JsonNode proposal) {
        if (proposal==null || proposal.hasNonNull("x") || proposal.hasNonNull("y")) return false;
        var calls=history.stream().filter(c -> !blocked(c)).toList();
        var cycle=detect(calls);
        if (cycle==null || calls.isEmpty()) return false;
        var last=calls.getLast();
        if (!"uia_snapshot".equals(last.code())) return false;
        var now=last.result().path("data");
        var proposedTarget=target(now,proposal);
        if (proposedTarget==null) return false;
        for (int i=0; i+1<calls.size(); ++i) {
            var read=calls.get(i);
            if (read.ordinal()<cycle.firstOrdinal()-1 || !"uia_snapshot".equals(read.code()) || read.result()==null
                    || !"verified".equals(read.result().path("status").asText())) continue;
            var then=read.result().path("data");
            var action=calls.get(i+1);
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code()) || action.result()==null
                    || issued(action.arguments(),action.result(),action.result().path("data"))==null
                    || !sameAction(action.arguments(),proposal)) continue;
            var previous=target(then,action.arguments());
            if (previous!=null && previous.equals(proposedTarget) && sameVisibleState(then,now)) return true;
        }
        return false;
    }

    private static boolean sameAction(JsonNode old, JsonNode next) {
        // Ignore caller IDs, never ignore a changed input, link classification or consequence.
        if (old.hasNonNull("x") || old.hasNonNull("y")) return false;
        for (String k : List.of("action","text","steps","direction","effect_class","consequence","link_kind"))
            if (!old.path(k).equals(next.path(k))) return false;
        return true;
    }

    private static JsonNode target(JsonNode view,JsonNode action) {
        if (!"OK".equals(view.path("status").asText()) || !view.path("refs").isArray()
                || !view.path("bindingId").isTextual() || !view.path("snapshotId").isTextual()
                || !view.path("bindingId").equals(action.path("binding_id"))
                || !view.path("snapshotId").equals(action.path("snapshot_id"))) return null;
        JsonNode selected=null;
        for (var ref:view.path("refs")) if (ref.path("r").equals(action.path("ref"))) {
            if (selected!=null || ref.path("n").asText("").isBlank() || ref.path("k").asText("").isBlank()) return null;
            selected=ref;
        }
        if (selected==null) return null;
        for (var ref:view.path("refs")) if (ref!=selected && ref.path("n").equals(selected.path("n"))
                && ref.path("k").equals(selected.path("k"))) return null;
        return withoutId(selected);
    }

    private static JsonNode withoutId(JsonNode node) {
        if (!node.isObject()) return node;
        return ((com.fasterxml.jackson.databind.node.ObjectNode)node.deepCopy()).without("r");
    }

    static boolean equivalent(JsonNode first,JsonNode action,JsonNode current,JsonNode next) {
        if (!sameAction(action,next)) return false;
        var target=target(first,action);
        if (!sameVisibleState(first,current)) return false;
        if (target!=null) return target.equals(target(current,next));
        // An unnamed or repeated label is not identity. In an identical ordered view an
        // unchanged position is enough to refuse a replay, never to authorize one.
        for (int i=0;i<first.path("refs").size();i++)
            if (first.path("refs").get(i).path("r").equals(action.path("ref"))
                    && current.path("refs").get(i).path("r").equals(next.path("ref"))) return true;
        return false;
    }

    static boolean sameVisibleState(JsonNode a,JsonNode b) {
        return dev.jarvis.shared.protocol.WindowTransition.sameVisibleState(a,b);
    }

    static NativeNavigationCycle detect(List<LoopStore.Call> calls) {
        var visits = new ArrayList<Visit>();
        var visitIds = new ArrayList<Integer>();
        var actions = new ArrayList<Step>();
        var actionIds = new ArrayList<Integer>();
        String app = "";
        boolean moved = false;
        Visit currentView = null;
        int sameViewStart = 0;
        for (var c : calls) {
            if (blocked(c)) continue; // a server refusal cannot count as progress or reset the trail
            var result = c.result();
            if (!"FINAL".equals(c.state()) || result == null) return null;
            var data = result.path("data");
            if ("window_vision_read".equals(c.code()) && "verified".equals(result.path("status").asText())) continue;
            if ("uia_snapshot".equals(c.code()) && "verified".equals(result.path("status").asText())
                    && "OK".equals(data.path("status").asText()) && !data.path("app").asText("").isBlank()) {
                String observed = data.path("app").asText();
                if (!observed.equals(app)) {
                    visits.clear(); visitIds.clear(); actions.clear(); actionIds.clear();
                    app = observed;
                    moved = false;
                }
                var place = new Visit(data.path("title").asText("").strip(), data.path("pageHostHash").asText(""));
                if (!place.equals(currentView)) {
                    currentView = place;
                    sameViewStart = actions.size();
                }
                if (!place.title().isEmpty() && (visits.isEmpty() || moved && !place.equals(visits.getLast()))) {
                    visits.add(place);
                    visitIds.add(c.ordinal());
                    moved = false;
                }
                continue;
            }
            if (ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code()) && !app.isEmpty()) {
                var step = issued(c.arguments(), result, data);
                // A draft is not a navigation step. Keep only a complete-field replacement pair.
                if (step != null && "type".equals(step.action()) &&
                        (actions.isEmpty() || !selectAll(actions.getLast()))) step = null;
                if (step != null) {
                    actions.add(step);
                    actionIds.add(c.ordinal());
                    moved = true;
                    continue;
                }
            }
            // A refusal, private surface, interrupted operation or unrelated tool breaks the pattern.
            app = "";
            currentView = null;
            visits.clear(); visitIds.clear(); actions.clear(); actionIds.clear();
            moved = false;
        }
        int n = visits.size();
        for (int width = 2; width * 2 <= n; width++) {
            if (repeats(visits, width))
                return hint(Kind.OBSERVED_VIEWS, visitIds, width, actions);
        }
        n = actions.size();
        for (int width = 2; width * 2 <= n; width++) {
            if (!repeats(actions, width)) continue;
            var last = actions.subList(n-width,n);
            if (width == 2 && sameViewStart <= n - 4 && currentView != null && !currentView.title().isEmpty()
                    && selectAll(last.getFirst()) && "type".equals(last.getLast().action()))
                return hint(Kind.INPUT_SEQUENCE, actionIds, width, actions);
            if (last.stream().anyMatch(step -> "type_and_submit".equals(step.action()))
                    && last.stream().anyMatch(step -> "click".equals(step.action()) || "double_click".equals(step.action())))
                return hint(Kind.INPUT_SEQUENCE, actionIds, width, actions);
        }
        return null;
    }

    private static NativeNavigationCycle hint(Kind kind, List<Integer> ids, int period, List<Step> actions) {
        // Ordinals identify the repeat in receipts, but may not be visible in model history.
        int n = ids.size();
        var trail = actions.subList(Math.max(0, actions.size() - 8), actions.size()).stream()
                .map(Step::category).toList();
        return new NativeNavigationCycle(kind, ids.get(n - 2 * period), ids.get(n - period), period, trail);
    }

    private static boolean repeats(List<?> items, int width) {
        int end = items.size();
        return items.subList(end - 2 * width, end - width).equals(items.subList(end - width, end));
    }

    private static boolean selectAll(Step step) {
        return "hotkey".equals(step.action()) && KeyboardChord.isSelectAll(step.argument());
    }

    private static Step issued(JsonNode args, JsonNode result, JsonNode data) {
        if (args == null || result.path("stop").asBoolean(false) || result.path("effectOccurred").isBoolean()
                && !result.path("effectOccurred").asBoolean()) return null;
        String status = result.path("status").asText();
        String receipt = data.path("status").asText();
        if (!(("verified".equals(status) && "VERIFIED".equals(receipt))
                || ("unknown".equals(status) && "SENT_UNVERIFIED".equals(receipt)))) return null;
        String action = args.path("action").asText();
        String text = args.path("text").asText("");
        return switch (action) {
            case "type" -> !text.isBlank() && (!data.has("typedStatus") || "COMPLETE".equals(data.path("typedStatus").asText()))
                    ? new Step(action,text,0) : null;
            case "type_and_submit" -> !text.isBlank() && "COMPLETE".equals(data.path("typedStatus").asText())
                    && "SENT".equals(data.path("submitStatus").asText()) ? new Step(action,text,0) : null;
            case "hotkey" -> new Step(action,text.toLowerCase(Locale.ROOT),0);
            case "click", "double_click" -> new Step(action,"",0);
            case "scroll" -> new Step(action,text,Integer.signum(args.path("steps").asInt()));
            default -> null;
        };
    }
}
