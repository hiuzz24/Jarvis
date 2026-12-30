package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Browser history is scoped to this run, device and Agent-attested window. No navigation is issued here. */
final class BrowserReturn {
    static final String ONLY="BROWSER_BACK_ONLY";
    static final String FAILED="BROWSER_RETURN_UNVERIFIED";
    static final String NOTICE="Đã sang miền chưa xác minh. Chỉ được quay lại một lần.";
    private static final Logger LOG=LoggerFactory.getLogger(BrowserReturn.class);
    private BrowserReturn() {}

    static boolean back(JsonNode args) {
        if (args==null || !"hotkey".equals(args.path("action").textValue())
                || !NativeFeedback.noPixelCoordinates(args) || args.hasNonNull("link_kind")) return false;
        try {
            return Arrays.equals(KeyboardChord.parse(args.path("text").asText("")),new int[]{0x12,0x25});
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static boolean witness(JsonNode prior,JsonNode now) {
        return prior!=null && prior.path("webWindowKey").asText("").matches("ww_[a-f0-9]{32}")
                && prior.path("webWindowKey").equals(now.path("webWindowKey"))
                && !prior.path("app").asText("").isBlank() && prior.path("app").equals(now.path("app"))
                && !prior.path("snapshotId").equals(now.path("snapshotId"))
                && !"OTHER_PROCESS".equals(now.path("focus").textValue())
                && "FOREGROUND".equals(now.at("/reactionTo/relation").textValue());
    }

    private static boolean checked(LoopStore.Call c,LoopStore.Call read,JsonNode current) {
        if (c==null || c.ordinal()>=read.ordinal() || !"uia_snapshot".equals(c.code())
                || c.request()==null || c.target()==null || !c.target().equals(read.target())
                || !NativeFeedback.verifiedRead(c) || c.result().has("backOnly")) return false;
        var page=c.result().path("data");
        return WebReadback.readable(page) && c.result().path("checkedWebHost").equals(page.path("pageHostHash"))
                && page.path("webWindowKey").equals(current.path("webWindowKey"))
                && page.path("app").equals(current.path("app"));
    }

    private static boolean known(List<LoopStore.Call> calls,LoopStore.Call read,JsonNode current) {
        for (var c:calls) if (checked(c,read,current)
                && BrowserLinkPolicy.sameHost(c.result().at("/data/pageHost").textValue(),current.path("pageHost").textValue()))
            return true;
        return false;
    }

    private static boolean linked(List<LoopStore.Call> calls,LoopStore.Call action,LoopStore.Call read,
                                  JsonNode prior,ObjectNode result) {
        var now=result.path("data");
        return action!=null && action.ordinal()<read.ordinal() && read.request()!=null
                && "uia_snapshot".equals(read.code()) && ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())
                && OwnerWebLaunch.deliveredStep(action) && Objects.equals(read.target(),action.target())
                && witness(prior,now) && NativeFeedback.provesWindow(action,now)
                && NativeFeedback.freshId(calls,new LoopStore.Call(read.id(),read.ordinal(),read.code(),read.arguments(),
                    read.fingerprint(),read.target(),"FINAL",read.request(),result));
    }

    private static JsonNode target(JsonNode prior,JsonNode args) {
        JsonNode found=null;
        for (var ref:prior.path("refs")) if (args.path("ref").equals(ref.path("r"))) {
            if (found!=null) return null;
            found=ref;
        }
        return found;
    }

    // Only schema enums, never the accessible name, document title or a URL with a path.
    record Control(String kind, String scope) {}
    static Control control(LoopStore.Call action, JsonNode before) {
        if (action==null || before==null || action.result()==null
                || !ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())) return null;
        var args=action.arguments();
        var ref=target(before,args);
        if (ref==null) return null;
        if (back(args)) return new Control("ALT_LEFT","BROWSER");
        if (!"button".equals(ref.path("k").textValue()) || !"click".equals(args.path("action").textValue())
                || !NativeFeedback.noPixelCoordinates(args) || args.hasNonNull("link_kind")
                || action.result().has("matchedLinkHostHash")) return null;
        String scope=action.result().at("/data/buttonScope").asText();
        return new Control("BUTTON",Set.of("DOCUMENT","BROWSER").contains(scope) ? scope : "UNKNOWN");
    }

    // Called only for a changed host without a verified link or address/query submission.
    static String changed(String owner,List<LoopStore.Call> calls,LoopStore.Call action,
                          LoopStore.Call read,ObjectNode result) {
        var current=result.path("data");
        if (action==null || WebReadback.locked(owner)) return OwnerWebLaunch.REDIRECT;
        var prior=OwnerWebLaunch.boundWindow(action,calls);
        if (!WebReadback.readable(prior) || !WebReadback.readable(current) || control(action,prior)==null)
            return OwnerWebLaunch.REDIRECT;
        boolean source=calls.stream().anyMatch(c->c.ordinal()<action.ordinal() && checked(c,read,current)
                && c.result().path("data").equals(prior));
        if (!source || !linked(calls,action,read,prior,result)) return OwnerWebLaunch.REDIRECT;
        if (PublicNavigation.lookalike(prior.path("pageHost").textValue(),current.path("pageHost").textValue()))
            return WebReadback.ALTERNATIVE;
        if (known(calls,read,current)) return null;
        return restrict(result) ? ONLY : FAILED;
    }

    // Rebuild, never subtract from a page. Keep only the original opaque identifiers and one
    // genuine, routine hotkey anchor. Classify against the unredacted context before discarding it.
    private static boolean restrict(ObjectNode result) {
        var raw=result.path("data");
        var args=result.objectNode().put("action","hotkey").put("text","alt+left").put("effect_class","LOCAL_UI")
                .put("binding_id",raw.path("bindingId").asText()).put("snapshot_id",raw.path("snapshotId").asText());
        for (var row:raw.path("refs")) {
            String ref=row.path("r").asText();
            if (!ref.matches("u[1-9][0-9]*") || target(raw,args.put("ref",ref))==null
                    || WindowInputSafety.classify(raw,args)!=WindowInputSafety.Tier.ROUTINE) continue;
            var minimal=result.objectNode().put("status","OK").put("app",raw.path("app").textValue())
                    .put("bindingId",args.path("binding_id").textValue()).put("snapshotId",args.path("snapshot_id").textValue())
                    .put("pageHostHash",raw.path("pageHostHash").textValue()).put("webWindowKey",raw.path("webWindowKey").textValue());
            minimal.putObject("reactionTo").put("relation","FOREGROUND")
                    .put("snapshotId",raw.at("/reactionTo/snapshotId").textValue());
            minimal.putArray("refs").addObject().put("r",ref).put("k",row.path("k").asText());
            result.removeAll();
            result.put("status","verified").put("code","AGENT_READBACK").put("goalVerified",false)
                    .put("backOnly",true).put("effectOccurred",false).put("unverifiedHost",raw.path("pageHost").textValue())
                    .set("data",minimal);
            return true;
        }
        return false;
    }

    /** Only these constants go into the model's history. The current binding is offered separately. */
    static JsonNode history(JsonNode result) {
        if (result!=null && result.at("/data/pendingLink").isObject())
            return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                    .put("status","unknown").put("code","PUBLIC_LINK_LOADING").put("goalVerified",false);
        if (result==null || !result.path("backOnly").asBoolean()) return result;
        return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("status","restricted").put("code",ONLY).put("goalVerified",false)
                .put("nextStep","Unverified site. Only Alt+Left once, then verify the return.");
    }

    record Pending(LoopStore.Call screen,LoopStore.Call attempt) {
        boolean active() { return screen!=null; }
        private JsonNode page() { return screen.result().path("data"); }

        ObjectNode action() {
            return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                    .put("binding_id",page().path("bindingId").textValue())
                    .put("snapshot_id",page().path("snapshotId").textValue())
                    .put("ref",page().at("/refs/0/r").textValue())
                    .put("action","hotkey").put("text","alt+left").put("effect_class","LOCAL_UI");
        }

        private boolean exactBack(JsonNode args) {
            if (!back(args)) return false;
            var expected=action();
            for (var key:List.of("binding_id","snapshot_id","ref","effect_class"))
                if (!expected.path(key).equals(args.path(key))) return false;
            if (args.hasNonNull("consequence") && !"NONE".equals(args.path("consequence").textValue())) return false;
            var keys=args.fieldNames();
            while (keys.hasNext()) {
                String key=keys.next();
                if (args.hasNonNull(key) && !expected.has(key) && !"consequence".equals(key)) return false;
            }
            return true;
        }

        boolean permits(String id,String tool,JsonNode args) {
            if (!active()) return true;
            if (args==null || !args.isObject()) return false;
            if (ToolCatalog.WINDOW_INPUT_ACTION.equals(tool))
                return (attempt==null || !"FINAL".equals(attempt.state()) && attempt.id().equals(id))
                        && exactBack(args);
            return "uia_snapshot".equals(tool) && attempt!=null && exactBack(attempt.arguments())
                    && Objects.equals(screen.target(),attempt.target()) && OwnerWebLaunch.deliveredStep(attempt)
                    && id!=null && id.startsWith(LoopCoordinator.LOOK_PREFIX) && args.size()==1
                    && screen.arguments().path("app").equals(args.path("app"));
        }

        String pin(JsonNode observed) {
            return active() && page().equals(observed) ? page().path("pageHostHash").textValue() : null;
        }

        String verify(String owner,List<LoopStore.Call> calls,LoopStore.Call read,ObjectNode result) {
            var current=result.path("data");
            String from=screen.result().path("unverifiedHost").textValue();
            String to=WebReadback.readable(current)?current.path("pageHost").textValue():null;
            boolean ok=!WebReadback.locked(owner) && "verified".equals(result.path("status").textValue())
                    && to!=null && !PublicNavigation.lookalike(from,to) && !BrowserLinkPolicy.sameHost(from,to)
                    && permits(read.id(),read.code(),read.arguments())
                    && Objects.equals(OwnerWebLaunch.precedingAction(calls,read),attempt)
                    && linked(calls,attempt,read,page(),result) && known(calls,read,current);
            LOG.info("NEXA web return kind=ALT_LEFT scope=BROWSER oldHost={} actualHost={} verdict={}",
                    from,to,ok ? "RESTORED" : FAILED);
            if (!ok) return FAILED;
            result.put("backVerified",true).put("checkedWebHost",current.path("pageHostHash").textValue());
            WebReadback.routeOnly(owner,calls,result);
            return null;
        }
    }

    // Persisted single-use barrier. A rejected/cancelled sibling cannot reset it, nor can a reconnect.
    static Pending pending(List<LoopStore.Call> calls) {
        LoopStore.Call screen=null,attempt=null;
        for (var c:calls) {
            if ("uia_snapshot".equals(c.code()) && "FINAL".equals(c.state()) && c.result()!=null) {
                if (c.result().path("backVerified").asBoolean()) { screen=null; attempt=null; }
                if (c.result().path("backOnly").asBoolean()) { screen=c; attempt=null; }
            }
            if (screen!=null && attempt==null && ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code())
                    && (c.request()!=null || !"FINAL".equals(c.state()))) attempt=c;
        }
        return new Pending(screen,attempt);
    }
}
