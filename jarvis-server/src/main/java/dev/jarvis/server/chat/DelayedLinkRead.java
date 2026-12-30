package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.PendingPublicLink;
import dev.jarvis.shared.protocol.ToolCatalog;

import java.util.List;

/** Continue an attested pending public navigation with reads only.
 * The click receipt and every retry live in the normal, durable loop journal. */
final class DelayedLinkRead {
    private DelayedLinkRead() {}

    static boolean loading(LoopStore.Call c) {
        return c!=null && c.request()!=null && "FINAL".equals(c.state())
                && ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code()) && c.result()!=null
                && "SENT_UNVERIFIED".equals(c.result().path("code").textValue())
                && "TRACKED".equals(c.result().at("/data/targetState").textValue())
                && PendingPublicLink.valid(c.result().path("data")) && OwnerWebLaunch.deliveredStep(c);
    }

    static LoopStore.Call source(List<LoopStore.Call> calls,LoopStore.Call read) {
        var clicked=OwnerWebLaunch.precedingAction(calls,read);
        return loading(clicked) ? clicked : null;
    }

    private static JsonNode origin(LoopStore.Call click,List<LoopStore.Call> calls) {
        var before=OwnerWebLaunch.boundWindow(click,calls);
        if (!WebReadback.readable(before) || !OwnerWebLaunch.isLink(click.arguments(),before)
                || !"PUBLIC_READING".equals(click.arguments().path("link_kind").textValue())) return null;
        for (var item:calls.reversed()) {
            if (item.ordinal()>=click.ordinal() || !"uia_snapshot".equals(item.code())) continue;
            if (!NativeFeedback.verifiedRead(item) || !item.result().path("data").equals(before)) return null;
            return item.result().path("checkedWebHost").equals(before.path("pageHostHash"))
                    && NativeFeedback.freshId(calls,item) ? before : null;
        }
        return null;
    }

    static String token(LoopStore.Call click,List<LoopStore.Call> calls) {
        var before=origin(click,calls);
        return before==null ? null : PendingPublicLink.token(before.path("webWindowKey").textValue(),
                before.path("snapshotId").textValue());
    }

    static boolean authorized(String owner,List<LoopStore.Call> calls,LoopStore.Call click,
                              JsonNode dispatched,JsonNode result) {
        var data=result.path("data");
        if (!"unknown".equals(result.path("status").textValue())
                || !"SENT_UNVERIFIED".equals(result.path("code").textValue()) || result.path("stop").asBoolean()
                || !"TRACKED".equals(data.path("targetState").textValue()) || !PendingPublicLink.valid(data)
                || !ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,data)
                || !"DRIVE".equals(dispatched.path("execution_mode").textValue())
                || !"ROUTINE".equals(dispatched.path("input_policy").textValue())
                || !"PUBLIC_READING".equals(dispatched.path("link_kind").textValue())
                || !BrowserLinkPolicy.publicScope(dispatched.path("link_policy").asText())
                || !dispatched.path("permit_id").asText("").matches("inp_[0-9a-f]{32}")
                || !NativeFeedback.noPixelCoordinates(dispatched) || WebReadback.locked(owner)
                || token(click,calls)==null) return false;
        for (String field:List.of("ref","action","binding_id","snapshot_id","link_kind","effect_class"))
            if (!click.arguments().path(field).equals(dispatched.path(field))) return false;
        String host=data.at("/pendingLink/from").textValue();
        var before=origin(click,calls);
        return "click".equals(dispatched.path("action").textValue())
                && "LOCAL_UI".equals(dispatched.path("effect_class").textValue())
                && dispatched.path("ref").equals(data.path("ref"))
                && dispatched.path("binding_id").equals(data.path("bindingId"))
                && dispatched.path("snapshot_id").equals(data.path("snapshotId"))
                && host.equals(before.path("pageHost").textValue())
                && dispatched.path("expected_host_hash").asText("-").equals(BrowserDestination.hostDigest(host))
                && dispatched.path("expected_host_hash").equals(before.path("pageHostHash"));
    }

    static boolean matches(LoopStore.Call source,List<LoopStore.Call> calls, LoopStore.Call read,JsonNode wire) {
        String token=token(source,calls);
        String selector=LoopCoordinator.actedOn(source,calls);
        return token!=null && selector!=null && !selector.isBlank() && "uia_snapshot".equals(read.code())
                && read.arguments().size()==1 && selector.equals(read.arguments().path("app").textValue())
                && wire.size()==2 && selector.equals(wire.path("app").textValue())
                && token.equals(wire.path(PendingPublicLink.BIND).textValue());
    }

    // Called only after the ordinary browser warning, credential, payment and handoff checks.
    static String verify(String owner,List<LoopStore.Call> calls,LoopStore.Call click,LoopStore.Call read,
                         ObjectNode result) {
        var before=origin(click,calls);
        var now=result.path("data");
        if (WebReadback.locked(owner) || before==null || !"verified".equals(result.path("status").textValue())
                || !"AGENT_READBACK".equals(result.path("code").textValue())
                || !"uia_snapshot".equals(read.code()) || read.request()==null
                || !read.arguments().path("app").asText("-").equals(LoopCoordinator.actedOn(click,calls)))
            return OwnerWebLaunch.LINK_DENIED;
        // The request's pending-link token and exact selector have already been matched.
        // Missing data consumes one of the SAME three reads. It is not a new address or authorization.
        if (busy(now)) return OwnerWebLaunch.UNREADABLE;
        var checked=new LoopStore.Call(read.id(),read.ordinal(),read.code(),read.arguments(),read.fingerprint(),
                read.target(),"FINAL",read.request(),result);
        if (!NativeFeedback.verifiedRead(checked) || !NativeFeedback.freshId(calls,checked)
                || !WebReadback.readable(now) || !NativeFeedback.provesWindow(click,now)
                || !"FOREGROUND".equals(now.at("/reactionTo/relation").textValue())
                || "OTHER_PROCESS".equals(now.path("focus").textValue())
                || !before.path("app").equals(now.path("app")) || !before.hasNonNull("webWindowKey")
                || !before.path("webWindowKey").equals(now.path("webWindowKey")))
            return OwnerWebLaunch.LINK_DENIED;
        var pending=click.result().at("/data/pendingLink");
        String prior=pending.path("from").textValue(), to=pending.path("to").textValue();
        String actual=now.path("pageHost").textValue();
        if (!prior.equals(before.path("pageHost").textValue()) || !BrowserLinkPolicy.permittedPair(prior,actual)
                || !BrowserLinkPolicy.permittedPair(to,actual)) return WebReadback.ALTERNATIVE;
        result.put("checkedWebHost",now.path("pageHostHash").textValue());
        WebReadback.routeOnly(owner,calls,result);
        org.slf4j.LoggerFactory.getLogger(DelayedLinkRead.class).info(
                "NEXA link ready oldHost={} targetHost={} actualHost={} verdict=CHECKED",prior,to,actual);
        return null;
    }

    static boolean busy(JsonNode view) {
        if (!"UNAVAILABLE".equals(view.path("status").textValue()) || !view.path("bindingId").asText().isEmpty()
                || !view.path("snapshotId").asText().isEmpty() || !view.path("refs").isEmpty()
                || !view.path("candidates").isEmpty() || view.has("webSafety") || view.has("pageHost")
                || view.has("pageHostHash") || view.has("reactionTo") || view.has("texts") || view.has("sliders"))
            return false;
        return switch (view.path("reason").asText("")) {
            case "DOCUMENT_PENDING","UIA_UNAVAILABLE_USE_VISION","UIA_BUSY","DEADLINE_EXCEEDED",
                 "NATIVE_ERROR","CONTENT_NOT_READY","BROWSER_UNAVAILABLE" -> true;
            default -> false;
        };
    }
}
