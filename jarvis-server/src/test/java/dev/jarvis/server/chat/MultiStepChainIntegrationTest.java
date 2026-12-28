package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.HashSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Separate simulated device and PostgreSQL schema. The normal per-Owner RPM limit still applies. */
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
class MultiStepChainIntegrationTest extends VisionIntegrationSupport {
    private static final String SCHEMA = "g4chain_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        bindPostgres(r,SCHEMA);
    }

    private UUID pendingSelfCheck(UUID id) throws Exception {
        long end=System.nanoTime()+5_000_000_000L;
        do {
            loop.reconcile();
            for (var call:store.calls(id)) if (MultiStepPlan.isCheckId(call.id())
                    && !"FINAL".equals(call.state()) && call.request()!=null) return call.request();
            Thread.sleep(40);
        } while (!store.find(id).orElseThrow().terminal() && System.nanoTime()<end);
        throw new AssertionError("No active readback in "+store.find(id).orElseThrow().state());
    }

    private ObjectNode formSnapshot(int index) {
        var view=uiaSnap("win_0000000000000ab"+index,"uia_0000000000000ab"+index,
                "button","Options","u1","edit","Draft","u2","button","Preview","u3");
        if (index>0) {
            ((ObjectNode)view.at(index==1?"/refs/0":"/refs/1")).put("f",true);
            view.putObject("reactionTo").put("snapshotId","uia_0000000000000ab"+(index-1)).put("relation","FOREGROUND");
        }
        if (index==3) view.putArray("texts").add("Local draft");
        return view;
    }

    @Test void fourStepsHaveThreeIndependentCuaReadbacksAndFourBoundPermits() throws Exception {
        MultiStepPlan.overrideForTest(true);
        try {
            var initial=formSnapshot(0);
            String bid=initial.get("bindingId").asText(), sid=initial.get("snapshotId").asText();
            UUID id=observedRun(initial);
            replyChain(clickArgs(bid,sid,"u1"),clickArgs(bid,sid,"u1").put("action","hotkey").put("text","Tab"),
                    clickArgs(bid,sid,"u2").put("action","type").put("text","Local draft"),clickArgs(bid,sid,"u3"));
            loop.process(id);
            var tokens=new HashSet<String>();
            for (int i=0;i<4;i++) {
                var step=currentReq(id);
                var request=history.get(OWNER,step);
                assertEquals(ToolCatalog.WINDOW_INPUT_ACTION,request.toolCode());
                var args=request.arguments();
                assertEquals("ROUTINE",args.path("input_policy").asText());
                assertTrue(tokens.add(args.path("permit_id").asText()));
                assertEquals("uia_0000000000000ab"+i,args.get("snapshot_id").asText());
                assertEquals(i==0?"FIRST":"uia_0000000000000ab"+(i-1),args.path("chain_from").textValue());
                var bound=store.calls(id).stream().filter(c -> step.equals(c.request())).findFirst().orElseThrow();
                assertFalse(bound.arguments().has("chain_from"));
                assertTrue(LoopCoordinator.sameCallArguments(store.calls(id),bound,args));
                assertFalse(LoopCoordinator.sameCallArguments(store.calls(id),bound,((ObjectNode)args.deepCopy()).put("chain_from","uia_0000000000000999")));
                runDispatcherTick();
                assertEquals(1,dispatched(step).size());
                if (i==3) {
                    answer(step,clickVerified(args));
                    break;
                }
                var sent=clickSentUnverified(args).put("action",args.get("action").asText())
                        .put("targetState","TRACKED").put("transition","UNKNOWN");
                if(i==2)sent.put("typedStatus","COMPLETE");
                answer(step,sent);
                var read=pendingSelfCheck(id);
                assertEquals("uia_snapshot",history.get(OWNER,read).toolCode());
                assertEquals(i+1,store.calls(id).stream().filter(c->ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code())
                        && c.request()!=null).count());
                runDispatcherTick();
                answer(read,formSnapshot(i+1));
            }
            assertEquals(4,tokens.size());
            assertEquals(3,store.calls(id).stream().filter(c->MultiStepPlan.isCheckId(c.id())).count());
            assertEquals("QUEUED",store.find(id).orElseThrow().state());
            loop.cancel(id);
        } finally { MultiStepPlan.overrideForTest(null); }
    }

    @Test void matchingLabelWithoutWindowProofCannotGrantNextPermit() throws Exception {
        verifyNoSecondPermit("DIFFERENT",true);
    }
    @Test void deliveryWithoutAnyExpectedReactionCannotGrantNextPermit() throws Exception {
        verifyNoSecondPermit("FOREGROUND",false);
    }
    private void verifyNoSecondPermit(String relation,boolean reacted) throws Exception {
        MultiStepPlan.overrideForTest(true);
        try {
            var initial=formSnapshot(0);
            String bid=initial.get("bindingId").asText(), sid=initial.get("snapshotId").asText();
            UUID runId=observedRun(initial);
            replyChain(clickArgs(bid,sid,"u1"),clickArgs(bid,sid,"u3"));
            loop.process(runId);
            UUID step=currentReq(runId);
            runDispatcherTick();
            answer(step,clickSentUnverified(history.get(OWNER,step).arguments()).put("targetState","TRACKED").put("transition","UNKNOWN"));
            UUID read=pendingSelfCheck(runId);
            runDispatcherTick();
            var view=formSnapshot(1);
            if (!reacted) ((ObjectNode)view.at("/refs/0")).remove("f");
            ((ObjectNode)view.get("reactionTo")).put("relation",relation);
            answer(read,view);
            var blocked=store.calls(runId).stream().filter(c -> c.id().equals("step2")).findFirst().orElseThrow();
            assertNull(blocked.request());
            assertEquals("MULTISTEP_DIVERGED",blocked.result().get("code").asText());
            assertEquals("QUEUED",store.find(runId).orElseThrow().state());
            loop.cancel(runId);
        } finally { MultiStepPlan.overrideForTest(null); }
    }
}
