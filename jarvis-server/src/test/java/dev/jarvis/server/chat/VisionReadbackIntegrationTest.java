package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
class VisionReadbackIntegrationTest extends VisionIntegrationSupport {
    private static final String SCHEMA = "visread_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        bindPostgres(r,SCHEMA);
    }

    // V06. An image scroll may move one uniquely focused document even if an
    // unrelated child also reported scroll support before it left the viewport.
    @Test void boundPixelScrollNeedsFreshMatchingFeedbackAndDoesNotVerifyTheGoal() throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        var initial=uiaSnap("win_0000000000000a41","uia_0000000000000a41",
                "document","Index","u8","button","More","u41","edit","Find","u51")
                .put("pageHostHash",host).put("focus","MATCHED").put("offset",0);
        var document=(ObjectNode)initial.at("/refs/0");
        document.put("f",true).putArray("p").add("scroll");
        document.putObject("scroll").put("verticalPercent",18.618506795754982);
        var child=(ObjectNode)initial.at("/refs/1");
        child.withArray("p").add("scroll");
        child.putObject("scroll").put("verticalPercent",0);
        var editor=(ObjectNode)initial.at("/refs/2");
        editor.put("inDocument",true).putArray("p").add("value");
        UUID id=observedRun(initial);
        assertTrue(store.calls(id).getLast().result().at("/data/refs/2/inDocument").asBoolean());
        String bid="win_0000000000000a42",sid="uia_0000000000000a42";
        captureForPixelAction(id,bid,sid);
        var input=clickArgs(bid,sid,"u1").put("x",12).put("y",11)
                .put("action","scroll").put("text","down").put("steps",3);
        replyChain(input);
        loop.process(id);
        UUID scroll=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,scroll).arguments();
        assertEquals(sid,bound.path("snapshot_id").asText());
        assertFalse(bound.has("inDocument"));
        answer(scroll,clickSentUnverified(bound).put("action","scroll").put("targetState","TRACKED")
                .put("transition","UNKNOWN"));
        UUID read=awaitAutoRead(id);
        assertTrue(NativeFeedback.latest(store.calls(id)).needsRead());
        runDispatcherTick();
        var next=uiaSnap("win_0000000000000a43","uia_0000000000000a43","document","Index","u9")
                .put("pageHostHash",host).put("focus","MATCHED").put("offset",0);
        var current=(ObjectNode)next.at("/refs/0");
        current.put("f",true).putArray("p").add("scroll");
        current.putObject("scroll").put("verticalPercent",37.237013591509964);
        next.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
        answer(read,next);
        var calls=store.calls(id);
        assertEquals(1,calls.stream().filter(c->"window_input_action".equals(c.code())).count());
        assertEquals(1,dispatched(scroll).size());
        assertEquals(1,dispatched(read).size());
        assertEquals("EXPECTED",calls.getLast().result().path("transition").asText());
        assertFalse(NativeFeedback.latest(calls).needsRead());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        assertFalse(loop.allows(scroll,OWNER,device,"window_input_action",bound));
        loop.cancel(id);
    }

    // Readback scenarios share this suite's isolated Flyway schema and synthetic Owner.
    // Keep the real minute limit intact so unrelated auto-approval cases cannot exhaust it.
    // One fresh foreground observation permits a different proposal. A second
    // identical view can still settle the older no-effect refusal as NO_CHANGE.
    @Test void aNonDeliveredPointAllowsAnotherControlAfterOneFreshRead() throws Exception {
        pointRefusalThenDifferentControl(false,2,"UIA_REF_POINT_UNVERIFIED");
    }
    @Test void noBoundsCanStillSettleWithTwoViews() throws Exception {
        pointRefusalThenDifferentControl(false,3,"UIA_REF_NO_BOUNDS");
    }
    @Test void linkOutsideWindowCanStillSettleWithTwoViews() throws Exception {
        pointRefusalThenDifferentControl(true,3,"UIA_REF_WINDOW_MISMATCH");
    }
    private void pointRefusalThenDifferentControl(boolean link,int last,String reason) throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        String bid="win_0000000000000c01",sid="uia_0000000000000c01";
        String role=link?"link":"button";
        UUID id=observedRun(uiaSnap(bid,sid,role,"Browse","u1").put("pageHostHash",host));
        var click=clickArgs(bid,sid,"u1");
        if (link) click.put("link_kind","PUBLIC_READING");
        replyChain(click);
        loop.process(id);
        UUID rejected=currentReq(id);
        runDispatcherTick();
        answer(rejected,clickVerified(history.get(OWNER,rejected).arguments())
                .put("status","STALE_TARGET").put("effectOccurred","false").put("verification","NONE")
                .put("reason",reason).put("transition","UNKNOWN"));
        assertTrue(NativeFeedback.refusedPoint(store.calls(id).getLast()),()->store.calls(id).toString());
        assertTrue(NativeFeedback.latest(store.calls(id)).needsRead());
        for(int i=2;i<=last;i++) {
            var args=json.createObjectNode().put("app","any-app");
            var tc=new NativeToolCall("scan"+i,"uia_snapshot",args.toString(),args,null);
            when(provider.requestNative(anyList(),anySet())).thenReturn(
                    new NativeReply("Inspect",List.of(tc),new AiProvider.Usage(5,5),"tool_calls"));
            loop.process(id);
            UUID read=currentReq(id);
            runDispatcherTick();
            var view=uiaSnap("win_0000000000000c0"+i,"uia_0000000000000c0"+i,
                    role,"Browse","u1","button","Next","u2").put("pageHostHash",host);
            if ("UIA_REF_NO_BOUNDS".equals(reason)) ((ObjectNode)view.at("/refs/0")).put("noBounds",true);
            view.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
            answer(read,view);
            var feedback=NativeFeedback.latest(store.calls(id));
            assertEquals("UIA_REF_NO_BOUNDS".equals(reason),store.calls(id).getLast().result().at("/data/refs/0/noBounds").asBoolean());
            assertEquals(i==2,feedback.mayMoveOn());
            assertTrue(feedback.permits("window_input_action"));
            assertFalse(loop.projection(OWNER,conversation).goalVerified());
            assertEquals(i==2,feedback.needsRead());
            assertEquals(i==2?"UNKNOWN":"NO_CHANGE",feedback.transition().name());
            assertEquals(1,dispatched(read).size());
        }
        var next=clickArgs("win_0000000000000c0"+last,"uia_0000000000000c0"+last,"u2");
        var tc=new NativeToolCall("other","window_input_action",next.toString(),next,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Use visible control",List.of(tc),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(id);
        UUID chosen=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,chosen).arguments();
        assertEquals("u2",bound.path("ref").asText());
        assertEquals("uia_0000000000000c0"+last,bound.path("snapshot_id").asText());
        assertNotEquals(history.get(OWNER,rejected).arguments().path("permit_id"),bound.path("permit_id"));
        assertFalse(bound.has("retry_of"));
        assertEquals(host,bound.path("expected_host_hash").asText());
        assertEquals(1,dispatched(rejected).size());
        assertEquals(1,dispatched(chosen).size());
        assertNotEquals(rejected,chosen);
        answer(chosen,clickSentUnverified(bound));
        var confirm=awaitAutoRead(id);
        runDispatcherTick();
        answer(confirm,uiaSnap("win_0000000000000c04","uia_0000000000000c04",
                "button","New content","u3").put("pageHostHash",host));
        assertEquals(2,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())).count());
        assertFalse(store.find(id).orElseThrow().terminal());
        loop.cancel(id);
    }

    @Test void refusedQueryRequiresASeparateSelectAllPermitForTheSameEditor() throws Exception {
        String bid="win_000000000000e101",sid="uia_000000000000e101";
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        var initial=uiaSnap(bid,sid,"combo","Find","u1").put("pageHostHash",host)
                .put("pageHost","example.org").put("webSafety","HTTPS").put("focus","MATCHED");
        ((ObjectNode)initial.at("/refs/0")).put("inDocument",true).putArray("p").add("value");
        UUID run=observedRun(initial);
        var query=clickArgs(bid,sid,"u1").put("action","type_and_submit").put("text","new query");
        replyChain(query);
        loop.process(run);
        UUID first=currentReq(run);
        runDispatcherTick();
        var payload=history.get(OWNER,first).arguments();
        assertEquals("FOCUS",payload.path("editor_guard").asText());
        answer(first,clickVerified(payload).put("action","type_and_submit").put("status","TARGET_MISMATCH")
                .put("effectOccurred","false").put("verification","NONE").put("reason","ENTRY_NOT_SELECTED")
                .put("typedStatus","NOT_SENT").put("submitStatus","NOT_SENT").put("transition","UNKNOWN"));
        assertTrue(NativeFeedback.latest(store.calls(run)).needsRead());
        var args=json.createObjectNode().put("app","any-app");
        var read=new NativeToolCall("lookAgain","uia_snapshot",args.toString(),args,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Inspect",List.of(read),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(run);
        var check=currentReq(run);
        runDispatcherTick();
        String freshBid="win_000000000000e102", freshSid="uia_000000000000e102";
        var fresh=initial.deepCopy().put("bindingId",freshBid).put("snapshotId",freshSid);
        ((ObjectNode)fresh.at("/refs/0")).put("r","u3").put("f",true);
        fresh.putArray("texts").add("Suggestions");
        fresh.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",sid)
                .put("editorRef","u3").put("editorChange","SELECTION_REQUIRED");
        answer(check,fresh);
        var feedback=NativeFeedback.latest(store.calls(run));
        assertTrue(feedback.selectionOnly());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        var select=clickArgs(freshBid,freshSid,"u3").put("action","hotkey").put("text","ctrl+a");
        var call=new NativeToolCall("selectOnly","window_input_action",select.toString(),select,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Select",List.of(call),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(run);
        UUID next=currentReq(run);
        var bound=(ObjectNode)history.get(OWNER,next).arguments();
        assertNotEquals(payload.path("permit_id"),bound.path("permit_id"));
        assertTrue(loop.allows(next,OWNER,device,"window_input_action",bound));
        assertFalse(loop.allows(next,OWNER,device,"window_input_action",bound.deepCopy().put("ref","u1")));
        assertFalse(loop.allows(next,OWNER,device,"window_input_action",bound.deepCopy().put("text","Enter")));
        runDispatcherTick();
        assertEquals(1,dispatched(first).size());
        assertEquals(1,dispatched(next).size());
        answer(next,clickSentUnverified(bound).put("action","hotkey"));
        loop.cancel(run);
    }

    @Test void coveredLinkReadsThenScrollsWithANewPermitBeforeAnotherChoice() throws Exception {
        coveredLink(false);
    }

    @Test void explicitNullCoordinatesPreserveTheElementReceiptAcrossStorageAndDispatch() throws Exception {
        coveredLink(true);
    }

    private void coveredLink(boolean explicitNulls) throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        String bid="win_000000000000ed01",sid="uia_000000000000ed01";
        UUID id=observedRun(uiaSnap(bid,sid,"link","Report","u1").put("pageHostHash",host));
        var link=clickArgs(bid,sid,"u1").put("link_kind","PUBLIC_READING");
        if (explicitNulls) link.putNull("x").putNull("y").putNull("x2").putNull("y2").putNull("steps").putNull("consequence");
        assertNull(NativeToolSchema.validationError("window_input_action",link));
        replyChain(link);
        loop.process(id);
        UUID click=currentReq(id);
        runDispatcherTick();
        var initial=history.get(OWNER,click).arguments();
        assertEquals(host,initial.path("expected_host_hash").textValue());
        var wire=dev.jarvis.shared.protocol.ToolCatalog.arguments("window_input_action",initial);
        assertNotNull(wire);
        for (String key:List.of("x","y","x2","y2")) {
            assertEquals(explicitNulls,initial.path(key).isNull(),key);
            assertFalse(wire.containsKey(key),key);
        }
        answer(click,clickVerified(initial).put("status","STALE_TARGET")
                .put("effectOccurred","false").put("verification","NONE")
                .put("reason","UIA_REF_OCCLUDED").put("transition","UNKNOWN"));

        var first=store.calls(id).stream().filter(c -> click.equals(c.request())).findFirst().orElseThrow();
        assertTrue(NativeFeedback.occluded(first),()->first.result().toString());
        UUID read=awaitAutoRead(id);
        assertFalse(OwnerWebLaunch.deliveredStep(first));
        assertFalse(first.result().path("goalVerified").asBoolean(true));
        assertTrue(first.result().path("nextStep").asText().contains("scroll"));
        assertFalse(loop.allows(click,OWNER,device,"window_input_action",initial));
        assertFalse(NativeFeedback.latest(store.calls(id)).permits("window_input_action"));

        runDispatcherTick();
        String nextBid="win_000000000000ed02",nextSid="uia_000000000000ed02";
        var view=uiaSnap(nextBid,nextSid,"document","Index","u2","link","Report","u3")
                .put("pageHostHash",host).put("focus","MATCHED");
        var doc=(ObjectNode)view.at("/refs/0");
        doc.put("f",true).putArray("p").add("scroll");
        doc.putObject("scroll").put("verticalPercent",25);
        view.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
        answer(read,view);
        var calls=store.calls(id);
        var feedback=NativeFeedback.latest(calls);
        assertTrue(feedback.permits("window_input_action"));
        assertEquals(0,RoutineRecovery.attempts(calls,feedback));
        assertFalse(loop.projection(OWNER,conversation).goalVerified());

        var input=clickArgs(nextBid,nextSid,"u2").put("action","scroll").put("text","down").put("steps",2);
        if (explicitNulls) input.putNull("x").putNull("y").putNull("x2").putNull("y2").putNull("consequence").putNull("link_kind");
        var tc=new NativeToolCall("reveal","window_input_action",input.toString(),input,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Reveal the control",List.of(tc),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(id);
        UUID scroll=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,scroll).arguments();
        assertEquals("scroll",bound.path("action").textValue());
        assertEquals(nextSid,bound.path("snapshot_id").textValue());
        // The unexecuted link is not a navigation. The new scroll is scoped to its own document.
        assertFalse(bound.has("expected_host_hash"));
        assertEquals(nextBid,bound.path("binding_id").textValue());
        assertEquals("u2",bound.path("ref").textValue());
        assertTrue(loop.allows(scroll,OWNER,device,"window_input_action",bound));
        assertNotEquals(initial.path("permit_id"),bound.path("permit_id"));
        assertFalse(bound.has("retry_of"));
        assertEquals(1,dispatched(scroll).size());
        answer(scroll,clickSentUnverified(bound).put("action","scroll").put("targetState","TRACKED")
                .put("transition","UNKNOWN"));
        var followUp=awaitAutoRead(id);
        runDispatcherTick();
        var after=uiaSnap("win_000000000000ed03","uia_000000000000ed03",
                "document","Index","u4","link","Report","u5").put("pageHostHash",host).put("focus","MATCHED");
        var scrolled=(ObjectNode)after.at("/refs/0");
        scrolled.put("f",true).putArray("p").add("scroll");
        scrolled.putObject("scroll").put("verticalPercent",45);
        after.putObject("reactionTo").put("snapshotId",nextSid).put("relation","FOREGROUND");
        answer(followUp,after);
        assertEquals("EXPECTED",store.calls(id).getLast().result().path("transition").asText());
        assertTrue(NativeFeedback.latest(store.calls(id)).permits("window_input_action"));
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        assertFalse(store.find(id).orElseThrow().terminal());
        loop.cancel(id);
    }

    private UUID proposeOne(UUID run,String tag,ObjectNode args) throws Exception {
        var call=new NativeToolCall(tag,"window_input_action",args.toString(),args,null);
        when(provider.requestNative(anyList(),anySet())).thenReturn(
                new NativeReply("Step",List.of(call),new AiProvider.Usage(5,5),"tool_calls"));
        loop.process(run);
        return currentReq(run);
    }

    private ObjectNode failedEntry(com.fasterxml.jackson.databind.JsonNode payload) {
        return clickVerified(payload).put("action","type_and_submit").put("status","UNKNOWN")
                .put("effectOccurred","unknown").put("verification","NONE").put("reason","ENTRY_VALUE_MISMATCH")
                .put("entryDifference","MISSING_SUFFIX").put("typedStatus","COMPLETE").put("submitStatus","NOT_SENT")
                .put("transition","UNKNOWN");
    }

    @Test void withheldSubmissionObservesWithoutReplayingThenUsesTwoFreshPermitsForOneChosenCorrection() throws Exception {
        String bid="win_000000000000d101",sid="uia_000000000000d101";
        var initial=uiaSnap(bid,sid,"combo","Find","u1").put("pageHost","example.org").put("webSafety","HTTPS")
                .put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org")).put("focus","MATCHED");
        ((ObjectNode)initial.at("/refs/0")).put("inDocument",true).putArray("p").add("value");
        UUID run=observedRun(initial);
        var query=clickArgs(bid,sid,"u1").put("action","type_and_submit").put("text","example topic");
        var first=proposeOne(run,"originalEntry",query);
        runDispatcherTick();
        var original=history.get(OWNER,first).arguments();
        answer(first,failedEntry(original));
        assertFalse(store.find(run).orElseThrow().terminal());
        var step=store.calls(run).stream().filter(c -> first.equals(c.request())).findFirst().orElseThrow();
        assertTrue(EntryCorrection.withheld(step));
        assertFalse(OwnerWebLaunch.deliveredStep(step));
        assertFalse(loop.allows(first,OWNER,device,"window_input_action",original));
        assertEquals(1,step.result().path("entryCorrectionsLeft").asInt());
        var read=awaitAutoRead(run);
        runDispatcherTick();
        String freshBid="win_000000000000d102", freshSid="uia_000000000000d102";
        var fresh=initial.deepCopy().put("bindingId",freshBid).put("snapshotId",freshSid);
        ((ObjectNode)fresh.at("/refs/0")).put("r","u3").put("f",true).put("repairOf",sid).put("repairSpent",false);
        fresh.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",sid);
        answer(read,fresh);
        assertTrue(NativeFeedback.latest(store.calls(run)).mayMoveOn());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        assertEquals(1,store.calls(run).stream().filter(c->"window_input_action".equals(c.code())).count());
        var select=clickArgs(freshBid,freshSid,"u3").put("action","hotkey").put("text","ctrl+a");
        var key=proposeOne(run,"freshSelect",select);
        runDispatcherTick();
        var selection=history.get(OWNER,key).arguments();
        assertNotEquals(original.get("permit_id"),selection.get("permit_id"));
        answer(key,clickSentUnverified(selection).put("action","hotkey").put("targetState","TRACKED").put("transition","UNKNOWN"));

        var selected=awaitAutoRead(run);
        runDispatcherTick();
        String newBid="win_000000000000d103", newSid="uia_000000000000d103";
        fresh=fresh.deepCopy().put("bindingId",newBid).put("snapshotId",newSid);
        ((ObjectNode)fresh.at("/refs/0")).put("r","u9");
        fresh.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",freshSid);
        answer(selected,fresh);
        var correction=clickArgs(newBid,newSid,"u9").put("action","type_and_submit").put("text","example topic");
        var selectionHistory=store.calls(run);
        var currentEditor=(ObjectNode)selectionHistory.getLast().result().at("/data/refs/0");
        assertEquals(RoutineRecovery.NORMAL,RoutineRecovery.decision(selectionHistory,correction));
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(selectionHistory,correction.deepCopy().put("ref","u5")));
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(selectionHistory,
                correction.deepCopy().put("action","hotkey").put("text","ctrl+a")));
        currentEditor.remove("repairOf");
        currentEditor.remove("repairSpent");
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(selectionHistory,correction));
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(selectionHistory,
                correction.deepCopy().put("action","hotkey").put("text","enter")));
        var retry=proposeOne(run,"freshRewrite",correction);
        var payload=(ObjectNode)history.get(OWNER,retry).arguments();
        assertNotEquals(selection.get("permit_id"),payload.get("permit_id"));
        assertNotEquals(original.get("permit_id"),payload.get("permit_id"));
        assertFalse(loop.allows(retry,OWNER,device,"window_input_action",payload.deepCopy().put("ref","u1")));
        runDispatcherTick();
        answer(retry,failedEntry(payload));
        var retryRead=awaitAutoRead(run);
        runDispatcherTick();
        String finalBid="win_000000000000d104", finalSid="uia_000000000000d104";
        fresh=fresh.deepCopy().put("bindingId",finalBid).put("snapshotId",finalSid);
        ((ObjectNode)fresh.at("/refs/0")).put("repairOf",newSid).put("repairSpent",true);
        fresh.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",newSid);
        answer(retryRead,fresh);
        var prior=store.calls(run);
        assertFalse(store.find(run).orElseThrow().terminal());
        assertEquals(0,prior.stream().filter(c -> retry.equals(c.request())).findFirst().orElseThrow()
                .result().path("entryCorrectionsLeft").asInt(-1));
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(prior,correction.put("binding_id",finalBid).put("snapshot_id",finalSid)));
        for(var request:List.of(first,key,retry)) assertEquals(1,dispatched(request).size());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        loop.cancel(run);
    }
}
