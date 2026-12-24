package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class GenericDesktopInputContractTest {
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
}
