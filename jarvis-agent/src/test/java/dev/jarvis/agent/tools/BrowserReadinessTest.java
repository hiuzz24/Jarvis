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
        return BrowserLinkGuard.click(args, window,"2,7",active::get,(w,rid,on)->{
            assertSame(window,w);
            if (rid!=null) {
                assertEquals(0,sends.get());
                return old;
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
}
