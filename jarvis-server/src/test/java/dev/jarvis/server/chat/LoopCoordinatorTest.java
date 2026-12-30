package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.InputPermitRegistry;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Offline multi-turn simulation of LoopCoordinator with browser primitives (no PostgreSQL or cloud). */
class LoopCoordinatorTest {
    @Test
    void invalidNativeResponseRecordsOnlyStructuralCauseAndNeverReplays() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(LoopCoordinator.class);
        var sink = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        sink.start();
        logger.addAppender(sink);
        try {
            for (String cause : new String[]{"REPLY_BOUNDS_INVALID", "NATIVE_ARGUMENTS_JSON", "NATIVE_TOOL_NOT_ALLOWED",
                    "RESPONSE_JSON", "REPLY_FIELD_SET_INVALID@private_sample", "PRIVATE_SAMPLE", null}) {
                var h = new FakeLoopHarness();
                when(h.provider.requestNative(anyList(), anySet()))
                        .thenThrow(new AiProvider.Failure("PROVIDER_RESPONSE_INVALID", cause));
                h.coordinator.process(h.runId);
                assertEquals("QUEUED",h.runRef.get().state());
                assertEquals(1,NativeRecovery.history(h.runRef.get().repairs()).size());
                assertTrue(h.toolViews.isEmpty());
                assertTrue(h.calls.isEmpty());
                verify(h.provider, times(1)).requestNative(anyList(), anySet());
                var rows = sink.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                        .filter(s -> s.contains(h.runId.toString()) && s.contains("native model reply rejected")).toList();
                assertEquals(1, rows.size());
                String expected = cause == null || cause.toLowerCase(java.util.Locale.ROOT).contains("private_sample")
                        ? "OTHER_DIAGNOSTIC" : cause;
                assertTrue(rows.getFirst().endsWith("cause=" + expected));
                assertFalse(rows.getFirst().toLowerCase(java.util.Locale.ROOT).contains("private_sample"));
            }
        } finally {
            logger.detachAppender(sink);
            sink.stop();
        }
    }

    @Test void explicitOwnerScopeDoesNotFollowAQuotedDraftOrOrdinaryWindowMention() {
        for (var command : List.of("Chỉ dùng cửa sổ Microsoft Edge InPrivate đang mở.",
                "Chỉ sử dụng cửa sổ này", "Chỉ thao tác trên cửa sổ hiện tại",
                "Dùng duy nhất cửa sổ có sẵn", "Không mở cửa sổ nào khác", "Use the open window only.",
                "Giữ nguyên, không mở cửa sổ khác.", "Đừng mở thêm cửa sổ.",
                "Only use the existing browser window.", "Use only this window.",
                "Don't open another window", "DO NOT OPEN A NEW WINDOW"))
            assertTrue(ExistingWindowIntent.requested(command),command);
        for (var command : List.of("Mở một cửa sổ mới", "Tìm cửa sổ đang mở rồi mở thêm cửa sổ thứ hai",
                "Gõ ‘chỉ dùng cửa sổ này’ vào bản nháp.", "Dịch câu \"don't open another window\".",
                "Không chỉ dùng cửa sổ này, mở thêm một cửa sổ", "Mở app Reader", "Open a new window"))
            assertFalse(ExistingWindowIntent.requested(command),command);
    }

    private List<LoopStore.Call> navigation(String... actions) {
        var entries=new ArrayList<LoopStore.Call>();
        for(String name:actions){
            int i=entries.size();
            var read=json.createObjectNode().put("status","verified");
            read.putObject("data").put("status","OK").put("app","Reader").put("title","Page")
                    .put("bindingId","win_"+i).put("snapshotId","uia_"+i);
            entries.add(new LoopStore.Call("see"+i,i,"uia_snapshot",json.createObjectNode(),"fp"+i,
                    "t","FINAL",UUID.randomUUID(),read));
            var args=json.createObjectNode().put("binding_id","win_"+i).put("snapshot_id","uia_"+i).put("ref","u"+i);
            String[] pair=name.split(":",2);
            args.put("action",pair[0]);
            if(pair.length==2)args.put("text",pair[1]);
            var result=json.createObjectNode().put("status","unknown").put("code","SENT_UNVERIFIED");
            var ack=result.putObject("data").put("status","SENT_UNVERIFIED");
            if(pair[0].equals("type_and_submit"))ack.put("typedStatus","COMPLETE").put("submitStatus","SENT");
            entries.add(new LoopStore.Call("act"+i,i+1,"window_input_action",args,"fp"+(i+1),
                    "t","FINAL",UUID.randomUUID(),result));
        }
        return entries;
    }


    @Test void aBoundImageClickMustReadTheSameWindowBeforeAnyFurtherInput() {
        var path=navigation("type_and_submit:https://example.org/","click");
        var imageArgs=json.createObjectNode().put("app","Reader").put("question","What control is visible?");
        var imageResult=json.createObjectNode().put("status","verified").put("code","AGENT_READBACK");
        var data=imageResult.putObject("data").put("app","Reader").put("status","VERIFIED").put("ref","u1")
            .put("bindingId","win_0123456789abcdef").put("snapshotId","uia_fedcba9876543210")
            .put("coordinateSpace","IMAGE_PIXELS").put("width",1100).put("height",640);
        var picture=new LoopStore.Call("image",2,"window_vision_read",imageArgs,"fp2","t","FINAL",UUID.randomUUID(),imageResult);
        path.set(2,picture);
        var click=path.getLast();
        var args=((ObjectNode)click.arguments()).put("binding_id",data.path("bindingId").asText())
            .put("snapshot_id",data.path("snapshotId").asText()).put("ref","u1").put("x",400).put("y",140);
        var expected=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        assertEquals(expected,OwnerWebLaunch.clickHost(path,click,data));
        assertEquals("Reader",LoopCoordinator.actedOn(click,path),"V03 lost the verified image selector");
        var look=new LoopStore.Call("auto",4,"uia_snapshot",json.createObjectNode().put("app","Reader"),"fp4","t",
            "EXECUTING",UUID.randomUUID(),null);
        var read=json.createObjectNode().put("status","verified");
        var now=read.putObject("data").put("status","OK").put("app","Reader").put("pageHostHash",expected);
        assertNull(OwnerWebLaunch.checkReadback(path,look,read));
        now.put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("other.org"));
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,look,read));
        now.put("pageHostHash",expected).put("app","Unrelated");
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,look,read));
        now.put("app","Reader").remove("pageHostHash");
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,look,read));
        assertFalse(OwnerWebLaunch.webClick(args,data),"pixels may never grant a subdomain link exception");
        for (var change : List.of("bindingId","snapshotId","ref","coordinateSpace","status","app")) {
            var old=data.remove(change);
            assertNull(LoopCoordinator.actedOn(click,path),change);
            data.set(change,old);
        }
        imageResult.put("status","failed");
        assertNull(LoopCoordinator.actedOn(click,path));
        imageResult.put("status","verified");
        imageArgs.put("app","DESKTOP");
        assertNull(LoopCoordinator.actedOn(click,path));
        imageArgs.put("app","Reader");
        args.put("ref","u2");
        assertNull(LoopCoordinator.actedOn(click,path));
        args.put("ref","u1");
        path.set(2,new LoopStore.Call("later",5,picture.code(),imageArgs,"fp2","t","FINAL",UUID.randomUUID(),imageResult));
        assertNull(LoopCoordinator.actedOn(click,path),"future frames cannot authorize a read");
    }

    @Test void serverHostIsVerifiedBeforeNormalizingTheModelFingerprint() {
        var path=navigation("type_and_submit:https://example.org/a","click");
        var input=path.getLast();
        var proposal=(com.fasterxml.jackson.databind.node.ObjectNode)input.arguments();
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        var dispatched=proposal.deepCopy().put("permit_id","permit").put("execution_mode","DRIVE")
                .put("input_policy","ROUTINE").put("expected_host_hash",host);
        assertTrue(LoopCoordinator.sameCallArguments(path,input,dispatched));
        assertEquals(host,dispatched.path("expected_host_hash").asText());
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy().without("expected_host_hash")));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy().putNull("expected_host_hash")));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy()
                .put("expected_host_hash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("other.org"))));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy().put("text","changed")));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy().put("action","hover")));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched.deepCopy().put("untrusted_extra","x")));
        var search=navigation("type_and_submit:a query","click");
        assertFalse(LoopCoordinator.sameCallArguments(search,search.getLast(),dispatched));
        assertTrue(LoopCoordinator.sameCallArguments(search,search.getLast(),dispatched.deepCopy().without("expected_host_hash")));
        proposal.put("expected_host_hash",host);
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatched),"only the server can bind a destination");
    }

    @Test void separateEnterCannotSkipTheSourceAndLocalReadbackChecks() {
        String url="https://example.org/a";
        var path = navigation("type:"+url,"hotkey:enter");
        var enter=(com.fasterxml.jackson.databind.node.ObjectNode)path.removeLast().arguments();
        for (String key : List.of("Enter","Return","vk_0x0d","alt+enter","ctrl+enter"))
            assertEquals(url,OwnerWebLaunch.pendingAddress(path,enter.put("text",key)));
        assertNull(OwnerWebLaunch.pendingAddress(path,enter.put("text","ctrl+a")));
        enter.put("text","enter");
        var read=(com.fasterxml.jackson.databind.node.ObjectNode)path.getLast().result().path("data");
        read.put("app","different");
        assertNull(OwnerWebLaunch.pendingAddress(path,enter));
        read.put("app","Reader");
        read.putArray("refs").addObject().put("k","document").put("f",true);
        assertNull(OwnerWebLaunch.pendingAddress(path,enter));
        assertNull(OwnerWebLaunch.pendingAddress(navigation("type:query with "+url),enter));
        assertNull(OwnerWebLaunch.pendingAddress(navigation("type:"+url,"click"),enter));
    }

    private static String runtimeFacts(List<LoopStore.Call> calls) {
        return NativeRuntimeContext.project(List.of(),"DRIVE",true,null,true,0,null,calls).getLast().content();
    }

    @Test void verifiedPageSignalsItsPinButAnOrdinaryQueryCannotMoveThePin() {
        var path=navigation("type_and_submit:https://example.org/","type_and_submit:example topic","click");
        path.removeLast();
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        for(int i:List.of(2,4)) {
            ((ObjectNode)path.get(i).result()).put("code","AGENT_READBACK");
            facts(path,i).put("pageHostHash",host).put("bindingId","win_%016x".formatted(i))
                    .put("snapshotId","uia_%016x".formatted(i));
        }
        var before=path.subList(0,3);
        assertNull(OwnerWebLaunch.checkReadback(before,path.get(2),path.get(2).result()));
        String facts=runtimeFacts(before);
        assertTrue(facts.contains("\"browserHostPinned\":true"));
        assertFalse(facts.contains(host));
        assertFalse(facts.contains("example.org"));
        assertFalse(runtimeFacts(path.subList(0,4)).contains("browserHostPinned"));
        var latest=path.getLast();
        assertNull(OwnerWebLaunch.checkReadback(path,latest,latest.result()));
        assertTrue(runtimeFacts(path).contains("browserHostPinned"));
        facts(path,4).put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("other.org"));
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,latest,latest.result()));
        assertFalse(runtimeFacts(path).contains("browserHostPinned"));
        facts(path,4).put("pageHostHash",host).put("app","Unrelated");
        assertFalse(runtimeFacts(path).contains("browserHostPinned"));
        facts(path,4).put("app","Reader").set("snapshotId",facts(path,2).path("snapshotId"));
        assertFalse(runtimeFacts(path).contains("browserHostPinned"));
        facts(path,4).put("snapshotId","uia_0000000000000004");
        ((ObjectNode)latest.result()).put("status","failed");
        assertFalse(runtimeFacts(path).contains("browserHostPinned"));
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,latest,latest.result()));
    }

    @Test void addressReceiptRequiresTheBoundBrowserAndFreshHostBeforeExposingContent() {
        var path=navigation("type_and_submit:https://example.org/A","click");
        var read=path.get(2);
        var before=(com.fasterxml.jackson.databind.node.ObjectNode)path.getFirst().arguments();
        before.put("app","Selector #11");
        var observed=(com.fasterxml.jackson.databind.node.ObjectNode)read.result().path("data");
        var hash=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("www.example.org");
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,read,read.result()));
        observed.put("pageHostHash",hash);
        assertNull(OwnerWebLaunch.checkReadback(path,read,read.result()));
        assertEquals(hash,OwnerWebLaunch.expectedHost(path,observed));
        observed.put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("other.org"));
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,read,read.result()));
        observed.put("app","other");
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,read,read.result()));
        assertNull(OwnerWebLaunch.expectedHost(path,observed));
        assertNull(OwnerWebLaunch.expectedHost(navigation("type_and_submit:a search"),observed.put("app","Reader")));
        var refused=(com.fasterxml.jackson.databind.node.ObjectNode)path.get(1).result();
        refused.put("code","FOCUS_CHANGED").put("status","failed").put("effectOccurred",false);
        assertNull(OwnerWebLaunch.expectedHost(path,observed));
    }

    @Test void repeatedNavigationWarnsOnNextModelTurnWithoutBlockingToolsOrSpendingAnotherRequest() throws Exception {
        var h=new FakeLoopHarness();
        var path=navigation("scroll","click","click","hotkey:ctrl+a","type_and_submit:Exact private query",
                "scroll","click","click","hotkey:ctrl+a","type_and_submit:Exact private query");
        h.calls.addAll(path);
        var a=path.get(9);var b=path.getLast();
        String oldFp=LoopCoordinator.fingerprint(a.code(),a.arguments(),h.device);
        String newFp=LoopCoordinator.fingerprint(b.code(),b.arguments(),h.device);
        assertNotEquals(oldFp,newFp,"fresh snapshots change the dispatch identity");
        assertEquals(2,LoopCoordinator.timesTyped(path,b.arguments()));
        var reply=new NativeReply("Chưa đủ dữ kiện để đối chiếu.",List.of(),new AiProvider.Usage(20,4),"stop");
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
            List<NativeMessage> projected=inv.getArgument(0);
            var facts=projected.getLast().content();
            assertTrue(facts.contains("possibleNavigationCycle"),"two matching sequences did not inform the next decision");
            assertFalse(facts.contains("Exact private query"));
            assertEquals(h.tools,inv.getArgument(1,Set.class));
            return reply;
        });
        h.coordinator.process(h.runId);
        verify(h.provider,times(1)).requestNative(anyList(),anySet());
        verify(h.usage,times(1)).reserve(any(),anyString(),anyInt());
        assertEquals(path,h.calls);
        assertTrue(h.toolViews.isEmpty());
        assertTrue(h.messages.stream().noneMatch(m->Objects.toString(m.content(),"").contains("possibleNavigationCycle")));
    }

    @Test void cycleGivesTheModelAConcreteRedactedTrailEvenWhenIdsChange() throws Exception {
        // A page, an intermediate loading title and a second visit. The first visits include a detour.
        var path=navigation("scroll","click","click","hotkey:ctrl+c","type_and_submit:private query",
                "click","hotkey:ctrl+a","type_and_submit:private query","scroll","click",
                "click","hotkey:ctrl+c","type_and_submit:private query","scroll","click",
                "hotkey:ctrl+arbitrary-secret");
        int[] views={0,0,1,1,1,0,0,0,0,0,2,1,1,0,0,2};
        for(int i=0;i<views.length;i++) ((ObjectNode)path.get(2*i).result().path("data"))
                .put("title","External label "+views[i]);
        var cycle=NativeNavigationCycle.detect(path);
        assertNotNull(cycle);
        assertEquals(NativeNavigationCycle.Kind.OBSERVED_VIEWS,cycle.kind());
        String facts=NativeRuntimeContext.project(List.of(),"DRIVE",true,cycle).getLast().content();
        var hint=json.readTree(facts.substring(facts.indexOf('\n')+1)).path("possibleNavigationCycle");
        assertEquals("CHANGE_APPROACH_OR_VERIFY_ROUTINE_RETRY",hint.path("nextDecision").asText());
        var trail=hint.path("recentInputs");
        assertTrue(trail.isArray() && trail.size()<=8);
        assertTrue(trail.toString().contains("copy_shortcut"));
        assertTrue(trail.toString().contains("type_and_submit"));
        assertEquals("hotkey",trail.get(trail.size()-1).asText());
        for(String hidden:List.of("External label","private query","arbitrary-secret","win_","uia_")){
            assertFalse(facts.contains(hidden));
            assertFalse(cycle.toString().contains(hidden));
        }
    }

    @Test void repeatedSelectAllAndPlainTypeWarnOnlyForSameDeliveredTextAndView() {
        var path=navigation("hotkey:ctrl+a","type:private input","hotkey:ctrl+a","type:private input");
        var cycle=NativeNavigationCycle.detect(path);
        assertNotNull(cycle);
        assertEquals(NativeNavigationCycle.Kind.INPUT_SEQUENCE,cycle.kind());
        assertEquals(List.of("hotkey","type","hotkey","type"),cycle.recentInputs());
        assertEquals(2,cycle.period());
        assertFalse(cycle.toString().contains("private input"));
        assertNull(NativeNavigationCycle.detect(path.subList(0,7)));
        assertNull(NativeNavigationCycle.detect(navigation("hotkey:ctrl+a","type:one","hotkey:ctrl+a","type:two")));
        assertNull(NativeNavigationCycle.detect(navigation("hotkey:ctrl+c","type:one","hotkey:ctrl+c","type:one")));
        var after=(com.fasterxml.jackson.databind.node.ObjectNode)path.get(4).result().path("data");
        after.put("title","different");
        assertNull(NativeNavigationCycle.detect(path));
        after.put("title","Page").put("pageHostHash","other");
        assertNull(NativeNavigationCycle.detect(path));
        after.remove("pageHostHash");
        ((com.fasterxml.jackson.databind.node.ObjectNode)path.getLast().result().path("data")).put("typedStatus","PARTIAL");
        assertNull(NativeNavigationCycle.detect(path));
    }

    @Test void aRefusalUnconfirmedSubmitOrChangedQueryIsNotRepeatedNavigation() throws Exception {
        var path=navigation("click","type_and_submit:q","click","type_and_submit:q");
        var hint=NativeNavigationCycle.detect(path);
        assertNotNull(hint);
        assertEquals(NativeNavigationCycle.Kind.INPUT_SEQUENCE,hint.kind());
        assertEquals(2,hint.period());
        assertEquals(1,hint.firstOrdinal());
        assertEquals(5,hint.repeatOrdinal());
        assertNull(NativeNavigationCycle.detect(navigation("click","type_and_submit:q","click","type_and_submit:r")));
        assertNull(NativeNavigationCycle.detect(navigation("scroll","click","scroll","click")));
        assertNull(NativeNavigationCycle.detect(navigation("click","type:draft","click","type:draft")));
        assertNull(NativeNavigationCycle.detect(navigation("hotkey:ctrl+a","type_and_submit:q","hotkey:ctrl+a","type_and_submit:q")));
        assertNull(NativeNavigationCycle.detect(navigation("click","type_and_submit:q")));
        var last=(ObjectNode)path.getLast().result();
        ((ObjectNode)last.path("data")).put("submitStatus","NOT_SENT");
        assertNull(NativeNavigationCycle.detect(path));
        ((ObjectNode)last.path("data")).put("submitStatus","SENT").put("status","UNKNOWN");
        assertNull(NativeNavigationCycle.detect(path));
        ((ObjectNode)last.path("data")).put("status","SENT_UNVERIFIED");
        last.put("effectOccurred",false);
        assertNull(NativeNavigationCycle.detect(path));
        var otherApp=navigation("click","type_and_submit:q","click","type_and_submit:q");
        ((ObjectNode)otherApp.get(4).result().path("data")).put("app","Other");
        assertNull(NativeNavigationCycle.detect(otherApp));
    }

    @Test void repeatedViewsRequireInputAndDoNotCopyPageLabelsIntoTrustedFacts() throws Exception {
        var path=navigation("click","click","click","click","click");
        for(int i=0;i<8;i+=2)((ObjectNode)path.get(i).result().path("data"))
                .put("title",i%4==0?"untrusted title A":"untrusted title B");
        assertNull(NativeNavigationCycle.detect(path.subList(0,6)));
        var hint=NativeNavigationCycle.detect(path.subList(0,7));
        assertNotNull(hint);
        assertEquals(NativeNavigationCycle.Kind.OBSERVED_VIEWS,hint.kind());
        assertNull(NativeNavigationCycle.detect(path),"a distinct new page is progress");
        assertNull(NativeNavigationCycle.detect(List.of(path.get(0),path.get(2),path.get(4),path.get(6))));
        var facts=NativeRuntimeContext.project(List.of(NativeMessage.user("Read")),"DRIVE",true,hint).getLast().content();
        var fields=json.readTree(facts.substring(facts.indexOf('\n')+1));
        assertEquals(4,fields.at("/possibleNavigationCycle/repeatOrdinal").asInt());
        assertFalse(facts.contains("untrusted title"));
        assertFalse(facts.contains("win_"));
        assertFalse(NativeRuntimeContext.project(List.of(),"DRIVE",false).getLast().content().contains("possibleNavigationCycle"));
    }

    private List<LoopStore.Call> repeatedRoute() {
        // Two visits to a search list and the very same detail. Control IDs rotate on every snapshot.
        var path = navigation("click","click","click","click");
        for (int i=0;i<8;i+=2) {
            var screen=(ObjectNode)path.get(i).result().path("data");
            String bid="win_%016x".formatted(i+1), sid="uia_%016x".formatted(i+1);
            screen.put("title", i%4==0 ? "Search list" : "Mission report").put("pageHostHash","a".repeat(64))
                    .put("snapshotId",sid).put("bindingId",bid);
            var refs=screen.putArray("refs");
            refs.addObject().put("r","u"+(i+1)).put("k","link").put("n",i%4==0 ? "Mission report" : "All results").putArray("p").add("invoke");
            refs.addObject().put("r","u"+(i+2)).put("k","link").put("n","Another source").putArray("p").add("invoke");
            ((ObjectNode)path.get(i+1).arguments()).put("binding_id",bid).put("snapshot_id",sid)
                .put("ref","u"+(i+1)).put("text","").put("effect_class","LOCAL_UI").put("consequence","NONE");
        }
        return path;
    }


    private static ObjectNode facts(List<LoopStore.Call> path,int step) {
        return (ObjectNode)path.get(step).result().path("data");
    }

    private List<LoopStore.Call> tracked(String state,String relation) {
        var path=samePageAction(true);
        var out=facts(path,1).put("targetState",state);
        out.put("transition",dev.jarvis.shared.protocol.WindowTransition.receipt(out).name());
        facts(path,2).putObject("reactionTo").put("snapshotId",out.path("snapshotId").asText()).put("relation",relation);
        return path;
    }

    private static NativeFeedback checkReaction(List<LoopStore.Call> path,String kind,boolean needsRead) {
        var result=NativeFeedback.latest(path);
        assertNotNull(result);
        assertEquals(kind,result.transition().name());
        assertEquals(needsRead,result.needsRead());
        assertEquals(!needsRead || result.mayMoveOn(),result.permits("window_input_action"));
        assertTrue(result.permits("uia_snapshot"));
        if (needsRead) {
            assertFalse(result.permits("open_application"));
            assertFalse(result.permits("browser_open_in"));
            assertFalse(result.permits("surface_pointer"));
        }
        return result;
    }

    private List<LoopStore.Call> submittedSearch() {
        var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        for (int i:List.of(0,2)) {
            var view=facts(path,i).put("focus","MATCHED").put("offset",0);
            var editor=(ObjectNode)view.at("/refs/0");
            editor.put("k","edit").put("n","Find").put("f",true).putArray("p").add("value");
            view.putArray("texts").add("Library");
        }
        ((ObjectNode)path.get(1).arguments()).put("action","type_and_submit").put("text","Mưa sao");
        facts(path,1).put("action","type_and_submit").put("typedStatus","COMPLETE").put("submitStatus","SENT");
        facts(path,2).withArray("texts").add("Mưa sao");
        return path;
    }

    @Test void submitCanRevealAMatchingResultWithoutChangingTitleOrHost() {
        for (String kind:List.of("link","listitem")) {
            var path=submittedSearch();
            checkReaction(path,"UNKNOWN",true);
            var fresh=anotherReading(path.getLast(),3);
            path.add(fresh);
            var hit=(ObjectNode)facts(path,3).at("/refs/1");
            hit.put("k",kind).put("n","Thư mục – MƯA SAO băng");
            var observed=checkReaction(path,"EXPECTED",false);
            assertEquals("SENT_UNVERIFIED",observed.action().result().path("code").asText());
            assertFalse(NativeGoal.reached("text:Verified second source",path,1,3));
            var replay=((ObjectNode)path.get(1).arguments()).deepCopy().put("ref","u3")
                    .put("binding_id",facts(path,3).path("bindingId").asText())
                    .put("snapshot_id",facts(path,3).path("snapshotId").asText());
            assertTrue(observed.repeats(replay));
            assertFalse(observed.repeats(replay.put("text","Another question")));
        }
    }

    @Test void queryEchoAndUnrelatedChangesDoNotProveSubmission() {
        var path=submittedSearch();
        var view=facts(path,2);
        view.withArray("texts").add("Mưa sao băng").add("More entries").add("Another update");
        var row=(ObjectNode)view.at("/refs/1");
        for(String label:List.of("Mưa sao","Mưa saox","xMưa sao băng","sao Mưa","Weather")) {
            row.put("n",label);
            checkReaction(path,"UNKNOWN",true);
        }
        row.put("n","Mưa sao băng").put("k","edit");
        checkReaction(path,"UNKNOWN",true);
        row.put("k","link");
        ((ObjectNode)facts(path,0).at("/refs/1")).put("n","mưa SAO băng");
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void matchingResultNeedsACompleteBoundSubmitAndFreshForegroundTree() {
        for(String fault:List.of("miss","partial","send","window","proof","focus","stale","off","host","url","role")) {
            var path=submittedSearch();
            var after=facts(path,2);
            var result=(ObjectNode)after.at("/refs/1");
            result.put("n","Mưa sao – bản tin");
            switch(fault) {
                case "miss" -> ((ObjectNode)facts(path,0).at("/refs/0")).put("f",false);
                case "partial" -> facts(path,1).put("typedStatus","PARTIAL");
                case "send" -> facts(path,1).put("submitStatus","UNKNOWN");
                case "window" -> facts(path,1).put("targetState","UNAVAILABLE");
                case "proof" -> ((ObjectNode)after.path("reactionTo")).put("relation","BACKGROUND");
                case "focus" -> ((ObjectNode)after.path("reactionTo")).put("snapshotId","uia_eee0000000000000");
                case "stale" -> after.put("snapshotId",facts(path,0).path("snapshotId").asText());
                case "off" -> after.put("offset",2);
                case "host" -> after.remove("pageHostHash");
                case "url" -> {
                    ((ObjectNode)path.get(1).arguments()).put("text","https://example.org/");
                    result.put("n","Details for https://example.org/");
                }
                case "role" -> ((ObjectNode)facts(path,0).at("/refs/0")).put("k","link");
            }
            checkReaction(path,"UNKNOWN",true);
        }
    }

    private List<LoopStore.Call> relabelledButton() {
        var path=tracked("TRACKED","FOREGROUND");
        for (int i:new int[]{0,2}) {
            var v=facts(path,i).put("truncated",false).put("focus","MATCHED");
            ((ObjectNode)v.at("/refs/0")).put("k","button").put("f",true);
        }
        ((ObjectNode)facts(path,2).at("/refs/0")).put("n","Pause");
        ((ObjectNode)facts(path,2).at("/refs/1")).put("n","0:05");
        return path;
    }
    private ObjectNode probeNext(List<LoopStore.Call> path,String ref,String action) {
        var v=facts(path,path.size()-1);
        return json.createObjectNode().put("action",action).put("ref",ref).put("effect_class","LOCAL_UI").put("text","")
            .put("binding_id",v.path("bindingId").asText()).put("snapshot_id",v.path("snapshotId").asText());
    }

    @Test void aRelabelledButtonAndAnotherChangeAllowsADifferentStepOnly() {
        var p=relabelledButton();
        var f=checkReaction(p,"UNKNOWN",true);
        assertTrue(f.permits("window_input_action"));
        verdict("pressed button",true,p,probeNext(p,"u3","click"));
        verdict("another control",false,p,probeNext(p,"u4","click"));
    }
    @Test void inputStaysLockedWithoutTheSameLiveWindowOrAfterANonRoutineStep() {
        for (var why:List.of("background","otherApp","otherFocus","gone","unbound","interrupted","review")) {
            var p=relabelledButton();
            var after=facts(p,2);
            switch(why) {
                case "background" -> ((ObjectNode)after.path("reactionTo")).put("relation","BACKGROUND");
                case "otherApp" -> after.put("app","Other");
                case "otherFocus" -> after.put("focus","OTHER_PROCESS");
                case "gone" -> facts(p,1).put("targetState","GONE");
                case "unbound" -> after.remove("reactionTo");
                case "interrupted" -> facts(p,1).put("status","UNKNOWN").put("reason","OWNER_POINTER_MOVED");
                case "review" -> ((ObjectNode)facts(p,0).at("/refs/0")).put("consequence","EXTERNAL_DISCLOSURE");
            }
            assertFalse(NativeFeedback.latest(p).permits("window_input_action"),why);
        }
    }
    @Test void pagingBackAndForthOrATitleCounterDoesNotResetBlockedAttempts() {
        var p=new ArrayList<>(relabelledButton());
        for (int i=0;i<6;i++) {
            var q=anotherReading(p.get(2),p.size());
            ((ObjectNode)q.result().path("data")).put("title","Page ("+i+")").put("offset",i%2*40);
            p.add(q);
            p.add(blockedMethod(p.size(),"uia_snapshot",json.createObjectNode().put("app","Reader").put("offset",i%2*40)));
        }
        assertTrue(NativeNavigationCycle.readOnly(p));
        for (var code:List.of("wait","list_open_windows","surface_snapshot")) {
            var r=json.createObjectNode().put("status","verified").put("code","AGENT_READBACK");
            r.putObject("data").put("status","VERIFIED");
            assertFalse(OwnerWebLaunch.deliveredStep(new LoopStore.Call(code,99,code,json.createObjectNode(),code,"t","FINAL",UUID.randomUUID(),r)),code);
        }
    }
    private void verdict(String note,boolean blocked,List<LoopStore.Call> p,ObjectNode next) {
        assertEquals(blocked?RoutineRecovery.Verdict.BLOCK:RoutineRecovery.Verdict.NORMAL,RoutineRecovery.decision(p,next).verdict(),note);
    }
    @Test void unconfirmedTextBlocksCommitAndRetypingButNotNavigation() {
        for (var act:List.of("type","type_and_submit")) {
            var p=submittedSearch();
            if ("type".equals(act)) { ((ObjectNode)p.get(1).arguments()).put("action",act); facts(p,1).put("action",act).remove("submitStatus"); facts(p,2).putArray("texts").add("Library"); ((ObjectNode)facts(p,2).at("/refs/1")).put("n","Changed"); facts(p,1).put("transition",dev.jarvis.shared.protocol.WindowTransition.receipt(facts(p,1)).name()); }
            var f=NativeFeedback.latest(p);
            assertTrue(f.permits("window_input_action"),act);
            for (var k:List.of("esc","tab","alt+left","ctrl+a")) verdict(act+k,false,p,probeNext(p,"u3","hotkey").put("text",k));
            for (var k:List.of("enter","ctrl+enter","space","return","alt+shift+return","ctrl+space")) verdict(act+k,true,p,probeNext(p,"u3","hotkey").put("text",k));
            verdict("again",true,p,probeNext(p,"u3",act).put("text","Mưa sao"));
            verdict("other",false,p,probeNext(p,"u4","click"));
        }
    }
    @Test void noDispatchAllowsChangingMethodsOnlyOnTheSameForegroundWindow() {
        for (var where:List.of("FOREGROUND","BACKGROUND","none")) for (boolean point:List.of(false,true)) {
            var p=relabelledButton();
            ((ObjectNode)facts(p,2).at("/refs/0")).put("n",facts(p,0).at("/refs/0/n").asText()); // same named control
            var r=(ObjectNode)p.get(1).result(); r.put("status","failed").put("code","STALE_TARGET").put("effectOccurred",false).put("retryable",true);
            facts(p,1).put("status","STALE_TARGET").put("effectOccurred","false").put("verification","NONE");
            facts(p,1).put("reason","UIA_REF_NO_BOUNDS").remove("targetState");
            facts(p,1).put("transition",dev.jarvis.shared.protocol.WindowTransition.receipt(facts(p,1)).name());
            if ("none".equals(where)) facts(p,2).remove("reactionTo"); else ((ObjectNode)facts(p,2).path("reactionTo")).put("relation",where);
            if (point) ((ObjectNode)p.get(1).arguments()).put("x",10).put("y",10);
            var f=NativeFeedback.latest(p);
            if (!"FOREGROUND".equals(where)) { assertFalse(f.permits("window_input_action")); continue; }
            assertTrue(f.permits("window_input_action"),where+point);
            verdict("same control",!point,p,probeNext(p,"u3","click"));
            verdict("image point",point,p,probeNext(p,"u3","click").put("x",11).put("y",10));
        }
    }
    @Test void aNewPageButNotAnotherReadResetsTheConsecutiveBlocks() {
        var p=new ArrayList<>(relabelledButton());
        for (int i=0;i<4;i++) {
            assertFalse(NativeNavigationCycle.readOnly(p),"n"+i);
            p.add(blockedMethod(p.size(),"uia_snapshot",json.createObjectNode().put("app","Reader")));
            if (i<3) p.add(anotherReading(p.get(2),p.size()));
        }
        assertTrue(NativeNavigationCycle.readOnly(p));
        var q=anotherReading(p.get(2),p.size()); ((ObjectNode)q.result().path("data")).put("title","New page"); p.add(q);
        assertFalse(NativeNavigationCycle.readOnly(p));
    }

    @Test void replacementOfTheSelectedButtonCanConfirmAReactionButUnrelatedChangesCannot() {
        var path=tracked("TRACKED","FOREGROUND");
        for (int i:new int[]{0,2}) {
            var view=facts(path,i).put("truncated",false);
            ((ObjectNode)view.at("/refs/0")).put("k","button");
        }
        var old=facts(path,0).at("/refs/0/n").asText();
        var selected=(ObjectNode)facts(path,2).at("/refs/0");
        var unrelated=(ObjectNode)facts(path,2).at("/refs/1");
        selected.put("n","Replacement");
        checkReaction(path,"EXPECTED",false);
        facts(path,2).put("truncated",true);
        checkReaction(path,"UNKNOWN",true);
        facts(path,2).put("truncated",false);
        unrelated.put("n","Unrelated control changed");
        checkReaction(path,"UNKNOWN",true);
        selected.put("n",old);
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void expectedOnlyForFreshFocusOnTheIntendedControl() {
        var path=tracked("TRACKED","FOREGROUND");
        ((ObjectNode)facts(path,2).at("/refs/0")).put("f",true);
        checkReaction(path,"EXPECTED",false);
        ((ObjectNode)facts(path,2).at("/refs/0")).remove("f");
        ((ObjectNode)facts(path,2).at("/refs/1")).put("f",true);
        checkReaction(path,"UNKNOWN",true);
    }

    // A menu command may reveal an editor without expanding the menu item itself.
    private List<LoopStore.Call> openedEditor() {
        var path=tracked("TRACKED","FOREGROUND");
        for (int i:List.of(0,2)) {
            var view=facts(path,i).put("truncated",false).put("offset",0).put("focus","MATCHED");
            ((ObjectNode)view.at("/refs/0")).put("k","menuitem").put("n","Tìm trong tài liệu");
            var doc=(ObjectNode)view.at("/refs/1");
            doc.put("k","document").put("n","Chapter");
            doc.putArray("p").add("scroll");
            if (i==0) doc.put("f",true);
            view.withArray("refs").addObject().put("r","u5").put("k","edit").put("n","Address")
                    .putArray("p").add("value");
        }
        facts(path,2).withArray("refs").addObject().put("r","u6").put("k","edit").put("n","Tìm trong tài liệu")
                .put("inDocument",true).put("f",true).putArray("p").add("value");
        return path;
    }

    @Test void menuCanRevealANewMatchingFocusedPageEditorWithoutVerifyingTheGoal() {
        var path=openedEditor();
        checkReaction(path.subList(0,2),"UNKNOWN",true);
        var reaction=checkReaction(path,"EXPECTED",false);
        assertSame(path.getLast(),reaction.after());
        assertEquals(NativeFeedback.EditorProof.MATCHED,reaction.editorProof());
        assertFalse(NativeGoal.reached("text:A checked result",path,1,2));
        assertEquals("unknown",path.get(1).result().path("status").asText());
        assertEquals("SENT_UNVERIFIED",path.get(1).result().path("code").asText());
    }

    @Test void menuReactionCannotComeFromAnUnrelatedOrUnsafeEditor() {
        for (var fault:List.of("address","other","substring","unnamed","redacted","oldEditor","otherEditor",
                "duplicate","noFocus","ambiguousFocus","otherFocus","notDoc","background","notBound","reused",
                "noHost","paged","cropped","missingProof","private","password","unreadable","review","point",
                "badMenu","otherType","toggle","wrongTarget","noHit","movedApp","wrongBefore","conflictingTrigger",
                "differentDocument","missingTitle","sameHostOtherPage","differentOrigin","unsafeNewField","refused","interrupted")) {
            var path=openedEditor();
            var before=facts(path,0);
            var after=facts(path,2);
            var menu=(ObjectNode)before.at("/refs/0");
            var field=(ObjectNode)after.at("/refs/3");
            switch(fault) {
                case "address" -> field.remove("inDocument");
                case "other" -> field.put("n","Email");
                case "substring" -> field.put("n","Tìm trong tài liệu chi tiết");
                case "unnamed" -> {menu.put("n","");field.put("n","");}
                case "redacted" -> {menu.put("n","[đã ẩn]");field.put("n","[đã ẩn]");}
                case "oldEditor" -> before.withArray("refs").add(field.deepCopy().put("r","u7").put("f",false));
                case "otherEditor" -> after.withArray("refs").add(field.deepCopy().put("r","u7").put("n","Other").put("f",false));
                case "duplicate" -> before.withArray("refs").add(menu.deepCopy().put("r","u8"));
                case "noFocus" -> field.remove("f");
                case "ambiguousFocus" -> ((ObjectNode)after.at("/refs/2")).put("f",true);
                case "otherFocus" -> after.put("focus","NONE");
                case "notDoc" -> ((ObjectNode)before.at("/refs/1")).put("k","tab");
                case "background" -> ((ObjectNode)after.path("reactionTo")).put("relation","BACKGROUND");
                case "notBound" -> ((ObjectNode)after.path("reactionTo")).put("snapshotId","uia_ee00000000000000");
                case "reused" -> after.set("snapshotId",before.path("snapshotId"));
                case "noHost" -> { before.remove("pageHostHash");after.remove("pageHostHash"); }
                case "paged" -> {before.put("offset",10);after.put("offset",10);}
                case "cropped" -> before.put("truncated",true);
                case "missingProof" -> after.remove("reactionTo");
                case "private" -> field.put("private",true);
                case "password" -> field.put("password",true);
                case "unreadable" -> field.putArray("p").add("invoke");
                case "review" -> menu.put("consequence","EXTERNAL_DISCLOSURE");
                case "point" -> ((ObjectNode)path.get(1).arguments()).put("x",52).put("y",7);
                case "badMenu" -> menu.put("k","link");
                case "otherType" -> field.put("k","button");
                case "toggle" -> menu.put("toggled",false);
                case "wrongTarget" -> facts(path,1).put("ref","u999");
                case "noHit" -> menu.put("noBounds",true);
                case "movedApp" -> after.put("app","Other");
                case "wrongBefore" -> before.put("focus","NONE");
                case "conflictingTrigger" -> before.withArray("refs").add(menu.deepCopy().put("r","u8").put("k","button"));
                case "differentDocument" -> ((ObjectNode)after.at("/refs/1")).put("n","Other");
                case "missingTitle" -> {before.remove("title");after.remove("title");}
                case "sameHostOtherPage" -> after.put("title","Next");
                case "differentOrigin" -> after.put("pageHostHash","b".repeat(64));
                case "unsafeNewField" -> field.put("consequence","FINANCIAL");
                case "refused" -> facts(path,1).put("status","STALE_TARGET");
                case "interrupted" -> facts(path,1).put("reason","OWNER_POINTER_MOVED").put("status","UNKNOWN");
            }
            var reaction=NativeFeedback.latest(path);
            assertNotNull(reaction,fault);
            assertNotEquals(NativeFeedback.EditorProof.MATCHED,reaction.editorProof(),fault);
            if (fault.equals("sameHostOtherPage") || fault.equals("differentOrigin")) {
                assertEquals("PAGE_CHANGED",reaction.transition().name(),fault);
                continue;
            }
            assertTrue(reaction.needsRead(),fault);
            // The previous effect is still unresolved. Only an independent action can be proposed.
            boolean locked=Set.of("background","notBound","reused","missingProof","review","point",
                    "wrongTarget","movedApp","refused","interrupted").contains(fault);
            assertEquals(!locked,reaction.mayMoveOn(),fault);
            assertEquals(!locked,reaction.permits("window_input_action"),fault);
        }
    }

    @Test void editorProofUsesTheFullAccessibleNameAndCannotCopyItIntoDiagnostics() {
        var path=openedEditor();
        ((ObjectNode)facts(path,0).at("/refs/0")).put("k","button").put("n","Find in page");
        var field=(ObjectNode)facts(path,2).at("/refs/3");
        field.put("n","FIND   IN PAGE");
        checkReaction(path,"EXPECTED",false);
        field.put("n","Find in page for private-sample");
        var reason=checkReaction(path,"UNKNOWN",true).editorProof();
        assertEquals(NativeFeedback.EditorProof.LABEL_MISMATCH,reason);
        assertFalse(reason.toString().contains("private-sample"));
    }

    @Test void aLiveWindowAllowsOtherInputWithoutClaimingTheExpectedEditor() throws Exception {
        for (boolean match:List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            var modes=mock(ExecutionModeRegistry.class);
            when(modes.get(h.owner)).thenReturn("DRIVE");
            h.coordinator.executionModeRegistry(modes);
            var path=openedEditor();
            if (!match) ((ObjectNode)facts(path,2).at("/refs/3")).put("n","Unrelated");
            h.calls.addAll(path);
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                List<NativeMessage> messages=inv.getArgument(0);
                var facts=messages.getLast().content();
                var state=json.readTree(facts.substring(facts.indexOf('\n')+1));
                assertEquals(match?"EXPECTED":"UNKNOWN",state.path("transition").asText());
                assertEquals(!match,state.path("requiresObservation").asBoolean());
                assertFalse(facts.contains("Tìm trong tài liệu"));
                Set<String> offered=inv.getArgument(1);
                assertTrue(offered.contains("window_input_action"));
                assertEquals(!match,state.path("mayMoveOn").asBoolean());
                return new NativeReply(null,List.of(h.tc("observe","uia_snapshot",
                        json.createObjectNode().put("app","Reader"))),new AiProvider.Usage(9,5),"tool_calls");
            });
            h.coordinator.process(h.runId);
            verify(h.provider).requestNative(anyList(),anySet());
            assertEquals(1,h.calls.stream().filter(c->"window_input_action".equals(c.code())).count());
        }
    }

    @Test void expectedScrollRequiresTheSameAxisInTheRightDirectionOnOneControl() {
        var path=tracked("TRACKED","FOREGROUND");
        ((ObjectNode)path.get(1).arguments()).put("action","scroll").put("text","down").put("steps",3);
        facts(path,1).put("action","scroll");
        ((ObjectNode)facts(path,0).at("/refs/0")).putObject("scroll").put("verticalPercent",10);
        var percent=((ObjectNode)facts(path,2).at("/refs/0")).putObject("scroll").put("verticalPercent",12);
        checkReaction(path,"EXPECTED",false);
        percent.put("verticalPercent",8);
        checkReaction(path,"UNKNOWN",true);
        percent.remove("verticalPercent");
        percent.put("horizontalPercent",75);
        checkReaction(path,"UNKNOWN",true);
        percent.put("verticalPercent",12);
        var duplicate=facts(path,2).at("/refs/0").deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode)facts(path,2).path("refs")).add((JsonNode)duplicate);
        checkReaction(path,"UNKNOWN",true);
    }

    // V06. The second image-based scroll moved the focused document. A transient
    // child also exposed a scroll range at zero, but was gone in the next tree.
    private List<LoopStore.Call> imageScrollWithTransientChild() {
        var tracked=tracked("TRACKED","FOREGROUND");
        var path=new ArrayList<LoopStore.Call>();
        path.add(tracked.getFirst());
        path.add(pictureOf(path));
        var image=facts(path,1).put("ref","u1");
        var input=tracked.get(1);
        var args=(ObjectNode)input.arguments();
        args.put("action","scroll").put("text","down").put("steps",3).put("x",440).put("y",252)
                .set("binding_id",image.path("bindingId"));
        args.set("snapshot_id",image.path("snapshotId"));
        path.add(new LoopStore.Call(input.id(),2,input.code(),args,input.fingerprint(),input.target(),
                "FINAL",input.request(),input.result()));
        facts(path,2).put("action","scroll").put("bindingId",image.path("bindingId").asText())
                .put("snapshotId",image.path("snapshotId").asText());
        path.add(anotherReading(tracked.get(2),3));
        ((ObjectNode)facts(path,3).path("reactionTo")).set("snapshotId",image.path("snapshotId"));
        for(int i:List.of(0,3)) {
            var tree=facts(path,i).put("focus","MATCHED").put("offset",0).put("truncated",false);
            var doc=(ObjectNode)tree.at("/refs/0");
            doc.put("k","document").put("n","Index").put("f",true).putArray("p").add("scroll");
            doc.putObject("scroll").put("verticalPercent",i==0?18.618506795754982:37.237013591509964);
        }
        var button=(ObjectNode)facts(path,0).at("/refs/1");
        button.put("k","button").put("n","More").putArray("p").add("scroll");
        button.putObject("scroll").put("verticalPercent",0);
        return path;
    }

    @Test void sameFocusedScrollerMovedAndIncidentalAxisDisappeared() {
        var path=imageScrollWithTransientChild();
        checkReaction(path,"EXPECTED",false);
        assertFalse(NativeGoal.reached(null,path,2,3));
        ((ObjectNode)path.get(2).arguments()).put("text","up");
        ((ObjectNode)facts(path,3).at("/refs/0/scroll")).put("verticalPercent",8);
        checkReaction(path,"EXPECTED",false);
    }

    @Test void ambiguousImageScrollHasToRemainUnknown() {
        for(String fault:List.of("noFocus","ambiguousFocus","differentFocus","duplicate","sameAxis","lostFocus",
                "incomplete","hiddenPrefix","background","changedHostEvidence","wrongDirection","zero","axis",
                "untrusted","wrongProof","reusedSnapshot","missingName","ambiguousName","pointMissing","noLabel",
                "missingPattern","pointOnTree","nameMismatch")) {
            var path=imageScrollWithTransientChild();
            var old=facts(path,0);
            var now=facts(path,3);
            var doc=(ObjectNode)now.at("/refs/0");
            var prior=(ObjectNode)old.at("/refs/0");
            var child=(ObjectNode)old.at("/refs/1");
            switch(fault) {
                case "noFocus" -> prior.remove("f");
                case "ambiguousFocus" -> child.put("f",true);
                case "differentFocus" -> doc.remove("f");
                case "duplicate" -> child.put("k","document").put("n","Index");
                case "sameAxis" -> now.withArray("refs").add(child.deepCopy().put("r","u21"));
                case "lostFocus" -> old.put("focus","OTHER_PROCESS");
                case "incomplete" -> now.put("truncated",true);
                case "hiddenPrefix" -> { old.put("offset",2);now.put("offset",2); }
                case "background" -> ((ObjectNode)now.path("reactionTo")).put("relation","BACKGROUND");
                case "changedHostEvidence" -> old.remove("pageHostHash");
                case "wrongDirection" -> ((ObjectNode)path.get(2).arguments()).put("text","up");
                case "zero" -> doc.set("scroll",prior.path("scroll"));
                case "axis" -> doc.putObject("scroll").put("horizontalPercent",42);
                case "untrusted" -> ((ObjectNode)path.get(1).result()).put("status","failed");
                case "wrongProof" -> ((ObjectNode)now.path("reactionTo")).put("snapshotId","uia_0000000000000001");
                case "reusedSnapshot" -> now.set("snapshotId",old.path("snapshotId"));
                case "missingName" -> doc.put("n","");
                case "ambiguousName" -> {doc.put("n","[đã ẩn]");prior.put("n","[đã ẩn]");}
                case "pointMissing" -> ((ObjectNode)path.get(2).arguments()).remove("y");
                case "missingPattern" -> prior.putArray("p").add("invoke");
                case "nameMismatch" -> prior.put("n","Another page");
                case "pointOnTree" -> {
                    var args=(ObjectNode)path.get(2).arguments();
                    args.set("binding_id",old.path("bindingId"));
                    args.set("snapshot_id",old.path("snapshotId"));
                    facts(path,2).set("bindingId",old.path("bindingId"));
                    facts(path,2).set("snapshotId",old.path("snapshotId"));
                    ((ObjectNode)now.path("reactionTo")).set("snapshotId",old.path("snapshotId"));
                    path.remove(1);
                }
                case "noLabel" -> {doc.put("n","");prior.put("n","");}
            }
            var reaction=NativeFeedback.latest(path);
            assertNotNull(reaction,fault);
            assertEquals("UNKNOWN",reaction.transition().name(),fault);
            assertTrue(reaction.needsRead(),fault);
            // The previous effect is still unresolved. Only an independent action can be proposed.
            boolean locked=Set.of("background","untrusted","wrongProof","reusedSnapshot",
                    "pointMissing","pointOnTree").contains(fault);
            assertEquals(!locked,reaction.mayMoveOn(),fault);
            assertEquals(!locked,reaction.permits("window_input_action"),fault);
        }
    }

    @Test void noChangeDespiteRenewedOpaqueIdsNeverReplaysTheSameAction() {
        var path=tracked("TRACKED","FOREGROUND");
        var feedback=checkReaction(path,"NO_CHANGE",false);
        var next=((ObjectNode)path.get(1).arguments()).deepCopy()
                .put("binding_id",facts(path,2).path("bindingId").asText())
                .put("snapshot_id",facts(path,2).path("snapshotId").asText()).put("ref","u3");
        assertTrue(feedback.repeats(next));
        assertFalse(feedback.repeats(next.put("ref","u4")));
    }

    @Test void noChangeOnAnUnnamedControlStillPreventsAnIdenticalReplay() {
        var path=tracked("TRACKED","FOREGROUND");
        for(int i:new int[]{0,2}) ((ObjectNode)facts(path,i).at("/refs/0")).put("n","");
        var next=((ObjectNode)path.get(1).arguments()).deepCopy()
                .put("binding_id",facts(path,2).path("bindingId").asText())
                .put("snapshot_id",facts(path,2).path("snapshotId").asText()).put("ref","u3");
        assertTrue(checkReaction(path,"NO_CHANGE",false).repeats(next));
    }

    @Test void pageChangeNeedsAnActualTitleChangeAndAValidMatchingWindow() {
        var path=tracked("TRACKED","FOREGROUND");
        facts(path,2).put("title","Details");
        checkReaction(path,"PAGE_CHANGED",false);
        ((ObjectNode)facts(path,2).path("reactionTo")).put("relation","DIFFERENT");
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void differentHostDigestMeansPageChangeAfterTheIndependentHostCheck() {
        var path=tracked("TRACKED","FOREGROUND");
        facts(path,2).put("pageHostHash","b".repeat(64));
        checkReaction(path,"PAGE_CHANGED",false);
        facts(path,2).put("snapshotId",facts(path,0).path("snapshotId").asText());
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void foreignFocusRequiresReadbackAndNeverAllowsTypingInTheMeantime() {
        var path=tracked("TRACKED","BACKGROUND");
        facts(path,0).put("focus","MATCHED");
        facts(path,2).put("focus","OTHER_PROCESS");
        checkReaction(path,"FOCUS_LOST",true);
        assertFalse(checkReaction(path,"FOCUS_LOST",true).permits("list_open_windows"));
    }

    @Test void afterLosingForegroundOnlyAFreshReturnToTheSameWindowUnblocksInput() {
        var path=tracked("LOST_FOREGROUND","BACKGROUND");
        checkReaction(path.subList(0,2),"FOCUS_LOST",true);
        checkReaction(path,"FOCUS_LOST",true);
        ((ObjectNode)facts(path,2).path("reactionTo")).put("relation","FOREGROUND");
        checkReaction(path,"FOCUS_LOST",false);
    }

    @Test void modalIsReadOnlyUntilADeviceReadConfirmsTheOwnedChild() {
        var path=tracked("OWNED_MODAL","FOREGROUND");
        assertTrue(checkReaction(path,"DIALOG",true).permits("list_open_windows"));
        ((ObjectNode)facts(path,2).path("reactionTo")).put("relation","OWNED_MODAL");
        checkReaction(path,"DIALOG",false);
    }

    @Test void lateModalEvidenceOutweighsAnUnchangedPageTitle() {
        var path=tracked("TRACKED","OWNED_MODAL");
        checkReaction(path,"DIALOG",false);
        ((ObjectNode)facts(path,2).path("reactionTo")).put("snapshotId","uia_1212121212121212");
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void aClosedWindowCannotBeReacquiredByItsOldTitle() {
        var path=tracked("GONE","DIFFERENT");
        assertTrue(checkReaction(path,"WINDOW_GONE",true).permits("list_open_windows"));
        assertEquals(facts(path,2).path("title"),facts(path,0).path("title"));
    }

    @Test void disappearanceWinsEvenOverAReportedUiStateChange() {
        var path=tracked("GONE","FOREGROUND");
        facts(path,1).put("status","VERIFIED").put("effectOccurred","true").put("verification","UIA_STATE_CHANGED");
        ((ObjectNode)path.get(1).result()).put("status","verified").put("effectOccurred",true);
        checkReaction(path,"WINDOW_GONE",true);
    }

    @Test void neverReuseAnOldSnapshotEvenWithNewBindingsAndChangedTitle() {
        var path=samePageAction(true);
        facts(path,2).put("title","Next").put("snapshotId",facts(path,0).path("snapshotId").asText());
        checkReaction(path,"UNKNOWN",true);
        ((ObjectNode)path.get(2).result()).put("status","unknown");
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void aClaimUnrelatedTextOrAnUnboundProofDoesNotUnlockTheNextAction() {
        var path=tracked("TRACKED","FOREGROUND");
        facts(path,1).put("transition","EXPECTED");
        checkReaction(path,"UNKNOWN",true);
        facts(path,1).put("transition","UNKNOWN");
        facts(path,2).putArray("texts").add("Arbitrary unrelated text");
        checkReaction(path,"UNKNOWN",true);
        facts(path,2).remove("reactionTo");
        facts(path,2).put("title","Next");
        checkReaction(path,"UNKNOWN",true);
    }

    private List<LoopStore.Call> samePageAction(boolean after) {
        var path=repeatedRoute();
        var read=path.getFirst();
        ((ObjectNode)read.arguments()).put("app","Reader");
        ((ObjectNode)read.result()).put("code","AGENT_READBACK");
        var receipt=(ObjectNode)path.get(1).result().path("data");
        receipt.put("effectOccurred","unknown").put("verification","UNVERIFIED")
                .put("action","click").put("ref","u1")
                .put("bindingId","win_0000000000000001").put("snapshotId","uia_0000000000000001");
        if (!after) return path.subList(0,2);
        ((ObjectNode)path.get(2).arguments()).put("app","Reader");
        ((ObjectNode)path.get(2).result()).put("code","AGENT_READBACK");
        var before=(ObjectNode)read.result().path("data");
        var next=before.deepCopy().put("bindingId","win_0000000000000003").put("snapshotId","uia_0000000000000003");
        ((ObjectNode)next.path("refs").get(0)).put("r","u3");
        ((ObjectNode)next.path("refs").get(1)).put("r","u4");
        ((ObjectNode)path.get(2).result()).set("data",next);
        return path.subList(0,3);
    }

    @Test void pendingInputExposesOnlyObservationAndTheUnchangedPageRefusesAnExactReplay() throws Exception {
        for (boolean observed:List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            var path=samePageAction(observed);
            h.calls.addAll(path);
            var expected=observed?"NO_CHANGE":"UNKNOWN";
            var args=(ObjectNode)path.get(1).arguments().deepCopy();
            if (observed) args.put("binding_id","win_0000000000000003")
                    .put("snapshot_id","uia_0000000000000003").put("ref","u3");
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                List<NativeMessage> messages=inv.getArgument(0);
                var text=messages.getLast().content();
                assertEquals(expected,json.readTree(text.substring(text.indexOf('\n')+1)).path("transition").asText());
                Set<String> offered=inv.getArgument(1);
                if(!observed) assertFalse(offered.contains("window_input_action"));
                return new NativeReply(null,List.of(h.tc("retry","window_input_action",args)),new AiProvider.Usage(5,5),"tool_calls");
            });
            h.coordinator.process(h.runId);
            assertTrue(h.toolViews.isEmpty());
            assertTrue(h.calls.stream().filter(c->c.id().equals("retry")).noneMatch(c->c.request()!=null));
        }
    }

    @Test void pendingReactionDistinguishesReplayedCallIdFromFreshButUnpermittedAction() throws Exception {
        for (boolean replay:List.of(true,false)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
            h.calls.addAll(samePageAction(false));
            var previous=h.calls.getLast();
            var next=h.tc(replay ? previous.id() : "newAttempt",previous.code(),(ObjectNode)previous.arguments());
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                Set<String> offered=inv.getArgument(1);
                assertFalse(offered.contains("window_input_action"));
                return new NativeReply(null,List.of(next),new AiProvider.Usage(1,1),"tool_calls");
            });
            h.coordinator.process(h.runId);
            assertEquals("QUEUED",h.runRef.get().state());
            assertEquals(replay?"NATIVE_CALL_ID":"NATIVE_OBSERVATION_REQUIRED",NativeRecovery.latest(h.runRef.get()).code());
            verify(h.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
            assertTrue(h.toolViews.isEmpty());
            assertEquals(2,h.calls.size());
            assertEquals("SENT_UNVERIFIED",h.calls.getLast().result().path("code").asText());
        }
    }

    @Test void repeatedPathIsBlockedBeforeAnyToolEvenWithFreshIdentifiers() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
        var path=repeatedRoute();
        h.calls.addAll(path.subList(0,7));
        var args=(ObjectNode)path.getLast().arguments();
        assertNotNull(NativeNavigationCycle.detect(h.calls));
        assertNull(NativeToolSchema.validationError("window_input_action",args));
        assertNotNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("window_input_action", args));
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv -> {
            List<NativeMessage> inputs=inv.getArgument(0);
            assertTrue(inputs.getLast().content().contains("possibleNavigationCycle"));
            return new NativeReply(null,List.of(h.tc("repeating","window_input_action",args)),new AiProvider.Usage(12,8),"tool_calls");
        });
        h.coordinator.process(h.runId);
        var last=h.calls.getLast();
        assertEquals("repeating",last.id());
        assertEquals("LOOP_BLOCKED",last.result()==null?null:last.result().path("code").asText());
        assertTrue(last.result().path("effectOccurred").isBoolean());
        assertFalse(last.result().path("effectOccurred").asBoolean(true));
        assertNull(last.request());
        assertTrue(h.toolViews.isEmpty());
        assertEquals("QUEUED",h.runRef.get().state());
    }

    private LoopStore.Call pictureOf(List<LoopStore.Call> path) {
        var i=path.size();
        var result=json.createObjectNode().put("status","verified").put("code","AGENT_READBACK");
        result.putObject("data").put("status","VERIFIED").put("coordinateSpace","IMAGE_PIXELS")
                .put("bindingId","win_%016x".formatted(i+1)).put("snapshotId","uia_%016x".formatted(i+1))
                .put("app","Reader").put("title","Search list").put("width",760).put("height",500);
        var args=json.createObjectNode().put("app","Reader").put("question","Which list is visible?").put("observe_ms",0);
        return new LoopStore.Call("pic"+i,i,"window_vision_read",args,"vision"+i,
                "t","FINAL",UUID.randomUUID(),result);
    }

    // A UIA-bound edit can legitimately follow a read-only screenshot. The dispatch
    // gate keeps the two observations separately. Feedback must use the same pair.
    private List<LoopStore.Call> submittedAfterPicture() {
        var original=submittedSearch();
        var path=new ArrayList<LoopStore.Call>();
        path.add(original.getFirst());
        path.add(pictureOf(path));
        var edit=original.get(1);
        path.add(new LoopStore.Call(edit.id(),2,edit.code(),edit.arguments(),edit.fingerprint(),
                edit.target(),edit.state(),edit.request(),edit.result()));
        path.add(anotherReading(original.getLast(),3));
        facts(path,3).put("title","New document").put("pageHostHash","b".repeat(64));
        return path;
    }

    @Test void verifiedPictureBetweenTreeAndSubmitDoesNotLoseTheConsumedTree() {
        var path=submittedAfterPicture();
        var before=path.subList(0,2);
        var edit=path.get(2);
        assertSame(facts(path,0),LoopCoordinator.observedUiaData(before,edit.arguments()));
        assertFalse(LoopCoordinator.observedFocusMissing(before,edit.arguments()));
        assertTrue(NativeFeedback.matchesReceipt(edit));
        var pending=checkReaction(path.subList(0,3),"UNKNOWN",true);
        assertSame(path.getFirst(),pending.before());
        var observed=checkReaction(path,"PAGE_CHANGED",false);
        assertSame(path.getFirst(),observed.before());
        assertSame(path.getLast(),observed.after());
        assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(path.subList(0,3)));
        assertNull(LoopCoordinator.observedUiaData(path,edit.arguments()));
        assertFalse(NativeGoal.reached("text:Not on the page",path,2,3));
    }

    @Test void unresolvedSubmitAfterPictureStillBlocksOnlyRepeatedObservations() {
        var path=submittedAfterPicture();
        facts(path,3).put("title","Search list").put("pageHostHash","a".repeat(64));
        checkReaction(path,"UNKNOWN",true);
        path.add(anotherReading(path.getLast(),4));
        path.add(pictureOf(path));
        path.add(anotherReading(path.get(4),6));
        var cycle=stalled(path);
        assertNotNull(cycle);
        assertTrue(cycle.wouldRepeat(path,"uia_snapshot",path.getLast().arguments()));
        assertTrue(cycle.wouldRepeat(path,"window_vision_read",path.get(5).arguments()));
        assertFalse(cycle.wouldRepeat(path,"uia_snapshot",json.createObjectNode().put("app","Reader").put("offset",40)));
        assertFalse(cycle.wouldRepeat(path,"window_vision_read",json.createObjectNode().put("app","Reader").put("observe_ms",800)));
        checkReaction(path,"UNKNOWN",true);
        facts(path,6).withArray("texts").add("New paragraph");
        assertNull(stalled(path));
    }

    @Test void anInterveningPictureCannotReviveInvalidOrUnrelatedEvidence() {
        for (String change : List.of("newTree","otherApp","otherTitle","otherSelector","badFrame",
                "badImageId","duplicate","foreignBinding","staleReceipt","wrongRelation","wrongProof",
                "invalidTree","otherInput","focus","launch","future","unboundRef")) {
            var path=submittedAfterPicture();
            var picture=path.get(1);
            switch(change) {
                case "newTree" -> path.set(1,anotherReading(path.getFirst(),1));
                case "otherApp" -> facts(path,1).put("app","Other");
                case "otherTitle" -> facts(path,1).put("title","Other window");
                case "otherSelector" -> ((ObjectNode)picture.arguments()).put("app","Different");
                case "badFrame" -> facts(path,1).put("coordinateSpace","UNKNOWN");
                case "badImageId" -> facts(path,1).put("snapshotId","invalid");
                case "duplicate" -> facts(path,1).put("snapshotId",facts(path,0).path("snapshotId").asText());
                case "foreignBinding" -> facts(path,0).put("bindingId","win_0123456789abcdef");
                case "staleReceipt" -> facts(path,2).put("snapshotId","uia_abcd01234567abcd");
                case "wrongRelation" -> ((ObjectNode)facts(path,3).path("reactionTo")).put("relation","DIFFERENT");
                case "wrongProof" -> ((ObjectNode)facts(path,3).path("reactionTo")).put("snapshotId","uia_abcd01234567abcd");
                case "invalidTree" -> facts(path,0).put("status","NOT_FOUND");
                case "otherInput","focus","launch" -> {
                    var code=switch(change) {case "focus" -> "focus_window"; case "launch" -> "open_application";
                        default -> "window_input_action";};
                    path.set(1,new LoopStore.Call("change",1,code,picture.arguments(),"fp","t",
                            "FINAL",picture.request(),picture.result()));
                }
                case "future" -> path.set(1,new LoopStore.Call("future",6,picture.code(),picture.arguments(),"fp","t",
                        "FINAL",picture.request(),picture.result()));
                case "unboundRef" -> {
                    ((ObjectNode)path.get(2).arguments()).put("ref","u42");
                    facts(path,2).put("ref","u42");
                }
            }
            assertTrue(NativeFeedback.latest(path).needsRead(),change);
            assertFalse(NativeFeedback.latest(path).permits("window_input_action"),change);
        }
    }

    private static NativeReadCycle stalled(List<LoopStore.Call> path) {
        return NativeReadCycle.find(path,NativeFeedback.latest(path));
    }

    @Test void onlyMatchingSettledTreesAreStaleAndUsefulReadsRemainAvailable() {
        var path=submittedSearch();
        var args=json.createObjectNode().put("app","Reader");
        assertNull(stalled(path));
        facts(path,2).put("truncated",true);
        var read=anotherReading(path.getLast(),3);
        path.add(read);
        var cycle=stalled(path);
        assertNotNull(cycle);
        assertTrue(cycle.repeats("uia_snapshot",args,read));
        assertFalse(cycle.repeats("uia_snapshot",args.deepCopy().put("app","Reader #2"),read));
        assertFalse(cycle.repeats("uia_snapshot",args.deepCopy().put("offset",25),read));
        assertFalse(cycle.repeats("uia_snapshot",args.deepCopy().put("limit",100),read));
        assertFalse(cycle.repeats("uia_snapshot",args.deepCopy().put("citation_for","source"),read));
        assertFalse(cycle.repeats("window_vision_read",args,read));
        path.add(pictureOf(path));
        var seen=stalled(path);
        assertNotNull(seen);
        assertFalse(seen.repeats("uia_snapshot",args,read));
        assertTrue(seen.repeats("window_vision_read",args,read));
        var check=anotherReading(read,5);
        path.add(check);
        assertTrue(stalled(path).repeats("uia_snapshot",args,check));
        facts(path,5).withArray("texts").add("New paragraph");
        assertNull(stalled(path));
    }

    @Test void differentEvidenceAndMissingBindingsBreakTheReadCycle() {
        for(String change:List.of("focus","scroll","page","proof","sameId","ref","state","other","value","offset")) {
            var path=submittedSearch();
            path.add(anotherReading(path.getLast(),3));
            var fresh=facts(path,3);
            switch (change) {
                case "focus" -> fresh.put("focus","CONTAINED");
                case "scroll" -> ((ObjectNode)fresh.at("/refs/1")).putObject("scroll").put("verticalPercent",20);
                case "page" -> fresh.put("title","Another page");
                case "proof" -> fresh.remove("reactionTo");
                case "sameId" -> fresh.set("snapshotId",facts(path,2).path("snapshotId"));
                case "ref" -> ((ObjectNode)fresh.at("/refs/1")).put("n","Another line");
                case "state" -> ((ObjectNode)fresh.at("/refs/1")).put("selected",true);
                case "other" -> ((ObjectNode)fresh.path("reactionTo")).put("relation","DIFFERENT");
                case "value" -> fresh.putArray("sliders").addObject().put("value",19);
                case "offset" -> fresh.put("offset",1);
            }
            assertNull(stalled(path),change);
        }
    }

    private List<LoopStore.Call> pointRefusal() {
        var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        var step=path.get(1);
        var result=(ObjectNode)step.result();
        result.put("status","failed").put("code","STALE_TARGET").put("effectOccurred",false)
                .put("retryable",true).put("nextObservation","uia_snapshot");
        var data=facts(path,1);
        data.remove("targetState");
        data.put("status","STALE_TARGET").put("effectOccurred","false").put("verification","NONE")
                .put("reason","UIA_REF_NO_BOUNDS").put("transition","UNKNOWN");
        facts(path,2).putArray("texts").add("Document settled during the refused click");
        return path;
    }

    @Test void pointRefusalAllowsAnotherMethodBeforeASecondMatchingViewSettlesIt() {
        var path=pointRefusal();
        assertTrue(checkReaction(path,"UNKNOWN",true).mayMoveOn());
        path.add(anotherReading(path.getLast(),3));
        var reaction=checkReaction(path,"NO_CHANGE",false);
        assertFalse(NativeGoal.reached("text:Document settled during the refused click",path,1,3));
        var same=((ObjectNode)path.get(1).arguments()).deepCopy()
                .put("binding_id","win_0000000000000004").put("snapshot_id","uia_0000000000000004").put("ref","u3");
        assertTrue(reaction.repeats(same));
        assertFalse(reaction.repeats(same.deepCopy().put("ref","u4")));
        assertFalse(reaction.repeats(same.deepCopy().put("action","hotkey").put("text","ctrl+f")));
        assertFalse(reaction.repeats(same.deepCopy().put("x",55).put("y",67)));
    }

    @Test void aSettledViewDoesNotUnlockUncertainOrUnrelatedReceipts() {
        for(String fault:List.of("sent","private","old","unbound","notFront","off","lost","dupe","newContent","wrongControl","unavailable")) {
            var path=pointRefusal();
            path.add(anotherReading(path.getLast(),3));
            var receipt=facts(path,1);
            var rr=(ObjectNode)path.get(1).result();
            var last=facts(path,3);
            switch(fault) {
                case "sent" -> receipt.put("effectOccurred","unknown");
                case "private" -> receipt.put("reason","PRIVATE");
                case "old" -> receipt.put("reason","UIA_REF_POINT_UNVERIFIED");
                case "unbound" -> facts(path,2).remove("reactionTo");
                case "notFront" -> ((ObjectNode)last.path("reactionTo")).put("relation","BACKGROUND");
                case "off" -> last.put("offset",10);
                case "lost" -> last.remove("pageHostHash");
                case "dupe" -> last.set("snapshotId",facts(path,2).path("snapshotId"));
                case "newContent" -> last.withArray("texts").add("Still loading");
                case "wrongControl" -> receipt.put("ref","u7");
                case "unavailable" -> rr.put("retryable",false);
            }
            checkReaction(path,"UNKNOWN",true);
        }
    }

    @Test void unchangedLabelsAloneAreNotEvidenceOfAUsablePointerTarget() {
        for(String fault:List.of("legacy","unverified","changedSurface","wrongFocus","otherApp")) {
            var path=pointRefusal();
            var view=facts(path,2);
            if(facts(path,0).has("texts")) view.set("texts",facts(path,0).get("texts"));
            else view.remove("texts");
            switch (fault) {
                case "legacy" -> {
                    facts(path,1).put("reason","UIA_REF_POINT_UNVERIFIED");
                    view.remove("reactionTo");
                }
                case "unverified" -> facts(path,1).put("verification","UNVERIFIED");
                case "changedSurface" -> facts(path,0).put("surfaceRole","TASKBAR");
                case "wrongFocus" -> {
                    facts(path,0).put("focus","OTHER_PROCESS");
                    view.put("focus","OTHER_PROCESS");
                }
                case "otherApp" -> view.put("app","Another viewer");
            }
            path.add(anotherReading(path.getLast(),3));
            checkReaction(path,"UNKNOWN",true);
        }
    }

    @Test void staleReadCycleCanRefuseExtraReadsWithoutAnIdentityProofButNeverPermitInput() {
        var path=pointRefusal();
        facts(path,1).put("reason","UIA_REF_POINT_UNVERIFIED");
        facts(path,2).remove("reactionTo");
        path.add(anotherReading(path.getLast(),3));
        path.add(pictureOf(path));
        path.add(anotherReading(path.get(3),5));
        checkReaction(path,"UNKNOWN",true);
        var cycle=stalled(path);
        assertNotNull(cycle);
        assertTrue(cycle.repeats("uia_snapshot",json.createObjectNode().put("app","Reader"),path.getLast()));
        assertTrue(cycle.repeats("window_vision_read",json.createObjectNode().put("app","Reader"),path.getLast()));
        facts(path,5).withArray("texts").add("New evidence");
        assertNull(stalled(path));
        checkReaction(path,"UNKNOWN",true);
    }

    // I05 changed two text rows between successive tree reads. That is new evidence.
    // Repeated image questions alone still cannot settle a prior click on this window.
    private List<LoopStore.Call> dynamicReadback() {
        var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        facts(path,2).putArray("texts").add("Opening hours").add("Event A").add("Image A");
        for(int i=0;i<2;i++) {
            path.add(anotherReading(path.get(2),path.size()));
            facts(path,path.size()-1).putArray("texts").add("Opening hours").add("Event "+i).add("Image "+i);
            path.add(pictureOf(path));
        }
        return path;
    }

    @Test void imageQuestionsCannotReplaceThePendingWindowReadbackOnAnUpdatingPage() {
        var calls=dynamicReadback();
        var proposal=json.createObjectNode().put("app","Reader").put("question","Another angle?").put("observe_ms",0);
        var lastTree=calls.get(5);
        assertNull(stalled(calls),"allow a different question when a fresh tree has arrived");
        calls.add(pictureOf(calls));
        ((ObjectNode)calls.getLast().arguments()).put("question","Which field is open?");
        var cycle=stalled(calls);
        assertNotNull(cycle);
        assertEquals("IMAGES_WITHOUT_READBACK",cycle.warning().kind().name());
        assertTrue(cycle.repeats("window_vision_read",proposal,lastTree));
        assertFalse(cycle.repeats("window_vision_read",proposal.deepCopy().put("app","Viewer"),lastTree));
        assertFalse(cycle.repeats("window_vision_read",proposal.deepCopy().put("observe_ms",800),lastTree));
        assertFalse(cycle.repeats("uia_snapshot",json.createObjectNode().put("app","Reader"),lastTree));
        checkReaction(calls,"UNKNOWN",true);
        calls.add(anotherReading(lastTree,calls.size()));
        facts(calls,calls.size()-1).putArray("texts").add("New text from the document");
        assertNull(stalled(calls));
        checkReaction(calls,"UNKNOWN",true);
    }

    @Test void renewedWindowEvidenceIsRequiredBeforeRepeatedPhotosCanBeCompared() {
        for (String difference:List.of("title","app","selector","size","lease","snapshot","binding","unverified","background","otherWindow")) {
            var path=dynamicReadback();
            path.add(pictureOf(path));
            var later=facts(path,7);
            switch (difference) {
                case "title" -> later.put("title","Other title");
                case "app" -> later.put("app","Other app");
                case "selector" -> ((ObjectNode)path.get(7).arguments()).put("app","Reader #2");
                case "size" -> later.put("width",860);
                case "lease" -> ((ObjectNode)path.get(7).arguments()).put("observe_ms",300);
                case "snapshot" -> later.set("snapshotId",facts(path,6).path("snapshotId"));
                case "binding" -> later.remove("bindingId");
                case "unverified" -> later.put("status","PRIVATE");
                case "background" -> ((ObjectNode)facts(path,5).path("reactionTo")).put("relation","BACKGROUND");
                case "otherWindow" -> ((ObjectNode)facts(path,5).path("reactionTo")).put("snapshotId","uia_1111111111111111");
            }
            assertNull(stalled(path),difference);
        }
    }

    @Test void repeatedImageOnlyPathIsBlockedBeforeCaptureWithoutClaimingSuccess() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
        h.calls.addAll(dynamicReadback());
        h.calls.add(pictureOf(h.calls));
        var turn=new java.util.concurrent.atomic.AtomicInteger();
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
            int i=turn.incrementAndGet();
            List<NativeMessage> messages=inv.getArgument(0);
            var runtime=messages.getLast().content();
            assertTrue(runtime.contains("IMAGES_WITHOUT_READBACK"));
            assertTrue(runtime.contains("READ_UIA_OR_USE_ANOTHER_APPROACH"));
            assertFalse(runtime.contains("Event 1"));
            assertEquals(Set.of("uia_snapshot","window_vision_read","window_input_action"),inv.getArgument(1,Set.class));
            assertFalse(runtime.contains("REPORT_VERIFIED_PART_AND_WHAT_REMAINS"));
            var args=json.createObjectNode().put("app","Reader").put("question","Read it again "+i).put("observe_ms",0);
            return new NativeReply(null,List.of(h.tc("peek"+i,"window_vision_read",args)),new AiProvider.Usage(9,5),"tool_calls");
        });
        for(int i=1;i<=3;i++) {
            h.coordinator.process(h.runId);
            assertEquals(1,NativeNavigationCycle.blocks(h.calls));
            assertNull(h.calls.getLast().request());
            assertFalse(h.calls.getLast().result().path("effectOccurred").asBoolean(true));
            assertEquals("QUEUED",h.runRef.get().state());
            assertFalse(NativeNavigationCycle.readOnly(h.calls));
        }
        assertEquals(3,turn.get());
        assertTrue(h.toolViews.isEmpty());
        verify(h.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
    }

    @Test void clickCanBeConfirmedByTheSameControlExpandingOrCollapsingOnTheBoundWindow() {
        for(boolean expanded:List.of(true,false)) {
            var path=tracked("TRACKED","FOREGROUND");
            for(int i:List.of(0,2)) {
                facts(path,i).put("truncated",false);
                ((ObjectNode)facts(path,i).at("/refs/0")).put("expanded",i==0?!expanded:expanded);
            }
            facts(path,2).putArray("texts").add("Other changing content");
            checkReaction(path,"EXPECTED",false);
            assertFalse(NativeGoal.reached("text:Verified answer",path,1,2));
        }
    }

    @Test void expansionEvidenceCannotComeFromADifferentOrUnverifiedControl() {
        for(String fault:List.of("ambiguous","missing","empty","other","notBoolean","notBound","background","cropped","role","same","otherProcess","redacted","paged","surface","hiddenDuplicate","point","moved")) {
            var path=tracked("TRACKED","FOREGROUND");
            for(int i:List.of(0,2)) {
                facts(path,i).put("truncated",false);
                ((ObjectNode)facts(path,i).at("/refs/0")).put("expanded",i!=0);
            }
            var before=(ObjectNode)facts(path,0).at("/refs/0");
            var next=(ObjectNode)facts(path,2).at("/refs/0");
            var after=facts(path,2);
            after.putArray("texts").add("Other changing content");
            switch(fault) {
                case "ambiguous" -> after.withArray("refs").add(next.deepCopy().put("r","u18"));
                case "missing" -> before.remove("expanded");
                case "empty" -> { before.put("n","");next.put("n",""); }
                case "other" -> next.put("n","Other label");
                case "role" -> next.put("k","button");
                case "notBoolean" -> next.put("expanded","true");
                case "notBound" -> after.remove("reactionTo");
                case "background" -> ((ObjectNode)after.path("reactionTo")).put("relation","BACKGROUND");
                case "cropped" -> after.put("truncated",true);
                case "same" -> next.put("expanded",false);
                case "redacted" -> { before.put("n","[đã ẩn]");next.put("n","[đã ẩn]"); }
                case "paged" -> { facts(path,0).put("offset",10);after.put("offset",10); }
                case "surface" -> after.put("surfaceRole","SEARCH");
                case "hiddenDuplicate" -> facts(path,0).put("truncated",true);
                case "point" -> ((ObjectNode)path.get(1).arguments()).put("x",12).put("y",32);
                case "moved" -> ((ObjectNode)after.path("reactionTo")).put("snapshotId","uia_0000000000000002");
                case "otherProcess" -> after.put("focus","OTHER_PROCESS");
            }
            checkReaction(path,"otherProcess".equals(fault)?"FOCUS_LOST":"UNKNOWN",true);
        }
    }

    private LoopStore.Call blockedMethod(int ordinal,String code,ObjectNode args) {
        var result=json.createObjectNode().put("status","failed").put("code","LOOP_BLOCKED").put("effectOccurred",false);
        return new LoopStore.Call("blocked"+ordinal,ordinal,code,args,"blocked"+ordinal,"t","FINAL",null,result);
    }

    @Test void alternatingTwoBlockedMethodsFourTimesRequiresAPartialReply() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
        h.calls.addAll(submittedSearch());
        h.calls.add(anotherReading(h.calls.getLast(),3));
        h.calls.add(pictureOf(h.calls));
        h.calls.add(anotherReading(h.calls.get(3),5));
        var turn=new java.util.concurrent.atomic.AtomicInteger();
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
            int i=turn.incrementAndGet();
            List<NativeMessage> packet=inv.getArgument(0);
            var facts=packet.getLast().content();
            if (i==5) {
                assertTrue(packet.getLast().reportOnly());
                assertTrue(facts.contains("REPORT_VERIFIED_PART_AND_WHAT_REMAINS"));
                assertEquals(Set.of("uia_snapshot","window_vision_read"),inv.getArgument(1,Set.class));
                return new NativeReply("Có một nguồn. Chưa đối chiếu nguồn thứ hai.",List.of(),
                        new AiProvider.Usage(9,5),"stop");
            }
            assertTrue(facts.contains("UNCHANGED_READBACK"));
            assertFalse(facts.contains("Mưa sao"));
            assertFalse(facts.contains("REPORT_VERIFIED_PART_AND_WHAT_REMAINS"));
            // The same observation cannot be repeated, but a different action is possible.
            assertEquals(Set.of("uia_snapshot","window_vision_read","window_input_action"),inv.getArgument(1,Set.class));
            var args=json.createObjectNode().put("app","Reader");
            var code=i%2==0 ? "window_vision_read" : "uia_snapshot";
            if (i%2==0) args.put("question","Please look again "+i).put("observe_ms",0);
            return new NativeReply(null,List.of(h.tc("again"+i,code,args)),new AiProvider.Usage(9,5),"tool_calls");
        });
        for(int i=1;i<=4;i++) {
            h.coordinator.process(h.runId);
            assertEquals(Math.min(2,i),NativeNavigationCycle.blocks(h.calls));
            assertEquals(i,NativeNavigationCycle.ignoredWarnings(h.calls));
            assertEquals(i==4,NativeNavigationCycle.readOnly(h.calls));
            var refusal=h.calls.getLast();
            assertNull(refusal.request());
            assertFalse(refusal.result().path("effectOccurred").asBoolean(true));
            assertEquals("QUEUED",h.runRef.get().state());
        }
        assertEquals(4,turn.get());
        assertTrue(h.toolViews.isEmpty());
        h.coordinator.process(h.runId);
        assertEquals(5,turn.get());
        assertTrue(h.toolViews.isEmpty());
        assertEquals(10,h.calls.size());
        verify(h.chats).state(any(),eq(ChatStore.State.FAILED),eq("NATIVE_LOOP_BLOCKED"),any());
        assertTrue(h.replies.getLast().contains("nguồn thứ hai"));
        assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified());
    }

    @Test void voluntaryReplyAfterTwoBlockedReadsCannotCertifyAnUnresolvedInput() throws Exception {
        for (boolean claim : List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            h.calls.addAll(submittedSearch());
            h.calls.add(anotherReading(h.calls.getLast(),3));
            h.calls.add(pictureOf(h.calls));
            h.calls.add(anotherReading(h.calls.get(3),5));
            for (int i=6;i<8;i++) h.calls.add(blockedMethod(i,
                    i%2==0?"window_vision_read":"uia_snapshot",json.createObjectNode().put("app","Reader")));
            assertEquals(2,NativeNavigationCycle.blocks(h.calls));
            assertFalse(NativeNavigationCycle.readOnly(h.calls));
            checkReaction(h.calls,"UNKNOWN",true);
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv -> {
                List<NativeMessage> packet=inv.getArgument(0);
                assertFalse(packet.getLast().reportOnly(),"do not force an early final answer");
                assertEquals(Set.of("uia_snapshot","window_vision_read","window_input_action"),inv.getArgument(1,Set.class));
                return new NativeReply(claim ? "Đã bấm nút Phát." : "Có một nguồn. Chưa đối chiếu nguồn thứ hai.",
                        List.of(),new AiProvider.Usage(9,5),"stop");
            });
            h.coordinator.process(h.runId);
            assertTrue(h.toolViews.isEmpty());
            assertEquals(8,h.calls.size());
            verify(h.chats).state(any(),eq(ChatStore.State.FAILED),eq("NATIVE_LOOP_BLOCKED"),any());
            assertTrue(h.replies.getLast().contains("Chưa hoàn tất"));
            if (!claim) assertTrue(h.replies.getLast().contains("nguồn thứ hai"));
            else assertFalse(h.replies.getLast().contains("Đã bấm nút Phát."));
            assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified());
        }
    }

    @Test void successfulWindowReadsCannotCertifyAnUnresolvedPointActionAtVoluntaryFinish() throws Exception {
        for (boolean claim:List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            // A verified image locates a point, but the new range value is not proof of the requested value.
            h.calls.addAll(imageScrollWithTransientChild());
            var args=(ObjectNode)h.calls.get(2).arguments();
            args.put("action","click").put("text","").remove("steps");
            facts(h.calls,2).put("action","click");
            for (int i:List.of(0,3)) {
                var tree=facts(h.calls,i);
                tree.putArray("sliders").addObject().put("name","Position").put("min",0).put("max",228)
                        .put("value",i==0 ? 3 : 42);
                tree.putArray("texts").add(i==0 ? "0:03" : "0:42");
            }
            for (int i=4;i<=6;i++) h.calls.add(anotherReading(h.calls.getLast(),i));
            assertNotNull(LoopCoordinator.boundImage(h.calls.get(2),h.calls));
            assertEquals(0,NativeNavigationCycle.blocks(h.calls));
            checkReaction(h.calls,"UNKNOWN",true);
            assertTrue(CoordinatorProjection.lastEffectObserved(h.calls));
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                List<NativeMessage> packet=inv.getArgument(0);
                assertFalse(packet.getLast().reportOnly());
                assertTrue(inv.getArgument(1,Set.class).contains("window_input_action"));
                return new NativeReply(claim ? "Đã tua đến 0:45." : "Vị trí hiện tại là 0:42.",
                        List.of(),new AiProvider.Usage(9,5),"stop");
            });
            h.coordinator.process(h.runId);
            verify(h.chats).state(any(),eq(ChatStore.State.FAILED),eq("NATIVE_RESULT_UNVERIFIED"),any());
            verify(h.provider,times(1)).requestNative(anyList(),anySet());
            assertTrue(h.toolViews.isEmpty());
            assertEquals(7,h.calls.size());
            assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified());
            assertFalse(h.replies.getLast().contains("0:45"));
            if (!claim) assertTrue(h.replies.getLast().contains("0:42"));
        }
    }

    @Test void anExactDeclaredGoalUsesTheProjectionEvidenceEvenWhenTheReactionIsUnknown() throws Exception {
        for (boolean matches : List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            h.calls.addAll(submittedSearch());
            checkReaction(h.calls,"UNKNOWN",true);
            var goal=matches ? "text:Mưa sao" : "text:Different";
            when(h.store.firstGoal(h.runId,h.calls.getFirst().id())).thenReturn(goal);
            assertEquals(matches,CoordinatorProjection.exactGoalReached(h.calls,goal));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(
                    "Ô hiển thị Mưa sao.",List.of(),new AiProvider.Usage(9,5),"stop"));
            h.coordinator.process(h.runId);
            assertEquals(matches ? "COMPLETED" : "FAILED",h.runRef.get().state());
            assertTrue(h.toolViews.isEmpty());
        }
    }

    @Test void aFreshReadThatResolvesTheInputStillAllowsAContentReply() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
        h.calls.addAll(submittedAfterPicture());
        checkReaction(h.calls,"PAGE_CHANGED",false);
        when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(
                "Tiêu đề hiện tại là New document.",List.of(),new AiProvider.Usage(9,5),"stop"));
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED",h.runRef.get().state());
        assertTrue(h.toolViews.isEmpty());
        assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified());
    }

    @Test void resolvedInputOrPureReadingDoesNotInheritAnEarlierUnverifiedOutcome() throws Exception {
        for (boolean pureRead : List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action"));
            if (pureRead) h.calls.add(submittedSearch().getFirst());
            else {
                h.calls.addAll(submittedSearch());
                h.calls.add(blockedMethod(3,"uia_snapshot",json.createObjectNode().put("app","Reader")));
                h.calls.add(anotherReading(h.calls.get(2),4));
                facts(h.calls,4).put("title","New document");
                checkReaction(h.calls,"PAGE_CHANGED",false);
            }
            h.calls.add(blockedMethod(h.calls.size(),"uia_snapshot",json.createObjectNode().put("app","Reader")));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(
                    new NativeReply("Tiêu đề hiện tại là kết quả tìm kiếm.",List.of(),new AiProvider.Usage(9,5),"stop"));
            h.coordinator.process(h.runId);
            assertTrue(h.toolViews.isEmpty());
            assertEquals("COMPLETED",h.runRef.get().state());
        }
    }

    @Test void threeDistinctStalledMethodsRequireAnIncompleteReplyAndRejectFurtherInput() throws Exception {
        for(boolean ignore:List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_vision_read","window_input_action","open_application"));
            var path=repeatedRoute();
            var args=(ObjectNode)path.getLast().arguments();
            h.calls.addAll(path.subList(0,7));
            h.calls.add(blockedMethod(7,"uia_snapshot",json.createObjectNode().put("app","Reader")));
            h.calls.add(blockedMethod(8,"window_vision_read",json.createObjectNode().put("app","Reader").put("question","Read")));
            var modelTurn=new java.util.concurrent.atomic.AtomicInteger();
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                int i=modelTurn.incrementAndGet();
                List<NativeMessage> packet=inv.getArgument(0);
                if(i==1) {
                    assertTrue(packet.getLast().content().contains("possibleNavigationCycle"));
                    assertTrue(inv.getArgument(1,Set.class).contains("window_input_action"));
                } else {
                    assertEquals(Set.of("uia_snapshot","window_vision_read"),inv.getArgument(1,Set.class));
                    assertTrue(packet.getLast().reportOnly());
                    assertTrue(packet.getLast().content().contains("REPORT_VERIFIED_PART_AND_WHAT_REMAINS"));
                    if(!ignore)return new NativeReply("Có một nguồn. Chưa đối chiếu nguồn thứ hai.",List.of(),new AiProvider.Usage(9,5),"stop");
                }
                return new NativeReply(null,List.of(h.tc("rep"+i,"window_input_action",args.deepCopy())),new AiProvider.Usage(10,5),"tool_calls");
            });
            h.coordinator.process(h.runId);
            assertEquals(3,NativeNavigationCycle.blocks(h.calls));
            assertTrue(NativeNavigationCycle.readOnly(h.calls));
            assertFalse(h.calls.getLast().result().path("effectOccurred").asBoolean(true));
            assertNull(h.calls.getLast().request());
            h.coordinator.process(h.runId);
            assertTrue(h.toolViews.isEmpty());
            assertEquals(2,modelTurn.get());
            assertEquals(10,h.calls.size());
            assertTrue(h.replies.getLast().contains("Chưa hoàn tất"));
            if(!ignore)assertTrue(h.replies.getLast().contains("nguồn thứ hai"));
            verify(h.chats).state(any(),eq(ChatStore.State.FAILED),eq("NATIVE_LOOP_BLOCKED"),any());
            assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified());
        }
    }

    @Test void repeatingTheSameNasaRouteOnlyBlocksThatPathEvenAfterThreeRefusals() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
        var path=repeatedRoute();
        var args=(ObjectNode)path.getLast().arguments();
        h.calls.addAll(path.subList(0,7));
        var turn=new java.util.concurrent.atomic.AtomicInteger();
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
            int n=turn.incrementAndGet();
            assertTrue(inv.getArgument(1,Set.class).contains("window_input_action"));
            return new NativeReply(null,List.of(h.tc("action"+n,"window_input_action",args)),new AiProvider.Usage(10,5),"tool_calls");
        });
        for(int i=0;i<3;i++) {
            h.coordinator.process(h.runId);
            assertNull(h.calls.getLast().request());
            assertEquals(1,h.calls.getLast().result().path("blockedAttempts").asInt());
        }
        assertEquals(1,NativeNavigationCycle.blocks(h.calls));
        assertEquals(10,h.calls.size());
        assertFalse(h.runRef.get().terminal());
        assertTrue(h.toolViews.isEmpty());
        assertFalse(NativeNavigationCycle.wouldRepeat(h.calls,args.deepCopy().put("ref","u8")));
        assertTrue(NativeNavigationCycle.lastTurn(h.calls,LoopStore.MAX_MODEL_REQUESTS-1,4));
        assertFalse(NativeNavigationCycle.lastTurn(h.calls,LoopStore.MAX_MODEL_REQUESTS-2,4));
        assertTrue(NativeNavigationCycle.lastTurn(h.calls,4,LoopStore.MAX_TOOL_CALLS));
    }

    @Test void twoUnchangedReadsCanLoopWithoutAnyPrecedingAction() {
        var path=new ArrayList<LoopStore.Call>();
        path.add(tracked("TRACKED","FOREGROUND").getFirst());
        path.add(anotherReading(path.getFirst(),2));
        var loop=NativeReadCycle.find(path,null);
        assertNotNull(loop);
        var args=(ObjectNode)path.getFirst().arguments();
        assertTrue(loop.wouldRepeat(path,"uia_snapshot",args));
        assertFalse(loop.wouldRepeat(path,"window_vision_read",args));
        assertFalse(loop.wouldRepeat(path,"uia_snapshot",args.deepCopy().put("offset",32)));
        facts(path,1).putArray("texts").add("A newly loaded paragraph");
        assertNull(NativeReadCycle.find(path,null));
    }

    @Test void repeatedControlsDoNotBlockPaginationScrollingOrChangedEvidence() throws Exception {
        var path=repeatedRoute();
        var args=(ObjectNode)path.getLast().arguments();
        var trail=path.subList(0,7);
        var last=(ObjectNode)path.get(6).result().path("data");
        assertTrue(NativeNavigationCycle.wouldRepeat(trail,args));
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args.deepCopy().put("ref","u8")));
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args.deepCopy().put("x",17).put("y",11)));
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args.deepCopy().put("snapshot_id","another")));
        last.putArray("texts").add("Another document");
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args));
        last.remove("texts");
        last.putArray("sliders").addObject().put("value",14);
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args));
        last.remove("sliders");
        last.withArray("refs").addObject().put("k","link").put("n","All results").put("r","u22");
        assertFalse(NativeNavigationCycle.wouldRepeat(trail,args));

        for(String action: List.of("click","scroll")) {
            String[] steps=new String["click".equals(action)?8:38];
            java.util.Arrays.fill(steps,action);
            var pages=navigation(steps);
            for (int i=0;i<pages.size();i+=2) {
                var view=(ObjectNode)pages.get(i).result().path("data");
                view.put("title",i%4==0?"Index":"Articles");
                var control=view.putArray("refs").addObject().put("r","u"+i).put("k","button").put("n","Next");
                if ("scroll".equals(action)) control.putObject("scroll").put("verticalPercent",i+0.25);
                else view.putArray("texts").add("Page "+i);
                assertFalse(NativeNavigationCycle.wouldRepeat(pages.subList(0,i+1),pages.get(i+1).arguments()));
            }
        }
    }

    private static AiProvider.Failure tooManySentences() {
        return AiProvider.Failure.sentenceLimit(new ReplyPresentation.Draft(
                "Một. Hai. Ba.", "Thông tin bổ sung để ở máy."), new AiProvider.Usage(52, 8));
    }

    @Test void oneBriefRepairHasFreshQuotaAndNoHistoryOrTools() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("seen", 0, "uia_snapshot", json.createObjectNode(), "fp", "target", "FINAL",
                null, json.createObjectNode().put("status", "verified")));
        var corrected = NativeReply.presented(json.createObjectNode().put("schemaVersion","reply-v1")
                .put("brief","Một, hai và ba.").put("details","").toString(), List.of(),
                new AiProvider.Usage(32, 6), "stop", json);
        when(h.provider.requestNative(anyList(), anySet())).thenThrow(tooManySentences()).thenAnswer(inv -> {
            assertEquals(Set.of(), inv.getArgument(1, Set.class));
            List<NativeMessage> input = inv.getArgument(0);
            assertEquals(1, input.size());
            assertTrue(input.getFirst().content().contains("Một. Hai. Ba."));
            assertFalse(input.getFirst().content().contains("bổ sung"));
            assertTrue(input.getFirst().toolCalls().isEmpty());
            return corrected;
        });
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        assertEquals(1, h.messages.size());
        assertTrue(h.replies.isEmpty());
        when(h.usage.minuteIsFull(h.owner)).thenReturn(true, false);
        h.coordinator.process(h.runId);
        assertEquals(1, h.runRef.get().requests(), "wait without spending quota");
        assertFalse(NativeRecovery.due(h.runRef.get(),NativeRecovery.latest(h.runRef.get()).due()-1));
        runWhenDue(h,h.coordinator);
        assertEquals("COMPLETED", h.runRef.get().state());
        assertEquals(2, h.runRef.get().requests());
        verify(h.usage,times(2)).reserve(any(),eq(DeepSeekCloudProvider.MODEL),anyInt());
        verify(h.usage).record(h.runId,new AiProvider.Usage(52,8));
        verify(h.usage).record(h.runId,corrected.usage());
        verify(h.consents,times(2)).requireValid(h.runId);
        assertEquals(List.of("Một, hai và ba.\n\nThông tin bổ sung để ở máy."), h.replies);
        assertEquals(1, h.calls.size());
        assertTrue(h.toolViews.isEmpty());
        assertEquals(2, h.messages.size());
        assertFalse(h.messages.getLast().content().contains("Một. Hai. Ba."));
    }

    @Test void noThirdRequestOrToolAfterInvalidOrTimedOutBriefRepair() throws Exception {
        for (String error : List.of("PROVIDER_TIMEOUT", "PROVIDER_OVERLOADED", "limit", "tool", "plain")) {
            var h = new FakeLoopHarness();
            when(h.provider.requestNative(anyList(), anySet())).thenThrow(tooManySentences()).thenAnswer(inv -> {
                assertEquals(Set.of(),inv.getArgument(1,Set.class));
                return switch (error) {
                    case "limit" -> throw tooManySentences();
                    case "tool" -> new NativeReply(null, List.of(h.tc("never", "system_info",
                            json.createObjectNode().put("action","uptime"))), null, "tool_calls");
                    case "plain" -> new NativeReply("not a presentation", List.of(), null, "stop");
                    default -> throw new AiProvider.Failure(error);
                };
            });
            h.coordinator.process(h.runId);
            h.coordinator.process(h.runId);
            h.coordinator.process(h.runId);
            assertEquals("FAILED", h.runRef.get().state(), error);
            verify(h.chats).state(any(),eq(ChatStore.State.FAILED),eq("NATIVE_LOOP_BLOCKED"),any());
            verify(h.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
            assertEquals(2, h.runRef.get().requests());
            verify(h.provider,times(2)).requestNative(anyList(),anySet());
            assertTrue(h.calls.isEmpty() && h.toolViews.isEmpty());
        }
    }

    @Test void stopRevocationBudgetAndLostDraftBlockRepairWithoutCallingModel() throws Exception {
        for (String condition : List.of("stop", "consent", "quota", "restart", "scope")) {
            var h = new FakeLoopHarness();
            when(h.provider.requestNative(anyList(), anySet())).thenThrow(tooManySentences());
            h.coordinator.process(h.runId);
            assertEquals("QUEUED", h.runRef.get().state());
            var next = h.coordinator;
            switch (condition) {
                case "stop" -> h.store.stop(h.runId);
                case "consent" -> when(h.consents.valid(h.runId)).thenReturn(false);
                case "quota" -> when(h.usage.reserve(any(), anyString(), anyInt())).thenReturn("CLOUD_TOKEN_BUDGET");
                case "restart" -> next = new LoopCoordinator(h.store,h.chats,h.consents,h.requests,h.history,
                        h.provider,h.usage,h.settings,h.json,h.tm,true);
                case "scope" -> h.store.transition(h.runRef.get(), "QUEUED");
            }
            next.process(h.runId);
            verify(h.provider,times(1)).requestNative(anyList(),anySet());
            if ("restart".equals(condition)) {
                assertEquals("QUEUED",h.runRef.get().state());
                assertTrue(NativeRecovery.report(h.runRef.get()));
                assertEquals("BRIEF_DRAFT_LOST",NativeRecovery.latest(h.runRef.get()).code());
            } else assertEquals("FAILED",h.runRef.get().state(),condition);
            assertEquals(1,h.runRef.get().requests());
            assertTrue(h.calls.isEmpty() && h.toolViews.isEmpty());
        }
    }

    @Test void streamingBriefRepairCannotReopenTools() throws Exception {
        var h = new FakeLoopHarness();
        h.coordinator.streamingEnabled(true);
        when(h.provider.requestNativeStreaming(anyList(),anySet(),any())).thenThrow(tooManySentences())
                .thenThrow(new AiProvider.Failure("PROVIDER_UNAVAILABLE"));
        h.coordinator.process(h.runId);
        h.coordinator.process(h.runId);
        h.coordinator.process(h.runId);
        verify(h.provider,times(1)).requestNativeStreaming(anyList(),eq(Set.of()),any());
        verify(h.provider,times(2)).requestNativeStreaming(anyList(),anySet(),any());
        verify(h.provider,never()).requestNative(anyList(),anySet());
        assertEquals("FAILED",h.runRef.get().state());
        assertEquals(2,h.runRef.get().requests());
        assertTrue(h.calls.isEmpty());
    }

    @Test void verifiedCodeAndMediaCanShareOneBoundedTurn() {
        assertTrue(LoopStore.fitsToolBudget(9,6));
        assertTrue(LoopStore.fitsToolBudget(17,1));
        assertTrue(LoopStore.fitsToolBudget(17,2));
        assertFalse(LoopStore.fitsToolBudget(LoopStore.MAX_TOOL_CALLS,1));
        assertFalse(LoopStore.fitsToolBudget(1,Integer.MAX_VALUE));
        assertFalse(LoopStore.fitsToolBudget(-1,1));
        assertTrue(LoopStore.MAX_MODEL_REQUESTS>=128);
        assertTrue(LoopStore.MAX_TOOL_CALLS>=512);
    }
    private final ObjectMapper json = AgentProtocol.mapper();

    private static final class FakeLoopHarness {
        final ObjectMapper json = AgentProtocol.mapper();
        final UUID runId = UUID.randomUUID();
        final UUID owner = UUID.randomUUID();
        final UUID device = UUID.randomUUID();
        final UUID conversation = UUID.randomUUID();
        final Set<String> tools;

        final LoopStore store = mock(LoopStore.class);
        final ChatStore chats = mock(ChatStore.class);
        final CloudConsents consents = mock(CloudConsents.class);
        final ToolRequests requests = mock(ToolRequests.class);
        final ToolHistory history = mock(ToolHistory.class);
        final DeepSeekCloudProvider provider = mock(DeepSeekCloudProvider.class);
        final AiUsage usage = mock(AiUsage.class);
        final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        final AiSettings settings = new AiSettings(new AiSettings.Limits(20, 14000, 4096, 30, 60, 0));

        final List<NativeMessage> messages = new ArrayList<>();
        final List<LoopStore.Call> calls = new ArrayList<>();
        final Map<UUID, ToolHistory.View> toolViews = new HashMap<>();
        final List<String> replies = new ArrayList<>();
        final AtomicReference<LoopStore.Run> runRef = new AtomicReference<>();
        final LoopCoordinator coordinator;

        FakeLoopHarness() {
            this(Set.of("browser_snapshot", "browser_click", "browser_type", "browser_scroll"));
        }

        FakeLoopHarness(Set<String> tools) {
            this.tools = tools;
            when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            var initialRun = new LoopStore.Run(runId, owner, device, "QUEUED", 0, 0, 0, 0,
                    OffsetDateTime.now().plusMinutes(3), tools, Set.of(), false,
                    NativePrompt.VERSION, NativeToolSchema.VERSION);
            runRef.set(initialRun);
            messages.add(NativeMessage.user("Tìm Hà Nội trên Wikipedia ở Brave"));

            var chatRow = new ChatStore.Row(runId, conversation, owner, device, "deepseek",
                    DeepSeekCloudProvider.MODEL, ChatStore.State.QUEUED, null, null,
                    "Tìm Hà Nội trên Wikipedia ở Brave", null, null, OffsetDateTime.now(), true,
                    null, null, null, null, null, null);
            when(chats.find(runId)).thenReturn(Optional.of(chatRow));
            doAnswer(inv -> { replies.add(inv.getArgument(3)); return null; }).when(chats).message(eq(runId), eq(conversation), eq("REPLY"), anyString());
            doAnswer(inv -> { replies.add(inv.getArgument(1)); return null; }).when(chats).controlReply(any(), anyString());

            when(consents.valid(runId)).thenReturn(true);
            when(usage.reserve(any(), anyString(), anyInt())).thenReturn(null);
            when(provider.buildNativeRequest(anyList(), anySet())).thenAnswer(inv -> json.createObjectNode().set("messages", json.valueToTree(inv.getArgument(0))));
            when(requests.validateProposal(eq(owner), eq(device), anyString(), any())).thenReturn(null);

            when(store.find(runId)).thenAnswer(inv -> Optional.of(runRef.get()));
            when(store.messages(runId)).thenAnswer(inv -> List.copyOf(messages));
            when(store.calls(runId)).thenAnswer(inv -> List.copyOf(calls));
            when(store.write(any())).thenAnswer(inv -> json.writeValueAsString(inv.getArgument(0)));
            when(store.acquireTarget(any(), anyString())).thenReturn(true);
            when(store.ownsTarget(any(), anyString())).thenReturn(true);
            when(store.active()).thenAnswer(inv -> List.of(runId));

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests() + 1, r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).reserve(any());

            when(store.transition(any(), anyString())).thenAnswer(inv -> {
                String next = inv.getArgument(1);
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), next, r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), r.handoffReason(), r.clarificationCount(), r.resumedFromId());
                runRef.set(updated);
                return updated;
            });
            when(store.transition(any(), anyString(), any(), anyInt())).thenAnswer(inv -> {
                String next = inv.getArgument(1);
                String reason = inv.getArgument(2);
                int clarifications = inv.getArgument(3);
                var r = runRef.get();
                var updated = new LoopStore.Run(r.id(), r.owner(), r.device(), next, r.revision() + 1, r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion(), reason, clarifications, r.resumedFromId());
                runRef.set(updated);
                return updated;
            });

            doAnswer(inv -> {
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), r.repairs(), true,
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).stop(runId);

            doAnswer(inv -> {
                String fp = inv.getArgument(1);
                var r = runRef.get();
                var repairs = new HashSet<>(r.repairs());
                repairs.add(fp);
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls(), r.deadline(), r.tools(), repairs, r.stop(),
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).repair(eq(runId), anyString());

            doAnswer(inv -> {
                String role = inv.getArgument(1);
                String content = inv.getArgument(2);
                JsonNode tcNode = inv.getArgument(3);
                String callId = inv.getArgument(4);
                List<NativeToolCall> tcs = tcNode == null ? List.of() : List.of(json.treeToValue(tcNode, NativeToolCall[].class));
                messages.add(new NativeMessage(role, content, tcs, callId));
                return null;
            }).when(store).append(eq(runId), anyString(), any(), any(), any());

            doAnswer(inv -> {
                NativeToolCall c = inv.getArgument(1);
                int ordinal = inv.getArgument(2);
                String fp = inv.getArgument(3);
                String target = inv.getArgument(4);
                calls.add(new LoopStore.Call(c.id(), ordinal, c.name(), c.arguments(), fp, target, "PENDING", null, null));
                var r = runRef.get();
                runRef.set(new LoopStore.Run(r.id(), r.owner(), r.device(), r.state(), r.revision(), r.epoch(),
                        r.requests(), r.calls() + 1, r.deadline(), r.tools(), r.repairs(), r.stop(),
                        r.promptVersion(), r.schemaVersion()));
                return null;
            }).when(store).add(eq(runId), any(), anyInt(), anyString(), anyString());

            doAnswer(inv -> {
                LoopStore.Call c = inv.getArgument(1);
                ToolHistory.View v = inv.getArgument(2);
                for (int i = 0; i < calls.size(); i++) {
                    if (calls.get(i).id().equals(c.id())) {
                        calls.set(i, new LoopStore.Call(c.id(), c.ordinal(), c.code(), c.arguments(),
                                c.fingerprint(), c.target(), "EXECUTING", v.id(), null));
                    }
                }
                return null;
            }).when(store).link(eq(runId), any(), any());

            doAnswer(inv -> {
                LoopStore.Call c = inv.getArgument(1);
                JsonNode res = inv.getArgument(2);
                for (int i = 0; i < calls.size(); i++) {
                    if (calls.get(i).id().equals(c.id()) && !"FINAL".equals(calls.get(i).state())) {
                        var prev = calls.get(i);
                        calls.set(i, new LoopStore.Call(prev.id(), prev.ordinal(), prev.code(), prev.arguments(),
                                prev.fingerprint(), prev.target(), "FINAL", prev.request(), res));
                        messages.add(NativeMessage.tool(c.id(), res.toString()));
                    }
                }
                return null;
            }).when(store).finish(eq(runId), any(), any());

            doAnswer(inv -> {
                String keepCallId = inv.getArgument(1);
                Set<String> snapIds = new HashSet<>();
                for (var c : calls) {
                    if ("browser_snapshot".equals(c.code()) && !c.id().equals(keepCallId)) snapIds.add(c.id());
                }
                for (int i = 0; i < messages.size(); i++) {
                    var m = messages.get(i);
                    if ("tool".equals(m.role()) && snapIds.contains(m.toolCallId())) {
                        var node = json.readTree(m.content());
                        var data = node.path("data");
                        if (data.isObject() && data.path("refs").isArray() && !data.path("refs").isEmpty()) {
                            var obj = (ObjectNode) data;
                            obj.putArray("refs");
                            obj.put("pruned", true);
                            messages.set(i, NativeMessage.tool(m.toolCallId(), node.toString()));
                        }
                    }
                }
                return null;
            }).when(store).pruneOldSnapshots(eq(runId), anyString());

            when(requests.propose(eq(owner), any(), eq(device), anyString(), any(), eq(ToolRequests.TrustSource.AI_AUTO), isNull()))
                    .thenAnswer(inv -> {
                        UUID reqId = UUID.randomUUID();
                        String code = inv.getArgument(3);
                        JsonNode args = inv.getArgument(4);
                        var now = OffsetDateTime.now();
                        var v = new ToolHistory.View(reqId, device, "Brave PC", code, args, "LOW",
                                ToolState.QUEUED, null, now, now, null, null, true, null);
                        toolViews.put(reqId, v);
                        return new ToolRequests.Proposal(v, null);
                    });

            when(history.get(eq(owner), any())).thenAnswer(inv -> toolViews.get(inv.getArgument(1)));
            when(history.executionId(eq(owner), any())).thenReturn(Optional.of(UUID.randomUUID()));

            this.coordinator = new LoopCoordinator(store, chats, consents, requests, history,
                    provider, usage, settings, json, tm, true);
        }

        void completeActiveTool(ObjectNode output) {
            var active = calls.stream().filter(c -> !"FINAL".equals(c.state()) && c.request() != null).findFirst().orElseThrow();
            var prev = toolViews.get(active.request());
            var now = OffsetDateTime.now();
            var exec = new ToolHistory.Execution(now, now, now, output);
            toolViews.put(prev.id(), new ToolHistory.View(prev.id(), prev.deviceId(), prev.deviceName(),
                    prev.toolCode(), prev.arguments(), prev.riskLevel(),
                    ToolState.SUCCEEDED, null, prev.createdAt(), now, null, exec, true, null));
        }

        NativeToolCall tc(String id, String name, ObjectNode args) {
            return new NativeToolCall(id, name, args.toString(), args, NativeToolSchema.validationError(name, args));
        }
    }

    @Test
    void multiTurnSnapshotTypeClickReSnapshotPrunesOldRefsAndCompletes() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.freshRefsAcrossActions();
    }

    @Test
    void waitingUserStopsRemainingBatchWithoutAnotherModelCall() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.waitingUserStopsBatch();
    }

    @Test
    void staleOrMissingSnapshotIdRejectsClickForRepair() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.staleRefs(true);
    }

    @Test
    void verifiedUptimeFallbackClosesExchangeClearsHandoffAndShowsUptime() throws Exception {
        // Owner-approved architecture migration; original oracle recorded in migration-map.json.
        GenericMigratedContracts.observedFactsNeverFabricated();
    }
    @Test
    void verifiedClaimCanBeRewritten() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser. Apples contain fiber.", List.of(), null, "stop"), new NativeReply("Apples contain fiber.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        assertTrue(h.replies.isEmpty());
        h.coordinator.process(h.runId);
        assertEquals("COMPLETED", h.runRef.get().state());
        assertTrue(h.replies.getLast().startsWith("Apples contain fiber."));
        assertTrue(h.replies.getLast().contains("Chưa có bằng chứng xác nhận hoàn tất mục tiêu"));
        assertFalse(h.replies.getLast().contains("1/1"));
        assertTrue(h.messages.stream().anyMatch(m -> m.content() != null && m.content().startsWith("[Unverified draft")));
        assertTrue(NativeConversationContext.completeExchange(h.messages));
    }
    /** 1135 Edge run ab830f42 was recorded as succeeded although no tool was called. */
    @Test
    void onlySayingWhatWillBeDoneIsAskedToActOnceAndIsNeverSuccess() throws Exception {
        String promise = "Tôi sẽ mở Microsoft Edge, vào trang Wikipedia về Việt Nam và cuộn tới mục History.";
        var h = new FakeLoopHarness();
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply(promise, List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        assertTrue(h.replies.isEmpty());
        assertTrue(h.messages.getLast().content().startsWith("No tool has been called"));
        h.coordinator.process(h.runId);
        assertEquals("FAILED", h.runRef.get().state());
        assertFalse(h.replies.getLast().contains("Tôi sẽ mở"));

        for (String s : List.of(promise, "Được, mình sẽ bấm nút đó.", "I'll open Edge and scroll down.", "Let me check that.")) assertTrue(ChatText.announcesOnly(s), s);
        for (String s : List.of("125 × 48 = 6000.", "Tôi sẽ giải thích ngắn gọn: táo có chất xơ.", "Tôi sẽ không xóa tệp này.",
                "Bạn muốn tôi mở trang nào?", "Let me know which file you mean.")) assertFalse(ChatText.announcesOnly(s), s);
    }
    @Test
    void unverifiedClaimDoesNotRewrite() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("failed", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "failed")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertEquals("FAILED", h.runRef.get().state());
        assertFalse(h.runRef.get().repairs().contains("FINAL_REPLY_REWRITE"));
        assertFalse(h.replies.getLast().contains("I have opened the browser"));
    }
    @Test
    void rewriteCannotDispatchToolCalls() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "fp", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser.", List.of(), null, "stop"), new NativeReply(null, List.of(h.tc("blocked", "system_info", json.createObjectNode().put("action", "uptime"))), null, "tool_calls"));
        h.coordinator.process(h.runId);
        assertEquals("QUEUED", h.runRef.get().state());
        h.coordinator.process(h.runId);
        assertEquals(1, h.calls.size());
        assertEquals("COMPLETED", h.runRef.get().state());
        assertTrue(NativeConversationContext.completeExchange(h.messages));

    }
    @Test
    void negativeAuthenticatedObservationCannotValidateADeviceClaim() throws Exception {
        var h = new FakeLoopHarness();
        var result=json.createObjectNode().put("status","verified");
        result.putObject("data").put("status","NOT_FOUND");
        h.calls.add(new LoopStore.Call("read",0,"uia_snapshot",json.createObjectNode(),"fp","target","FINAL",null,result));
        when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("I have opened the browser.",List.of(),null,"stop"));
        h.coordinator.process(h.runId);
        assertEquals("FAILED",h.runRef.get().state());
        assertFalse(h.runRef.get().repairs().contains("FINAL_REPLY_REWRITE"));
        assertFalse(h.replies.getLast().contains("I have opened"));
        verify(h.provider,times(1)).requestNative(anyList(),anySet());
    }
    @Test
    void mixedReceiptsUseFallbackWithoutRewrite() throws Exception {
        var h = new FakeLoopHarness();
        h.calls.add(new LoopStore.Call("verified", 0, "system_info", json.createObjectNode(), "a", "target", "FINAL", null, json.createObjectNode().put("status", "verified")));
        h.calls.add(new LoopStore.Call("failed", 1, "system_info", json.createObjectNode(), "b", "target", "FINAL", null, json.createObjectNode().put("status", "failed")));
        when(h.provider.requestNative(anyList(), anySet())).thenReturn(new NativeReply("I have opened the browser. Apples contain fiber.", List.of(), null, "stop"));
        h.coordinator.process(h.runId);
        assertFalse(h.runRef.get().repairs().contains("FINAL_REPLY_REWRITE"));
        assertEquals("FAILED",h.runRef.get().state());
        assertTrue(h.replies.getLast().contains("không thể xác nhận thao tác đã hoàn tất"));
        assertFalse(h.replies.getLast().contains("1/2"));
        assertFalse(h.replies.getLast().contains("I have opened the browser"));
        
    }

    @Test void linksCannotReclassifyAnExplicitRestrictedLaunch() {
        var receipt = json.createObjectNode().put("status","unknown").put("code","SENT_UNVERIFIED");
        String url = "https://example.org/";
        var launch = new LoopStore.Call("open",0,"browser_open_in",json.createObjectNode().put("browser","edge").put("url",url),
                "fp","target","FINAL",UUID.randomUUID(),receipt);
        var command = "Read the public document";
        var obs = json.createObjectNode().put("bindingId","win_x").put("snapshotId","uia_x").put("app","msedge")
                .put("status","OK").put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org"));
        obs.putArray("refs").addObject().put("r","u1").put("k","link");
        var click = new LoopStore.Call("link",2,"window_input_action",json.createObjectNode().put("binding_id","win_x")
                .put("snapshot_id","uia_x").put("ref","u1").put("action","click").put("link_kind","PUBLIC_READING"),
                "fp2","target","PENDING",null,null);
        assertTrue(OwnerWebLaunch.restrictLaunchedSite(launch,List.of()));
        for (String kind : List.of("BANK","WALLET","PAYMENT","EXCHANGE","GOVERNMENT","UNKNOWN","KNOWN_PUBLIC")) {
            var original = json.createObjectNode().put("url",url).put("site_kind",kind);
            var assistant = new NativeMessage("assistant",null,List.of(new NativeToolCall("open","browser_open_in",original.toString(),original,null)),null);
            boolean restricted = OwnerWebLaunch.restrictLaunchedSite(launch,List.of(assistant));
            assertEquals(!java.util.Set.of("KNOWN_PUBLIC","GOVERNMENT").contains(kind),restricted,kind);
            assertTrue(OwnerWebLaunch.restrictLaunchedSite(launch,List.of(assistant,assistant)));
            receipt.put("browserHostOnly",restricted);
            assertEquals(restricted ? "HOST_ONLY":"PUBLIC_READING",OwnerWebLaunch.linkPolicy(command,List.of(launch,click),click,obs),kind);
        }
    }

    @Test void displayedLinkTextOrDuplicateRefsCannotAuthorizeHostChanges() {
        var path = navigation("click");
        var input = path.getLast();
        var prior = (com.fasterxml.jackson.databind.node.ObjectNode)path.getFirst().result().path("data");
        String old = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("www.python.org");
        String next = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("docs.python.org");
        prior.put("pageHostHash",old);
        var refs = prior.putArray("refs");
        var button = refs.addObject().put("r","u0").put("k","button").put("n","https://docs.python.org/");
        assertEquals(old,OwnerWebLaunch.clickHost(path,input,prior));
        var receipt = (com.fasterxml.jackson.databind.node.ObjectNode)input.result();
        receipt.put("matchedLinkHostHash",next);
        var after = json.createObjectNode().put("status","verified");
        after.putObject("data").put("status","OK").put("app","Reader").put("pageHostHash",next);
        var reread = new LoopStore.Call("after",2,"uia_snapshot",json.createObjectNode().put("app","Reader"),
                "fp","t","FINAL",UUID.randomUUID(),after);
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,reread,after));
        button.put("k","link");
        refs.add(button.deepCopy());
        assertNull(OwnerWebLaunch.linkPolicy("Read the next page",input.arguments(),prior));
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,reread,after));
    }

    @Test void modelCannotSupplyServerLinkPolicyOrHost() {
        String code="window_input_action";
        var args = json.createObjectNode().put("binding_id","win_1234567890abcdef").put("snapshot_id","uia_1234567890abcdef")
                .put("ref","u1").put("action","click").put("text","").put("effect_class","LOCAL_UI").put("link_kind","PUBLIC_READING");
        assertNull(NativeToolSchema.validationError(code,args));
        assertNull(NativeToolSchema.validationError(code,args.deepCopy().putNull("link_kind")));
        for (String field : List.of("link_policy","expected_host_hash","linkTransition","permit_id"))
            assertEquals("$:additional_properties",NativeToolSchema.validationError(code,args.deepCopy().put(field,"spoofed")),field);
        assertNotNull(NativeToolSchema.validationError(code,args.deepCopy().put("link_kind","bank")));
    }

    @Test void verifiedLinkIsBoundToTheClickAndNewHostMustBeReadBack() {
        var path = navigation("type_and_submit:https://www.python.org/","click");
        var input = path.getLast();
        var prior = (com.fasterxml.jackson.databind.node.ObjectNode)path.get(path.size()-2).result().path("data");
        String old = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("www.python.org");
        String next = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("docs.python.org");
        var args = (com.fasterxml.jackson.databind.node.ObjectNode)input.arguments();
        args.put("link_kind","PUBLIC_READING");
        prior.put("pageHostHash",old);
        var target = prior.putArray("refs").addObject().put("r",args.path("ref").asText()).put("k","button").put("n","https://docs.python.org/");
        String owner = "Chỉ dùng cửa sổ đang mở. Vào https://www.python.org/ xem ghi chú phát hành.";
        assertNull(OwnerWebLaunch.linkPolicy(owner,args,prior),"a button caption is never a destination");
        target.put("k","link");
        assertEquals("PUBLIC_READING",OwnerWebLaunch.linkPolicy(owner,args,prior));
        assertNull(OwnerWebLaunch.linkPolicy(owner,args.deepCopy().put("x",2).put("y",5),prior));
        assertNull(OwnerWebLaunch.linkPolicy(owner,args.deepCopy().put("action","double_click"),prior));
        assertNull(OwnerWebLaunch.linkPolicy(owner,args.deepCopy().put("snapshot_id","other"),prior));
        assertEquals("UNKNOWN",OwnerWebLaunch.linkPolicy(owner,args.deepCopy().without("link_kind"),prior));
        assertEquals("HOST_ONLY",OwnerWebLaunch.linkPolicy(owner,args.deepCopy().put("link_kind","RESTRICTED"),prior));
        assertEquals("SENSITIVE",OwnerWebLaunch.linkPolicy(owner,args.deepCopy().put("link_kind","SENSITIVE"),prior));
        for (String prompt : java.util.List.of("Chỉ trong trang này", "Chỉ mở trang https://www.python.org/",
                "Không rời khỏi trang đang xem", "Giới hạn ở https://www.python.org/ thôi", "Chỉ ở URL này",
                "Không đi sang trang khác", "Only on this website", "Never leave this page", "Stay on this page","Do not leave this website"))
            assertEquals("HOST_ONLY",OwnerWebLaunch.linkPolicy(prompt,args,prior),prompt);
        for (String prompt : java.util.List.of("Chỉ dùng trang này","Use this page only","Chỉ tra trên trang này",
                "Dùng duy nhất trang này","Tra cứu dịch vụ công","Tìm trên trang nhà nước"))
            assertEquals("PUBLIC_READING",OwnerWebLaunch.linkPolicy(prompt,args,prior),prompt);
        var dispatch = args.deepCopy().put("expected_host_hash",old).put("link_policy","PUBLIC_READING").put("input_policy","ROUTINE")
                .put("execution_mode","DRIVE").put("permit_id","inp_"+"0".repeat(32));
        assertTrue(LoopCoordinator.sameCallArguments(path,input,dispatch,owner));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatch,"Chỉ ở trang này"));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatch.deepCopy().without("link_policy"),owner));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatch.deepCopy().put("link_policy","UNKNOWN"),owner));
        assertFalse(LoopCoordinator.sameCallArguments(path,input,dispatch.deepCopy().put("expected_host_hash",next),owner));
        var delivered = (com.fasterxml.jackson.databind.node.ObjectNode) input.result();
        String binding = "win_1234567890abcdef", snap = "uia_1234567890abcdef";
        args.put("binding_id",binding).put("snapshot_id",snap);
        prior.put("bindingId",binding).put("snapshotId",snap);
        dispatch.put("binding_id",binding).put("snapshot_id",snap);
        var receipt = (com.fasterxml.jackson.databind.node.ObjectNode)delivered.path("data");
        receipt.put("bindingId",binding).put("snapshotId",snap).put("ref",args.path("ref").asText()).put("action","click")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","UNVERIFIED");
        var proof = receipt.putObject("linkTransition").put("from","www.python.org").put("to","docs.python.org").put("actual","news.python.org");
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch));
        proof.put("actual","docs.python.org");
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().put("ref","u88")));
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().without("permit_id")));
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().without("execution_mode")));
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().put("y",1)));
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().put("link_policy","HOST_ONLY")));
        assertFalse(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch.deepCopy().put("expected_host_hash",next)));
        assertTrue(OwnerWebLaunch.projectLinkEvidence(delivered,dispatch));
        assertFalse(delivered.toString().contains("docs.python.org"));
        assertEquals(next,delivered.path("matchedLinkHostHash").asText());
        var after = json.createObjectNode().put("status","verified");
        var doc = after.putObject("data").put("status","OK").put("app","Reader").put("pageHostHash",next);
        var reread = new LoopStore.Call("after",input.ordinal()+1,"uia_snapshot",json.createObjectNode().put("app","Reader"),
                "fp","t","FINAL",UUID.randomUUID(),after);
        assertNull(OwnerWebLaunch.checkReadback(path,reread,after));
        assertEquals(next,OwnerWebLaunch.expectedHost(path,doc));
        assertEquals(old,OwnerWebLaunch.clickHost(path,input,prior),"the earlier permit never inherits a later transition");
        doc.put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("news.python.org"));
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,reread,after));
        doc.remove("pageHostHash");
        assertEquals(OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.checkReadback(path,reread,after));
        delivered.remove("matchedLinkHostHash");
        doc.put("pageHostHash",next);
        assertEquals(OwnerWebLaunch.REDIRECT,OwnerWebLaunch.checkReadback(path,reread,after),"an unreadable link keeps the old host");
    }

    private static ObjectNode range(ObjectNode view,String name,double value,double max) {
        return view.withArray("sliders").addObject().put("name",name)
                .put("min",0).put("max",max).put("value",value);
    }

    private List<LoopStore.Call> adjustmentPath(double before,double after) {
        var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        range(facts(path,0),"Position",before,900);
        range(facts(path,2),"Position",after,900);
        return path;
    }

    private static ObjectNode adjust(List<LoopStore.Call> path,String intent) {
        int i=path.size()-2;
        var step=path.get(i);
        assertNull(NativeAdjustment.rejection(path.subList(0,i),step.arguments(),intent));
        NativeAdjustment.dispatched(path.subList(0,i),step,intent,(ObjectNode)step.result());
        assertEquals(intent,step.result().at("/adjustment/intent").textValue());
        var read=path.getLast();
        var result=(ObjectNode)read.result();
        NativeAdjustment.readback(path.subList(0,i+1),read,result);
        return result;
    }

    @Test void onlyMeasuredUniqueNumericGoalsAreAcceptedAndDoNotChangeDeviceArguments() {
        for (var v:List.of("range:8=-2.5","seconds:1=120","clock=10","vertical:u12=100","horizontal:u1=0"))
            assertTrue(NativeAdjustment.valid(v),v);
        for (var v:List.of("","range:0=1","range:9=4","seconds:1=-1","seconds:1=20H","clock=+1",
                "range:1=NaN","vertical:u1=-1","horizontal:u8=100.01","clock=20\nclick","clock=1e9"))
            assertFalse(NativeAdjustment.valid(v),v);
        var path=adjustmentPath(0,96);
        var args=(ObjectNode)path.get(1).arguments();
        var declared=args.deepCopy().put("adjust_to","seconds:1=90");
        assertEquals(args,NativeAdjustment.deviceArgs("window_input_action",declared));
        assertTrue(declared.has("adjust_to"));
        var before=path.subList(0,1);
        assertNull(NativeAdjustment.rejection(before,args,"seconds:1=90"));
        for (var v:List.of("range:1=901","seconds:2=90","vertical:u2=18","clock=90","seconds:1=2"))
            assertNotNull(NativeAdjustment.rejection(before,args,v),v);
        assertNotNull(NativeAdjustment.rejection(before,args.deepCopy().put("snapshot_id","uia_0000000000000009"),"range:1=10"));
        range(facts(path,0),"Position",11,900);
        assertNotNull(NativeAdjustment.rejection(before,args,"seconds:1=90"));
    }

    @Test void signedResidualIsMeasuredAgainstExactControlAndToleranceDoesNotClaimCompletion() {
        for (double position:new double[]{87.99,88,90,92,92.01,100}) {
            var path=adjustmentPath(7,position);
            var out=adjust(path,"seconds:1=90");
            assertEquals(90-position,out.at("/measurement/remaining").doubleValue(),1e-8);
            assertEquals(position>=88 && position<=92,out.at("/measurement/inTolerance").booleanValue());
            assertEquals(5,out.at("/measurement/remainingAttempts").intValue());
            assertTrue(out.at("/measurement/errorDecreased").asBoolean());
            assertTrue(out.at("/measurement/requestedDirection").asBoolean());
            assertFalse(out.at("/measurement/samePositionFor2s").asBoolean());
            assertFalse(out.has("goalVerified"));
            checkReaction(path,"EXPECTED",false);
        }
        var wrong=adjustmentPath(95,99);
        var wrongOut=adjust(wrong,"seconds:1=90");
        assertFalse(wrongOut.at("/measurement/requestedDirection").asBoolean());
        assertFalse(wrongOut.at("/measurement/errorDecreased").asBoolean());
        checkReaction(wrong,"UNKNOWN",true);
        var still=adjustmentPath(7,7);
        adjust(still,"seconds:1=90");
        var next=((ObjectNode)still.get(1).arguments()).deepCopy()
                .put("binding_id",facts(still,2).path("bindingId").asText())
                .put("snapshot_id",facts(still,2).path("snapshotId").asText())
                .put("ref",facts(still,2).at("/refs/0/r").asText());
        assertTrue(checkReaction(still,"NO_CHANGE",false).repeats(next));
        var numeric=adjustmentPath(9,7.1);
        var exact=adjust(numeric,"range:1=7");
        assertFalse(exact.at("/measurement/inTolerance").asBoolean());
        assertEquals(-.1,exact.at("/measurement/remaining").asDouble(),1e-8);
    }

    @Test void reorderedControlsRetainIdentityButHiddenOrAmbiguousPositionNeverUsesVolume() {
        for (var mode:List.of("hidden","duplicate","duration","replacement","reorder")) {
            var path=adjustmentPath(2,84);
            var view=facts(path,2);
            view.remove("sliders");
            range(view,"Volume",90,100);
            if ("reorder".equals(mode)) range(view,"Position",84,900);
            if ("duplicate".equals(mode)) {
                range(view,"Position",90,900);
                range(view,"Position",12,900);
            }
            if ("duration".equals(mode)) range(view,"Position",90,999);
            if ("replacement".equals(mode)) range(view,"Other",90,900);
            var result=adjust(path,"seconds:1=90");
            if ("reorder".equals(mode)) {
                assertEquals(6,result.at("/measurement/remaining").asInt());
                checkReaction(path,"EXPECTED",false);
            } else {
                assertTrue(result.path("measurementUnavailable").asBoolean(),mode);
                assertFalse(result.has("measurement"));
                assertTrue(NativeFeedback.latest(path).needsRead(),mode);
            }
        }
    }

    @Test void observationForAnotherHostWindowBindingOrStreamCannotConfirmTheAdjustment() {
        for (var mode:List.of("host","title","other","freshness","stale","unbound","failed")) {
            var path=adjustmentPath(0,90);
            var view=facts(path,2);
            var proof=(ObjectNode)view.path("reactionTo");
            switch (mode) {
                case "host" -> view.put("pageHostHash","c".repeat(64));
                case "title" -> view.put("title","Other");
                case "other" -> proof.put("relation","DIFFERENT");
                case "freshness" -> proof.put("snapshotId","uia_0000000000000009");
                case "stale" -> view.put("snapshotId",facts(path,0).path("snapshotId").asText());
                case "unbound" -> view.remove("reactionTo");
                case "failed" -> ((ObjectNode)path.get(2).result()).put("status","failed");
            }
            assertFalse(adjust(path,"seconds:1=90").has("measurement"),mode);
        }
    }

    @Test void scrollPercentUsesTheRightAxisAndFreshRefsAndNumericBoxesUseExactUnits() {
        for (var axis:List.of("vertical","horizontal")) {
            var path=tracked("TRACKED","FOREGROUND");
            for (var step:List.of(0,2))
                ((ObjectNode)facts(path,step).at("/refs/0")).putObject("scroll")
                        .put("verticalPercent",80).put("horizontalPercent",80).put(axis+"Percent",step==0?3:79);
            ((ObjectNode)path.get(1).arguments()).put("action","scroll");
            facts(path,1).put("action","scroll");
            var out=adjust(path,axis+":u1=80");
            assertEquals(1,out.at("/measurement/remaining").intValue());
            assertFalse(out.at("/measurement/inTolerance").asBoolean());
            checkReaction(path,"EXPECTED",false);
        }
    }

    @Test void oneVisibleElapsedTotalPairSupportsAnHourButAmbiguousOrImpossibleClocksDoNot() {
        var path=tracked("TRACKED","FOREGROUND");
        facts(path,0).putArray("texts").add("0:11 / 2:10:08");
        facts(path,2).putArray("texts").add("1:00:02 / 2:10:08");
        assertEquals(-2,adjust(path,"clock=3600").at("/measurement/remaining").intValue());
        for (String text:List.of("3:60 / 10:00","03:14 / 03:10","04:01","Time 02:21 / 15:10","0:00 / 0:00")) {
            facts(path,0).putArray("texts").add(text);
            assertNotNull(NativeAdjustment.rejection(path.subList(0,1),path.get(1).arguments(),"clock=60"),text);
        }
        facts(path,0).putArray("texts").add("1:20 / 10:00").add("02:00 / 10:00");
        assertNotNull(NativeAdjustment.rejection(path.subList(0,1),path.get(1).arguments(),"clock=60"));
    }

    private static LoopStore.Call anotherReading(LoopStore.Call prior,int index) {
        var result=((ObjectNode)prior.result()).deepCopy();
        result.remove(List.of("measurement","measurementUnavailable","rangeReadEndMs","unchangedSamplesMs"));
        ((ObjectNode)result.path("data")).put("bindingId","win_%016x".formatted(index+1))
                .put("snapshotId","uia_%016x".formatted(index+1));
        return new LoopStore.Call("read"+index,index,"uia_snapshot",prior.arguments(),"fp"+index,
                "t","FINAL",UUID.randomUUID(),result);
    }

    private static void sample(List<LoopStore.Call> path,OffsetDateTime start,OffsetDateTime end) {
        var history=path.subList(0,path.size()-1);
        var c=path.getLast();
        var out=(ObjectNode)c.result();
        NativeAdjustment.sampleRanges(history,c,out,start,end);
        NativeAdjustment.readback(history,c,out);
    }

    @Test void timeGapIsMeasuredConservativelyFromReceiptToNextDispatchAndBreaksOnAnyInterruption() {
        var t=OffsetDateTime.parse("2026-12-27T10:02:12Z");
        for (var mode:List.of("early","boundary","fraction","stalled","changed","other","proof","host","input","gap","reused")) {
            var path=adjustmentPath(10,90);
            adjust(path,"seconds:1=90");
            sample(path,t.minusSeconds(1),"fraction".equals(mode) ? t.plusNanos(1):t);
            var read=anotherReading(path.getLast(),3);
            if ("input".equals(mode)) path.add(path.get(1));
            if ("gap".equals(mode)) {
                path.add(anotherReading(path.getLast(),3));
                facts(path,3).remove("sliders");
                sample(path,t.plusNanos(500_000_000),t.plusNanos(501_000_000));
                read=anotherReading(path.get(2),4);
            }
            path.add(read);
            var now=facts(path,path.size()-1);
            switch (mode) {
                case "changed" -> ((ObjectNode)now.at("/sliders/0")).put("value",91);
                case "other" -> ((ObjectNode)now.path("reactionTo")).put("relation","DIFFERENT");
                case "proof" -> ((ObjectNode)now.path("reactionTo")).put("snapshotId","uia_0000000000000012");
                case "host" -> now.put("pageHostHash","e".repeat(64));
                case "reused" -> now.put("snapshotId",facts(path,2).path("snapshotId").asText());
            }
            var dispatch=t.plusSeconds("stalled".equals(mode)?5:2);
            if ("early".equals(mode)) dispatch=dispatch.minusNanos(1);
            sample(path,dispatch,dispatch.plusNanos(900_000_000));
            boolean stable=List.of("boundary","stalled").contains(mode);
            assertEquals(stable,read.result().at("/measurement/samePositionFor2s").asBoolean(),mode);
            assertEquals(stable,read.result().at("/unchangedSamplesMs/range:1").asLong(0)>=2000,mode);
            if ("reused".equals(mode))
                assertFalse(read.result().has("measurement"),"a replayed snapshot cannot be fresh numeric evidence");
            assertFalse(read.result().has("paused"),"stability alone does not establish playback state");
        }
    }

    @Test void correctionBudgetCountsUpToSixDecreasingStepsEvenAfterRefChurn() {
        var path=adjustmentPath(0,30);
        int[] values={30,50,65,75,82,86};
        var name="seconds:1=90";
        for(int i=1;i<=6;i++) {
            var out=adjust(path,name);
            assertEquals(i,out.at("/measurement/attempt").intValue());
            assertEquals(6-i,out.at("/measurement/remainingAttempts").asInt(-1));
            assertTrue(out.at("/measurement/errorDecreased").asBoolean());
            assertEquals(0,out.at("/measurement/nonDecreasingStreak").intValue());
            assertFalse(out.at("/measurement/switchMethodRequired").asBoolean());
            assertFalse(out.at("/measurement/stalled").asBoolean());
            checkReaction(path,"EXPECTED",i==6);
            var template=path.get(1);
            var last=path.getLast();
            var current=facts(path,path.size()-1);
            var args=((ObjectNode)template.arguments()).deepCopy()
                    .put("binding_id",current.path("bindingId").asText())
                    .put("snapshot_id",current.path("snapshotId").asText())
                    .put("ref",current.at("/refs/0/r").asText());
            var ack=((ObjectNode)template.result()).deepCopy();
            ack.remove("adjustment");
            ((ObjectNode)ack.path("data")).put("bindingId",args.path("binding_id").asText())
                    .put("snapshotId",args.path("snapshot_id").asText()).put("ref",args.path("ref").asText());
            if(i==6) {
                assertEquals("$.adjust_to:limit_report_remaining",NativeAdjustment.rejection(path,args,"range:1=90.0"));
                return;
            }
            path.add(new LoopStore.Call("act"+i,path.size(),template.code(),args,"a"+i,"t","FINAL",UUID.randomUUID(),ack));
            path.add(anotherReading(last,path.size()));
            var view=facts(path,path.size()-1);
            ((ObjectNode)view.path("reactionTo")).put("snapshotId",args.path("snapshot_id").asText());
            ((ObjectNode)view.at("/sliders/0")).put("value",values[i]);
            ((ObjectNode)view.at("/refs/0")).put("r","u"+(i+5));
        }
    }

    private LoopStore.Call nextAdjustmentStep(List<LoopStore.Call> path,ObjectNode args,double nextValue,String newRef) {
        var last=path.getLast();
        var ack=((ObjectNode)path.get(1).result()).deepCopy();
        ack.remove("adjustment");
        var data=(ObjectNode)ack.path("data");
        data.put("bindingId",args.path("binding_id").asText())
                .put("snapshotId",args.path("snapshot_id").asText())
                .put("ref",args.path("ref").asText())
                .put("action",args.path("action").asText());
        var step=new LoopStore.Call("act"+path.size(),path.size(),dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION,
                args,"a"+path.size(),"t","FINAL",UUID.randomUUID(),ack);
        path.add(step);
        var read=anotherReading(last,path.size());
        path.add(read);
        var view=facts(path,path.size()-1);
        ((ObjectNode)view.path("reactionTo")).put("snapshotId",args.path("snapshot_id").asText());
        ((ObjectNode)view.at("/sliders/0")).put("value",nextValue);
        ((ObjectNode)view.at("/refs/0")).put("r",newRef);
        return read;
    }

    private ObjectNode visionReadResult(String app,String title,String bid,String sid) {
        var out=json.createObjectNode().put("status","verified").put("code","AGENT_READBACK");
        out.putObject("data").put("status","VERIFIED").put("app",app).put("title",title)
                .put("bindingId",bid).put("snapshotId",sid)
                .put("coordinateSpace","IMAGE_PIXELS").put("ref","u1");
        return out;
    }

    @Test void twoNonDecreasingAttemptsForceMethodSwitchAndThirdFailureExhausts() {
        var name="seconds:1=90";
        // Branch 1: two stalls on UIA click reject same click (even new ref), allow hotkey switch, and recover.
        var recover=adjustmentPath(60,60);
        var m1=adjust(recover,name);
        assertFalse(m1.at("/measurement/errorDecreased").asBoolean());
        assertEquals(1,m1.at("/measurement/nonDecreasingStreak").intValue());
        assertFalse(m1.at("/measurement/switchMethodRequired").asBoolean());
        assertEquals(5,m1.at("/measurement/remainingAttempts").intValue());

        var v1=facts(recover,recover.size()-1);
        ((ObjectNode)v1.at("/refs/0")).put("r","u6");
        var click2=((ObjectNode)recover.get(1).arguments()).deepCopy()
                .put("binding_id",v1.path("bindingId").asText())
                .put("snapshot_id",v1.path("snapshotId").asText())
                .put("ref","u6");
        nextAdjustmentStep(recover,click2,60,"u7");
        var m2=adjust(recover,name);
        assertFalse(m2.at("/measurement/errorDecreased").asBoolean());
        assertEquals(2,m2.at("/measurement/nonDecreasingStreak").intValue());
        assertTrue(m2.at("/measurement/switchMethodRequired").asBoolean());
        assertFalse(m2.at("/measurement/stalled").asBoolean());
        assertEquals(4,m2.at("/measurement/remainingAttempts").intValue());

        var v2=facts(recover,recover.size()-1);
        var click3=((ObjectNode)recover.get(1).arguments()).deepCopy()
                .put("binding_id",v2.path("bindingId").asText())
                .put("snapshot_id",v2.path("snapshotId").asText())
                .put("ref","u7");
        assertEquals("$.adjust_to:switch_method_after_two_stalls",NativeAdjustment.rejection(recover,click3,name));

        var hotkey3=click3.deepCopy().put("action","hotkey").put("text","right");
        assertNull(NativeAdjustment.rejection(recover,hotkey3,name));
        nextAdjustmentStep(recover,hotkey3,80,"u8");
        var m3=adjust(recover,name);
        assertTrue(m3.at("/measurement/errorDecreased").asBoolean());
        assertEquals(0,m3.at("/measurement/nonDecreasingStreak").intValue());
        assertFalse(m3.at("/measurement/switchMethodRequired").asBoolean());
        assertFalse(m3.at("/measurement/stalled").asBoolean());
        assertEquals(3,m3.at("/measurement/remainingAttempts").intValue());

        // Branch 2: switched method still non-decreasing (symmetric overshoot 80 -> 100 for target 90) exhausts.
        var stalled=adjustmentPath(80,80);
        adjust(stalled,name);
        var sv1=facts(stalled,stalled.size()-1);
        var sc2=((ObjectNode)stalled.get(1).arguments()).deepCopy()
                .put("binding_id",sv1.path("bindingId").asText())
                .put("snapshot_id",sv1.path("snapshotId").asText())
                .put("ref",sv1.at("/refs/0/r").asText());
        nextAdjustmentStep(stalled,sc2,80,"u6");
        adjust(stalled,name);
        var sv2=facts(stalled,stalled.size()-1);
        var sh3=((ObjectNode)stalled.get(1).arguments()).deepCopy()
                .put("binding_id",sv2.path("bindingId").asText())
                .put("snapshot_id",sv2.path("snapshotId").asText())
                .put("ref","u6").put("action","hotkey").put("text","right");
        nextAdjustmentStep(stalled,sh3,100,"u7");
        var sm3=adjust(stalled,name);
        assertFalse(sm3.at("/measurement/errorDecreased").asBoolean());
        assertTrue(sm3.at("/measurement/stalled").asBoolean());
        assertFalse(sm3.at("/measurement/switchMethodRequired").asBoolean());
        assertEquals(0,sm3.at("/measurement/remainingAttempts").intValue());
        assertTrue(NativeFeedback.latest(stalled).needsRead());
        var sv3=facts(stalled,stalled.size()-1);
        var scroll4=((ObjectNode)stalled.get(1).arguments()).deepCopy()
                .put("binding_id",sv3.path("bindingId").asText())
                .put("snapshot_id",sv3.path("snapshotId").asText())
                .put("ref","u7").put("action","scroll").put("direction","down");
        assertEquals("$.adjust_to:limit_report_remaining",NativeAdjustment.rejection(stalled,scroll4,name));

        // Branch 3: one stall followed by progress resets streak.
        var reset=adjustmentPath(0,0);
        assertEquals(1,adjust(reset,name).at("/measurement/nonDecreasingStreak").intValue());
        var rv1=facts(reset,reset.size()-1);
        var rclick2=((ObjectNode)reset.get(1).arguments()).deepCopy()
                .put("binding_id",rv1.path("bindingId").asText())
                .put("snapshot_id",rv1.path("snapshotId").asText())
                .put("ref",rv1.at("/refs/0/r").asText());
        nextAdjustmentStep(reset,rclick2,40,"u6");
        var rm2=adjust(reset,name);
        assertTrue(rm2.at("/measurement/errorDecreased").asBoolean());
        assertEquals(0,rm2.at("/measurement/nonDecreasingStreak").intValue());
        assertFalse(rm2.at("/measurement/switchMethodRequired").asBoolean());
    }

    @Test void imageAdjustmentMethodEnforcesSwitchAfterTwoStalls() {
        var name="seconds:1=30";
        var path=new ArrayList<LoopStore.Call>();
        var base=adjustmentPath(0,0);
        var firstRead=base.getFirst();
        String app=facts(base,0).path("app").asText();
        String title=facts(base,0).path("title").asText();
        var visArgs=json.createObjectNode().put("app",firstRead.arguments().path("app").asText()).put("question","track");
        var vis1=new LoopStore.Call("v1",1,"window_vision_read",visArgs,"fv1","t","FINAL",UUID.randomUUID(),
                visionReadResult(app,title,"win_0000000000000011","uia_0000000000000011"));
        path.add(firstRead);
        path.add(vis1);
        var imgClick1=json.createObjectNode().put("binding_id","win_0000000000000011").put("snapshot_id","uia_0000000000000011")
                .put("ref","u1").put("action","click").put("effect_class","LOCAL_UI").put("text","").put("x",400).put("y",500);
        var ack1=((ObjectNode)base.get(1).result()).deepCopy();
        ack1.remove("adjustment");
        ((ObjectNode)ack1.path("data")).put("bindingId","win_0000000000000011").put("snapshotId","uia_0000000000000011").put("ref","u1");
        assertNull(NativeAdjustment.rejection(path,imgClick1,name));
        NativeAdjustment.dispatched(path,new LoopStore.Call("i1",2,dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION,imgClick1,"fi1","t","FINAL",UUID.randomUUID(),ack1),name,ack1);
        path.add(new LoopStore.Call("i1",2,dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION,imgClick1,"fi1","t","FINAL",UUID.randomUUID(),ack1));
        var read2=anotherReading(firstRead,3);
        ((ObjectNode)read2.result().path("data")).putObject("reactionTo").put("snapshotId","uia_0000000000000011").put("relation","FOREGROUND");
        ((ObjectNode)read2.result().at("/data/sliders/0")).put("value",0);
        path.add(read2);
        NativeAdjustment.readback(path.subList(0,3),read2,(ObjectNode)read2.result());
        assertEquals(1,read2.result().at("/measurement/nonDecreasingStreak").intValue());

        var vis2=new LoopStore.Call("v2",4,"window_vision_read",visArgs,"fv2","t","FINAL",UUID.randomUUID(),
                visionReadResult(app,title,"win_0000000000000012","uia_0000000000000012"));
        path.add(vis2);
        var imgClick2=imgClick1.deepCopy().put("binding_id","win_0000000000000012").put("snapshot_id","uia_0000000000000012").put("x",430);
        var ack2=((ObjectNode)base.get(1).result()).deepCopy();
        ack2.remove("adjustment");
        ((ObjectNode)ack2.path("data")).put("bindingId","win_0000000000000012").put("snapshotId","uia_0000000000000012").put("ref","u1");
        assertNull(NativeAdjustment.rejection(path,imgClick2,name));
        NativeAdjustment.dispatched(path,new LoopStore.Call("i2",5,dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION,imgClick2,"fi2","t","FINAL",UUID.randomUUID(),ack2),name,ack2);
        path.add(new LoopStore.Call("i2",5,dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION,imgClick2,"fi2","t","FINAL",UUID.randomUUID(),ack2));
        var read3=anotherReading(firstRead,6);
        ((ObjectNode)read3.result().path("data")).putObject("reactionTo").put("snapshotId","uia_0000000000000012").put("relation","FOREGROUND");
        ((ObjectNode)read3.result().at("/data/sliders/0")).put("value",0);
        path.add(read3);
        NativeAdjustment.readback(path.subList(0,6),read3,(ObjectNode)read3.result());
        assertEquals(2,read3.result().at("/measurement/nonDecreasingStreak").intValue());
        assertTrue(read3.result().at("/measurement/switchMethodRequired").asBoolean());

        var vis3=new LoopStore.Call("v3",7,"window_vision_read",visArgs,"fv3","t","FINAL",UUID.randomUUID(),
                visionReadResult(app,title,"win_0000000000000013","uia_0000000000000013"));
        path.add(vis3);
        var imgClick3=imgClick1.deepCopy().put("binding_id","win_0000000000000013").put("snapshot_id","uia_0000000000000013").put("x",460);
        assertEquals("$.adjust_to:switch_method_after_two_stalls",NativeAdjustment.rejection(path,imgClick3,name));
        var imgDrag3=imgClick3.deepCopy().put("action","drag").put("x2",520).put("y2",500);
        assertNull(NativeAdjustment.rejection(path,imgDrag3,name));
        var hotkey3=json.createObjectNode().put("binding_id",facts(path,6).path("bindingId").asText())
                .put("snapshot_id",facts(path,6).path("snapshotId").asText())
                .put("ref","u1").put("action","hotkey").put("effect_class","LOCAL_UI").put("text","right");
        assertNull(NativeAdjustment.rejection(path.subList(0,7),hotkey3,name));
    }

    @Test void toggleEvidenceMustBePresentBeforeAndAfterOnTheSameUniqueButton() {
        var path=tracked("TRACKED","FOREGROUND");
        var before=((ObjectNode)facts(path,0).at("/refs/0")).put("k","button").put("toggled",false);
        var after=((ObjectNode)facts(path,2).at("/refs/0")).put("k","button").put("toggled",true);
        checkReaction(path,"EXPECTED",false);
        after.remove("toggled");
        checkReaction(path,"UNKNOWN",true);
        before.remove("toggled");
        after.put("toggled",true);
        checkReaction(path,"UNKNOWN",true);
        before.put("toggled",false);
        facts(path,2).withArray("refs").add(after.deepCopy().put("r","u9"));
        checkReaction(path,"UNKNOWN",true);
    }

    @Test void unrelatedMovingClockCannotTurnAnUnboundReceiptIntoMeasuredProgress() {
        for(var mode:List.of("mismatch","gone","modal","previouslyUsed","invalidReceipt")) {
            var path=adjustmentPath(12,86);
            var receipt=facts(path,1);
            switch(mode) {
                case "mismatch" -> receipt.put("bindingId","win_0000000000000008");
                case "gone" -> receipt.put("targetState","GONE").put("transition","WINDOW_GONE");
                case "modal" -> receipt.put("targetState","OWNED_MODAL").put("transition","DIALOG");
                case "previouslyUsed" -> {
                    var first=path.getFirst();
                    var read=new LoopStore.Call("previous",-1,first.code(),first.arguments(),"other","t","FINAL",
                            UUID.randomUUID(),path.get(2).result().deepCopy());
                    path.addFirst(read);
                }
                case "invalidReceipt" -> receipt.put("transition","DIALOG");
            }
            assertFalse(adjust(path,"seconds:1=90").has("measurement"),mode);
        }
    }

    @Test void arrivingAtATimestampOnceDoesNotVerifyThatPlaybackStopped() {
        var path=adjustmentPath(10,90);
        var current=adjust(path,"seconds:1=90");
        assertTrue(current.at("/measurement/inTolerance").asBoolean());
        assertFalse(NativeGoal.reached("range:Position=90",path,1,2));
        var direct=adjustmentPath(10,90);
        adjust(direct,"range:1=90");
        assertTrue(NativeGoal.reached("range:Position=90",direct,1,2));
        var t=OffsetDateTime.parse("2026-12-27T10:02:12Z");
        sample(path,t.minusSeconds(1),t);
        path.add(anotherReading(path.getLast(),3));
        sample(path,t.plusSeconds(2),t.plusSeconds(3));
        assertTrue(NativeGoal.reached("range:Position=90",path,1,3));
        var stable=(ObjectNode)path.getLast().result().path("unchangedSamplesMs");
        stable.remove("range:1");
        stable.put("range:2",3000);
        assertFalse(NativeGoal.reached("range:Position=90",path,1,3),"stable volume does not prove stable progress");
    }

    @Test void selectingAnOptionRequiresAnExplicitTransitionOnTheChosenControl() {
        var path=tracked("TRACKED","FOREGROUND");
        for (int i:new int[]{0,2}) {
            var option=((ObjectNode)facts(path,i).at("/refs/0")).put("k","listitem").put("selected",i==2);
            option.putArray("p").add("select");
        }
        checkReaction(path,"EXPECTED",false);
        ((ObjectNode)facts(path,2).at("/refs/0")).remove("selected");
        checkReaction(path,"UNKNOWN",true);
    }
    @Test void routineRetryNeedsFreshBoundReadAndANewPermitForEachOfTwoAttempts() {
        for (String status:List.of("SENT_UNVERIFIED","UNKNOWN")) {
            var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
            for (int i=0;i<3;i++) {
                int last=path.size()-1;
                var input=path.get(last-1);
                var view=facts(path,last);
                var receipt=facts(path,last-1).put("status",status);
                if ("UNKNOWN".equals(status)) {
                    receipt.remove("targetState");
                    receipt.put("reason","CUA_ACTION_FAILED").put("verification","NONE");
                }
                ((ObjectNode)input.result()).put("routineRecovery",true).put("code",status);
                var next=((ObjectNode)input.arguments()).deepCopy()
                        .put("binding_id",view.path("bindingId").asText()).put("snapshot_id",view.path("snapshotId").asText())
                        .put("ref",view.at("/refs/0/r").asText());
                assertEquals(i==2 ? RoutineRecovery.Verdict.BLOCK : RoutineRecovery.Verdict.RETRY,
                        RoutineRecovery.decision(path,next).verdict(),status+" "+i);
                assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path.subList(0,last),next).verdict());
                if (i==2) break;
                var data=input.result().deepCopy();
                ((ObjectNode)data.path("data")).set("bindingId",next.path("binding_id"));
                ((ObjectNode)data.path("data")).set("snapshotId",next.path("snapshot_id"));
                ((ObjectNode)data.path("data")).set("ref",next.path("ref"));
                var read=path.getLast();
                path.add(new LoopStore.Call("try"+i,last+1,input.code(),next,"try"+i,input.target(),"FINAL",UUID.randomUUID(),data));
                var fresh=read.result().deepCopy();
                ((ObjectNode)fresh.path("data")).put("bindingId","win_%016x".formatted(i+10))
                        .put("snapshotId","uia_%016x".formatted(i+10));
                ((ObjectNode)fresh.at("/data/reactionTo")).set("snapshotId",next.path("snapshot_id"));
                path.add(new LoopStore.Call("read"+i,last+2,read.code(),read.arguments(),"read"+i,read.target(),"FINAL",UUID.randomUUID(),fresh));
            }
        }
    }

    @Test void riskyCommitButtonsAndUnknownTransportNeverGainRetryPermission() {
        for (String label:List.of("Send","Submit form","Post","Share","Delete","Pay now","Install","Nộp biểu mẫu","Xóa","Thanh toán")) {
            var path=tracked("TRACKED","FOREGROUND");
            for (int i:List.of(0,2)) ((ObjectNode)facts(path,i).at("/refs/0")).put("n",label);
            var in=path.get(1);
            var next=((ObjectNode)in.arguments()).deepCopy().put("binding_id",facts(path,2).path("bindingId").asText())
                    .put("snapshot_id",facts(path,2).path("snapshotId").asText()).put("ref","u3");
            assertFalse(RoutineRecovery.routine(facts(path,0),in.arguments()),label);
            ((ObjectNode)in.result()).put("routineRecovery",true);
            assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict(),label);
        }
        var path=tracked("TRACKED","FOREGROUND");
        var dispatched=path.get(1);
        ((ObjectNode)dispatched.result()).put("routineRecovery",true);
        var out=facts(path,1).put("status","UNKNOWN").put("verification","NONE");
        for (String reason:List.of("TIMEOUT","OPERATION_CANCELLED","CONNECTION_LOST","OWNER_INPUT_DURING_DISPATCH","OTHER")) {
            out.put("reason",reason);
            assertFalse(RoutineRecovery.mayObserveFailure(dispatched.result()));
        }
        out.put("reason","CUA_ACTION_FAILED");
        assertTrue(RoutineRecovery.mayObserveFailure(dispatched.result()));
        assertFalse(RoutineRecovery.permits(NativeFeedback.latest(tracked("GONE","DIFFERENT")),"open_application",true));
        assertTrue(RoutineRecovery.permits(NativeFeedback.latest(tracked("GONE","DIFFERENT")),"open_application",false));
    }

    @Test void typingRecoveryRequiresFocusedSameRefSuffixAndSignedLocalProof() {
        var path=submittedSearch();
        var a=path.get(1);
        ((ObjectNode)a.arguments()).put("action","type").put("text","abcdef");
        ((ObjectNode)a.result()).put("routineRecovery",true);
        facts(path,1).put("action","type").remove(List.of("submitStatus","typedStatus"));
        var view=facts(path,2);
        view.set("texts",facts(path,0).path("texts").deepCopy());
        var next=((ObjectNode)a.arguments()).deepCopy().put("binding_id",view.path("bindingId").asText())
                .put("snapshot_id",view.path("snapshotId").asText()).put("ref","u3").put("text","def");
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
        var reaction=(ObjectNode)view.path("reactionTo");
        reaction.put("appended",3).put("appendRef","u3");
        assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(path,next).verdict());
        assertEquals(a.arguments().path("snapshot_id").asText(),RoutineRecovery.decision(path,next).appendAfter());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.deepCopy().put("text","abcdef")).verdict());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.deepCopy().put("action","type_and_submit")).verdict());
        view.withArray("texts").add("abc");
        assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(path,next).verdict());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.deepCopy().put("text","abcdef")).verdict());
        reaction.put("relation","DIFFERENT");
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
    }

    @Test void retryingAToggleNeedsTwoEqualKnownStatesEvenWithDifferentRefs() {
        var path=tracked("TRACKED","FOREGROUND");
        var in=path.get(1);
        ((ObjectNode)in.result()).put("routineRecovery",true);
        var next=((ObjectNode)in.arguments()).deepCopy().put("binding_id",facts(path,2).path("bindingId").asText())
                .put("snapshot_id",facts(path,2).path("snapshotId").asText()).put("ref","u3");
        for (int i:List.of(0,2)) ((ObjectNode)facts(path,i).at("/refs/0")).put("k","checkbox")
                .put("n","Show annotations").putArray("p").add("toggle");
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
        for (int i:List.of(0,2)) ((ObjectNode)facts(path,i).at("/refs/0")).put("toggled",false);
        assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(path,next).verdict());
        ((ObjectNode)facts(path,2).at("/refs/0")).put("toggled",true);
        assertFalse(RoutineRecovery.ready(NativeFeedback.latest(path)));
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
    }

    @Test void aRefusedProposalCannotEraseTheLastRealActionOrEnableThirdRetry() {
        var path=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        var input=path.get(1);
        ((ObjectNode)input.result()).put("routineRecovery",true);
        var prev=NativeFeedback.latest(path);
        var refused=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode().put("status","failed").put("code","LOOP_BLOCKED").put("effectOccurred",false);
        path.add(new LoopStore.Call("rejected",3,input.code(),input.arguments(),"rejected",input.target(),"FINAL",null,refused));
        assertEquals(prev,NativeFeedback.latest(path));
        assertEquals(1,RoutineRecovery.attempts(path,NativeFeedback.latest(path)));
    }

    @Test void completedFieldIsNotTypedTwiceAndNoRecoveryCanSubmitIt() {
        var path=submittedSearch();
        var a=path.get(1);
        ((ObjectNode)a.arguments()).put("action","type").put("text","abcdef");
        ((ObjectNode)a.result()).put("routineRecovery",true);
        facts(path,1).put("action","type").remove(List.of("submitStatus","typedStatus"));
        var view=facts(path,2);
        view.set("texts",facts(path,0).path("texts").deepCopy());
        var next=((ObjectNode)a.arguments()).deepCopy().put("binding_id",view.path("bindingId").asText())
                .put("snapshot_id",view.path("snapshotId").asText()).put("ref","u3");
        var reaction=(ObjectNode)view.path("reactionTo");
        reaction.put("appended",6).put("appendRef","u3");
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.deepCopy().put("text","ef")).verdict());
        reaction.put("appended",0);
        assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(path,next).verdict());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.deepCopy().put("action","type_and_submit")).verdict());
    }

    @Test void recoveryAfterWindowGoneRequiresANewObservationOfTheLaunchedWindow() {
        var path=new ArrayList<>(tracked("GONE","DIFFERENT"));
        var request=UUID.randomUUID();
        var mapper=dev.jarvis.shared.protocol.AgentProtocol.mapper();
        var receipt=mapper.createObjectNode().put("recoverWindow",true).put("status","verified");
        receipt.putObject("data").put("name","Research reader");
        var launch=new LoopStore.Call("open",3,"open_application",mapper.createObjectNode().put("name","Research reader"),
                "fp",path.getFirst().target(),"FINAL",request,receipt);
        path.add(launch);
        assertTrue(RoutineRecovery.launchNeedsObservation(path));
        var template=path.getFirst();
        ObjectNode result=template.result().deepCopy();
        ((ObjectNode)result.path("data")).put("snapshotId","uia_abc4567812345699")
                .put("bindingId","win_abc4567812345699").put("app","Other app");
        var selected=mapper.createObjectNode().put("app","Other app");
        path.add(new LoopStore.Call("again",4,"uia_snapshot",selected,"read",template.target(),"FINAL",UUID.randomUUID(),result));
        assertTrue(RoutineRecovery.launchNeedsObservation(path));
        selected.put("app","Research reader");
        ((ObjectNode)result.path("data")).put("app","Reader");
        assertFalse(RoutineRecovery.launchNeedsObservation(path));
        ((ObjectNode)result.path("data")).set("snapshotId",template.result().at("/data/snapshotId"));
        assertTrue(RoutineRecovery.launchNeedsObservation(path));
    }

    @Test void oneMissedClickThenAConfirmedToggleDoesNotGiveAThirdClick() {
        var calls=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        for (int i:List.of(0,2)) ((ObjectNode)facts(calls,i).at("/refs/0"))
                .put("k","button").put("n","Show annotations").put("toggled",false).putArray("p").add("toggle");
        var command=calls.get(1);
        ((ObjectNode)command.result()).put("routineRecovery",true);
        var latest=calls.get(2);
        var retry=((ObjectNode)command.arguments()).deepCopy().put("ref","u3")
                .put("binding_id",facts(calls,2).path("bindingId").asText())
                .put("snapshot_id",facts(calls,2).path("snapshotId").asText());
        assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(calls,retry).verdict());
        ObjectNode applied=command.result().deepCopy();
        ((ObjectNode)applied.path("data")).put("bindingId",retry.path("binding_id").asText())
                .put("snapshotId",retry.path("snapshot_id").asText()).put("ref","u3");
        calls.add(new LoopStore.Call("new",3,command.code(),retry,"new",command.target(),"FINAL",UUID.randomUUID(),applied));
        ObjectNode evidence=latest.result().deepCopy();
        ((ObjectNode)evidence.path("data")).put("bindingId","win_a001123456789abc").put("snapshotId","uia_a001123456789abc");
        ((ObjectNode)evidence.at("/data/reactionTo")).put("snapshotId",retry.path("snapshot_id").asText());
        ((ObjectNode)evidence.at("/data/refs/0")).put("toggled",true);
        calls.add(new LoopStore.Call("check",4,latest.code(),latest.arguments(),"check",latest.target(),"FINAL",UUID.randomUUID(),evidence));
        checkReaction(calls,"EXPECTED",false);
        var third=retry.deepCopy().put("binding_id","win_a001123456789abc").put("snapshot_id","uia_a001123456789abc");
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(calls,third).verdict());
    }

    @Test void stillBetweenTwoUnchangedTreesIsNotAThirdMethodAndVideoRemainsAvailable() {
        var path=new ArrayList<LoopStore.Call>();
        path.add(tracked("TRACKED","FOREGROUND").getFirst());
        path.add(pictureOf(path));
        path.add(anotherReading(path.getFirst(),2));
        var loop=NativeReadCycle.find(path,null);
        assertNotNull(loop);
        var question=((ObjectNode)path.get(1).arguments()).deepCopy().put("question","Other words");
        assertTrue(loop.wouldRepeat(path,"window_vision_read",question));
        assertFalse(loop.wouldRepeat(path,"window_vision_read",question.deepCopy().put("observe_ms",800)));
        path.add(blockedMethod(3,"window_vision_read",question));
        path.add(blockedMethod(4,"window_vision_read",question.deepCopy().put("question","Really?")));
        assertEquals(1,NativeNavigationCycle.blocks(path));
        facts(path,2).putArray("texts").add("New content");
        assertNull(NativeReadCycle.find(path,null));
    }

    @Test void aVerifiedReactionClearsStalledMethodsButNotAnotherRefusal() {
        var calls=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        for(int i:List.of(0,2))((ObjectNode)facts(calls,i).at("/refs/0"))
                .put("k","button").put("n","Outline").put("toggled",false).putArray("p").add("toggle");
        var blocked=blockedMethod(-1,"uia_snapshot",json.createObjectNode().put("app","Reader"));
        calls.addFirst(blocked);
        assertEquals(1,NativeNavigationCycle.blocks(calls));
        ((ObjectNode)facts(calls,3).at("/refs/0")).put("toggled",true);
        checkReaction(calls,"EXPECTED",false);
        assertEquals(0,NativeNavigationCycle.blocks(calls));
    }

    @Test void noFourthClickButAnotherTargetCanStillBeExplored() {
        var calls=new ArrayList<>(tracked("TRACKED","FOREGROUND"));
        var command=calls.get(1);
        ((ObjectNode)command.result()).put("routineRecovery",true);
        for(int i=0;i<2;i++) {
            var view=facts(calls,calls.size()-1);
            var next=((ObjectNode)command.arguments()).deepCopy().put("ref","u3")
                    .put("binding_id",view.path("bindingId").asText()).put("snapshot_id",view.path("snapshotId").asText());
            assertEquals(RoutineRecovery.Verdict.RETRY,RoutineRecovery.decision(calls,next).verdict());
            ObjectNode receipt=command.result().deepCopy();
            ((ObjectNode)receipt.path("data")).put("ref","u3").put("bindingId",next.path("binding_id").asText())
                    .put("snapshotId",next.path("snapshot_id").asText());
            var observation=anotherReading(calls.getLast(),calls.size()+1);
            ((ObjectNode)observation.result().at("/data/reactionTo")).put("snapshotId",next.path("snapshot_id").asText());
            calls.add(new LoopStore.Call("try"+i,calls.size(),command.code(),next,"try"+i,command.target(),"FINAL",UUID.randomUUID(),receipt));
            calls.add(observation);
        }
        var view=facts(calls,6);
        assertEquals(3,RoutineRecovery.attempts(calls,NativeFeedback.latest(calls)));
        var next=((ObjectNode)command.arguments()).deepCopy().put("ref","u3")
                .put("binding_id",view.path("bindingId").asText()).put("snapshot_id",view.path("snapshotId").asText());
        assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(calls,next).verdict());
        var other=next.deepCopy().put("action","scroll").put("ref","u4").put("text","down").put("steps",1);
        assertTrue(RoutineRecovery.routine(view,other));
        assertEquals(RoutineRecovery.Verdict.NORMAL,RoutineRecovery.decision(calls,other).verdict());
    }

    @Test void blankWindowDoesNotLockAllOtherWindowsOrReadMethods() {
        var calls=new ArrayList<LoopStore.Call>();
        var first=tracked("TRACKED","FOREGROUND").getFirst();
        for(int i=0;i<LoopCoordinator.MAX_BLANK_READS;i++){
            calls.add(anotherReading(first,i));
            facts(calls,i).putArray("refs");
            facts(calls,i).putArray("texts");
        }
        var request=(ObjectNode)first.arguments();
        assertTrue(LoopCoordinator.sameBlankMethod(calls,"uia_snapshot",request));
        assertFalse(LoopCoordinator.sameBlankMethod(calls,"uia_snapshot",request.deepCopy().put("app","Other")));
        assertFalse(LoopCoordinator.sameBlankMethod(calls,"window_vision_read",request));
        assertFalse(LoopCoordinator.sameBlankMethod(calls,"uia_snapshot",request.deepCopy().put("offset",40)));
    }

    @Test void interruptedDraftCannotBecomeExpectedOrAuthorizeAFullRetypeAfterSteering() {
        var path=submittedSearch();
        var input=path.get(1);
        var old=(ObjectNode)input.arguments();
        old.put("action","type").put("text","🦊abcdef");
        ((ObjectNode)input.result()).put("status","unknown").put("effectOccurred","unknown");
        var out=facts(path,1);
        out.remove(List.of("targetState","transition","submitStatus"));
        out.put("action","type").put("status","UNKNOWN").put("typedStatus","PARTIAL").put("verification","NONE")
                .set("interruption",dev.jarvis.shared.protocol.InputInterruption.text(3,true));
        var view=facts(path,2);
        var next=old.deepCopy().put("binding_id",view.path("bindingId").asText())
                .put("snapshot_id",view.path("snapshotId").asText()).put("ref","u3").put("text","cdef");
        var read=List.of(path.getLast());
        var fence=new InterruptedRecovery(input,facts(path,0),1);
        assertEquals(input,InterruptedRecovery.lastInterrupted(path));
        assertFalse(fence.hasRead(List.of()));
        assertTrue(fence.hint(List.of()).contains("\"routineRetriesLeft\":0"));
        assertFalse(fence.hasRead(List.of(path.getFirst())));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,List.of(),next));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        var proof=(ObjectNode)view.path("reactionTo");
        proof.put("appended",4).put("appendRef","u3");
        checkReaction(path,"UNKNOWN",true);
        assertTrue(fence.hint(read).contains("\"routineRetriesLeft\":2"));
        assertFalse(fence.hint(read).contains("abcdef"));
        var recovery=InterruptedRecovery.decision(fence,read,next);
        assertEquals(RoutineRecovery.Verdict.RETRY,recovery.verdict());
        assertEquals(old.path("snapshot_id").asText(),recovery.appendAfter());
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next.deepCopy().put("text","🦊abcdef")));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next.deepCopy().put("action","type_and_submit")));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next.deepCopy().put("ref","u4")));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(new InterruptedRecovery(input,facts(path,0),3),read,next));
        proof.put("relation","DIFFERENT");
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        proof.put("relation","FOREGROUND").put("appended",8);
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        proof.put("appended",1);
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next.deepCopy().put("text","🦊abcdef".substring(1))));
        proof.put("appended",4);
        ((ObjectNode)view.at("/refs/0")).put("f",false);
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        assertFalse(input.result().toString().contains("🦊"));
    }

    @Test void interruptedDragRequiresANewPositionAndFreshBoundObservation() {
        var path=tracked("TRACKED","FOREGROUND");
        var input=path.get(1);
        var old=(ObjectNode)input.arguments();
        old.put("action","drag").put("x",30).put("y",20).put("x2",300).put("y2",200).put("effect_class","LOCAL_UI");
        var prev=facts(path,0);
        var view=facts(path,2);
        var next=old.deepCopy().put("binding_id",view.path("bindingId").asText())
                .put("snapshot_id",view.path("snapshotId").asText()).put("ref","u3");
        var fence=new InterruptedRecovery(input,prev,1);
        var read=List.of(path.getLast());
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,List.of(),next));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        next.put("x","30").put("y","20").put("x2",400);
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next));
        next.put("x",145);
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,read,next),"pixels require a new image");
        var image=new LoopStore.Call("pic",4,"window_vision_read",json.createObjectNode(),"hash","device","FINAL",
                UUID.randomUUID(),path.getLast().result().deepCopy());
        var shot=(ObjectNode)image.result().path("data");
        shot.put("status","VERIFIED").put("coordinateSpace","IMAGE_PIXELS");
        prev.put("status","VERIFIED").put("coordinateSpace","IMAGE_PIXELS");
        assertEquals(RoutineRecovery.Verdict.RETRY,InterruptedRecovery.decision(fence,List.of(image),next).verdict());
        next.put("binding_id",old.path("binding_id").asText());
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,List.of(image),next));
    }

    @Test void scopeCannotPromoteSubmissionOrDangerousConsequencesIntoResumableActions() {
        var path=submittedSearch();
        var input=path.get(1);
        var old=(ObjectNode)input.arguments();
        var view=facts(path,2);
        var next=old.deepCopy().put("binding_id",view.path("bindingId").asText())
                .put("snapshot_id",view.path("snapshotId").asText()).put("ref","u3");
        var fence=new InterruptedRecovery(input,facts(path,0),1);
        var fresh=List.of(path.getLast());
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,fresh,next));
        assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,fresh,next.deepCopy().put("action","hotkey").put("text","Enter")));
        old.put("action","click");
        next.put("action","click");
        for (String effect:List.of("FINANCIAL","EXTERNAL_DISCLOSURE","DESTRUCTIVE","DANGEROUS_SYSTEM")) {
            old.put("effect_class",effect);
            next.put("effect_class","LOCAL_UI");
            assertEquals(RoutineRecovery.BLOCK,InterruptedRecovery.decision(fence,fresh,next));
        }
    }

    // The title, visible text and other refs need not change when an editor gets focus
    // or accepts text. A placeholder can disappear. Its accessible name is not its ID.
    private List<LoopStore.Call> pageEntryReaction(String action) {
        var calls=tracked("TRACKED","FOREGROUND");
        ((ObjectNode)calls.get(1).arguments()).put("action",action).put("text","type".equals(action)?"word":"");
        facts(calls,1).put("action",action);
        for (int index:List.of(0,2)) {
            var view=facts(calls,index).put("focus","MATCHED").put("truncated",false).put("offset",0)
                    .put("webSafety","HTTPS").put("pageHost","example.org")
                    .put("pageHostHash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org"));
            view.putArray("candidates");
            var field=(ObjectNode)view.at("/refs/0");
            field.put("k","click".equals(action)?"combo":"edit").put("inDocument",true)
                    .put("n",index==0?"Find items":"Search here").putArray("p").add("value");
            if (index==2) field.put("f",true);
            else field.remove("f");
        }
        return calls;
    }

    @Test void requireTheAgentsLiveControlProofWhenAnEditorChangesItsLabelOrHidesItsValue() {
        for (String action:List.of("click","type")) {
            var path=pageEntryReaction(action);
            checkReaction(path,"UNKNOWN",true);
            var view=facts(path,2);
            var evidence=(ObjectNode)view.path("reactionTo");
            evidence.put("editorRef","u3").put("editorChange","click".equals(action)?"FOCUS_ENTERED":"EMPTY_TO_EXACT");
            var observed=checkReaction(path,"EXPECTED",false);
            assertEquals("click".equals(action) ? NativeFeedback.EditorProof.FOCUS_ENTERED
                    : NativeFeedback.EditorProof.EMPTY_TO_EXACT, observed.editorProof());
            assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("uia_snapshot",view));
            assertEquals("SENT_UNVERIFIED",path.get(1).result().path("code").asText());
            assertFalse(NativeGoal.reached("text:Article of the week",path,1,2));
            if ("type".equals(action)) {
                var next=((ObjectNode)path.get(1).arguments()).deepCopy().put("ref","u3")
                        .put("binding_id",view.path("bindingId").asText()).put("snapshot_id",view.path("snapshotId").asText());
                assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next).verdict());
                assertEquals(RoutineRecovery.Verdict.BLOCK,RoutineRecovery.decision(path,next.put("text","ord")).verdict());
            }
        }
    }

    @Test void editorEvidenceDoesNotTransferAcrossActionsPagesFocusOrWindowBindings() {
        for (String fault:List.of("action","address","unbound","stale","another","background","many","kind","noFocus",
                "unsafe","differentRef","coords","noHost","alreadyFocused","missingBefore","truncated","unknown","status")) {
            var path=pageEntryReaction("click");
            var view=facts(path,2);
            var old=facts(path,0);
            var editor=(ObjectNode)view.at("/refs/0");
            var proof=(ObjectNode)view.path("reactionTo");
            proof.put("editorRef","u3").put("editorChange","FOCUS_ENTERED");
            switch (fault) {
                case "action" -> proof.put("editorChange","EMPTY_TO_EXACT");
                case "address" -> editor.remove("inDocument");
                case "unbound" -> proof.put("snapshotId","uia_0000000000000017");
                case "stale" -> view.put("snapshotId",old.path("snapshotId").asText());
                case "another" -> proof.put("relation","DIFFERENT");
                case "background" -> proof.put("relation","BACKGROUND");
                case "many" -> ((ObjectNode)view.at("/refs/1")).put("f",true);
                case "kind" -> editor.put("k","edit");
                case "noFocus" -> editor.remove("f");
                case "unsafe" -> editor.put("consequence","EXTERNAL_DISCLOSURE");
                case "differentRef" -> proof.put("editorRef","u4");
                case "coords" -> ((ObjectNode)path.get(1).arguments()).put("x",40).put("y",50);
                case "noHost" -> {old.remove("pageHostHash");view.remove("pageHostHash");}
                case "alreadyFocused" -> ((ObjectNode)old.at("/refs/0")).put("f",true);
                case "missingBefore" -> ((ObjectNode)old.at("/refs/0")).remove("inDocument");
                case "truncated" -> view.put("truncated",true);
                case "unknown" -> proof.put("editorChange","SUGGESTED");
                case "status" -> facts(path,1).put("targetState","UNAVAILABLE");
            }
            assertTrue(NativeFeedback.latest(path).needsRead(), fault);
        }
    }

    private List<LoopStore.Call> missedPublicLink() {
        var path=pointRefusal();
        facts(path,1).put("reason","UIA_REF_WINDOW_MISMATCH");
        ((ObjectNode)path.get(1).arguments()).put("link_kind","PUBLIC_READING");
        return path;
    }

    @Test void anObscuredPublicLinkNeedsTwoVerifiedForegroundViewsThenOnlyADifferentAttempt() {
        var path=missedPublicLink();
        checkReaction(path,"UNKNOWN",true);
        path.add(anotherReading(path.getLast(),3));
        var feedback=checkReaction(path,"NO_CHANGE",false);
        var same=((ObjectNode)path.get(1).arguments()).deepCopy().put("ref","u3")
                .put("binding_id","win_0000000000000004").put("snapshot_id","uia_0000000000000004");
        assertTrue(feedback.repeats(same));
        assertFalse(feedback.repeats(same.deepCopy().put("ref","u4")));
        assertFalse(NativeGoal.reached("text:Document settled during the refused click",path,1,3));
    }

    @Test void aRefusedPointAllowsOtherProposalsOnlyOnFreshlyProvenWindows() {
        for (String fault:List.of("unknown","legacy","review","private","button","xy","sameSnapshot","sent",
                "foreground","proof","host","title","noHost","loading","wrongRef","differentApp","offset","notRetryable")) {
            var path=missedPublicLink();
            path.add(anotherReading(path.getLast(),3));
            var args=(ObjectNode)path.get(1).arguments();
            var receipt=facts(path,1);
            var last=facts(path,3);
            switch (fault) {
                case "unknown" -> receipt.put("effectOccurred","unknown");
                case "legacy" -> receipt.put("reason","UIA_REF_POINT_UNVERIFIED");
                case "review" -> args.put("consequence","EXTERNAL_DISCLOSURE");
                case "private" -> args.put("link_kind","SENSITIVE");
                case "button" -> ((ObjectNode)facts(path,0).at("/refs/0")).put("k","button");
                case "xy" -> args.put("x",100).put("y",5);
                case "sameSnapshot" -> last.set("snapshotId",facts(path,2).path("snapshotId"));
                case "sent" -> receipt.put("status","SENT_UNVERIFIED");
                case "foreground" -> ((ObjectNode)last.path("reactionTo")).put("relation","BACKGROUND");
                case "proof" -> facts(path,2).remove("reactionTo");
                case "host" -> { for(int i:List.of(2,3))facts(path,i).put("pageHostHash","b".repeat(64)); }
                case "title" -> { for(int i:List.of(2,3))facts(path,i).put("title","Unrelated"); }
                case "noHost" -> { for(int i:List.of(0,2,3))facts(path,i).remove("pageHostHash"); }
                case "loading" -> last.withArray("texts").add("Updating");
                case "wrongRef" -> receipt.put("ref","u2");
                case "differentApp" -> last.put("app","OtherReader");
                case "offset" -> last.put("offset",5);
                case "notRetryable" -> ((ObjectNode)path.get(1).result()).put("retryable",false);
            }
            var f=NativeFeedback.latest(path);
            assertNotNull(f,fault);
            assertTrue(f.needsRead(),fault);
            // The previous effect is still unresolved. Only an independent action can be proposed.
            boolean locked=Set.of("unknown","sent","sameSnapshot","foreground",
                    "wrongRef","differentApp","notRetryable").contains(fault);
            assertEquals(!locked,f.mayMoveOn(),fault);
            assertEquals(!locked,f.permits("window_input_action"),fault);
        }
    }

    private List<LoopStore.Call> unselectedPageQuery() {
        var path=pageEntryReaction("click");
        ((ObjectNode)path.get(1).arguments()).put("action","type_and_submit").put("text","new query");
        ((ObjectNode)path.get(1).result()).put("status","failed").put("code","TARGET_MISMATCH")
                .put("effectOccurred",false).put("retryable",true).put("nextObservation","uia_snapshot");
        var out=facts(path,1);
        out.remove("targetState");
        out.put("action","type_and_submit").put("status","TARGET_MISMATCH").put("effectClass","LOCAL_UI")
                .put("effectOccurred","false").put("verification","NONE").put("reason","ENTRY_NOT_SELECTED")
                .put("typedStatus","NOT_SENT").put("submitStatus","NOT_SENT").put("transition","UNKNOWN");
        ((ObjectNode)facts(path,2).path("reactionTo")).put("editorRef","u3").put("editorChange","SELECTION_REQUIRED");
        facts(path,2).withArray("texts").add("Some new suggestions");
        return path;
    }

    @Test void aFocusedButUnselectedSearchAllowsOnlySeparateSelectAllOnTheFreshBinding() {
        var path=unselectedPageQuery();
        var f=checkReaction(path,"NO_CHANGE",false);
        var next=facts(path,2);
        assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("uia_snapshot",next));
        assertEquals("SELECTION_REQUIRED",f.editorProof().name());
        assertFalse(NativeGoal.reached("text:Some new suggestions",path,1,2));
        assertFalse(f.permits("browser_open_in"));
        assertTrue(f.permits("window_vision_read"));
        var key=((ObjectNode)path.get(1).arguments()).deepCopy().put("action","hotkey").put("text","ctrl+a")
                .put("binding_id",next.path("bindingId").asText()).put("snapshot_id",next.path("snapshotId").asText()).put("ref","u3");
        assertEquals(RoutineRecovery.NORMAL,RoutineRecovery.decision(path,key));
        for (var bad:List.of(key.deepCopy().put("ref","u4"),key.deepCopy().put("text","ctrl+x"),
                key.deepCopy().put("text","Enter"),key.deepCopy().put("action","type_and_submit").put("text","new query"),
                key.deepCopy().put("action","type").put("text","more"),key.deepCopy().put("snapshot_id","uia_0000000000000001"),
                key.deepCopy().put("binding_id","win_0000000000000001"), key.deepCopy().put("x",32),
                key.deepCopy().put("consequence","DESTRUCTIVE"),key.deepCopy().put("action","click").put("text",""))) {
            assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(path,bad),bad::toString);
        }
    }

    @Test void aRejectedQueryRequiresZeroDeliveryAndLiveWindowForANewProposal() {
        for(String fault:List.of("result","typed","submit","lost","wrong","otherWindow","unknown","sent","otherFocus",
                "reused","truncated","secret","http","external","offset","changed","changedHost","unrelated","unknownRead",
                "noEditor","otherEditor","sensitive","review","notMatched","desktop","otherKind","noref","ack")) {
            var path=unselectedPageQuery();
            var result=(ObjectNode)path.get(1).result();
            var receipt=facts(path,1);
            var prev=facts(path,0);
            var now=facts(path,2);
            var target=(ObjectNode)now.at("/refs/0");
            var proof=(ObjectNode)now.path("reactionTo");
            switch (fault) {
                case "result" -> result.put("effectOccurred",true);
                case "typed" -> receipt.put("typedStatus","PARTIAL");
                case "submit" -> receipt.put("submitStatus","SENT");
                case "lost" -> receipt.remove("typedStatus");
                case "wrong" -> receipt.put("ref","u2");
                case "otherWindow" -> proof.put("relation","BACKGROUND");
                case "unknown" -> receipt.put("effectOccurred","unknown");
                case "sent" -> receipt.put("verification","UNVERIFIED");
                case "otherFocus" -> ((ObjectNode)now.at("/refs/1")).put("f",true);
                case "reused" -> now.set("snapshotId",prev.path("snapshotId"));
                case "truncated" -> now.put("truncated",true);
                case "secret" -> target.put("password",true);
                case "http" -> now.put("webSafety","HTTP");
                case "external" -> target.remove("inDocument");
                case "offset" -> now.put("offset",10);
                case "changed" -> now.put("title","Other page");
                case "changedHost" -> now.put("pageHostHash","b".repeat(64));
                case "unrelated" -> proof.put("snapshotId","uia_0000000000000fff");
                case "unknownRead" -> proof.put("editorChange","FOCUS_ENTERED");
                case "noEditor" -> proof.remove("editorRef");
                case "otherEditor" -> proof.put("editorRef","u4");
                case "sensitive" -> target.put("consequence","FINANCIAL");
                case "review" -> ((ObjectNode)path.get(1).arguments()).put("consequence","EXTERNAL_DISCLOSURE");
                case "notMatched" -> now.put("focus","CONTAINED");
                case "desktop" -> prev.put("webSafety","HTTP");
                case "otherKind" -> target.put("k","edit");
                case "noref" -> now.remove("reactionTo");
                case "ack" -> result.put("retryable",false);
            }
            var feedback=NativeFeedback.latest(path);
            assertNotNull(feedback,fault);
            assertTrue(feedback.needsRead(),fault);
            // The previous effect is still unresolved. Only an independent action can be proposed.
            boolean locked=Set.of("result","typed","submit","lost","wrong","otherWindow","unknown",
                    "sent","reused","unrelated","noref","ack").contains(fault);
            assertEquals(!locked,feedback.mayMoveOn(),fault);
            assertEquals(!locked,feedback.permits("window_input_action"),fault);
        }
    }

    // Live readback shape: the selected document initially had only a horizontal
    // percentage. Unrelated children advertised vertical ranges. Its height changed
    // while loading, so neither those zeros nor an assumed top are a baseline.
    private List<LoopStore.Call> lateVerticalAxis() {
        var path=tracked("TRACKED","FOREGROUND");
        ((ObjectNode)path.get(1).arguments()).put("action","scroll").put("text","down").put("steps",3);
        facts(path,1).put("action","scroll").put("effectClass","LOCAL_UI")
                .put("reason","CUA_ACCEPTED_NEEDS_OBSERVATION");
        for (int i:List.of(0,2)) {
            var view=facts(path,i).put("focus","MATCHED").put("truncated",false).put("offset",0)
                    .put("webSafety","HTTPS");
            var doc=(ObjectNode)view.at("/refs/0");
            doc.put("k","document").put("n","Article").put("f",true).putArray("p").add("scroll");
            if (i==0) {
                doc.putObject("scroll").put("horizontalPercent",0);
                var bar=(ObjectNode)view.at("/refs/1");
                bar.put("k","button").putArray("p").add("scroll");
                bar.putObject("scroll").put("verticalPercent",0);
                ((com.fasterxml.jackson.databind.node.ArrayNode)view.path("refs")).addObject()
                        .put("r","u5").put("k","button").put("n","Extra").putArray("p").add("scroll");
                ((ObjectNode)view.at("/refs/2")).putObject("scroll").put("verticalPercent",0);
            } else {
                doc.putObject("scroll").put("verticalPercent",24.469820554649267);
                ((ObjectNode)view.path("reactionTo")).put("scrollRef","u3").put("verticalFrom",5.0);
            }
        }
        return path;
    }

    @Test void realDispatchBaselineCanWitnessAnAxisMissingAtObservationButNotGoalCompletion() {
        var path=lateVerticalAxis();
        assertEquals("DISPATCH_AND_READBACK",checkReaction(path,"EXPECTED",false).scrollProof());
        assertEquals("SENT_UNVERIFIED",facts(path,1).path("status").textValue());
        assertFalse(facts(path,1).path("goalVerified").asBoolean());
        var args=(ObjectNode)path.get(1).arguments();
        args.put("text","up");
        ((ObjectNode)facts(path,2).path("reactionTo")).put("verticalFrom",58.5);
        checkReaction(path,"EXPECTED",false);
    }

    @Test void absentStaleOrContradictoryDispatchEvidenceNeverSuppliesTheMissingAxis() {
        for (String flaw : List.of("unchecked","backwards","unchanged","wrongRef","background","duplicate",
                "focus","initialFocus","secret","truncated","untracked","mismatch","unrelated","text",
                "wrongAxis","coordinate","priorSpecified","name","webSafety","sameSnapshot","control")) {
            var path=lateVerticalAxis();
            var initial=facts(path,0);
            var out=facts(path,2);
            var selected=(ObjectNode)out.at("/refs/0");
            var proof=(ObjectNode)out.path("reactionTo");
            switch (flaw) {
                case "unchecked" -> proof.remove(List.of("verticalFrom","scrollRef"));
                case "backwards" -> proof.put("verticalFrom",99);
                case "unchanged" -> proof.set("verticalFrom",selected.at("/scroll/verticalPercent"));
                case "wrongRef" -> proof.put("scrollRef","u4");
                case "background" -> proof.put("relation","BACKGROUND");
                case "duplicate" -> ((ObjectNode)out.at("/refs/1")).put("f",true);
                case "focus" -> selected.remove("f");
                case "initialFocus" -> ((ObjectNode)initial.at("/refs/0")).remove("f");
                case "secret" -> selected.put("n","[đã ẩn]");
                case "truncated" -> out.put("truncated",true);
                case "untracked" -> facts(path,1).put("targetState","UNAVAILABLE");
                case "mismatch" -> proof.put("snapshotId","uia_0000000000000024");
                case "unrelated" -> ((ObjectNode)path.get(1).arguments()).put("ref","u2");
                case "text" -> proof.put("verticalFrom","0");
                case "wrongAxis" -> ((ObjectNode)path.get(1).arguments()).put("text","right");
                case "coordinate" -> ((ObjectNode)path.get(1).arguments()).put("x",35).put("y",15);
                case "priorSpecified" -> ((ObjectNode)initial.at("/refs/0/scroll")).put("verticalPercent",65);
                case "name" -> selected.put("n","Other article");
                case "webSafety" -> out.put("webSafety","HTTP");
                case "sameSnapshot" -> out.set("snapshotId",initial.get("snapshotId"));
                case "control" -> ((ObjectNode)initial.at("/refs/0")).put("k","button");
                default -> fail(flaw);
            }
            var observed=checkReaction(path,"UNKNOWN",true);
            assertNotEquals("DISPATCH_AND_READBACK",observed.scrollProof(),flaw);
        }
    }

    @Test void unrelatedStepUsesANewPermitWhileTheOldClickCannotBeReplayed() throws Exception {
        for (String branch:List.of("new","repeat","stale","password","review","unrequested")) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action","window_vision_read"));
            var permits=new InputPermitRegistry();
            h.coordinator.permitRegistry(permits);
            var modes=mock(ExecutionModeRegistry.class);
            when(modes.get(h.owner)).thenReturn("DRIVE");
            h.coordinator.executionModeRegistry(modes);
            var path=relabelledButton();
            var fresh=facts(path,2);
            var control=(ObjectNode)fresh.at("/refs/1");
            var next=probeNext(path,"repeat".equals(branch)?"u3":"u4","click");
            switch(branch) {
                case "stale" -> next.put("binding_id",facts(path,0).path("bindingId").asText())
                        .put("snapshot_id",facts(path,0).path("snapshotId").asText());
                case "password" -> {
                    control.put("k","edit").put("password",true).putArray("p").add("value");
                    next.put("action","type").put("text","draft").put("effect_class","SUBMIT_OR_WRITE");
                }
                case "review" -> control.put("consequence","FINANCIAL");
                case "unrequested" -> control.put("k","link").put("n","Pay now").put("consequence","FINANCIAL");
            }
            h.calls.addAll(path);
            assertTrue(NativeFeedback.latest(h.calls).mayMoveOn(),branch);
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
                List<NativeMessage> packet=inv.getArgument(0);
                assertTrue(packet.getLast().content().contains("\"mayMoveOn\":true"),branch);
                assertTrue(packet.getLast().content().contains("\"requiresObservation\":true"),branch);
                var action=h.tc("other","window_input_action",next);
                assertNull(action.validationError(),branch);
                return new NativeReply(null,List.of(action),new AiProvider.Usage(9,5),"tool_calls");
            });
            h.coordinator.process(h.runId);
            if ("new".equals(branch) || "review".equals(branch)) {
                // A REVIEW proposal may reach the approval queue but never obtains routine authorization.
                boolean routine="new".equals(branch);
                assertEquals(1,h.toolViews.size(),()->h.calls.getLast().result()+" "+h.runRef.get().state());
                var bound=h.toolViews.values().iterator().next().arguments();
                assertTrue(permits.isActiveFor(bound.path("permit_id").textValue(),h.owner,h.device,
                        h.runId,"other",h.device+":uia",0L));
                assertFalse(bound.has("retry_of"));
                assertEquals(routine?"ROUTINE":"REVIEW",bound.path("input_policy").textValue());
                assertEquals(routine,permits.routineFor(h.owner,h.device,bound));
                assertEquals(fresh.path("snapshotId"),bound.path("snapshot_id"));
                assertEquals("u4",bound.path("ref").textValue());
            } else {
                assertTrue(h.toolViews.isEmpty(),branch);
                if ("repeat".equals(branch)) assertTrue(NativeNavigationCycle.blocked(h.calls.getLast()));
                if ("unrequested".equals(branch))
                    assertEquals(ExplicitEffect.NOT_REQUESTED,h.calls.getLast().result().path("code").asText());
            }
            assertFalse(CoordinatorProjection.fromRun(h.runRef.get(),null,h.calls,"DRIVE").goalVerified(),branch);
        }
    }

    @Test void aChangedLabelOrPositionIsNotPermissionForAnEquivalentClick() {
        for (String fault:List.of("row","focus","name","newOfSameKind","point","different","link","search")) {
            var p=relabelledButton();
            var current=facts(p,2);
            current.put("truncated",true); // a single partial but proven read is enough to change methods
            ((ObjectNode)current.at("/refs/0")).put("f",false);
            var second=(ObjectNode)current.at("/refs/1");
            var next=probeNext(p,"u4","click");
            switch(fault) {
                case "row" -> {
                    ((ObjectNode)current.at("/refs/0")).put("k","link");
                    next.put("ref","u3");
                }
                case "focus" -> second.put("f",true);
                case "name" -> second.put("n","  "+facts(p,0).at("/refs/0/n").asText()+"  ");
                case "newOfSameKind" -> second.put("k","button");
                case "point" -> next.put("x",40).put("y",22);
                case "link" -> next.put("link_kind","PUBLIC_READING").put("effect_class","SUBMIT_OR_WRITE");
                case "search" -> {
                    second.put("k","edit").put("n","Find").put("f",true);
                    next.put("action","type_and_submit").put("effect_class","SUBMIT_OR_WRITE").put("text","sky");
                }
            }
            assertTrue(checkReaction(p,"UNKNOWN",true).mayMoveOn(),fault);
            verdict(fault,!Set.of("different","link","search").contains(fault),p,next);
            for(var chord:List.of("alt+enter","shift+space","ctrl+return","vk_0x0d"))
                verdict(chord,true,p,probeNext(p,"u4","hotkey").put("text",chord));
        }
    }

    @Test void blockedRunCountsDeliveriesButNotRejectedOrCancelledInput() {
        var p=new ArrayList<>(relabelledButton());
        for(int i=0;i<3;i++)p.add(blockedMethod(p.size(),"uia_snapshot",json.createObjectNode().put("app","Reader")));
        for(String code:List.of("STALE_TARGET","NOT_EXECUTED","INVALID_ARGUMENTS")) {
            var rejected=json.createObjectNode().put("code",code).put("effectOccurred",false)
                    .put("status","NOT_EXECUTED".equals(code)?"cancelled":"failed");
            p.add(new LoopStore.Call("other"+p.size(),p.size(),"window_input_action",json.createObjectNode(),
                    "fp","t","FINAL",UUID.randomUUID(),rejected));
            assertEquals(3,NativeNavigationCycle.ignoredWarnings(p),code);
        }
        var delivery=p.get(1);
        p.add(new LoopStore.Call("actual",p.size(),delivery.code(),delivery.arguments(),"fp","t","FINAL",
                UUID.randomUUID(),delivery.result()));
        assertEquals(0,NativeNavigationCycle.ignoredWarnings(p));
        p.add(blockedMethod(p.size(),"uia_snapshot",json.createObjectNode().put("app","Reader")));
        p.add(anotherReading(p.get(2),p.size()));
        assertEquals(1,NativeNavigationCycle.ignoredWarnings(p));
        var unseen=anotherReading(p.get(2),p.size());
        ((ObjectNode)unseen.result().path("data")).put("offset",40);
        p.add(unseen);
        assertEquals(0,NativeNavigationCycle.ignoredWarnings(p));
    }

    @Test void genericRefusalsDoNotAuthorizeRepeatingAnEquivalentShortcutOrMovingOffWindow() {
        for (String relation:List.of("FOREGROUND","BACKGROUND","DIFFERENT","absent")) {
            var p=pointRefusal();
            var action=(ObjectNode)p.get(1).arguments();
            action.put("action","hotkey").put("text","ctrl+shift+t");
            facts(p,1).put("action","hotkey").put("reason","CONTROL_NOT_FOCUSED");
            var read=facts(p,2);
            if ("absent".equals(relation)) {
                read.remove("reactionTo");
                read.remove("texts");
            } else ((ObjectNode)read.path("reactionTo")).put("relation",relation);
            var f=checkReaction(p,"UNKNOWN",true);
            assertEquals("FOREGROUND".equals(relation),f.mayMoveOn(),relation);
            if (f.mayMoveOn()) {
                verdict("modifier order",true,p,probeNext(p,"u4","hotkey").put("text","shift+ctrl+t"));
                verdict("other chord",false,p,probeNext(p,"u4","hotkey").put("text","esc"));
            }
        }
    }

    private List<LoopStore.Call> occludedLink() {
        var path=pointRefusal();
        var step=path.get(1);
        ((ObjectNode)step.arguments()).put("link_kind","PUBLIC_READING");
        ((ObjectNode)step.result()).put("code","UIA_REF_OCCLUDED").put("status","not_sent").put("retryable",false);
        facts(path,1).put("effectClass","LOCAL_UI").put("reason","UIA_REF_OCCLUDED");
        return path;
    }

    @Test void coveredLinkCostsNoAttemptAndCanScrollAfterTheWindowIsReadAgain() {
        var p=occludedLink();
        assertTrue(NativeFeedback.occluded(p.get(1)));
        assertFalse(OwnerWebLaunch.deliveredStep(p.get(1)));
        assertFalse(NativeNavigationCycle.blocked(p.get(1)));
        assertEquals(0,NativeNavigationCycle.ignoredWarnings(p));
        assertFalse(checkReaction(p.subList(0,2),"UNKNOWN",true).mayMoveOn());
        var feedback=checkReaction(p,"UNKNOWN",true);
        assertTrue(feedback.mayMoveOn());
        assertFalse(RoutineRecovery.ready(feedback));
        assertEquals(0,RoutineRecovery.attempts(p,feedback));
        verdict("scroll",false,p,probeNext(p,"u4","scroll").put("text","down").put("steps",1));
        verdict("other",false,p,probeNext(p,"u4","click").put("link_kind","PUBLIC_READING"));
        verdict("no blind repeat",true,p,probeNext(p,"u3","click").put("link_kind","PUBLIC_READING"));
        assertFalse(NativeGoal.reached("text:Document settled during the refused click",p,1,2));
    }

    @Test void optionalNullPixelsRemainAnElementAfterTheRefusalAndFreshRead() {
        for (int mask=1; mask<16; mask++) {
            var p=occludedLink();
            var args=(ObjectNode)p.get(1).arguments();
            var keys=List.of("x","y","x2","y2");
            for (int i=0; i<keys.size(); i++) if ((mask & (1<<i))!=0) args.putNull(keys.get(i));
            assertTrue(NativeFeedback.occluded(p.get(1)),"mask "+mask);
            assertFalse(checkReaction(p.subList(0,2),"UNKNOWN",true).mayMoveOn());
            var feedback=checkReaction(p,"UNKNOWN",true);
            assertTrue(feedback.mayMoveOn());
            assertEquals(0,RoutineRecovery.attempts(p,feedback));
            verdict("scroll",false,p,probeNext(p,"u4","scroll").put("text","down").put("steps",1));
            verdict("repeat",true,p,probeNext(p,"u3","click").put("link_kind","PUBLIC_READING"));
        }
    }

    @Test void nonNullPixelsEvenPartialOrMalformedCannotProduceAnElementRefusal() {
        for (String key:List.of("x","y","x2","y2")) for (String kind:List.of("number","string","boolean")) {
            var p=occludedLink();
            var args=(ObjectNode)p.get(1).arguments();
            args.putNull("x").putNull("y").putNull("x2").putNull("y2");
            switch (kind) {
                case "number" -> args.put(key,0);
                case "string" -> args.put(key,"null");
                case "boolean" -> args.put(key,false);
                default -> fail(kind);
            }
            assertFalse(NativeFeedback.occluded(p.get(1)),key+" "+kind);
            var feedback=NativeFeedback.latest(p);
            assertFalse(feedback!=null && feedback.mayMoveOn(),key+" "+kind);
        }
    }

    @Test void unrelatedOrUncertainReceiptsCannotClaimNoDispatchBySayingCovered() {
        for (String flaw:List.of("wrongBinding","wrongRef","point","private","sent","effect","verified","submitted",
                "targetState","stopped","noRelation","background","anotherWindow","reused")) {
            var p=occludedLink();
            var out=facts(p,1);
            var read=facts(p,2);
            switch (flaw) {
                case "wrongBinding" -> out.put("bindingId","win_1234123412341234");
                case "wrongRef" -> out.put("ref","u9");
                case "point" -> ((ObjectNode)p.get(1).arguments()).put("x",20).put("y",10);
                case "private" -> out.put("status","PRIVATE");
                case "sent" -> out.put("status","SENT_UNVERIFIED").put("effectOccurred","unknown");
                case "effect" -> out.put("effectOccurred","unknown");
                case "verified" -> out.put("verification","UIA_STATE_CHANGED");
                case "submitted" -> out.put("typedStatus","COMPLETE").put("submitStatus","SENT");
                case "targetState" -> out.put("targetState","TRACKED");
                case "stopped" -> ((ObjectNode)p.get(1).result()).put("stop",true);
                case "noRelation" -> read.remove("reactionTo");
                case "background" -> ((ObjectNode)read.path("reactionTo")).put("relation","BACKGROUND");
                case "anotherWindow" -> ((ObjectNode)read.path("reactionTo")).put("snapshotId","uia_9999999999999999");
                case "reused" -> read.put("snapshotId",out.path("snapshotId").textValue());
                default -> fail(flaw);
            }
            var feedback=NativeFeedback.latest(p);
            assertFalse(feedback!=null && feedback.mayMoveOn(),flaw);
            if (List.of("private","sent","effect","verified","submitted","targetState").contains(flaw))
                assertFalse(dev.jarvis.shared.protocol.ToolCatalog.validOutput("window_input_action",out),flaw);
        }
    }

    private List<LoopStore.Call> withheldQuery() {
        var path=pageEntryReaction("click");
        var args=(ObjectNode)path.get(1).arguments();
        args.put("action","type_and_submit").put("text","new query").put("effect_class","LOCAL_UI");
        var result=(ObjectNode)path.get(1).result();
        result.put("status","unknown").put("code","UNKNOWN");
        var out=facts(path,1);
        out.remove("targetState");
        out.put("action","type_and_submit").put("effectClass","LOCAL_UI").put("status","UNKNOWN")
                .put("effectOccurred","unknown").put("verification","NONE").put("reason","ENTRY_VALUE_MISMATCH")
                .put("typedStatus","COMPLETE").put("submitStatus","NOT_SENT").put("transition","UNKNOWN")
                .put("entryDifference","MISSING_SUFFIX");
        assertTrue(EntryCorrection.mark(facts(path,0),args.deepCopy().put("input_policy","ROUTINE")
                .put("execution_mode","DRIVE"),result));
        ((ObjectNode)facts(path,2).at("/refs/0")).put("repairOf",args.path("snapshot_id").asText()).put("repairSpent",false);
        return path;
    }

    private ObjectNode correctedQuery(List<LoopStore.Call> path) {
        var fresh=facts(path,2);
        return ((ObjectNode)path.get(1).arguments()).deepCopy().put("binding_id",fresh.path("bindingId").asText())
                .put("snapshot_id",fresh.path("snapshotId").asText()).put("ref",fresh.at("/refs/0/r").asText());
    }

    @Test void withholdingEnterOnlyPermitsASeparateCorrectionOnTheProvenFreshField() {
        var path=withheldQuery();
        var next=correctedQuery(path);
        var prior=path.get(1);
        assertTrue(EntryCorrection.withheld(prior));
        assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("uia_snapshot",facts(path,2)));
        assertFalse(NativeFeedback.latest(path.subList(0,2)).permits("window_input_action"));
        assertTrue(checkReaction(path,"UNKNOWN",true).mayMoveOn());
        assertEquals(RoutineRecovery.NORMAL,RoutineRecovery.decision(path,next));
        assertEquals(RoutineRecovery.NORMAL,RoutineRecovery.decision(path,next.deepCopy().put("action","hotkey").put("text","ctrl+a")));
        for (var bad:List.of(next.deepCopy().put("ref","u88"),next.deepCopy().put("action","type"),
                next.deepCopy().put("action","hotkey").put("text","Enter"),next.deepCopy().put("x",1),
                next.deepCopy().put("action","hotkey").put("text","ctrl+enter"),next.deepCopy().put("consequence","FINANCIAL"),
                next.deepCopy().put("effect_class","SUBMIT_OR_WRITE"),next.deepCopy().put("snapshot_id","uia_3333333333333333")))
            assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(path,bad),bad::toString);
        assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(path,prior.arguments()));
    }

    @Test void noSecondWriteAfterSpentCorrectionOrAChangedOrUnprovenField() {
        for (var fault:List.of("spent","identity","differentWindow","host","app","surface","expired","focus","missing","count")) {
            var path=withheldQuery();
            var next=correctedQuery(path);
            var view=facts(path,2);
            var ref=(ObjectNode)view.at("/refs/0");
            switch(fault) {
                case "spent" -> ref.put("repairSpent",true);
                case "identity" -> ref.put("repairOf","uia_cccccccccccccccc");
                case "differentWindow" -> ((ObjectNode)view.path("reactionTo")).put("relation","DIFFERENT");
                case "host" -> view.put("pageHostHash","c".repeat(64));
                case "app" -> view.put("app","wrong");
                case "surface" -> ref.put("k","button");
                case "expired" -> view.put("snapshotId",facts(path,0).path("snapshotId").asText());
                case "focus" -> view.put("focus","OTHER_PROCESS");
                case "missing" -> ref.remove("repairOf");
                case "count" -> ((ObjectNode)path.get(1).result()).put("entryCorrectionsLeft",0);
            }
            assertEquals(RoutineRecovery.BLOCK,RoutineRecovery.decision(path,next),fault);
        }
    }

    @Test void uncertainEnterOrRiskyEffectNeverOpensCorrection() {
        var path=withheldQuery();
        var action=path.get(1);
        var permitted=((ObjectNode)action.arguments()).deepCopy().put("input_policy","ROUTINE").put("execution_mode","DRIVE");
        for (var bad:List.of(permitted.deepCopy().put("input_policy","REVIEW"),permitted.deepCopy().put("consequence","EXTERNAL_DISCLOSURE"),
                permitted.deepCopy().put("execution_mode","GUIDE"),permitted.deepCopy().put("ref","u99"),
                permitted.deepCopy().put("y",0),permitted.deepCopy().put("chain_from","FIRST")))
            assertFalse(EntryCorrection.mark(facts(path,0),bad,action.result().deepCopy()));
        for (var name:List.of("DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","DANGEROUS_SYSTEM")) {
            var prior=facts(path,0).deepCopy();
            ((ObjectNode)prior.at("/refs/0")).put("consequence",name);
            assertFalse(EntryCorrection.mark(prior,permitted,action.result().deepCopy()));
        }
        for(var value:List.of("UNKNOWN","SENT")) {
            var envelope=(ObjectNode)action.result().deepCopy();
            ((ObjectNode)envelope.get("data")).put("submitStatus",value);
            assertFalse(EntryCorrection.mark(facts(path,0),permitted,envelope));
        }
    }

    @Test void hoverMustRevealTheRequestedControlInAnImmediateBoundRead() {
        var path=imageScrollWithTransientChild();
        var input=path.get(2);
        var args=(ObjectNode)input.arguments();
        args.put("action","hover").put("text","slider:Time");
        args.remove("steps");
        var receipt=facts(path,2).put("action","hover").put("effectOccurred","unknown")
                .put("verification","UNVERIFIED").put("reason","HOVER_VIRTUAL_STILL_HIDDEN");
        assertEquals(0,LoopCoordinator.settleMillis(input));
        checkReaction(path,"NO_CHANGE",false);
        var follow=args.deepCopy().put("effect_class","LOCAL_UI");
        assertTrue(RevealReadback.afterVirtualMiss(NativeFeedback.latest(path),follow));
        assertFalse(RevealReadback.afterVirtualMiss(NativeFeedback.latest(path),follow.deepCopy().put("text","button:Open")));
        assertFalse(RevealReadback.afterVirtualMiss(NativeFeedback.latest(path),follow.deepCopy().put("action","click")));
        receipt.put("reason","HOVER_WINDOWS_REVEALED");
        checkReaction(path,"NO_CHANGE",false);
        var slider=facts(path,3).putArray("sliders").addObject().put("name","Volume")
                .put("min",0.0).put("max",100.0).put("value",15.0);
        checkReaction(path,"NO_CHANGE",false);
        slider.put("name","Time");
        checkReaction(path,"EXPECTED",false);
        assertFalse(NativeGoal.reached("range:Time=15",path,2,3));
        ((ObjectNode)facts(path,3).path("reactionTo")).put("relation","BACKGROUND");
        assertFalse(RevealReadback.confirmed(input,facts(path,3)));
        assertTrue(NativeFeedback.latest(path).needsRead());
    }

    @Test void hoverRefusalCanObserveButPrivateOrUnknownInputCannotBeReclassified() {
        var path=tracked("TRACKED","FOREGROUND");
        var step=path.get(1);
        ((ObjectNode)step.arguments()).put("action","hover").put("text","button:Resume");
        var ack=(ObjectNode)step.result();
        ack.put("effectOccurred",false).put("status","failed").put("retryable",true);
        var data=facts(path,1).put("status","STALE_TARGET").put("action","hover").put("effectOccurred","false")
                .put("reason","HOVER_FOREGROUND_OR_POINT_CHANGED").put("verification","NONE");
        data.remove("targetState");
        assertTrue(RevealReadback.observeMiss(step,ack));
        data.put("status","PRIVATE");
        assertFalse(RevealReadback.observeMiss(step,ack));
        data.put("status","UNKNOWN").put("effectOccurred","unknown");
        assertFalse(RevealReadback.observeMiss(step,ack));
        data.put("status","STALE_TARGET").put("effectOccurred","false").put("ref","u55");
        assertFalse(RevealReadback.observeMiss(step,ack));
    }

    @Test void sliderClickProjectsOnlyAnExactNamedTrackIntoTheSignedArguments() {
        var path=adjustmentPath(1,29.8);
        var before=path.subList(0,1);
        var tree=facts(path,0);
        var args=((ObjectNode)path.get(1).arguments()).deepCopy()
                .put("action","click").put("text","").put("ref","u25").put("effect_class","LOCAL_UI");
        args.remove(List.of("x","y","link_kind"));
        var numeric=(ObjectNode)tree.at("/sliders/0");
        numeric.put("ref","u25").put("orientation","horizontal");
        tree.withArray("refs").addObject().put("k","slider").put("n","Position").put("r","u25").putArray("p").add("range");
        for (String bad:List.of("range:1=901","seconds:2=30","vertical:u25=20","clock=31","")) {
            var invalid=args.deepCopy();
            assertNotNull(NativeAdjustment.bindTrack(before,invalid,bad));
            assertFalse(invalid.has("range_target"));
        }
        assertNotNull(NativeAdjustment.bindTrack(before,args,null));
        assertNull(NativeAdjustment.bindTrack(before,args,"seconds:1=30"));
        assertEquals("seconds:1=30",args.path("range_target").textValue());
        assertNull(NativeAdjustment.rejection(before,args,"seconds:1=30"));
        assertNull(dev.jarvis.shared.protocol.ToolCatalog.windowInputError(args));
        assertNotNull(NativeToolSchema.validationError("window_input_action",args));
        assertNotNull(dev.jarvis.shared.protocol.ToolCatalog.windowInputError(args.deepCopy().put("x",0).put("y",0)));
        assertNotNull(dev.jarvis.shared.protocol.ToolCatalog.windowInputError(args.deepCopy().put("action","double_click")));
        numeric.put("adPlaying",true);
        assertEquals("$.adjust_to:ad_playing_do_not_seek",NativeAdjustment.rejection(before,args,"seconds:1=30"));
        assertNotNull(NativeAdjustment.bindTrack(before,args.deepCopy(),"seconds:1=30"));
    }

    @Test void aNoEffectKeyIsSuppressedOnFreshIdsButNotAfterChangingFocusOrMeasuredState() {
        var path=adjustmentPath(14,14);
        var first=facts(path,0);
        var last=facts(path,2);
        for (var view:List.of(first,last)) {
            view.putArray("refs").addObject().put("k","document").put("r","u1").put("n","Page").put("f",true);
            view.withArray("refs").addObject().put("k","slider").put("r","u2").put("n","Position");
            ((ObjectNode)view.at("/sliders/0")).put("ref","u2").put("orientation","horizontal");
        }
        var args=(ObjectNode)path.get(1).arguments();
        args.put("action","hotkey").put("text","right").put("ref","u1");
        args.remove(List.of("x","y","link_kind"));
        assertNull(NativeAdjustment.bindTrack(path.subList(0,1),args,"seconds:1=19"));
        assertEquals("seconds:1=19",args.path("range_target").textValue());
        var evidence=facts(path,1).put("action","hotkey").put("ref","u1");
        evidence.putObject("rangeReadback").put("state","NO_EFFECT").put("before",14).put("after",14);
        var receipt=(ObjectNode)path.get(1).result();
        NativeAdjustment.keyEvidence(receipt);
        assertEquals("NO_EFFECT",receipt.path("keyEffect").textValue());
        assertTrue(receipt.path("nextStep").asText().contains("focus"));
        var result=adjust(path,"seconds:1=19");
        assertEquals("NO_EFFECT",result.path("keyEffect").textValue());
        var repeat=args.deepCopy().put("binding_id",last.path("bindingId").asText())
                .put("snapshot_id",last.path("snapshotId").asText()).put("text","vk_0x27");
        repeat.remove("range_target");
        assertTrue(NativeAdjustment.repeatedKey(path,repeat));
        assertFalse(NativeAdjustment.repeatedKey(path,repeat.deepCopy().put("text","left")));
        ((ObjectNode)last.at("/refs/0")).put("n","Player");
        assertFalse(NativeAdjustment.repeatedKey(path,repeat));
        ((ObjectNode)last.at("/refs/0")).put("n","Page");
        ((ObjectNode)last.at("/sliders/0")).put("value",17);
        assertFalse(NativeAdjustment.repeatedKey(path,repeat));
        last.remove("sliders");
        assertFalse(NativeAdjustment.repeatedKey(path,repeat));
    }

    @Test void hiddenMeasurementDoesNotBecomeNoChangeFromAnIdenticalCachedValue() {
        var path=adjustmentPath(14,14);
        var args=(ObjectNode)path.get(1).arguments();
        args.put("action","hotkey").put("text","right");
        var action=facts(path,1).put("action","hotkey");
        action.putObject("rangeReadback").put("state","UNKNOWN");
        var pending=(ObjectNode)path.get(1).result();
        NativeAdjustment.keyEvidence(pending);
        var result=adjust(path,"seconds:1=19");
        assertEquals("UNKNOWN",result.path("keyEffect").textValue());
        assertFalse(result.has("measurement"));
        assertEquals("UNKNOWN",NativeFeedback.latest(path).transition().name());
        assertFalse(NativeAdjustment.repeatedKey(path,args));
        action.remove("rangeReadback");
        pending.remove("keyEffect");
        NativeAdjustment.keyEvidence(pending);
        assertFalse(pending.has("keyEffect"));
    }

    @Test void fineTuningUsesSecondsNotVolumeOrWheelAndRefusesBeyondThirtySeconds() {
        var path=adjustmentPath(14,14);
        var prior=path.subList(0,1);
        var args=((ObjectNode)path.get(1).arguments()).deepCopy().put("action","hotkey").put("text","right");
        assertNull(NativeAdjustment.rejection(prior,args,"seconds:1=44"));
        assertEquals("$.adjust_to:click_track_for_long_seek",
                NativeAdjustment.rejection(prior,args,"seconds:1=44.001"));
        assertNull(NativeAdjustment.rejection(prior,args,"range:1=72"));
        facts(path,0).putArray("texts").add("02:10 / 25:00");
        assertEquals("$.adjust_to:click_track_for_long_seek",NativeAdjustment.rejection(prior,args,"clock=20"));
        assertNull(NativeAdjustment.rejection(prior,args,"clock=100"));
        assertNull(NativeAdjustment.rejection(prior,args.put("action","click").put("text",""),"seconds:1=150"));
    }

    @Test void declaredScrollKeyRequiresTheSameMeasuredAxisAndNeverReplaysWithoutProgress() {
        for (String mode:List.of("unchanged","moved","gone","axis","focus")) {
            var path=tracked("TRACKED","FOREGROUND");
            for(int step:List.of(0,2)) {
                var ref=(ObjectNode)facts(path,step).at("/refs/0");
                ref.put("f",true).put("k","document").put("n","Page");
                if(step==0 || !"gone".equals(mode)) ref.putObject("scroll")
                        .put(step==2 && "axis".equals(mode)?"horizontalPercent":"verticalPercent",
                            step==2 && "moved".equals(mode)?14:10);
            }
            ((ObjectNode)path.get(1).arguments()).put("action","hotkey").put("text","pagedown");
            facts(path,1).put("action","hotkey");
            if ("focus".equals(mode)) ((ObjectNode)facts(path,2).at("/refs/0")).put("f",false);
            var read=adjust(path,"vertical:u1=80");
            var last=facts(path,2);
            var again=path.get(1).arguments().deepCopy();
            ((ObjectNode)again).put("binding_id",last.path("bindingId").asText())
                    .put("snapshot_id",last.path("snapshotId").asText());
            boolean unknown=List.of("gone","axis").contains(mode);
            assertEquals(unknown?"UNKNOWN":"moved".equals(mode)?"CHANGED":"NO_EFFECT",
                    read.path("keyEffect").asText(),mode);
            assertEquals("unchanged".equals(mode),NativeAdjustment.repeatedKey(path,again),mode);
            if (unknown) assertEquals("UNKNOWN",NativeFeedback.latest(path).transition().name());
            if ("unchanged".equals(mode)) assertTrue(read.path("nextStep").asText().contains("image"));
        }
    }

    @Test void unchangedMeasuredDocumentBlocksAnUndeclaredSingleKeyButNotCopyOrAChangedState() {
        for(String sample:List.of("still","copy","newState","hidden","edit","noGoal")) {
            var path=adjustmentPath(14,14);
            for(var view:List.of(facts(path,0),facts(path,2))) {
                view.put("focus","MATCHED").putArray("refs").addObject()
                        .put("k","edit".equals(sample)?"edit":"document").put("r","u1").put("f",true).put("n","Page");
                view.withArray("refs").addObject().put("k","slider").put("r","u2").put("n","Position");
                ((ObjectNode)view.at("/sliders/0")).put("ref","u2").put("orientation","horizontal");
                range(view,"Sound",100,100).put("ref","u3").put("orientation","vertical");
            }
            var first=facts(path,0);
            var last=facts(path,2);
            for(var field:List.of("title","app","surfaceRole","status","pageHostHash","texts","truncated","offset","nextOffset","foreground","consequence"))
                if (first.has(field)) last.set(field,first.path(field).deepCopy()); else last.remove(field);
            if ("newState".equals(sample)) ((ObjectNode)last.at("/sliders/1")).put("value",80);
            if ("hidden".equals(sample)) last.remove("sliders");
            var args=(ObjectNode)path.get(1).arguments();
            args.put("action","hotkey").put("text","copy".equals(sample)?"ctrl+c":"l").put("ref","u1");
            facts(path,1).put("action","hotkey");
            var result=(ObjectNode)path.get(2).result();
            NativeAdjustment.readback(path.subList(0,2),path.get(2),result,
                    "noGoal".equals(sample)?"Read the page":"Pause at 00:30");
            var again=args.deepCopy().put("binding_id",last.path("bindingId").asText())
                    .put("snapshot_id",last.path("snapshotId").asText());
            assertEquals("still".equals(sample),"NO_EFFECT".equals(result.path("keyEffect").asText()),sample);
            assertEquals("still".equals(sample),NativeAdjustment.repeatedKey(path,again),sample);
            assertFalse(NativeAdjustment.repeatedKey(path,again.put("text","x")));
        }
    }

    private static void clockAt(LoopCoordinator loop,long millis) {
        org.springframework.test.util.ReflectionTestUtils.setField(loop,"recoveryClock",
                java.time.Clock.fixed(java.time.Instant.ofEpochMilli(millis),java.time.ZoneOffset.UTC));
    }

    private static void runWhenDue(FakeLoopHarness h,LoopCoordinator loop) throws Exception {
        var event=NativeRecovery.latest(h.runRef.get());
        if (event!=null && event.due()>0)clockAt(loop,event.due());
        loop.process(h.runId);
    }

    private static LoopCoordinator restart(FakeLoopHarness h) {
        return new LoopCoordinator(h.store,h.chats,h.consents,h.requests,h.history,
                h.provider,h.usage,h.settings,h.json,h.tm,true);
    }

    private static JsonNode recoveryOf(List<NativeMessage> messages) throws Exception {
        String facts=messages.getLast().content();
        return AgentProtocol.mapper().readTree(facts.substring(facts.indexOf('{'))).required("recovery");
    }

    private static NativeReply answerOnly() {
        return new NativeReply("Chưa có đủ bằng chứng.",List.of(),new AiProvider.Usage(8,3),"stop");
    }

    @Test void providerFailuresRequeueWithOnlyAStructuralExplanationAndRateBackoff() throws Exception {
        for (var failure:List.of(new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","CALLS_TYPE"),
                new AiProvider.Failure("PROVIDER_RESPONSE_TRUNCATED","STREAM_EOF"),
                new AiProvider.Failure("PROVIDER_RATE_LIMIT"),new AiProvider.Failure("PROVIDER_TIMEOUT"),
                new AiProvider.Failure("PROVIDER_OVERLOADED"),new AiProvider.Failure("PROVIDER_UNAVAILABLE"))) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            clockAt(h.coordinator,12000L);
            when(h.provider.requestNative(anyList(),anySet())).thenThrow(failure).thenAnswer(i->{
                var fact=recoveryOf(i.getArgument(0));
                assertEquals("failed",fact.path("status").asText());
                assertTrue(fact.path("retryable").asBoolean());
                assertFalse(fact.path("effectOccurred").asBoolean(true));
                assertFalse(fact.path("nextStep").asText().isBlank());
                assertEquals(failure.diagnostic()!=null && failure.diagnostic().equals("CALLS_TYPE")
                        ? "CALLS_TYPE":failure.code(),fact.path("code").asText());
                return answerOnly();
            });
            h.coordinator.process(h.runId);
            assertEquals("QUEUED",h.runRef.get().state());
            var event=NativeRecovery.latest(h.runRef.get());
            assertEquals(1,event.total());
            if(!failure.code().startsWith("PROVIDER_RESPONSE")) {
                assertEquals(14000,event.due());
                clockAt(h.coordinator,13999);h.coordinator.process(h.runId);
                verify(h.provider,times(1)).requestNative(anyList(),anySet());
            }
            runWhenDue(h,restart(h));
            verify(h.provider,times(2)).requestNative(anyList(),anySet());
            assertTrue(h.toolViews.isEmpty() && h.calls.isEmpty());
        }
    }

    @Test void invalidMixedResponseHasNoExecutableSubsetAndSensitivityWins() throws Exception {
        for(boolean secret:List.of(false,true)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
            var read=h.tc("look","uia_snapshot",json.createObjectNode().put("app","Editor"));
            var press=h.tc("act","window_input_action",json.createObjectNode().put("action","type")
                    .put("text",secret?"api_key=sk-1234567890abcdefghijklmnop":"synthetic"));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,
                    List.of(read,press),null,"tool_calls")).thenAnswer(i->{
                var info=recoveryOf(i.getArgument(0));
                assertEquals("ONE_ACTION_ONLY",info.path("code").asText());
                assertTrue(info.path("nextStep").asText().contains("One action only"));
                assertTrue(info.path("available").isArray());
                return answerOnly();
            });
            h.coordinator.process(h.runId);
            assertEquals(secret?"FAILED":"QUEUED",h.runRef.get().state());
            h.coordinator.process(h.runId);
            verify(h.provider,times(secret?1:2)).requestNative(anyList(),anySet());
            assertTrue(h.calls.isEmpty()&&h.toolViews.isEmpty());
            assertFalse(h.messages.toString().contains("synthetic"));
        }
    }

    @Test void rejectedArgumentsBlockOnlyThatPathAndNewArgumentsCanBeSubmitted()throws Exception{
        var h=new FakeLoopHarness(Set.of("uia_snapshot"));
        var malformed=json.createObjectNode().put("app",42);
        var correct=json.createObjectNode().put("app","SyntheticSurface");
        when(h.provider.requestNative(anyList(),anySet()))
           .thenReturn(new NativeReply(null,List.of(h.tc("a","uia_snapshot",malformed)),null,"tool_calls"))
           .thenAnswer(i->{
               var info=recoveryOf(i.getArgument(0));
               assertEquals("INVALID_ARGUMENTS",info.path("code").asText());
               assertEquals("app",info.path("field").asText());
               return new NativeReply(null,List.of(h.tc("b","uia_snapshot",malformed)),null,"tool_calls");
           }).thenAnswer(i->{
               var info=recoveryOf(i.getArgument(0));
               assertEquals("LOOP_BLOCKED",info.path("code").asText());
               assertEquals("INVALID_ARGUMENTS",info.path("cause").asText());
               assertEquals("app",info.path("field").asText());
               return new NativeReply(null,List.of(h.tc("c","uia_snapshot",correct)),null,"tool_calls");
           });
        h.coordinator.process(h.runId);h.coordinator.process(h.runId);
        assertEquals("QUEUED",h.runRef.get().state());
        assertTrue(h.toolViews.isEmpty());
        restart(h).process(h.runId);
        assertEquals(1,h.toolViews.size());
        assertEquals("c",h.calls.getLast().id());
    }

    @Test void failedAndUnverifiedReadsRequeueWithoutRetryingSiblings() throws Exception {
        for (var state:List.of(ToolState.FAILED,ToolState.UNCERTAIN,ToolState.SUCCEEDED)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            var read=h.tc("read","uia_snapshot",json.createObjectNode().put("app","Editor"));
            var rest=h.tc("next","uia_snapshot",json.createObjectNode().put("app","Other"));
            when(h.provider.requestNative(anyList(),anySet()))
               .thenReturn(new NativeReply(null,List.of(read,rest),null,"tool_calls")).thenAnswer(i->{
                 var fact=recoveryOf(i.getArgument(0));
                 assertEquals("failed",fact.path("status").asText());
                 assertFalse(fact.path("effectOccurred").asBoolean(true));
                 assertTrue(fact.path("retryable").asBoolean());
                 assertFalse(fact.path("nextStep").asText().isBlank());
                 return answerOnly();
               });
            h.coordinator.process(h.runId);
            if(state==ToolState.SUCCEEDED)h.completeActiveTool(json.createObjectNode().put("status","OK"));
            else setActive(h,state);
            h.coordinator.reconcile();
            assertEquals("QUEUED",h.runRef.get().state());
            assertEquals("NOT_EXECUTED",h.calls.getLast().result().path("code").asText());
            assertNull(h.calls.getLast().request());
            assertFalse(h.calls.getFirst().result().has("data"));
            h.coordinator.process(h.runId);
            verify(h.provider,times(2)).requestNative(anyList(),anySet());
            assertEquals(1,h.toolViews.size());
        }
    }

    private static void setActive(FakeLoopHarness h,ToolState status) {
        var active=h.calls.stream().filter(c->c.request()!=null && !"FINAL".equals(c.state())).findFirst().orElseThrow();
        var p=h.toolViews.get(active.request());
        var now=OffsetDateTime.now();
        h.toolViews.put(p.id(),new ToolHistory.View(p.id(),p.deviceId(),p.deviceName(),p.toolCode(),p.arguments(),
                p.riskLevel(),status,"EXECUTION_TIMEOUT",p.createdAt(),now,null,new ToolHistory.Execution(now,now,now,null),true,null));
    }

    @Test void reconcileDbFailureWaitsThenReadsTheSameRequestEvenAcrossRestart() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot"));
        var read=h.tc("r","uia_snapshot",json.createObjectNode().put("app","SyntheticSurface"));
        when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(read),null,"tool_calls"));
        h.coordinator.process(h.runId);
        var id=h.calls.getFirst().request();
        setActive(h,ToolState.FAILED);
        doThrow(new org.springframework.dao.TransientDataAccessResourceException("do-not-log"))
                .doReturn(h.toolViews.get(id)).when(h.history).get(h.owner,id);
        clockAt(h.coordinator,10_000);
        h.coordinator.reconcile();
        assertEquals("EXECUTING",h.runRef.get().state());
        var wait=NativeRecovery.latest(h.runRef.get());
        assertEquals(12000,wait.due());
        assertEquals(NativeRecovery.Step.DB,wait.step());
        assertFalse(wait.marker().contains("do-not-log"));
        var next=restart(h);
        clockAt(next,11999);next.reconcile();verify(h.history,times(1)).get(h.owner,id);
        clockAt(next,12000);next.reconcile();
        assertEquals("QUEUED",h.runRef.get().state());
        assertEquals(id,h.calls.getFirst().request());
        assertEquals(1,h.toolViews.size());
        verify(h.provider,times(1)).requestNative(anyList(),anySet());
    }

    @Test void closedTerminalGateAcceptsOnlyMustStopAndEachReasonClosesTheRun() {
        var gates=new HashSet<String>();
        for(var method:LoopCoordinator.class.getDeclaredMethods()) {
            if(!Set.of("abort","stopBatch","terminal","fail").contains(method.getName()))continue;
            gates.add(method.getName());
            assertTrue(Arrays.asList(method.getParameterTypes()).contains(MustStop.class),method.toGenericString());
        }
        assertEquals(Set.of("abort","stopBatch","terminal","fail"),gates);
        for(var reason:MustStop.values()) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            boolean done=reason==MustStop.COMPLETED;
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(h.coordinator,
                    "terminal",h.runRef.get(),done?"COMPLETED":"FAILED",reason);
            assertTrue(h.runRef.get().terminal(),reason.name());
            assertEquals(done?null:reason.name(),reason.code());
            assertTrue(h.runRef.get().repairs().isEmpty()&&h.toolViews.isEmpty());
        }
    }

    @Test void providerStopConditionsNeverBecomeRepairOrNewInput()throws Exception {
        for(String code:List.of("PROVIDER_QUOTA","PROVIDER_AUTH","PROVIDER_CONFIG_INVALID",
                "PROVIDER_CONTENT_FILTER","SENSITIVE_CONTENT","CLOUD_TOKEN_BUDGET","CLOUD_MODEL_BLOCKED_IN_CANDIDATE",
                "CLOUD_CONSENT_REVOKED","NATIVE_INTERRUPTED","STREAM_CANCELLED","CONTEXT_LIMIT","NATIVE_CONTEXT_LIMIT")) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
            when(h.provider.requestNative(anyList(),anySet())).thenThrow(new AiProvider.Failure(code));
            h.coordinator.process(h.runId);
            assertEquals("FAILED",h.runRef.get().state(),code);
            assertTrue(h.toolViews.isEmpty() && NativeRecovery.latest(h.runRef.get())==null,code);
            restart(h).process(h.runId);
            verify(h.provider,times(1)).requestNative(anyList(),anySet());
        }
    }

    @Test void defaultForEveryRecoveryRouteIsNonterminalEvenForNewErrors() {
        for(var site:NativeRecovery.Site.values()) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            for(var step:NativeRecovery.Step.values()) {
                if (step==NativeRecovery.Step.REPORT) continue;
                var first=NativeRecovery.decide(h.runRef.get(),List.of(),site,"ANOTHER_FAILURE",step,
                        "uia_snapshot",null,"$.password_would_be_private:type",1L);
                assertFalse(first.report(),site+"/"+step);
                if (site!=NativeRecovery.Site.DUPLICATE)assertFalse(first.blocked(),site+"/"+step);
                assertEquals("",first.field());
                assertEquals(first,NativeRecovery.Event.read(first.marker()));
            }
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(h.coordinator,"recover",
                    h.runRef.get(),null,site,"ANOTHER_FAILURE",NativeRecovery.Step.CHANGE);
            assertEquals("QUEUED",h.runRef.get().state(),site.name());
            assertEquals(1,NativeRecovery.latest(h.runRef.get()).total());
            assertTrue(h.toolViews.isEmpty());
        }
    }

    @Test void onlyOneRetryForEmptyAndTwoForOtherInvalidResponsesThenOneNoToolReport()throws Exception {
        for(String code:List.of("EMPTY_REPLY","TOO_MANY_CALLS","CALLS_FINISH_MISMATCH","CALLS_TYPE","CALL_INDEX")) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
            int limit=code.equals("EMPTY_REPLY")?2:3;
            when(h.provider.requestNative(anyList(),anySet())).thenAnswer(i->{
                List<NativeMessage> packet=i.getArgument(0);
                int turn=h.runRef.get().requests();
                assertEquals(turn>limit,packet.getLast().reportOnly(),code);
                if(turn<=limit)throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID",code);
                assertTrue(recoveryOf(packet).path("available").isEmpty());
                return answerOnly();
            });
            for (int i=1;i<=limit;i++) {
                restart(h).process(h.runId);
                var e=NativeRecovery.latest(h.runRef.get());
                assertEquals(i,e.total(),code);
                assertEquals(i==limit,e.report(),code);
                assertEquals("QUEUED",h.runRef.get().state());
            }
            restart(h).process(h.runId);
            assertTrue(h.runRef.get().terminal());
            restart(h).process(h.runId);
            verify(h.provider,times(limit+1)).requestNative(anyList(),anySet());
            assertTrue(h.calls.isEmpty()&&h.toolViews.isEmpty());
        }
    }

    @Test void threeStrikesBlockOnlyTheMethodAndTwelveYieldOneReportEvenAcrossRestart() throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot","window_input_action"));
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(i->{
            int turn=h.runRef.get().requests();
            List<NativeMessage> packet=i.getArgument(0);
            if(turn==13) {
                assertTrue(packet.getLast().reportOnly());
                assertTrue(recoveryOf(packet).path("available").isEmpty());
                return new NativeReply(null,List.of(h.tc("dishonest","uia_snapshot",
                        json.createObjectNode().put("app","Desk"))),null,"tool_calls");
            }
            assertFalse(packet.getLast().reportOnly());
            if(turn>3)assertEquals("LOOP_BLOCKED",recoveryOf(packet).path("code").asText());
            return new NativeReply("paraphrase "+turn,List.of(
                    h.tc("look"+turn,"uia_snapshot",json.createObjectNode().put("app","Desk")),
                    h.tc("act"+turn,"window_input_action",json.createObjectNode().put("action","click"))),null,"tool_calls");
        });
        for (int turn=1;turn<=12;turn++) {
            restart(h).process(h.runId);
            var r=h.runRef.get();
            assertEquals("QUEUED",r.state());
            var last=NativeRecovery.latest(r);
            assertEquals(turn,last.total());
            assertEquals(turn,last.streak());
            assertEquals(turn>=3,last.blocked());
            assertEquals(turn==12,last.report());
        }
        restart(h).process(h.runId);
        assertEquals("FAILED",h.runRef.get().state());
        restart(h).process(h.runId);
        verify(h.provider,times(13)).requestNative(anyList(),anySet());
        assertEquals(12,NativeRecovery.history(h.runRef.get().repairs()).size());
        assertTrue(h.toolViews.isEmpty() && h.calls.isEmpty());
    }

    @Test void stopDuringBackoffAlwaysWinsAndNoFurtherRequestIsSent()throws Exception{
        var h=new FakeLoopHarness(Set.of("uia_snapshot"));
        when(h.provider.requestNative(anyList(),anySet())).thenThrow(new AiProvider.Failure("PROVIDER_RATE_LIMIT"));
        h.coordinator.process(h.runId);
        assertTrue(NativeRecovery.latest(h.runRef.get()).due()>0);
        h.store.stop(h.runId);
        var restored=restart(h);
        restored.process(h.runId);
        assertTrue(h.runRef.get().terminal());
        runWhenDue(h,restored);
        verify(h.provider,times(1)).requestNative(anyList(),anySet());
        assertTrue(h.toolViews.isEmpty());
    }

    @Test void localMinuteLimitAndProvider429BackOffTwoFourEightWithoutEarlyModelCalls() throws Exception {
        for(boolean local:List.of(true,false)) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            if(local) {
                when(h.usage.reserve(any(),anyString(),anyInt())).thenReturn("CLOUD_RATE_LIMIT","CLOUD_RATE_LIMIT","CLOUD_RATE_LIMIT",null);
                when(h.provider.requestNative(anyList(),anySet())).thenReturn(answerOnly());
            } else when(h.provider.requestNative(anyList(),anySet()))
                    .thenThrow(new AiProvider.Failure("PROVIDER_RATE_LIMIT"),new AiProvider.Failure("PROVIDER_RATE_LIMIT"),
                            new AiProvider.Failure("PROVIDER_RATE_LIMIT")).thenReturn(answerOnly());
            long now=10100;
            for(int i=0;i<3;i++) {
                var current=restart(h);
                clockAt(current,now);current.process(h.runId);
                var event=NativeRecovery.latest(h.runRef.get());
                now+=2000L<<i;
                assertEquals(now,event.due());
                assertFalse(event.report());
                clockAt(current,now-1);current.process(h.runId);
                verify(h.provider,times(local?0:i+1)).requestNative(anyList(),anySet());
            }
            runWhenDue(h,restart(h));
            verify(h.provider,times(local?1:4)).requestNative(anyList(),anySet());
            assertTrue(h.toolViews.isEmpty());
        }
    }

    @Test void failedPersistenceOfModelResponseDoesNotAskTheProviderAgain()throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot"));
        var one=new NativeReply(null,List.of(h.tc("single","uia_snapshot",
                json.createObjectNode().put("app","Desk"))),new AiProvider.Usage(6,2),"tool_calls");
        when(h.provider.requestNative(anyList(),anySet())).thenReturn(one);
        doThrow(new org.springframework.dao.TransientDataAccessResourceException("synthetic"))
                .doNothing().when(h.usage).record(eq(h.runId),any());
        clockAt(h.coordinator,8000);
        h.coordinator.process(h.runId);
        assertEquals("THINKING",h.runRef.get().state());
        assertEquals(10000,NativeRecovery.latest(h.runRef.get()).due());
        clockAt(h.coordinator,9999);h.coordinator.reconcile();
        assertTrue(h.toolViews.isEmpty());
        clockAt(h.coordinator,10000);h.coordinator.reconcile();
        assertEquals(1,h.toolViews.size());
        verify(h.usage,times(2)).record(eq(h.runId),any());
        verify(h.provider,times(1)).requestNative(anyList(),anySet());
    }

    @Test void failedReadMayBeRetriedButThirdFailureLocksOnlyTheSameObservation()throws Exception {
        var h=new FakeLoopHarness(Set.of("uia_snapshot"));
        var args=json.createObjectNode().put("app","Editor");
        when(h.provider.requestNative(anyList(),anySet())).thenAnswer(i->{
            int attempt=h.runRef.get().requests();
            return new NativeReply(null,List.of(h.tc("read"+attempt,"uia_snapshot",args.deepCopy())),null,"tool_calls");
        });
        for (int trial=1;trial<=3;trial++) {
            var current=restart(h);
            current.process(h.runId);
            assertEquals(trial,h.toolViews.size());
            setActive(h,ToolState.FAILED);
            current.reconcile();
            assertEquals(trial,NativeRecovery.latest(h.runRef.get()).streak());
            assertEquals(trial==3,NativeRecovery.locked(h.runRef.get(),h.calls,"uia_snapshot",args));
            assertFalse(NativeRecovery.locked(h.runRef.get(),h.calls,"uia_snapshot",args.deepCopy().put("offset",10)));
        }
        restart(h).process(h.runId);
        assertEquals(3,h.toolViews.size());
        assertEquals("QUEUED",h.runRef.get().state());
        assertEquals("LOOP_BLOCKED",NativeRecovery.latest(h.runRef.get()).wire());
    }

    @Test void freshReadOfTheSameProvenEffectDoesNotResetASecondStreak() {
        var path=submittedSearch();
        assertEquals(-1,NativeNavigationCycle.progressAfter(path,-1));
        path.add(anotherReading(path.getLast(),3));
        ((ObjectNode)facts(path,3).at("/refs/1")).put("k","link").put("n","Thư mục – MƯA SAO băng");
        checkReaction(path,"EXPECTED",false);
        assertEquals(3,NativeNavigationCycle.progressAfter(path,2));
        path.add(anotherReading(path.getLast(),4));
        assertEquals(-1,NativeNavigationCycle.progressAfter(path,3));
        assertEquals(3,NativeNavigationCycle.progressAfter(path,-1));
    }

    @Test void failedObservationCannotTurnAnExplicitDenialOrTargetChangeIntoARetry()throws Exception {
        for(String error:List.of("ACCESS_DENIED","DEVICE_CHANGED","PERMIT_REPLAYED","USER_INPUT_DETECTED")) {
            var h=new FakeLoopHarness(Set.of("uia_snapshot"));
            var read=h.tc("only","uia_snapshot",json.createObjectNode().put("app","Desk"));
            when(h.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(read),null,"tool_calls"));
            h.coordinator.process(h.runId);
            var p=h.toolViews.get(h.calls.getFirst().request());
            h.toolViews.put(p.id(),new ToolHistory.View(p.id(),p.deviceId(),p.deviceName(),p.toolCode(),p.arguments(),
                    p.riskLevel(),ToolState.FAILED,error,p.createdAt(),OffsetDateTime.now(),null,null,true,null));
            h.coordinator.reconcile();
            assertEquals("FAILED",h.runRef.get().state(),error);
            assertTrue(h.runRef.get().stop());
            assertTrue(NativeRecovery.history(h.runRef.get().repairs()).isEmpty());
            verify(h.provider,times(1)).requestNative(anyList(),anySet());
        }
    }

    @Test void recoverableSourceCodesHaveNoFirstFailureTerminalPath() {
        var groups=Map.of(
                NativeRecovery.Step.READ,List.of("MEDIA_TARGET_MISMATCH","STALE_SURFACE","STALE_SNAPSHOT","STALE_UIA_SNAPSHOT",
                        "NATIVE_OBSERVATION_REQUIRED","EXECUTION_FAILED","EXECUTION_UNKNOWN","RESULT_UNVERIFIED","RESULT_FILTERED"),
                NativeRecovery.Step.LINK,List.of(WebReadback.DOCUMENT_REQUIRED,WebReadback.READ_ONLY,"BROWSER_LINK_ACTION_REQUIRED"),
                NativeRecovery.Step.UIA,List.of("VISION_PAYLOAD_IO_FAILURE","VISION_PAYLOAD_EXPIRED","VISION_PAYLOAD_NOT_FOUND",
                        "VISION_PAYLOAD_NOT_READY","PAYLOAD_CHANNEL_UNAVAILABLE","INVALID_IMAGE","VISION_PROVIDER_FAILED"),
                NativeRecovery.Step.FORMAT,List.of("PROVIDER_RESPONSE_INVALID","PROVIDER_RESPONSE_TRUNCATED","EMPTY_REPLY",
                        "TOO_MANY_CALLS","CALLS_FINISH_MISMATCH","CALLS_TYPE","CALL_INDEX","NATIVE_CALL_ID","NATIVE_TOOL_NOT_ALLOWED"),
                NativeRecovery.Step.FINAL,List.of("SURFACE_POST_OBSERVATION_REQUIRED","NATIVE_CITATION_INVALID",
                        "NATIVE_REPLY_BRIEF_REQUIRED","BROWSER_SOURCE_UNVERIFIED","CLAIM_REWRITE"),
                NativeRecovery.Step.CHANGE,List.of("LOOP_BLOCKED","WINDOW_SCOPE_UNCHANGED","NATIVE_TOOL_UNAUTHORIZED","ANNOUNCEMENT_ONLY"),
                NativeRecovery.Step.SINGLE,List.of("ONE_ACTION_ONLY"),
                NativeRecovery.Step.ARGUMENT,List.of("INVALID_ARGUMENTS","NATIVE_ARGUMENTS_MISSING"),
                NativeRecovery.Step.DB,List.of("NATIVE_DB_UNAVAILABLE","NATIVE_RECONCILE_FAILED","NATIVE_PROCESSING_FAILED"),
                NativeRecovery.Step.LOCAL,List.of("INPUT_PERMIT_BIND_FAILED","VISION_PAYLOAD_BIND_FAILED","TARGET_BUSY"));
        groups.forEach((step,codes)->{
            for(String code:codes) {
                assertNull(MustStop.provider(code),code);
                assertNull(MustStop.receiptCode(code),code);
                assertNull(MustStop.web(code),code);
                var h=new FakeLoopHarness(Set.of("uia_snapshot"));
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(h.coordinator,"recover",
                        h.runRef.get(),null,NativeRecovery.Site.WORKER,code,step);
                assertEquals("QUEUED",h.runRef.get().state(),code);
                var marker=NativeRecovery.latest(h.runRef.get());
                assertEquals(code,marker.code());
                assertFalse(marker.report());
                assertEquals(1,marker.total());
                assertTrue(h.calls.isEmpty()&&h.toolViews.isEmpty(),code);
            }
        });
    }
}
