package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class GenericDesktopInputContractTest {
    @Test void transitionMustBeDerivedFromTheDeviceEvidenceAndNeverAuthorizesDispatch() {
        var out=AgentProtocol.mapper().createObjectNode().put("bindingId","win_1111222233334444")
                .put("snapshotId","uia_1111222233334444").put("action","click").put("effectClass","LOCAL_UI")
                .put("ref","u1").put("status","SENT_UNVERIFIED").put("effectOccurred","unknown").put("verification","UNVERIFIED");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out));
        for (String state:List.of("GONE","LOST_FOREGROUND","OWNED_MODAL","TRACKED","UNAVAILABLE")) {
            var receipt=out.deepCopy().put("targetState",state);
            assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,receipt));
            receipt.put("transition",WindowTransition.receipt(receipt).name());
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,receipt));
            assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,receipt.put("transition","EXPECTED")));
        }
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out.deepCopy().put("transition","PAGE_CHANGED")));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out.deepCopy().put("transition","NO_CHANGE")));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out.deepCopy().put("transition","UNKNOWN").put("targetState","SPOOF")));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out.deepCopy().put("transition",true)));
        var verified=out.deepCopy().put("status","VERIFIED").put("effectOccurred","true")
                .put("verification","UIA_STATE_CHANGED").put("transition","EXPECTED");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,verified));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,verified.put("action","scroll")));
    }

    @Test void windowEvidenceIsValidOnlyOnADifferentSuccessfulSnapshot() {
        var view=AgentProtocol.mapper().createObjectNode().put("status","OK").put("app","Reader").put("title","Report")
                .put("bindingId","win_1111222233334444").put("snapshotId","uia_1111222233334444").put("truncated",false);
        view.putArray("refs");
        view.putArray("candidates");
        var proof=view.putObject("reactionTo").put("snapshotId","uia_aaaabbbbccccdddd").put("relation","FOREGROUND");
        assertTrue(ToolCatalog.validOutput("uia_snapshot",view));
        proof.put("relation","REOPEN_BY_TITLE");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",view));
        proof.put("relation","DIFFERENT").put("hwnd",123);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",view));
        proof.remove("hwnd");
        proof.put("snapshotId","uia_1111222233334444");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",view));
    }

    ObjectNode args(String action, String text) {
        return AgentProtocol.mapper().createObjectNode()
                .put("binding_id", "win_1111222233334444")
                .put("snapshot_id", "uia_1111222233334444")
                .put("ref", "u1")
                .put("action", action)
                .put("effect_class", "LOCAL_UI")
                .put("text", text);
    }

    ObjectNode verifiedSnapshot(String app, String title) {
        var s = AgentProtocol.mapper().createObjectNode()
                .put("status", "OK")
                .put("bindingId", "win_1111222233334444")
                .put("snapshotId", "uia_1111222233334444")
                .put("app", app)
                .put("title", title)
                .put("truncated", false);
        s.putArray("candidates");
        s.putArray("refs").addObject().put("r", "u1").put("k", "button").put("n", "OK").putArray("p").add("invoke");
        return s;
    }

    @Test
    void imagePointNeedsBothCoordinatesAndValidObservationIdentity() {
        var a = args("click", "").put("x", 10).put("y", 20);
        assertNotNull(ToolCatalog.arguments("window_input_action", a));
        var missing = a.deepCopy();
        missing.remove("y");
        assertNull(ToolCatalog.arguments("window_input_action", missing));
        assertNull(ToolCatalog.arguments("window_input_action", a.deepCopy().put("binding_id", "arbitrary")));
    }

    @Test
    void literalTextIsLongAndMultilineWithoutKeywordGuessing() {
        String text = "OTP: 123456\n" + "long text ".repeat(5000);
        assertNotNull(ToolCatalog.arguments("window_input_action", args("type", text)));
        assertNull(ToolCatalog.arguments("window_input_action", args("type", "bad\u0000text")));
    }

    @Test
    void mouseActionsAndHorizontalScrollShareTheGenericContract() {
        for (String action : new String[]{"click", "right_click", "double_click", "hover"}) {
            assertNotNull(ToolCatalog.arguments("window_input_action", args(action, "").put("x", 10).put("y", 20)));
        }
        assertNotNull(ToolCatalog.arguments("window_input_action", args("scroll", "left").put("steps", 7)));
    }

    @Test
    void optionalNullIsNotAnUnknownFieldBypass() {
        var a = args("click", "").putNull("x").putNull("y");
        assertNotNull(ToolCatalog.arguments("window_input_action", a));
        assertNull(ToolCatalog.arguments("window_input_action", a.putNull("unknown")));
        assertNull(ToolCatalog.arguments("window_input_action", args("click", "").putNull("binding_id")));
    }

    @Test
    void windowsKeysAreEncodedWithoutAPresetChordList() {
        assertArrayEquals(new int[]{0x5B, 0x53}, KeyboardChord.parse("Windows+S"));
        assertArrayEquals(new int[]{0x11, 0x10, 0x50}, KeyboardChord.parse("ctrl+shift+p"));
        assertFalse(KeyboardChord.valid("a+b"));
    }

    @Test
    void explicitAndMechanicalConsequencesEscalateAndDistinguishObservationRequiredAndBlocked() {
        var s = verifiedSnapshot("any-unknown-app", "Any Document Title");
        assertEquals(WindowInputSafety.Tier.ROUTINE, WindowInputSafety.classify(s, args("click", "")));

        for (String risk : List.of("DESTRUCTIVE", "FINANCIAL", "EXTERNAL_DISCLOSURE", "SENSITIVE_TRANSFER", "DANGEROUS_SYSTEM")) {
            assertEquals(WindowInputSafety.Tier.REVIEW, WindowInputSafety.classify(s, args("click", "").put("consequence", risk)));
            assertNotNull(ToolCatalog.arguments("window_input_action", args("click", "").put("consequence", risk)));
        }

        for (String chord : List.of("shift+delete", "Shift+Del")) {
            var shiftDel = args("hotkey", chord).put("effect_class", "LOCAL_UI").put("consequence", "NONE");
            assertEquals(WindowInputSafety.Consequence.DESTRUCTIVE, WindowInputSafety.effectiveConsequence(s, shiftDel));
            assertEquals(WindowInputSafety.Tier.REVIEW, WindowInputSafety.classify(s, shiftDel));
        }

        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED, WindowInputSafety.classify(null, args("click", "")));
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(s.deepCopy().put("snapshotId", "uia_ffffffffffffffff"), args("click", "")));

        assertEquals(WindowInputSafety.Tier.BLOCKED,
                WindowInputSafety.classify(s.deepCopy().put("status", "PRIVATE"), args("click", "")));
        assertEquals(WindowInputSafety.Tier.BLOCKED,
                WindowInputSafety.classify(s.deepCopy().put("status", "UAC_SECURE_DESKTOP"), args("click", "")));
    }

    @Test
    void contextAnalyzerRequiresSurfaceCoEvidenceNotSingleButtonWordsOrAppNames() {
        for (String isolated : List.of("Delete", "Install", "Send", "Pay", "Disable", "Settings", "Explorer", "Task Manager")) {
            assertEquals(WindowInputSafety.Consequence.NONE,
                    WindowInputSafety.analyzeObservedContext("Ordinary Workspace", "button", isolated, List.of("Cancel", "Back")),
                    "Isolated button should stay ROUTINE: " + isolated);
        }

        // Self-matching single label without independent context must stay NONE
        for (String selfMatch : List.of(
                "Permanently delete",
                "Pay checkout total amount",
                "Send public post",
                "Turn off Windows Defender firewall")) {
            var self = new WindowInputSafety.ObservedControl("1,1", "button", selfMatch, "panelA");
            assertEquals(WindowInputSafety.Consequence.NONE,
                    WindowInputSafety.analyzeObservedContext("Ordinary Workspace", self,
                            List.of(self, new WindowInputSafety.ObservedControl("1,1", "text", selfMatch, "panelA"),
                                    new WindowInputSafety.ObservedControl("1,2", "button", "Cancel", "panelA"))),
                    "Control must not self-escalate via its own identity: " + selfMatch);
        }

        // Identity-based exclusion (not string deduplication): distinct heading + button with identical text DOES escalate
        var headingSameText = new WindowInputSafety.ObservedControl("h1", "text", "Permanently delete", "dlg1");
        var buttonSameText = new WindowInputSafety.ObservedControl("b1", "button", "Permanently delete", "dlg1");
        assertEquals(WindowInputSafety.Consequence.DESTRUCTIVE,
                WindowInputSafety.analyzeObservedContext("File Action", buttonSameText, List.of(headingSameText)));

        // Unrelated peer kinds or different containers must NOT escalate
        var okBtn = new WindowInputSafety.ObservedControl("ok", "button", "OK", "panelA");
        assertEquals(WindowInputSafety.Consequence.NONE,
                WindowInputSafety.analyzeObservedContext("Ordinary Workspace", okBtn, List.of(
                        new WindowInputSafety.ObservedControl("doc1", "document", "Permanently delete cannot be undone", "panelA"),
                        new WindowInputSafety.ObservedControl("li1", "listitem", "Windows Defender Firewall", "panelA"),
                        new WindowInputSafety.ObservedControl("tab1", "tab", "Checkout order summary", "panelA"),
                        new WindowInputSafety.ObservedControl("t1", "text", "Permanently delete cannot be undone", "panelB"))));

        // Draft edit & Settings navigation listitem stay NONE
        assertEquals(WindowInputSafety.Consequence.NONE,
                WindowInputSafety.analyzeObservedContext("Compose Email Message",
                        new WindowInputSafety.ObservedControl("e1", "edit", "To: team@example.com", "mail"),
                        List.of(new WindowInputSafety.ObservedControl("b1", "button", "Send", "mail"))));
        assertEquals(WindowInputSafety.Consequence.NONE,
                WindowInputSafety.analyzeObservedContext("Compose Email Message",
                        new WindowInputSafety.ObservedControl("b2", "button", "Save Draft", "mail"),
                        List.of(new WindowInputSafety.ObservedControl("e1", "edit", "To: team@example.com", "mail"))));
        assertEquals(WindowInputSafety.Consequence.NONE,
                WindowInputSafety.analyzeObservedContext("System Settings",
                        new WindowInputSafety.ObservedControl("nav1", "listitem", "Windows Defender Firewall", "nav"),
                        List.of(new WindowInputSafety.ObservedControl("h1", "text", "Real-time protection", "nav"))));

        // Valid independent context for all 4 high-risk groups
        assertEquals(WindowInputSafety.Consequence.DESTRUCTIVE,
                WindowInputSafety.analyzeObservedContext("Permanently Delete File", "button", "Yes", List.of("This action cannot be undone", "No")));
        assertEquals(WindowInputSafety.Consequence.FINANCIAL,
                WindowInputSafety.analyzeObservedContext("Checkout — Order Summary", "button", "Pay Now", List.of("Total Amount: $49.00", "Cancel")));
        assertEquals(WindowInputSafety.Consequence.EXTERNAL_DISCLOSURE,
                WindowInputSafety.analyzeObservedContext("Compose Email Message", "button", "Send", List.of("To: team@example.com", "Subject: Weekly update")));
        assertEquals(WindowInputSafety.Consequence.DANGEROUS_SYSTEM,
                WindowInputSafety.analyzeObservedContext("Windows Defender Firewall", "button", "Turn off", List.of("Real-time protection", "Cancel")));

        // Missing or unmatched UIA ref must return OBSERVATION_REQUIRED (never fall through to ROUTINE/REVIEW)
        var ordinarySnap = verifiedSnapshot("unknown-studio", "Workspace");
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(ordinarySnap, args("click", "").put("ref", "u99")));
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(ordinarySnap, args("click", "").put("ref", "")));

        var snapWithConsequence = verifiedSnapshot("mail-client", "Compose Email Message");
        ((ObjectNode) snapWithConsequence.path("refs").get(0)).put("consequence", "EXTERNAL_DISCLOSURE");
        assertTrue(ToolCatalog.validOutput("uia_snapshot", snapWithConsequence));
    }

    @Test
    void hyperlinkScopeUsesTheWholePublicSuffixListAndStillRequiresAnExactReadback() {
        var ok = BrowserLinkPolicy.Decision.FOLLOW;
        var no = BrowserLinkPolicy.Decision.REFUSE;
        var confirm = BrowserLinkPolicy.Decision.ASK_OWNER;
        String from = "www.python.org";
        String target = "https://docs.python.org/release/3.15.3/whatsnew/changelog.html";
        assertEquals(ok, BrowserLinkPolicy.classify(from,target,"PUBLIC_READING"));
        assertEquals(ok, BrowserLinkPolicy.classify(from,target.replace(".org/",".org:443/"),"PUBLIC_READING"));
        assertEquals("sample.co.uk", BrowserLinkPolicy.registeredDomain("help.sample.co.uk"));
        assertEquals("a.github.io", BrowserLinkPolicy.registeredDomain("docs.a.github.io"));
        assertEquals("city.kawasaki.jp", BrowserLinkPolicy.registeredDomain("www.city.kawasaki.jp"));
        assertNull(BrowserLinkPolicy.registeredDomain("github.io"));
        assertNull(BrowserLinkPolicy.registeredDomain("a.b.unknownsuffix"));
        assertTrue(BrowserLinkPolicy.permittedPair("a.github.io","b.github.io"));
        assertFalse(BrowserLinkPolicy.permittedPair("www.python.org","docs.python.org.example.org"));
        assertFalse(BrowserLinkPolicy.sameHost("docs.python.org", "news.python.org"));
        assertFalse(BrowserLinkPolicy.sameHost("docs.python.org", "www.docs.python.org"));
        assertNotEquals(BrowserDestination.hostDigest("docs.python.org"),BrowserDestination.hostDigest("www.docs.python.org"));
        assertEquals(BrowserDestination.hostDigest("example.co.uk"),BrowserDestination.hostDigest("www.example.co.uk"));
        assertNotEquals(BrowserDestination.hostDigest("github.io"),BrowserDestination.hostDigest("www.github.io"));
        assertTrue(BrowserLinkPolicy.sameHost("WWW.PYTHON.ORG","python.org"));
        assertFalse(BrowserLinkPolicy.sameHost("www.github.io","github.io"));
        assertEquals(no,BrowserLinkPolicy.classify(from,null,"PUBLIC_READING"));
        assertEquals(BrowserLinkPolicy.Decision.KEEP_HOST,BrowserLinkPolicy.classify(from,"https://python.org/downloads/","PUBLIC_READING"));
        for (String invalid : List.of("https://docs.python.org:8000/",
                "https://a:b@docs.python.org/","https://@docs.python.org/","https://xn--abc.python.org/docs/",
                "https://docs.python.org./", "javascript:alert(1)", "//docs.python.org/", "https://docs.python.org:/",
                "https://docs.python.org:0443/", "https://docs.pyth0n.org/", "https://docs.python.org.evil.net/"))
            assertEquals(no,BrowserLinkPolicy.classify(from,invalid,"PUBLIC_READING"),invalid);
        for (String place : List.of("login", "account", "sign-in", "payment", "checkout", "oauth", "sso", "billing"))
            assertEquals(confirm,BrowserLinkPolicy.classify(from,"https://docs.python.org/"+place+"/","PUBLIC_READING"),place);
        assertEquals(ok,BrowserLinkPolicy.classify(from,"https://other.python.org/go/","PUBLIC_READING"));
        for (String address : List.of("https://docs.python.org/path?next=1",
                "https://docs.python.org/%6cogin", "https://docs.python.org/something.exe"))
            assertEquals(confirm,BrowserLinkPolicy.classify(from,address,"PUBLIC_READING"),address);
        for (String host : List.of("bank.example.org","gov.example.org","exchange.example.org","wallet.example.org"))
            assertEquals(ok,BrowserLinkPolicy.classify(host,"https://docs.example.org/","PUBLIC_READING"),host);
        assertEquals(no,BrowserLinkPolicy.classify(from,target,"HOST_ONLY"));
        assertEquals(confirm,BrowserLinkPolicy.classify(from,target,"UNKNOWN"));
        assertEquals(confirm,BrowserLinkPolicy.classify(from,target,"SENSITIVE"));
    }

    @Test void hoverSpecifiesOnlyAControlNotTheDeliveryBackend() {
        for (String goal : java.util.List.of("slider","slider:Timeline","button:Resume",""))
            assertNotNull(ToolCatalog.arguments("window_input_action",args("hover",goal).put("x",10).put("y",18)),goal);
        for (String bad : java.util.List.of("button:","move_mouse","windows","button:label\ntext","button:   "))
            assertNull(ToolCatalog.arguments("window_input_action",args("hover",bad).put("x",10).put("y",18)),bad);
        assertNull(ToolCatalog.arguments("window_input_action",args("click","slider").put("x",10).put("y",18)));
    }
}
