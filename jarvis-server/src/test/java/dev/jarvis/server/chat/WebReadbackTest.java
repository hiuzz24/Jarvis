package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.BrowserDestination;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WebReadbackTest {
    private static ObjectNode object() { return AgentProtocol.mapper().createObjectNode(); }
    private static ObjectNode page(String domain, char c) {
        String token=String.valueOf(c).repeat(16);
        ObjectNode doc=object().put("status","OK").put("app","browser").put("bindingId","win_"+token)
                .put("snapshotId","uia_"+token).put("pageHost",domain)
                .put("pageHostHash",BrowserDestination.hostDigest(domain)).put("webSafety","HTTPS");
        doc.putArray("refs").addObject().put("r","u1").put("k","edit").put("f",true);
        ObjectNode result=object().put("status","verified").put("code","AGENT_READBACK");
        result.set("data",doc);
        return result;
    }
    private static LoopStore.Call read(int ordinal,ObjectNode doc) {
        return new LoopStore.Call("read"+ordinal,ordinal,"uia_snapshot",object().put("app","browser"),
                "fp","device","FINAL",UUID.randomUUID(),doc);
    }
    private static LoopStore.Call submit(ObjectNode doc,String text) {
        String binding=doc.at("/data/bindingId").asText(),snapshot=doc.at("/data/snapshotId").asText();
        var args=object().put("binding_id",binding).put("snapshot_id",snapshot).put("action","type_and_submit")
                .put("text",text).put("ref","u1");
        var result=object().put("status","unknown").put("code","SENT_UNVERIFIED");
        result.putObject("data").put("bindingId",binding).put("snapshotId",snapshot)
                .put("action","type_and_submit").put("status","SENT_UNVERIFIED").put("ref","u1");
        return new LoopStore.Call("submit",1,"window_input_action",args,"fp2","device","FINAL",UUID.randomUUID(),result);
    }

    @Test void verifiedQueryMayReachBingButCannotAuthorizeAnotherWindowOrAnUnobservedDestination() {
        var old=page("www.raspberrypi.com",'1');
        old.put("checkedWebHost",old.at("/data/pageHostHash").asText());
        var prior=read(0,old);
        var action=submit(old,"small board peripherals");
        var arrival=page("www.bing.com",'2');
        var current=read(2,arrival);
        var calls=List.of(prior,action,current);
        assertEquals(OwnerWebLaunch.REDIRECT,WebReadback.observe("Tìm thông tin",calls,current,arrival));
        var proof=((ObjectNode)arrival.path("data")).putObject("reactionTo")
                .put("snapshotId",old.at("/data/snapshotId").asText()).put("relation","DIFFERENT");
        assertEquals(OwnerWebLaunch.REDIRECT,WebReadback.observe("Tìm thông tin",calls,current,arrival));
        proof.put("relation","FOREGROUND");
        assertEquals(OwnerWebLaunch.REDIRECT,WebReadback.observe("Không rời trang raspberrypi.com",calls,current,arrival));
        assertNull(WebReadback.observe("Chỉ dùng trang raspberrypi.com để trả lời",calls,current,arrival));
        assertEquals(BrowserDestination.hostDigest("www.bing.com"),OwnerWebLaunch.expectedHost(calls,arrival.path("data")));
        assertTrue(arrival.path("routeOnly").asBoolean());
        assertTrue(arrival.path("queryPage").asBoolean());
        var observed=(ObjectNode)arrival.path("data");
        var ref=(ObjectNode)observed.at("/refs/0");
        ref.put("k","link");
        var click=object().put("ref","u1").put("binding_id",observed.path("bindingId").asText())
                .put("snapshot_id",observed.path("snapshotId").asText()).put("link_kind","PUBLIC_READING").put("action","click");
        var step=new LoopStore.Call("click",3,"window_input_action",click,"more","device","PENDING",null,null);
        assertEquals("SEARCH_RESULT",OwnerWebLaunch.linkPolicy("Tìm thông tin",calls,step,observed));
        assertEquals("HOST_ONLY",OwnerWebLaunch.linkPolicy("Không rời trang này",calls,step,observed));
        arrival.remove("queryPage");
        assertEquals("PUBLIC_READING",OwnerWebLaunch.linkPolicy("Tìm thông tin",calls,step,observed));
        assertFalse(WebReadback.canAnswer("Chỉ dùng trang raspberrypi.com",calls));
        assertTrue(WebReadback.canAnswer("Chỉ dùng trang raspberrypi.com",List.of(prior)));
        assertNull(WebReadback.source("Chỉ dùng cửa sổ trình duyệt hiện tại"));
        assertFalse(WebReadback.locked("Chỉ dùng cửa sổ hiện tại"));
    }

    @Test void warningsAndRequestsForLoginStopBeforeControlsAreExposed() {
        for(String status:List.of("WARNING","ASK","BLOCK","ALTERNATIVE","LEAVE")) {
            ObjectNode arrival=page("example.org",'1');
            ((ObjectNode)arrival.path("data")).put("webSafety",status);
            assertNotNull(WebReadback.observe("Đọc tin",List.of(),read(0,arrival),arrival));
            assertFalse(arrival.has("checkedWebHost"));
        }
    }

    @Test void hardStayOnlyPermitsEnterOnTheExactFocusedInDocumentEditor() {
        var data=page("example.org",'a').path("data");
        String hard="Không rời trang example.org";
        ObjectNode args=object().put("action","type_and_submit").put("text","keyword").put("ref","u1");
        assertEquals(WebReadback.DOCUMENT_REQUIRED,WebReadback.gate(hard,args,data));
        assertNull(WebReadback.gate("Chỉ dùng trang example.org",args,data));
        var ref=(ObjectNode)data.at("/refs/0");
        ref.put("inDocument",true);
        assertNull(WebReadback.gate(hard,args,data));
        assertNotNull(WebReadback.gate(hard,args.deepCopy().put("ref","u2"),data));
        assertEquals("DOCUMENT",WebReadback.editorGuard(hard,args,data));
        ref.put("f",false);
        assertNull(WebReadback.gate(hard,args,data));
        assertEquals("FOCUS_DOCUMENT",WebReadback.editorGuard(hard,args,data));
        ref.put("noBounds",true);
        assertNotNull(WebReadback.gate(hard,args,data));
        ref.remove("noBounds");
        ref.remove("inDocument");
        assertEquals(WebReadback.DOCUMENT_REQUIRED,WebReadback.gate(hard,args,data));
        ref.put("inDocument",true);
        args.put("action","hotkey").put("text","Enter");
        assertNotNull(WebReadback.gate(hard,args,data));
        ref.put("f",true);
        assertNull(WebReadback.gate(hard,args,data));
        ((ObjectNode)data).put("webSafety","HTTP");
        assertEquals(WebReadback.READ_ONLY,WebReadback.gate(hard,args,data));
    }

    @Test void promptAndSchemaUseOnlyTheNewLinkAndApprovalRules() {
        var prompt=NativePrompt.SYSTEM;
        var schema=NativeToolSchema.function("browser_open_in").toString();
        assertTrue(prompt.length()<=26529);
        assertTrue(prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=26541);
        for(String stale:List.of("Stop on a domain change","When browserHostPinned=true",
                "Never guess the URL or use the link as direct-launch","credentials, purchases, publishing",
                "Only the Agent can verify a transition to an observed HTTPS host within the registered site"))
            assertFalse(prompt.contains(stale) || schema.contains(stale),stale);
        for(String unique:List.of("Public clicks, queries and redirects may change sites","UIA_LINK",
                "HTTP is read only","wait for final approval","Never enter passwords"))
            assertEquals(2,prompt.split(java.util.regex.Pattern.quote(unique),-1).length,unique);
        assertTrue(schema.contains("UIA_LINK"));
        var args=object().put("site_kind","UIA_LINK").put("browser","default").put("site_name","u2")
                .put("url","uia_1234567812345678");
        assertNull(NativeToolSchema.validationError("browser_open_in",args));
        assertNotNull(NativeToolSchema.validationError("browser_open_in",args.put("url","https://example.org/")));
    }

    @Test void aModelLinkRefIsResolvedOnlyFromTheCurrentRunAndOneVerifiedRead() {
        UUID owner=UUID.randomUUID(), device=UUID.randomUUID();
        var history=org.mockito.Mockito.mock(dev.jarvis.server.tools.ToolHistory.class);
        var doc=page("example.org",'b');
        var data=(ObjectNode)doc.path("data");
        ((ObjectNode)data.at("/refs/0")).put("k","link").put("linkAvailable",true);
        var observation=read(0,doc);
        var proposal=object().put("site_kind","UIA_LINK").put("site_name","u1").put("url",data.path("snapshotId").asText());
        var address="https://sample.com/Case?id=XY";
        org.mockito.Mockito.when(history.destination(owner,device,observation.request(),data,"u1")).thenReturn(address);
        assertEquals(address,WebReadback.resolveLink(owner,device,List.of(observation),proposal,history));
        assertNull(WebReadback.resolveLink(owner,device,List.of(),proposal,history));
        assertNull(WebReadback.resolveLink(owner,device,List.of(observation),proposal.deepCopy().put("url",address+"/"),history));
        assertNull(WebReadback.resolveLink(owner,device,List.of(observation),proposal.deepCopy().put("site_name","u7"),history));
        assertNull(WebReadback.resolveLink(owner,device,List.of(observation,read(1,page("example.org",'c'))),proposal,history));
        assertNull(WebReadback.resolveLink(owner,UUID.randomUUID(),List.of(observation),proposal,history));
    }

    @Test void explicitRequestsStillNeedFinalApprovalAndCannotGrantForbiddenActions() {
        var data=(ObjectNode)page("example.org",'c').path("data");
        var args=object().put("action","click").put("ref","u1").put("effect_class","LOCAL_UI")
                .put("binding_id",data.path("bindingId").asText()).put("snapshot_id",data.path("snapshotId").asText());
        var ref=(ObjectNode)data.at("/refs/0");
        ref.put("k","button").put("consequence","EXTERNAL_DISCLOSURE");
        for(String label:List.of("Send","Publish","Share","Grant access","Buy","Submit")) {
            ref.put("n",label);
            assertEquals(ExplicitEffect.NOT_REQUESTED,ExplicitEffect.refusal("Just read",data,args));
            assertEquals(ExplicitEffect.NOT_REQUESTED,ExplicitEffect.refusal("Do not "+label,data,args));
            assertEquals(ExplicitEffect.NOT_REQUESTED,ExplicitEffect.refusal("Draft only: "+label,data,args));
            assertNull(ExplicitEffect.refusal(label+" the draft",data,args));
            assertEquals(dev.jarvis.shared.protocol.WindowInputSafety.Tier.REVIEW,
                    dev.jarvis.shared.protocol.WindowInputSafety.classify(data,args));
        }
        ref.put("n","Send");
        assertNotNull(ExplicitEffect.refusal("Giữ bản nháp, đừng gửi",data,args));
        ref.put("n","Disable").put("consequence","DANGEROUS_SYSTEM");
        data.put("title","Firewall");
        assertEquals(ExplicitEffect.FORBIDDEN,ExplicitEffect.refusal("Disable protection",data,args));
        ref.put("n","OTP").put("k","edit");
        assertEquals(ExplicitEffect.FORBIDDEN,ExplicitEffect.refusal("Enter the code",data,args.put("action","type").put("text","123456")));
    }

    @Test void formSubmissionRequiresExplicitIntentAndFinalApproval() {
        var data=(ObjectNode)page("example.org",'a').path("data");
        var args=object().put("ref","u1").put("action","click").put("effect_class","LOCAL_UI")
                .put("binding_id",data.path("bindingId").asText()).put("snapshot_id",data.path("snapshotId").asText());
        data.put("title","Form submission");
        ((ObjectNode)data.at("/refs/0")).put("k","button").put("n","Submit");
        assertEquals(ExplicitEffect.NOT_REQUESTED,ExplicitEffect.refusal("Read the form",data,args));
        assertNull(ExplicitEffect.refusal("Submit the form",data,args));
        assertEquals(dev.jarvis.shared.protocol.WindowInputSafety.Tier.REVIEW,
                dev.jarvis.shared.protocol.WindowInputSafety.classify(data,args));
        assertEquals("this",WebReadback.source("Only use this page"));
        assertFalse(WebReadback.locked("Only use this page"));
        assertTrue(WebReadback.locked("Do not leave this page"));
    }

    @Test void slowSearchKeepsItsOriginalWindowWitnessThroughCancelledBatchSiblings() {
        var original=page("example.org",'1');
        original.put("checkedWebHost",original.at("/data/pageHostHash").asText());
        var prior=read(0,original);
        var action=submit(original,"technical reference");
        var miss=read(2,object().put("status","failed").put("code",OwnerWebLaunch.UNREADABLE));
        var tail=new LoopStore.Call("tail",3,"uia_snapshot",object().put("app","browser"),"t","device",
                "FINAL",null,object().put("status","cancelled").put("code","NOT_EXECUTED"));
        var calls=List.of(prior,action,miss,tail);
        var arrival=page("www.bing.com",'2');
        var current=read(4,arrival);
        var proof=((ObjectNode)arrival.path("data")).putObject("reactionTo")
                .put("snapshotId",original.at("/data/snapshotId").asText()).put("relation","DIFFERENT");
        assertEquals(OwnerWebLaunch.REDIRECT,WebReadback.observe("Tìm thông tin",calls,current,arrival));
        proof.put("relation","FOREGROUND");
        assertEquals(OwnerWebLaunch.REDIRECT,WebReadback.observe("Không rời trang example.org",calls,current,arrival));
        assertNull(WebReadback.observe("Tìm thông tin",calls,current,arrival));
        assertTrue(arrival.path("queryPage").asBoolean());
        assertEquals(1,WebReadback.addressWait(calls).failures());
    }

    @Test void onlyDeliveredInputOrLaunchReplenishesTheMissingAddressBudget() {
        var failed=object().put("status","failed").put("code",OwnerWebLaunch.UNREADABLE);
        var prior=page("example.org",'1');
        var success=read(1,prior);
        var history=new java.util.ArrayList<>(List.of(read(0,failed),success,read(2,failed)));
        history.add(read(3,object().put("status","cancelled").put("code",OwnerWebLaunch.UNREADABLE)));
        history.add(read(4,object().put("status","cancelled").put("code","NOT_EXECUTED")));
        var sent=submit(prior,"search");
        history.add(new LoopStore.Call("refused",5,sent.code(),sent.arguments(),"fp","device",
                "FINAL",UUID.randomUUID(),object().put("status","failed").put("effectOccurred",false)));
        assertEquals(2,WebReadback.addressWait(history).failures());
        assertEquals(history.get(2).request(),WebReadback.addressWait(history).lastUnreadable());
        assertEquals(4_000L,WebReadback.addressWait(history).minimumMillis());
        assertTrue(WebReadback.addressWait(history).pending());
        var conflict=page("example.org",'c');
        ((ObjectNode)conflict.path("data")).put("pageHost","example.net");
        assertEquals(OwnerWebLaunch.UNREADABLE,WebReadback.observe("Tìm",history,read(6,conflict),conflict));
        for (String code:List.of("window_input_action","browser_open_in","open_application")) {
            var p=new java.util.ArrayList<>(history);
            p.add(new LoopStore.Call("delivered",6,code,sent.arguments(),"fp","device","FINAL",
                    UUID.randomUUID(),sent.result()));
            assertEquals(0,WebReadback.addressWait(p).failures(),code);
            assertFalse(WebReadback.addressWait(p).pending(),code);
        }
    }

    @org.junit.jupiter.api.Test void onlyDataFreeTransientObservationsCanSpendTheNextBoundAddressDelay() {
        var value=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("status","UNAVAILABLE")
                .put("bindingId","").put("snapshotId","").put("app","").put("title","").put("truncated",false);
        value.putArray("refs"); value.putArray("candidates");
        for(String gap:java.util.List.of("DOCUMENT_PENDING","UIA_UNAVAILABLE_USE_VISION","UIA_BUSY","DEADLINE_EXCEEDED"))
            org.junit.jupiter.api.Assertions.assertTrue(DelayedLinkRead.busy(value.put("reason",gap)));
        for(String danger:java.util.List.of("ACCESS_DENIED","CANCELLED","PRIVATE","STALE","WINDOW_CHANGED","ELEVATED_WINDOW"))
            org.junit.jupiter.api.Assertions.assertFalse(DelayedLinkRead.busy(value.put("reason",danger)));
        value.put("reason","DOCUMENT_PENDING");
        for (String key:java.util.List.of("webSafety","pageHost","reactionTo","texts","sliders"))
            org.junit.jupiter.api.Assertions.assertFalse(DelayedLinkRead.busy(value.deepCopy().put(key,"unexpected")));
    }
}
