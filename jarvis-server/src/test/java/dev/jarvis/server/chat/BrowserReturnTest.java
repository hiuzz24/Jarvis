package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

final class BrowserReturnTest {
    private static final String WINDOW="ww_"+"0".repeat(32), OTHER="ww_"+"1".repeat(32);
    private static final String FIRST="www.iana.org", SECOND="www.rfc-editor.org", NEW="example.net";
    private static final String BACK="ALT_LEFT", CHROME="BROWSER", CONTENT="DOCUMENT";
    private static ObjectNode tree() { return AgentProtocol.mapper().createObjectNode(); }
    private static ObjectNode view(LoopStore.Call c) { return (ObjectNode)c.result().path("data"); }
    private static ObjectNode result(LoopStore.Call c) { return (ObjectNode)c.result(); }

    private static LoopStore.Call page(int n, String host,String window,boolean checked) {
        String id="%016x".formatted(n);
        var data=tree().put("status","OK").put("bindingId","win_"+id).put("snapshotId","uia_"+id)
                .put("app","reader").put("title","private-title").put("webSafety","HTTPS")
                .put("pageHost",host).put("pageHostHash",BrowserDestination.hostDigest(host))
                .put("webWindowKey",window).put("truncated",false);
        data.putArray("refs").addObject().put("r","u1").put("k","button").put("n","private-label").putArray("p").add("invoke");
        data.putArray("candidates");
        if (n>1) data.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId","uia_%016x".formatted(n-2));
        var out=tree().put("status","verified").put("code","AGENT_READBACK");
        out.set("data",data);
        if (checked) out.put("checkedWebHost",data.path("pageHostHash").textValue());
        return new LoopStore.Call("nxlook_"+n,n,"uia_snapshot",tree().put("app","reader"),"fp","device","FINAL",UUID.randomUUID(),out);
    }

    private static LoopStore.Call step(LoopStore.Call from,String kind) {
        var data=view(from);
        var args=tree().put("binding_id",data.path("bindingId").asText()).put("snapshot_id",data.path("snapshotId").asText())
                .put("ref","u1").put("effect_class","LOCAL_UI").put("action",kind.equals(BACK)?"hotkey":"click")
                .put("text",kind.equals(BACK)?"alt+left":"");
        var result=tree().put("status","unknown").put("code","SENT_UNVERIFIED");
        var ack=result.putObject("data").put("bindingId",args.path("binding_id").textValue())
                .put("snapshotId",args.path("snapshot_id").textValue()).put("status","SENT_UNVERIFIED")
                .put("action",args.path("action").textValue()).put("ref","u1").put("effectClass","LOCAL_UI")
                .put("verification","UNVERIFIED").put("effectOccurred","unknown").put("reason","CUA_ACCEPTED_NEEDS_OBSERVATION")
                .put("targetState","TRACKED").put("transition","UNKNOWN");
        if (!BACK.equals(kind)) ack.put("buttonScope",kind);
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,ack));
        return new LoopStore.Call("action_"+from.ordinal(),from.ordinal()+1,"window_input_action",args,
                "fingerprint","device","FINAL",UUID.randomUUID(),result);
    }

    private static List<LoopStore.Call> sequence(String kind,String destination) {
        var first=page(0,FIRST,WINDOW,true);
        var second=page(1,SECOND,WINDOW,true);
        return new ArrayList<>(List.of(first,second,step(second,kind),page(3,destination,WINDOW,false)));
    }

    private static String observe(String owner,List<LoopStore.Call> calls) {
        var now=calls.getLast();
        return WebReadback.observe(owner,calls,now,result(now));
    }

    @Test void browserBackButtonDocumentButtonAndAltLeftUseThisWindowHistoryWithoutLinkAuthority() {
        for (String kind:List.of(CHROME,CONTENT,BACK)) {
            var history=sequence(kind,FIRST);
            ((ObjectNode)view(history.get(1)).at("/refs/0")).put("n",kind.equals(CHROME)?"Quay lại":"More");
            view(history.getLast()).put("title","Another page of that host");
            assertFalse(OwnerWebLaunch.isLink(history.get(2).arguments(),view(history.get(1))));
            assertNull(observe("Đối chiếu hai nguồn",history));
            assertFalse(BrowserReturn.pending(history).active());
            assertEquals(BrowserDestination.hostDigest(FIRST),result(history.getLast()).path("checkedWebHost").textValue());
            assertEquals(BrowserDestination.hostDigest(FIRST),OwnerWebLaunch.expectedHost(history,view(history.getLast())));
            assertFalse(result(history.getLast()).has("queryPage"));
        }
    }

    @Test void hardStayAndSafetyChecksTakePrecedenceOverEveryProof() {
        for (var kind:List.of(CHROME,BACK,CONTENT)) {
            for (var destination:List.of(FIRST,NEW)) {
                var history=sequence(kind,destination);
                assertEquals(OwnerWebLaunch.REDIRECT,observe("Không rời trang www.rfc-editor.org",history));
                assertFalse(result(history.getLast()).has("checkedWebHost"));
                assertFalse(BrowserReturn.pending(history).active());
            }
            for (var safety:List.of("WARNING","ASK","BLOCK","ALTERNATIVE")) {
                var history=sequence(kind,FIRST);
                view(history.getLast()).put("webSafety",safety);
                assertNotNull(observe("compare",history));
                assertFalse(result(history.getLast()).has("backOnly"));
                assertFalse(result(history.getLast()).has("checkedWebHost"));
            }
            var near=sequence(kind,"www.rfc-edit0r.com");
            assertEquals(WebReadback.ALTERNATIVE,observe("compare",near));
        }
        for (var site:List.of("https://www.iana.org/login","https://www.iana.org/checkout",
                "https://bank.example.org","https://www.iana.org/account","https://wallet.example.org"))
            assertEquals(PublicNavigation.Verdict.ASK,PublicNavigation.document(site,""),site);
    }

    @Test void noCrossWindowOrCrossRunTrustAndNoHostFromUnverifiedReads() {
        for (var changed:List.of("new run","other window","unchecked","subdomain","different device","other app")) {
            var history=sequence(BACK,"subdomain".equals(changed) ? "docs.iana.org" : FIRST);
            switch (changed) {
                case "new run" -> history.remove(0);
                case "other window" -> view(history.getFirst()).put("webWindowKey",OTHER);
                case "unchecked" -> result(history.getFirst()).remove("checkedWebHost");
                case "other app" -> view(history.getFirst()).put("app","other");
                case "different device" -> {
                    var c=history.getFirst();
                    history.set(0,new LoopStore.Call(c.id(),c.ordinal(),c.code(),c.arguments(),c.fingerprint(),"other",c.state(),c.request(),c.result()));
                }
            }
            assertEquals(BrowserReturn.ONLY,observe("compare",history),changed);
            assertFalse(result(history.getLast()).has("checkedWebHost"));
        }
    }

    @Test void staleDuplicatePixelNonButtonAndUnrelatedWindowAreNotBackButtons() {
        for(var changed:List.of("label","duplicate","pixel","stale","window","foreground","different","unbound",
                "source","bad receipt","wrong shortcut","fake link","unobserved")) {
            var path=sequence(CHROME,FIRST);
            var current=view(path.getLast());
            var previous=view(path.get(1));
            var args=(ObjectNode)path.get(2).arguments();
            switch (changed) {
                case "label" -> ((ObjectNode)previous.at("/refs/0")).put("k","menuitem").put("n","Back");
                case "duplicate" -> previous.withArray("refs").add(previous.at("/refs/0").deepCopy());
                case "pixel" -> args.put("x",10).put("y",17);
                case "stale" -> current.put("snapshotId",previous.path("snapshotId").textValue());
                case "window" -> current.put("webWindowKey",OTHER);
                case "foreground" -> current.put("focus","OTHER_PROCESS");
                case "different" -> ((ObjectNode)current.path("reactionTo")).put("relation","DIFFERENT");
                case "unbound" -> previous.remove("webWindowKey");
                case "source" -> result(path.get(1)).remove("checkedWebHost");
                case "bad receipt" -> view(path.get(2)).put("ref","u4");
                case "wrong shortcut" -> { args.put("action","hotkey").put("text","ctrl+left"); view(path.get(2)).put("action","hotkey"); }
                case "fake link" -> args.put("link_kind","PUBLIC_READING");
                case "unobserved" -> args.put("ref","u44");
            }
            assertEquals(OwnerWebLaunch.REDIRECT,observe("compare",path),changed);
            assertFalse(BrowserReturn.pending(path).active());
        }
    }

    private static List<LoopStore.Call> restricted() {
        var path=sequence(CONTENT,NEW);
        var now=path.getLast();
        result(now).put("sourceRef","private-reference").put("nextStep","private hint");
        view(now).putArray("texts").add("private-page-signature");
        ((ObjectNode)view(now).at("/refs/0")).put("linkAvailable",true);
        assertEquals(BrowserReturn.ONLY,observe("compare",path));
        assertTrue(BrowserReturn.pending(path).active());
        return path;
    }

    @Test void unfamiliarDomainOffersOnlyOneBoundBackAndNoPageData() {
        var path=restricted();
        var now=path.getLast();
        var gate=BrowserReturn.pending(path);
        String history=BrowserReturn.history(result(now)).toString();
        assertFalse(result(now).has("checkedWebHost"));
        assertFalse(result(now).toString().contains("private"));
        assertFalse(history.contains(NEW));
        assertFalse(history.contains(WINDOW));
        assertFalse(history.contains("refs"));
        assertFalse(history.contains("Hash"));
        assertFalse(history.contains("linkAvailable"));
        assertTrue(history.contains(BrowserReturn.ONLY));
        var next=step(now,BACK);
        assertTrue(gate.permits(next.id(),next.code(),next.arguments()));
        assertEquals(BrowserDestination.hostDigest(NEW),OwnerWebLaunch.clickHost(path,next,view(now)));
        assertEquals(BrowserDestination.hostDigest(SECOND),OwnerWebLaunch.expectedHost(path,view(now)));
        for (var tool:List.of("uia_snapshot","window_vision_read","browser_open_in","screen_annotate","open_application","focus_window"))
            assertFalse(gate.permits("a",tool,gate.action()));
        for (var invalid:List.of(gate.action().put("action","click"),gate.action().put("text","alt+right"),
                gate.action().put("ref","u2"),gate.action().put("binding_id","win_3333333333333333"),
                gate.action().put("snapshot_id","uia_1111111111111111"),gate.action().put("effect_class","SUBMIT_OR_WRITE"),
                gate.action().put("x",12),gate.action().put("link_kind","PUBLIC_READING"),gate.action().put("text","alt+shift+left"),
                gate.action().put("action","type").put("text","anything"),gate.action().put("consequence","FINANCIAL")))
            assertFalse(gate.permits("a",next.code(),invalid));
        path.add(next);
        var replay=BrowserReturn.pending(List.copyOf(path));
        assertFalse(replay.permits(next.id(),next.code(),next.arguments()));
        assertFalse(replay.permits("resend",next.code(),next.arguments()));
        assertTrue(replay.permits("nxlook_5","uia_snapshot",now.arguments()));
        assertFalse(replay.permits("query","uia_snapshot",now.arguments()));
        assertFalse(replay.permits("nxlook_5","uia_snapshot",tree().put("app","other")));
    }

    @Test void oneAttemptMustProveReturnToPriorVerifiedHostBeforeAnyOtherAction() {
        for (String fault:List.of("restored","unchanged","different host","other window","wrong witness","warning","locked","unreadable")) {
            var path=restricted();
            path.add(step(path.getLast(),BACK));
            var after=page(5,switch(fault) { case "unchanged" -> NEW; case "different host" -> "example.edu"; default -> SECOND; },WINDOW,false);
            if ("other window".equals(fault)) view(after).put("webWindowKey",OTHER);
            if ("wrong witness".equals(fault)) view(after).remove("reactionTo");
            if ("warning".equals(fault)) view(after).put("webSafety","WARNING");
            if ("unreadable".equals(fault)) view(after).remove(List.of("pageHostHash","webSafety","pageHost"));
            path.add(after);
            String verdict=observe("locked".equals(fault) ? "Không rời trang này" : "compare",path);
            if ("restored".equals(fault)) {
                assertNull(verdict);
                assertTrue(result(after).path("backVerified").asBoolean());
                assertFalse(BrowserReturn.pending(path).active());
                assertEquals(BrowserDestination.hostDigest(SECOND),OwnerWebLaunch.expectedHost(path,view(after)));
            } else {
                assertEquals("warning".equals(fault) ? WebReadback.WARNING : BrowserReturn.FAILED,verdict,fault);
                assertTrue(BrowserReturn.pending(path).active());
                assertFalse(result(after).has("checkedWebHost"));
                assertFalse(result(after).has("backOnly"));
            }
        }
    }

    @Test void diagnosticReportsTheObservedRoleAndScopeWithoutTrustingLabels() {
        for (String scope : List.of(CHROME,CONTENT,BACK)) {
            var history=sequence(scope,SECOND);
            var before=view(history.get(1));
            var step=history.get(2);
            var marker=BrowserReturn.control(step,before);
            assertEquals(scope.equals(BACK)?"ALT_LEFT":"BUTTON",marker.kind());
            assertEquals(scope.equals(CONTENT)?CONTENT:CHROME,marker.scope());
            if (!scope.equals(BACK)) {
                ((ObjectNode)step.result().path("data")).remove("buttonScope");
                assertEquals("UNKNOWN",BrowserReturn.control(step,before).scope());
                ((ObjectNode)before.at("/refs/0")).put("k","link").put("n","Back");
                assertNull(BrowserReturn.control(step,before));
            }
        }
    }

    @Test void persistedAttemptCannotSubstituteAnEditorWindowOrPayloadAfterReconnect() {
        for (String field:List.of("binding_id","snapshot_id","ref","text","editor_guard","expected_direction","retry_of")) {
            var path=restricted();
            var once=step(path.getLast(),BACK);
            ((ObjectNode)once.arguments()).put(field,"different");
            path.add(once);
            var after=page(5,SECOND,WINDOW,false);
            path.add(after);
            assertEquals(BrowserReturn.FAILED,observe("compare",path),field);
            assertFalse(result(after).has("checkedWebHost"));
            assertTrue(BrowserReturn.pending(path).active());
        }
    }
}
