package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.BrowserLinkGuard.Evidence;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BrowserReadinessTest {
    private final WindowCandidate window = new WindowCandidate(714, 92, 21L, "viewer.exe", "",
            true, false, false, false, false);
    private final Map<String,String> args = new HashMap<>(Map.of("action","click","execution_mode","DRIVE",
            "binding_id","win_1234567812345678","snapshot_id","uia_1234567812345678","ref","u1",
            "effect_class","LOCAL_UI","permit_id","inp_"+"b".repeat(32),"link_policy","PUBLIC_READING",
            "link_kind","PUBLIC_READING","expected_host_hash", BrowserDestination.hostDigest("www.example.org")));
    private final Evidence old = new Evidence("www.example.org", true, "https://www.example.org/details/");
    private final Evidence ready = new Evidence("www.example.org", true, "");
    private final AtomicInteger sends = new AtomicInteger();
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicBoolean active = new AtomicBoolean(true);

    private ObjectNode sent() {
        return WindowsTools.JSON.objectNode().put("status","SENT_UNVERIFIED")
                .put("bindingId",args.get("binding_id")).put("snapshotId",args.get("snapshot_id"))
                .put("ref","u1").put("action","click").put("effectClass","LOCAL_UI")
                .put("effectOccurred","unknown").put("verification","UNVERIFIED");
    }

    private JsonNode run(BrowserLinkGuard.Reader reader) throws Exception {
        return run(old,reader);
    }

    private JsonNode run(Evidence source, BrowserLinkGuard.Reader reader) throws Exception {
        return BrowserLinkGuard.click(args, window,"2,7",active::get,(w,rid,on)->{
            assertSame(window,w);
            if (rid!=null) {
                assertEquals(0,sends.get());
                return source;
            }
            assertEquals(1,sends.get());
            reads.incrementAndGet();
            return reader.read(w,null,on);
        },()->{ assertEquals(1,sends.incrementAndGet()); return sent(); },time::get);
    }

    @Test void fivePendingReadsDuringNavigationAreNotFiveClicksOrProofOfSuccess() throws Exception {
        var result = run((w,ignored,on) -> {
            if(reads.get() <= 5) {
                time.addAndGet(490_000_000L);
                return Evidence.loading();
            }
            return ready;
        });
        assertEquals(6,reads.get());
        assertEquals(1,sends.get());
        assertEquals(sent(),result);
        assertTrue(ToolCatalog.validOutput("window_input_action",result));
    }

    private final java.util.concurrent.atomic.AtomicLong time = new java.util.concurrent.atomic.AtomicLong();
    private final WindowReaction prior = new WindowReaction(args.get("snapshot_id"),714,92,21L,true);

    private ObjectNode gap() {
        return WindowsTools.JSON.objectNode().put("status","OK").put("bindingId","win_abcd0123456789ab")
                .put("snapshotId","uia_0000000000000034");
    }

    private ObjectNode fresh() {
        return gap().put("bindingId","win_1111111111111111").put("snapshotId","uia_2222222222222222")
                .put("pageHost","www.example.org").put("webSafety","HTTPS")
                .put("pageHostHash",BrowserDestination.hostDigest("www.example.org"));
    }

    @Test void budgetCanOnlyBeExtendedOnceWhileTheDocumentIsExplicitlyMissing() throws Exception {
        DocumentReadback.Budget b=new DocumentReadback.Budget(time::get);
        time.set(2_500_000_000L);
        assertFalse(b.available());
        assertFalse(b.waitForDocument(active::get));
        assertFalse(b.available(),"a late gap cannot extend the read");

        time.set(0);
        b=new DocumentReadback.Budget(time::get);
        time.set(200_000_000L);
        assertTrue(b.waitForDocument(active::get));
        time.set(4_999_999_999L);
        assertTrue(b.waitForDocument(active::get));
        time.set(5_000_000_000L);
        assertFalse(b.waitForDocument(active::get));
        assertFalse(b.available());
    }

    @Test void permanentGapIsBoundedAndNeverBecomesASuccessOrASecondClick() throws Exception {
        JsonNode out=run((w,r,on)->{
            time.addAndGet(2_000_000_000L);
            return Evidence.loading();
        });
        assertEquals(3,reads.get());
        assertEquals(1,sends.get());
        assertEquals("UNKNOWN",out.path("status").textValue());
        assertEquals(BrowserLinkGuard.UNKNOWN,out.path("reason").textValue());
        assertFalse(out.has("linkTransition"));
    }

    @Test void blockedDestinationAfterNavigationDoesNotBecomeAHostOrImplicitPermission() throws Exception {
        var result=run((w,rid,on)->{
            time.addAndGet(1_100_000_000L);
            if(reads.get()<3)return Evidence.loading();
            return new Evidence("login.example.org",true,"",false,"",false,PublicNavigation.Verdict.ASK);
        });
        assertEquals(BrowserLinkGuard.CONFIRM,result.path("reason").textValue());
        assertFalse(result.has("linkTransition"));
        assertEquals(1,sends.get());
    }

    @Test void unmarkedSlowReadDoesNotGetTheLoadingInterval() throws Exception {
        var result=run((w,r,on)->{
            time.set(2_500_000_000L);
            return ready;
        });
        assertEquals(BrowserLinkGuard.UNKNOWN,result.path("reason").textValue());
        assertEquals(1,sends.get());
        assertEquals(1,reads.get());
    }

    @Test void noWaitOnMissingEvidenceAndNoRetryAfterRevocation() throws Exception {
        assertEquals(BrowserLinkGuard.UNKNOWN,run((w,r,on)->null).path("reason").textValue());
        assertEquals(1,reads.get());
        assertEquals(1,sends.get());
        reads.set(0);
        sends.set(0);
        ToolFailure fail=assertThrows(ToolFailure.class,()->run((w,r,on)->{
            active.set(false);
            return Evidence.loading();
        }));
        assertEquals(ToolProtocol.Error.CANCELLED,fail.code);
        assertEquals(1,reads.get());
        assertEquals(1,sends.get());
    }

    private DocumentReadback arm(String text,String policy,String submit) {
        var input=new HashMap<>(args);
        input.put("action","type_and_submit");
        input.put("text",text);
        input.put("input_policy",policy);
        return DocumentReadback.submitted(input,sent().put("action","type_and_submit")
                .put("typedStatus","COMPLETE").put("submitStatus",submit),prior,6);
    }

    @Test void onlyDeliveredAddressCanArmAPageRead() {
        String site="https://www.example.org/";
        var candidate=arm(site,"ROUTINE","SENT");
        assertNotNull(candidate);
        assertNotNull(arm("example.org","ROUTINE","SENT"));
        assertFalse(candidate.toString().contains("example.org"));
        for (var text: java.util.List.of("","a draft","find example.org","http://127.0.0.1/", "file:///local", "data:text/plain,hello"))
            assertNull(arm(text,"ROUTINE","SENT"));
        assertNull(arm(site,"REVIEW","SENT"));
        assertNull(arm(site,"ROUTINE","UNKNOWN"));
        assertNull(arm(site,"ROUTINE","NOT_SENT"));
        assertNull(DocumentReadback.submitted(args,sent(),prior,6));
        var entry = new HashMap<>(args);
        entry.put("action","type_and_submit");
        entry.put("text",site);
        entry.put("input_policy","ROUTINE");
        var receipt=sent().put("action","type_and_submit").put("typedStatus","COMPLETE").put("submitStatus","SENT");
        for (var invalid : java.util.List.of(receipt.deepCopy().put("status","UNKNOWN"),
                receipt.deepCopy().put("action","type"),receipt.deepCopy().put("typedStatus","PARTIAL"),
                receipt.deepCopy().put("bindingId","win_9999999999999999"),receipt.deepCopy().put("snapshotId","uia_9999999999999999")))
            assertNull(DocumentReadback.submitted(entry,invalid,prior,6));
        assertTrue(candidate.same(window,714,6));
        assertFalse(candidate.same(window,715,6));
        assertFalse(candidate.same(window,714,7));
        for(var stale: java.util.List.of(
                new WindowCandidate(714,91,21,"viewer.exe","",true,false,false,false,false),
                new WindowCandidate(714,92,22,"viewer.exe","",true,false,false,false,false),
                new WindowCandidate(715,92,21,"viewer.exe","",true,false,false,false,false),
                new WindowCandidate(714,92,21,"viewer.exe","",true,false,false,false,true),
                new WindowCandidate(714,92,21,"viewer.exe","",true,true,false,false,false),
                new WindowCandidate(714,92,21,"viewer.exe","Credential Manager",true,false,false,false,false)))
            assertFalse(candidate.same(stale,714,6));
    }

    @Test void afterSubmitFreshFullSnapshotOnlyNeverTransplantControlsOrTrustTheProbe() throws Exception {
        var candidate = arm("https://www.example.org/","ROUTINE","SENT");
        var first=gap().put("title","OLD");
        var second=fresh().put("title","NEW");
        var read=candidate.reobserve(window,first,active::get,()->true,
                (w,r,on)->reads.incrementAndGet()==1 ? Evidence.loading() : ready,
                ()->{sends.incrementAndGet(); return second;},x->true);
        assertSame(second,read);
        assertEquals(2,reads.get());
        assertEquals(1,sends.get());
        assertFalse(first.has("pageHostHash"));
        assertThrows(ToolFailure.class,()->candidate.reobserve(window,first,active::get,()->true,
                (w,r,on)->ready,()->second,x->false),"different HWND");
        assertThrows(ToolFailure.class,()->candidate.reobserve(window,first,active::get,()->true,
                (w,r,on)->ready,()->second.deepCopy().put("snapshotId",first.path("snapshotId").asText()),x->true));
    }

    @Test void afterSubmitNeverRereadPrivateWarningsMissingOrUnboundDocuments() throws Exception {
        var candidate=arm("https://www.example.org/","ROUTINE","SENT");
        for (var first : java.util.List.of(gap().put("status","PRIVATE"),gap().put("status","UAC_SECURE_DESKTOP"),
                gap().put("webSafety","WARNING"),gap().put("pageHost","www.example.org"),fresh())) {
            assertSame(first,candidate.reobserve(window,first,active::get,()->true,(w,r,on)->fail(),()->fail(),x->true));
        }
        var original=gap();
        for (var verdict : java.util.List.of(PublicNavigation.Verdict.WARNING, PublicNavigation.Verdict.ALTERNATIVE,
                PublicNavigation.Verdict.ASK,PublicNavigation.Verdict.BLOCK,PublicNavigation.Verdict.LEAVE)) {
            assertSame(original,candidate.reobserve(window,original,active::get,()->true,
                    (w,r,on)->new Evidence("www.example.org",true,"",false,"",false,verdict),()->fail(),x->true));
        }
        assertSame(original,candidate.reobserve(window,original,active::get,()->false,(w,r,on)->fail(),()->fail(),x->true));
        assertSame(original,candidate.reobserve(window,original,active::get,()->true,(w,r,on)->null,()->fail(),x->true));
        assertThrows(ToolFailure.class,()->candidate.reobserve(window,original,active::get,()->true,
                (w,r,on)->{ active.set(false);return ready; },()->fail(),x->true));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void missingWindowDoesNotEraseTheDocumentFailureCategory() throws Exception {
        var gone = new WindowCandidate(1,1,0,"x","x",true,false,false,false,false);
        var out = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                gone,"probe_document",null,null,null,null,()->true,20);
        assertEquals(3,out.exitCode());
        assertTrue(java.util.Set.of("PROBE_ROOT","PROBE_EXCEPTION").contains(out.stdout()),
                "Document refusal must be diagnosable without any content");
    }

    @Test void helperFailureNeverLogsAnAddressOrUntrustedText() {
        for (String marker : new String[]{"PROBE_INITIAL_BLANK", "PROBE_NOT_READ_ONLY", "PROBE_ROOT_CHANGED",
                "PROBE_INVALID_ADDRESS", "PROBE_ADDRESS_CHANGED", "PROBE_CREDENTIAL", "PROBE_DPI", "PROBE_NON_WEB",
                "PROBE_SURFACE_CHANGED", "PROBE_MISSING", "PROBE_EXCEPTION", "PROBE_ROOT", "PROBE_OFFSCREEN"}) {
            assertEquals(marker, BrowserLinkGuard.documentFault(3, marker));
            assertEquals("UNCLASSIFIED", BrowserLinkGuard.documentFault(0, marker));
            assertEquals("UNCLASSIFIED", BrowserLinkGuard.documentFault(3, marker+"\\npage data"));
        }
        for (String text : new String[]{null, "", "PROBE_arbitrary", "about:blank", "DOCUMENT_PENDING",
                "https://example.org/private?token=synthetic", "PRIVATE", "PROBE_ROOT\r\nFORGED"}) {
            assertEquals("UNCLASSIFIED", BrowserLinkGuard.documentFault(3, text));
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void addressCategoriesDoNotPromoteABlankOrUnsafeAddressToNavigation() throws Exception {
        // Compile the same inspector, without calling Run, looking at any desktop or opening an address.
        String declarations = WindowsUiaInspector.PowerShellUiaBackend.scriptParts("/uia-inspect.ps1")[0];
        String script = declarations + "\n\n" + """
                $method=[NexaUia3].GetMethod('DocumentIssue',[Reflection.BindingFlags]'Static,NonPublic')
                foreach($test in @('about:blank','about:blank#test','file:///synthetic','relative','https://u:p@example.org/','https://example.org/','http://example.org/')) {
                    $issue=$method.Invoke($null,[object[]]@($test,$null))
                    if ($null -eq $issue) { 'WEB' } else { $issue }
                }

                """;
        var shell = java.nio.file.Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        var builder = new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-Command","-");
        builder.environment().put("PSModulePath",shell.getParent().resolve("Modules").toString());
        var output = WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(
                builder.redirectError(ProcessBuilder.Redirect.DISCARD).start(),
                script.getBytes(java.nio.charset.StandardCharsets.UTF_8),()->true,20);
        assertEquals(0,output.exitCode());
        assertEquals(java.util.List.of("PROBE_INITIAL_BLANK","PROBE_NON_WEB","PROBE_NON_WEB",
                "PROBE_INVALID_ADDRESS","PROBE_CREDENTIAL","WEB","WEB"),output.stdout().lines().toList());
    }

    private Evidence document(String address, String href) {
        return BrowserLinkGuard.parseEvidence(WindowsTools.JSON.objectNode()
                .put("documentAddress",address).put("host",PublicNavigation.host(address)).put("target",href));
    }

    private static final String FIRST = "https://www.example.org/catalog/";
    private static final String NEXT = "https://www.example.org/references/";
    private static final String FINAL = "https://reference.net/document";

    @Test void anOutgoingDocumentIsNotProofThatASameHostLinkHasSettled() throws Exception {
        var result=run(document(FIRST,NEXT),(w,r,on)->{
            time.addAndGet(750_000_000L);
            return document(reads.get() < 3 ? FIRST : FINAL,"");
        });
        assertEquals(1,sends.get());
        assertEquals(3,reads.get());
        var proof=result.path("linkTransition");
        assertEquals("www.example.org",proof.path("from").asText());
        assertEquals("www.example.org",proof.path("to").asText());
        assertEquals("reference.net",proof.path("actual").asText());
        assertEquals("HTTPS",proof.path("checked").asText());
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,result));
        assertFalse(result.toString().contains("catalog"));
        assertFalse(result.toString().contains("references"));
    }

    @Test void sameHostDocumentChangeSettlesImmediatelyButDoesNotVerifyTheGoal() throws Exception {
        var result=run(document(FIRST,NEXT),(w,r,on)->document(NEXT,""));
        assertEquals(1,sends.get());
        assertEquals(1,reads.get());
        assertEquals(sent(),result);
    }

    @Test void changedQueryCountsButOnlyAFragmentOrDefaultPortDoesNot() throws Exception {
        var current=document(FIRST+"?p=1",FIRST+"?p=2");
        var result=run(current,(w,r,on)->{
            time.addAndGet(550_000_000L);
            return document(FIRST+(reads.get()==1 ? "?p=1#chapter" : "?p=2"),"");
        });
        assertEquals(2,reads.get());
        assertEquals(1,sends.get());
        assertEquals(sent(),result);
        for (String same : new String[] {FIRST,FIRST+"#second","https://WWW.example.ORG:443/catalog/#third"}) {
            reads.set(0);
            sends.set(0);
            assertEquals(sent(),run(document(FIRST,same),(w,r,on)->{
                time.addAndGet(550_000_000L);
                return document(FIRST,"");
            }));
            assertEquals(1,reads.get());
            assertEquals(1,sends.get());
        }
    }

    @Test void anOldDocumentAndALaterGapCannotExtendTheDeadlineOrRenewTheClick() throws Exception {
        var result=run(document(FIRST,NEXT),(w,r,on)->{
            time.addAndGet(reads.get()<3 ? 1_000_000_000L : 500_000_000L);
            if (reads.get()==1) return document(FIRST,"");
            if (reads.get()==2) return Evidence.loading();
            assertFalse(on.getAsBoolean(),"An in-flight reread must expire at the initial deadline");
            return document(FINAL,"");
        });
        assertEquals(3,reads.get());
        assertEquals(1,sends.get());
        assertEquals("UNKNOWN",result.path("status").asText());
        assertEquals(BrowserLinkGuard.UNKNOWN,result.path("reason").asText());
        assertFalse(result.has("linkTransition"));
    }

    @Test void unchangedSourceAtExpiryIsNotProofOfSuccess() throws Exception {
        var result=run(document(FIRST,NEXT),(w,r,on)->{
            time.addAndGet(1_250_000_000L);
            return document(FIRST,"");
        });
        assertEquals(2,reads.get());
        assertEquals(1,sends.get());
        assertEquals(BrowserLinkGuard.UNKNOWN,result.path("reason").asText());
        assertFalse(result.has("linkTransition"));
    }

    @Test void staleReadNeverBypassesSecurityOrPromotesMissingProof() throws Exception {
        var warning=BrowserLinkGuard.parseEvidence(WindowsTools.JSON.objectNode()
                .put("host","www.example.org").put("target","").put("documentAddress",FIRST)
                .put("surfaceText","Your connection is not private"));
        for (var unsafe: java.util.List.of(Map.entry(warning,"BROWSER_SECURITY_WARNING"),
                Map.entry(document("https://example.net/document",""),"BROWSER_ALTERNATIVE_REQUIRED"),
                Map.entry(document("https://reference.net/login",""),BrowserLinkGuard.CONFIRM),
                Map.entry(document("https://reference.net/checkout",""),BrowserLinkGuard.CONFIRM),
                Map.entry(ready,BrowserLinkGuard.UNKNOWN))) {
            reads.set(0);
            sends.set(0);
            var result=run(document(FIRST,NEXT),(w,r,on)->{
                time.addAndGet(600_000_000L);
                return reads.get()==1 ? document(FIRST,"") : unsafe.getKey();
            });
            assertEquals(2,reads.get());
            assertEquals(1,sends.get());
            assertEquals(unsafe.getValue(),result.path("reason").asText());
            assertFalse(result.has("linkTransition"));
        }
    }

    @Test void restrictedLinkNeverGetsThePublicWaitOrPermissionToChangeHost() throws Exception {
        args.put("link_policy","HOST_ONLY");
        var result=run(document(FIRST,NEXT),(w,r,on)->document(FINAL,""));
        assertEquals(1,reads.get());
        assertEquals(1,sends.get());
        assertEquals(BrowserLinkGuard.CHANGED,result.path("reason").asText());
        assertFalse(result.has("linkTransition"));
        reads.set(0);
        sends.set(0);
        assertEquals(sent(),run(document(FIRST,NEXT),(w,r,on)->{
            time.addAndGet(500_000_000L);
            return document(FIRST,"");
        }));
        assertEquals(1,reads.get());
        assertEquals(1,sends.get());
    }

    @Test void stopWhileWaitingForDepartureCancelsEvenIfTheNewHostAppears() {
        var failure=assertThrows(ToolFailure.class,()->run(document(FIRST,NEXT),(w,r,on)->{
            time.addAndGet(600_000_000L);
            if (reads.get()==1) return document(FIRST,"");
            active.set(false);
            assertFalse(on.getAsBoolean());
            return document(FINAL,"");
        }));
        assertEquals(ToolProtocol.Error.CANCELLED,failure.code);
        assertEquals(2,reads.get());
        assertEquals(1,sends.get());
    }

    private Evidence knownOrigin() {
        return new Evidence("www.example.org",true,"https://www.example.org/details/",false,"",false,
                dev.jarvis.shared.protocol.PublicNavigation.Verdict.HTTPS,
                BrowserLinkGuard.documentKey("https://www.example.org/first"));
    }
    @Test void onlyPositiveLoadingEvidenceCanRequestBoundReadbackAfterOneAuthorizedClick() throws Exception {
        args.put("input_policy","ROUTINE");
        var result=run(knownOrigin(),(w,r,on)->{time.set(5_000_000_000L);return Evidence.loading();});
        assertEquals(1,sends.get());
        assertEquals(1,reads.get());
        assertEquals("SENT_UNVERIFIED",result.path("status").asText());
        assertEquals("PUBLIC_LINK_LOADING",result.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",result));
        assertTrue(dev.jarvis.shared.protocol.PendingPublicLink.valid(result));
        assertTrue(dev.jarvis.shared.protocol.PendingPublicLink.valid(WindowReaction.receipt(result,"TRACKED")));
        for (String field:java.util.List.of("errorDetail","linkTransition","typedStatus","interruption","rawUrl"))
            assertFalse(ToolCatalog.validOutput("window_input_action",((ObjectNode)result.deepCopy()).put(field,"x")));
        for (String host:java.util.List.of("127.0.0.1","localhost","name:bad","https://www.example.org/details/","192.168.0.1")){
            ObjectNode altered=result.deepCopy();
            ((ObjectNode)altered.get("pendingLink")).put("to",host);
            assertFalse(ToolCatalog.validOutput("window_input_action",altered));
        }
        assertFalse(result.toString().contains("details"));
    }

    @Test void privatePageTimeoutOrOrdinaryMissingProbeIsNotLoadingEvidence() throws Exception {
        args.put("input_policy","ROUTINE");
        var result=run(knownOrigin(),(w,r,on)->{ time.addAndGet(9_000_000_000L);return null; });
        assertEquals(1,sends.get());
        assertFalse(result.has("pendingLink"));
        assertEquals("BROWSER_DOMAIN_UNVERIFIED",result.path("reason").asText());
    }

    @Test void outgoingOldDocumentDoesNotGetAnotherWaitWindow() throws Exception {
        args.put("input_policy","ROUTINE");
        var result=run(knownOrigin(),(w,r,on)->{
            if (reads.get()==1) return knownOrigin();
            time.addAndGet(4_000_000_000L);
            return Evidence.loading();
        });
        assertEquals(1,sends.get());
        assertFalse(result.has("pendingLink"));
        assertEquals("UNKNOWN",result.path("status").asText());
    }

    @Test void noDelayedReadAfterAnUnconfirmedOrWrongPayloadClick() throws Exception {
        args.put("input_policy","ROUTINE");
        for (String state:java.util.List.of("UNKNOWN","CANCELLED","SENT_UNVERIFIED")) {
            var result=BrowserLinkGuard.click(args,window,"ref",active::get,(w,r,on)->{
                if(r!=null) return knownOrigin();
                time.addAndGet(6_000_000_000L);
                return Evidence.loading();
            },()->sent().put("ref","u2").put("status",state),time::get);
            assertFalse(result.has("pendingLink"));
        }
    }

    @Test void pendingReadIsBoundToTaskWindowProcessStartPhysicalEpochAndThreeAttempts() {
        var task=java.util.UUID.randomUUID();
        var key="ww_"+"7".repeat(32);
        var binding=new DocumentReadback(prior,11);
        String request=key+"."+prior.snapshot();
        var pending=PendingDocumentRead.bind(task,binding,knownOrigin().documentKey(),key);
        assertNotNull(pending);
        assertNull(PendingDocumentRead.bind(null,binding,knownOrigin().documentKey(),key));
        assertNull(PendingDocumentRead.bind(task,binding,null,key));
        assertFalse(pending.claim(java.util.UUID.randomUUID(),request,window,714,11));
        assertFalse(pending.claim(task,request+"a",window,714,11));
        assertFalse(pending.claim(task,request,window,715,11));
        assertFalse(pending.claim(task,request,window,714,12));
        assertFalse(pending.claim(task,request,new WindowCandidate(714,92,22L,"viewer.exe","",
                true,false,false,false,false),714,11));
        assertFalse(pending.claim(task,request,new WindowCandidate(714,93,21L,"viewer.exe","",
                true,false,false,false,false),714,11));
        for (int i=0;i<3;i++) assertTrue(pending.claim(task,request,window,714,11));
        assertFalse(pending.claim(task,request,window,714,11));
    }

    @Test void outgoingAddressAndMissingMetadataNeverReleaseContentAndWarningsWin() {
        String key=knownOrigin().documentKey();
        var same=new DocumentSafety.Page("www.example.org",dev.jarvis.shared.protocol.PublicNavigation.Verdict.HTTPS,Map.of(),key);
        var changed=new DocumentSafety.Page("www.example.org",dev.jarvis.shared.protocol.PublicNavigation.Verdict.HTTPS,Map.of(),
                BrowserLinkGuard.documentKey("https://www.example.org/details/"));
        var warning=new DocumentSafety.Page(null,dev.jarvis.shared.protocol.PublicNavigation.Verdict.WARNING,Map.of(),null);
        for (var page:java.util.Arrays.asList(same,changed,warning,null)) {
            var view=new WindowsUiaInspector.SnapshotResult(WindowsUiaInspector.SnapshotState.OK,java.util.List.of(),
                    false,"",null,null,java.util.List.of(),page);
            assertEquals(page==same || page==null,PendingDocumentRead.awaiting(key,view));
        }
    }

    @Test void sixDocumentGapsThenALateEmptyHostlessOrFailedReadAllDeferExactlyOneClick() throws Exception {
        args.put("input_policy","ROUTINE");
        for (String finalRead:java.util.List.of("late","empty","noHost","noKey","broken","timeout")) {
            reads.set(0); sends.set(0); time.set(0);
            var result=run(knownOrigin(),(w,r,on)->{
                if (reads.get()<=6) {
                    time.addAndGet(600_000_000L);
                    return Evidence.loading();
                }
                return switch(finalRead) {
                    case "late" -> { time.set(5_010_000_000L); yield document(FINAL,""); }
                    case "empty" -> null;
                    case "noHost" -> new Evidence("",true,"");
                    case "noKey" -> ready;
                    case "timeout" -> throw new ToolFailure(ToolProtocol.Error.DEADLINE_EXCEEDED);
                    default -> throw new java.io.IOException("not for logging");
                };
            });
            assertEquals(7,reads.get(),finalRead);
            assertEquals(1,sends.get(),finalRead);
            assertTrue(dev.jarvis.shared.protocol.PendingPublicLink.valid(result),finalRead+result);
            assertTrue(ToolCatalog.validOutput("window_input_action",result));
            assertFalse(result.has("linkTransition"));
            assertFalse(result.toString().contains("reference.net"));
        }
    }

    @Test void gapAndDeadlineNeverOverrideAWarningPrivateControlUnsafeDestinationOrOutgoingPage() throws Exception {
        args.put("input_policy","ROUTINE");
        var warning=new Evidence(null,false,"",false,"",false,PublicNavigation.Verdict.WARNING);
        for (var answer:java.util.List.of(warning, new Evidence(null,false,null),
                document("https://www.example.org/first",""),
                new Evidence(null,false,"",false,"",false,PublicNavigation.Verdict.BLOCK),
                document("https://example.net/details",""),document("https://reference.net/login",""))) {
            reads.set(0); sends.set(0); time.set(0);
            var result=run(knownOrigin(),(w,r,on)->{
                if (reads.get()==1) return Evidence.loading();
                time.set(5_010_000_000L);
                return answer;
            });
            assertEquals(1,sends.get());
            assertFalse(result.has("pendingLink"));
            assertFalse(result.has("linkTransition"));
        }
        for (var code:java.util.List.of(ToolProtocol.Error.CANCELLED,ToolProtocol.Error.ACCESS_DENIED,
                ToolProtocol.Error.BROWSER_IDENTITY_CHANGED)) {
            reads.set(0); sends.set(0); time.set(0);
            var failure=assertThrows(ToolFailure.class,()->run(knownOrigin(),(w,r,on)->{
                if (reads.get()==1) return Evidence.loading();
                throw new ToolFailure(code);
            }));
            assertEquals(code,failure.code);
            assertEquals(1,sends.get());
        }
    }

    @Test void boundSnapshotTurnsOnlyTransientReadFailureIntoEmptyUnavailableData() throws Exception {
        for (Exception ex:java.util.List.of(new java.io.IOException("private bytes"),
                new ToolFailure(ToolProtocol.Error.NATIVE_ERROR), new ToolFailure(ToolProtocol.Error.DEADLINE_EXCEEDED))) {
            var empty=PendingDocumentRead.read(active::get,()->{throw ex;});
            assertEquals("UNAVAILABLE",empty.path("status").asText());
            assertEquals("UIA_UNAVAILABLE_USE_VISION",empty.path("reason").asText());
            assertTrue(ToolCatalog.validOutput("uia_snapshot",empty));
            assertFalse(empty.toString().contains("private"));
        }
        for (var error:java.util.List.of(ToolProtocol.Error.ACCESS_DENIED,ToolProtocol.Error.CANCELLED,
                ToolProtocol.Error.BROWSER_IDENTITY_CHANGED, ToolProtocol.Error.STOP_UNQUIESCED)) {
            assertEquals(error,assertThrows(ToolFailure.class,()->PendingDocumentRead.read(active::get,
                    ()->{throw new ToolFailure(error);})).code);
        }
        assertThrows(SecurityException.class,()->PendingDocumentRead.read(active::get,()->{throw new SecurityException();}));
        assertThrows(ToolFailure.class,()->PendingDocumentRead.read(active::get,
                ()->{active.set(false);throw new java.io.IOException();}));
    }

    @Test void documentProbeNeverConfusesABlankWithCredentialsOrALostRoot() throws Exception {
        assertNull(BrowserLinkGuard.classifyProbe(true,3,"PROBE_INITIAL_BLANK"));
        for (var issue:java.util.List.of("PROBE_CREDENTIAL","PROBE_NON_WEB","PROBE_INVALID_ADDRESS"))
            assertEquals(PublicNavigation.Verdict.BLOCK,BrowserLinkGuard.classifyProbe(true,3,issue).state());
        for (var issue:java.util.List.of("PROBE_ROOT","PROBE_ROOT_CHANGED","PROBE_SURFACE_CHANGED","PROBE_ADDRESS_CHANGED"))
            assertThrows(ToolFailure.class,()->BrowserLinkGuard.classifyProbe(true,3,issue));
        assertEquals(PublicNavigation.Verdict.WARNING,BrowserLinkGuard.classifyProbe(true,0,
                "{\"surfaceText\":\"Your connection is not private\"}").state());
        assertEquals(PublicNavigation.Verdict.BLOCK,BrowserLinkGuard.classifyProbe(true,0,
                "{\"documentAddress\":\"https://user:pass@example.org/page\"}").state());
    }

    @Test void oldHostWhileWaitingForFirstByteIsNotPositiveLoadingEvidence() throws Exception {
        args.put("input_policy","ROUTINE");
        String origin="http://www.example.org/start";
        String to="http://read.example.org/article";
        var result=run(document(origin,to),(w,r,on)->{
            time.addAndGet(625_000_000L);
            return document(origin,"");
        });
        assertEquals(4,reads.get());
        assertEquals(1,sends.get());
        assertEquals("UNKNOWN",result.path("status").asText());
        assertEquals("unknown",result.path("effectOccurred").asText());
        assertEquals(BrowserLinkGuard.UNKNOWN,result.path("reason").asText());
        assertFalse(result.has("pendingLink"));
        assertFalse(result.has("linkTransition"));
    }

    @Test void oldHostFirstThenActualDocumentCanStillSettleWithinInitialDeadline() throws Exception {
        args.put("input_policy","ROUTINE");
        String origin="http://www.example.org/start";
        String to="http://read.example.org/article";
        var result=run(document(origin,to),(w,r,on)->{
            time.addAndGet(650_000_000L);
            return document(reads.get()==1?origin:to,"");
        });
        assertEquals(2,reads.get());
        assertEquals(1,sends.get());
        assertEquals("read.example.org",result.at("/linkTransition/actual").asText());
        assertFalse(result.has("pendingLink"));
    }
}
