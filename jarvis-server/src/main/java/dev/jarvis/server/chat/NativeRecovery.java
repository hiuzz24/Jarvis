package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.*;

/** Pure retry policy. Only structural markers go to repair_fingerprints. Never store a response,
 * a key, an observation or a provider-chosen field name here. No marker is authority to dispatch. */
final class NativeRecovery {
    static final int MAX_TOTAL=12, MAX_SAME=3, MAX_FORMAT_REASKS=2;
    private static final String PREFIX="nr1|";
    private NativeRecovery() {}

    enum Site {
        PROVIDER, WORKER, RECONCILE, RESERVATION, PAYLOAD, VISION, PRESENTATION, FINAL,
        CALL_ID, ADDRESS, WINDOW, READ_REQUIRED, BATCH, ARGUMENTS, TOOL, EDIT, HISTORY,
        DUPLICATE, DISPATCH, TARGET, PERMIT, WEB, DOCUMENT, OBSERVATION, RECEIPT, NAVIGATION, EFFECT
    }

    enum Step {
        FORMAT("Invalid reply. Submit one complete valid response. Nothing from that response ran."),
        SINGLE("One action only per turn. No call in that batch was sent."),
        ARGUMENT("Correct this field using the schema. Use a fresh call id."),
        CHANGE("Choose a different allowed action. Do not repeat the refused step."),
        LINK("Use an allowed public link or read the permitted document. Never bypass a restriction."),
        READ("Read the same permitted target again or use another authorized observation."),
        UIA("Use uia_snapshot on the same target. Do not request the unavailable image again."),
        ADDRESS("Only uia_snapshot on the required window selector is permitted until the address is verified."),
        UNCERTAIN("Effect unknown. Observe the same target before deciding. Never replay the input."),
        BRIEF("Rewrite only the brief. Do not use tools."),
        FINAL("Correct the answer once using verified facts only. State what is missing. No tools."),
        REPORT("Report only the verified part and what is missing. No tools. Do not claim completion."),
        DB("Wait for the current transaction."), LOCAL("Wait for the current step."),
        CLOUD("Retry the model turn after the delay. Never repeat an input."),
        QUOTA("Wait for the minute limit."), VISION("Wait before revalidating the pending observation.");

        final String hint;
        Step(String hint) { this.hint=hint; }
        boolean delayed() { return this==DB || this==LOCAL || this==CLOUD || this==QUOTA || this==VISION; }
    }

    // Code, reason and site are chosen by the Server, never interpolated from exception messages.
    record Event(int total,int request,int watermark,Site site,String code,String field,String route,Step step,
                 long due,int streak,boolean blocked,boolean report) {
        String marker() {
            return PREFIX+total+"|"+request+"|"+watermark+"|"+site+"|"+code+"|"+field+"|"+route+"|"+step
                    +"|"+due+"|"+streak+"|"+blocked+"|"+report;
        }
        static Event read(String marker) {
            var a=marker.split("\\|",-1);
            return new Event(Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]),Site.valueOf(a[4]),
                    a[5],a[6],a[7],Step.valueOf(a[8]),Long.parseLong(a[9]),Integer.parseInt(a[10]),
                    Boolean.parseBoolean(a[11]),Boolean.parseBoolean(a[12]));
        }
        String wire() { return blocked ? NativeNavigationCycle.BLOCKED : code; }
        String next() { return report ? Step.REPORT.hint : blocked ? Step.CHANGE.hint : step.hint; }
        ObjectNode receipt(ObjectNode data) {
            data.put("code",wire()).put("retryable",!report && step!=Step.UNCERTAIN);
            if (blocked && !code.equals(wire())) data.put("cause",code);
            if (!field.isEmpty()) data.put("field",field);
            if (report || !data.hasNonNull("nextStep")) data.put("nextStep",next());
            if (step==Step.UIA) data.put("nextObservation","uia_snapshot");
            if (step==Step.UNCERTAIN) data.put("requiresObservation",true);
            return data;
        }
    }

    static List<Event> history(Set<String> repairs) {
        if (repairs==null || repairs.isEmpty()) return List.of();
        return repairs.stream().filter(s->s.startsWith(PREFIX)).map(Event::read)
                .sorted(Comparator.comparingInt(Event::total)).toList();
    }
    static Event latest(LoopStore.Run run) {
        var events=history(run.repairs());
        return events.isEmpty()?null:events.getLast();
    }
    static boolean due(LoopStore.Run run,long now) {
        var last=latest(run);
        return last==null || last.due()<=now;
    }
    static boolean report(LoopStore.Run run) {
        return history(run.repairs()).stream().anyMatch(Event::report);
    }
    static boolean finalOnly(LoopStore.Run run) {
        return report(run) || run.repairs().contains("FINAL_REPLY_REWRITE")
                || history(run.repairs()).stream().anyMatch(e->e.step()==Step.FINAL);
    }
    static boolean spentFinal(LoopStore.Run run) {
        return history(run.repairs()).stream().anyMatch(e->(e.report() || e.step()==Step.FINAL || e.step()==Step.BRIEF)
                && e.request()<run.requests());
    }

    private static String field(String path) {
        if(path==null || !path.startsWith("$."))return "";
        String field=path.substring(2).split(":",2)[0];
        return switch (field) {
            case "text","action","ref","target_ref","binding_id","snapshot_id","app","url","appKey","browser",
                 "surface_id","effect_class","adjust_to","action_label","link_kind","site_name","question",
                 "x","y","delta","offset","limit","query","observe_ms","goal","mode","tab_id","selector" -> field;
            default -> "";
        };
    }
    private static String method(List<LoopStore.Call> calls,Site site,String tool,JsonNode args) {
        // Scope physical failures to the observed route. Group malformed requests by schema,
        // so changing wording, refs or ids cannot clear an argument streak.
        if ((site==Site.OBSERVATION || site==Site.RECEIPT) && args!=null)
            return NativeNavigationCycle.methodKey(calls,tool,args);
        String action=args==null ? "" : args.path("action").asText("");
        return FailureDetails.fingerprint(Objects.toString(tool,"")+"|"+action);
    }
    static String providerCode(String code,String diagnostic) {
        String cause=FailureDetails.nativeCause(diagnostic);
        if (!"OTHER_DIAGNOSTIC".equals(cause) && "PROVIDER_RESPONSE_INVALID".equals(code)) return cause;
        return switch(Objects.toString(code,"")) {
            case "PROVIDER_RESPONSE_INVALID","PROVIDER_RESPONSE_TRUNCATED","PROVIDER_TIMEOUT","PROVIDER_UNAVAILABLE",
                 "PROVIDER_OVERLOADED","PROVIDER_RATE_LIMIT","PROVIDER_REQUEST_REJECTED","NATIVE_DB_UNAVAILABLE",
                 "NATIVE_PROVIDER_FAILED","CLOUD_RATE_LIMIT","VISION_PROVIDER_FAILED","INVALID_IMAGE",
                 "VISION_REVALIDATION_UNAVAILABLE","VISION_FAILED" -> code;
            default -> "NATIVE_PROVIDER_FAILED";
        };
    }
    static Step providerStep(String code) {
        return switch (Objects.toString(code,"")) {
            case "CLOUD_RATE_LIMIT" -> Step.QUOTA;
            case "PROVIDER_TIMEOUT","PROVIDER_UNAVAILABLE","PROVIDER_OVERLOADED","PROVIDER_RATE_LIMIT","NATIVE_PROVIDER_FAILED" -> Step.CLOUD;
            case "NATIVE_DB_UNAVAILABLE" -> Step.DB;
            default -> Step.FORMAT;
        };
    }

    private static int delayLimit(Step step,String code) {
        // Preserve the previous two retries for a missing model answer. Infrastructure gets 2/4/8s.
        return step==Step.CLOUD && Set.of("PROVIDER_TIMEOUT","PROVIDER_OVERLOADED","PROVIDER_UNAVAILABLE").contains(code)?2:3;
    }

    static Event decide(LoopStore.Run r,List<LoopStore.Call> calls,Site site,String code,Step step,
                        String tool,JsonNode args,String path,long now) {
        var events=history(r.repairs());
        int progress=events.isEmpty() ? -1 : NativeNavigationCycle.progressAfter(calls,events.getFirst().watermark());
        int ordinal=calls.stream().filter(c->c.result()!=null).mapToInt(LoopStore.Call::ordinal).max().orElse(-1);
        String route=method(calls,site,tool,args),field=field(path);
        int same=1,formats=0,empties=0,waiting=0;
        for(var e:events) {
            if (e.watermark()<progress)continue;
            if (e.code().equals(code) && e.field().equals(field) && e.route().equals(route)) same++;
            if(e.step()==Step.FORMAT)formats++;
            if("EMPTY_REPLY".equals(e.code()))empties++;
            if(e.step()==step && e.route().equals(route) && e.site()==site) waiting++;
        }
        boolean report=events.size()+1>=MAX_TOTAL || step==Step.REPORT
                || step==Step.FORMAT && (formats>=MAX_FORMAT_REASKS || "EMPTY_REPLY".equals(code)&&empties>=1)
                || step.delayed() && waiting>=delayLimit(step,code);
        boolean blocked=step!=Step.ADDRESS && !step.delayed() && step!=Step.FORMAT && step!=Step.FINAL && step!=Step.UNCERTAIN
                && (same>=MAX_SAME || site==Site.DUPLICATE || NativeNavigationCycle.BLOCKED.equals(code));
        long due=step.delayed()&&!report ? now+(2000L<<waiting) : 0;
        return new Event(events.size()+1,r.requests(),ordinal,site,code,field,route,step,due,same,blocked,report);
    }

    /** Lock a repeatedly failing device method, not every possible fix to an invalid field. */
    static boolean locked(LoopStore.Run run,List<LoopStore.Call> calls,String tool,JsonNode args) {
        var events=history(run.repairs());
        if (events.isEmpty())return false;
        String route=NativeNavigationCycle.methodKey(calls,tool,args);
        return events.stream().anyMatch(e->e.blocked() && e.route().equals(route)
                && (e.site()==Site.OBSERVATION || e.site()==Site.RECEIPT)
                && NativeNavigationCycle.progressAfter(calls,e.watermark())<0);
    }

    /** A rejected sibling is not a state change. A failed read cannot resolve an uncertain input. */
    static boolean needsRead(List<LoopStore.Call> calls) {
        for (int i=calls.size()-1;i>=0;i--) {
            var c=calls.get(i);
            if (c.result()==null || !c.result().path("uncertainDispatch").asBoolean())continue;
            for(int j=i+1;j<calls.size();j++) {
                var read=calls.get(j);
                if (NativeFeedback.verifiedRead(read) && NativeFeedback.freshId(calls,read)) {
                    var view=read.result().path("data");
                    if (NativeFeedback.provesWindow(c,view)
                            || c.arguments().hasNonNull("binding_id") && c.arguments().get("binding_id").equals(view.path("bindingId")))
                        return false;
                }
                if ("surface_pointer".equals(c.code()) && "surface_snapshot".equals(read.code()) && read.request()!=null
                        && read.result()!=null && "verified".equals(read.result().path("status").textValue())
                        && c.arguments().path("surface_id").equals(read.arguments().get("surface_id"))) return false;
            }
            return true;
        }
        return false;
    }
}
