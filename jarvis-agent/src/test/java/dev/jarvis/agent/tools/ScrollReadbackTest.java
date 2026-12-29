package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ScrollReadbackTest {
    final String prior="uia_0000000000000001",current="uia_0000000000000003",binding="win_0000000000000003";
    final WindowReaction witness=new WindowReaction(prior,913,45,77,true);
    final WindowCandidate window=new WindowCandidate(913,45,77,"Reader","Article",true,false,false,false,false);
    final String rid="runtime-local-987";
    final ScrollReadback.Lookup live=(bid,sid,ref) -> binding.equals(bid) && current.equals(sid) && "u4".equals(ref) ? rid : null;

    Map<String,String> args() {
        return new HashMap<>(Map.of("action","scroll","text","down","execution_mode","DRIVE","input_policy","ROUTINE",
                "effect_class","LOCAL_UI","ref","u1","snapshot_id",prior,"binding_id","win_0000000000000001"));
    }
    ScrollReadback action() {
        return ScrollReadback.begin(witness,3,args(),(b,s,r)->"u1".equals(r) ? rid : null);
    }
    ObjectNode sample() {
        return WindowsTools.JSON.objectNode().put("status","VERIFIED").put("verticalFrom",4.0).put("verticalTo",40.8997955);
    }
    ObjectNode view() {
        var v=WindowsTools.JSON.objectNode().put("app","Reader").put("title","Article").put("status","OK")
                .put("bindingId",binding).put("snapshotId",current).put("focus","MATCHED").put("truncated",false)
                .put("webSafety","HTTPS").put("pageHost","example.org").put("pageHostHash",BrowserDestination.hostDigest("example.org"));
        var doc=v.putArray("refs").addObject().put("r","u4").put("k","document").put("n","Article").put("f",true);
        doc.putArray("p").add("scroll");
        doc.putObject("scroll").put("verticalPercent",24.46982);
        v.putArray("candidates");
        v.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",prior);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",v));
        return v;
    }

    @Test void movedBetweenDispatchAndObservationBindsOnlyToLiveDocument() {
        var poll=action();
        var tree=view();
        assertSame(tree,poll.observe(tree,window,live,()->true));
        poll.measure(rid,sample());
        var out=poll.observe(tree,window,live,()->true);
        assertEquals(4.0,out.at("/reactionTo/verticalFrom").asDouble());
        assertEquals("u4",out.at("/reactionTo/scrollRef").textValue());
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        assertFalse(out.toString().contains(rid));
        assertFalse(out.toString().contains("verticalTo"));
        assertFalse(tree.path("reactionTo").has("scrollRef"));
    }

    @Test void noWitnessOnWrongScopeOrPoint() {
        for(var change:Map.of("action","click","text","right","input_policy","REVIEW","execution_mode","GUIDE",
                "snapshot_id",current,"x","35","y","41","link_policy","ANY","effect_class","EXTERNAL_DISCLOSURE").entrySet()){
            var in=args();
            in.put(change.getKey(),change.getValue());
            assertNull(ScrollReadback.begin(witness,3,in,(b,s,r)->rid));
        }
        assertNull(ScrollReadback.begin(new WindowReaction(prior,913,45,77,false),3,args(),(b,s,r)->rid));
        assertNull(ScrollReadback.begin(witness,3,args(),(b,s,r)->null));
        assertNull(ScrollReadback.begin(witness,3,args(),(b,s,r)->{throw new IllegalStateException();}));
        assertNull(ScrollReadback.begin(witness,3,args(),(b,s,r)->"@20,30"));
    }

    @Test void noProofFromAnotherControlInvalidNumbersOrOppositeMotion() {
        var bogus=List.of(sample().put("status","UNVERIFIED"),sample().put("verticalTo",3),
                sample().put("verticalFrom",-1),sample().put("verticalFrom","0"),sample().put("verticalFrom",Double.NaN),
                sample().put("verticalTo",101),sample().put("verticalTo",4.0004),sample().put("extra",1));
        var poll=action();
        for(var bad:bogus){
            poll.measure(rid,bad);
            assertFalse(poll.measured());
        }
        poll.measure("another-element",sample());
        assertFalse(poll.measured());
        var tree=view();
        poll.measure(rid,sample());
        ((ObjectNode)tree.at("/refs/0/scroll")).put("verticalPercent",2);
        assertSame(tree,poll.observe(tree,window,live,()->true));
    }

    @Test void takeoverChangedRuntimeOrProcessBlocksEvidenceAtEitherCheck() {
        var poll=action();
        poll.measure(rid,sample());
        var tree=view();
        assertSame(tree,poll.observe(tree,window,live,()->false));
        assertSame(tree,poll.observe(tree,window,(b,s,r)->"new-runtime",()->true));
        var active=new AtomicBoolean(true);
        assertSame(tree,poll.observe(tree,window,(b,s,r)->{active.set(false);return rid;},active::get));
        var other=new WindowCandidate(913,45,78,"Reader","Article",true,false,false,false,false);
        assertSame(tree,poll.observe(tree,other,live,()->true));
        ((ObjectNode)tree.get("reactionTo")).put("snapshotId",current);
        assertSame(tree,poll.observe(tree,window,live,()->true));
    }

    @Test void malformedMixedOrUnboundProofFailsSharedContract() {
        var poll=action();
        poll.measure(rid,sample());
        for(var kind:List.of("zero","out","missing","mixed","extra","ref","foreground","editor","truncated","focus","host")) {
            var out=(ObjectNode)poll.observe(view(),window,live,()->true);
            var proof=(ObjectNode)out.get("reactionTo");
            switch (kind) {
                case "zero" -> proof.put("verticalFrom",24.46982);
                case "out" -> proof.put("verticalFrom",101);
                case "missing" -> proof.remove("verticalFrom");
                case "mixed" -> proof.put("appended",0).put("appendRef","u4");
                case "extra" -> proof.put("runtime","hidden");
                case "ref" -> proof.put("scrollRef","u8");
                case "foreground" -> proof.put("relation","BACKGROUND");
                case "editor" -> ((ObjectNode)out.at("/refs/0")).put("k","edit");
                case "truncated" -> out.put("truncated",true);
                case "focus" -> ((ObjectNode)out.at("/refs/0")).remove("f");
                case "host" -> out.remove(List.of("pageHost","pageHostHash","webSafety"));
            }
            assertFalse(ToolCatalog.validOutput("uia_snapshot",out),kind);
        }
    }
}
