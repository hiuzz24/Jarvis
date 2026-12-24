package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RoutineInputPolicyTest {
    final com.fasterxml.jackson.databind.ObjectMapper json = AgentProtocol.mapper();
    final UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), run = UUID.randomUUID();

    ObjectNode args(String action, String text) {
        return json.createObjectNode()
                .put("binding_id", "win_0123456789abcdef")
                .put("snapshot_id", "uia_0123456789abcdef")
                .put("ref", "u1")
                .put("action", action)
                .put("effect_class", "LOCAL_UI")
                .put("text", text);
    }

    ObjectNode snapshot(String app, String kind) {
        var n = json.createObjectNode()
                .put("status", "OK")
                .put("bindingId", "win_0123456789abcdef")
                .put("snapshotId", "uia_0123456789abcdef")
                .put("app", app)
                .put("title", "Any Window Title");
        n.putArray("refs").addObject().put("r", "u1").put("k", kind).put("n", "任意の項目").putArray("p").add("invoke");
        return n;
    }

    @Test
    void ordinaryUiIsRoutineAcrossUnknownAppsSettingsExplorerTaskmgrAndAnyNotepadTitle() {
        for (String app : List.of("systemsettings", "explorer", "taskmgr", "notepad", "unknown-custom-app", "arbitrary-studio")) {
            for (String kind : List.of("button", "edit", "document", "canvas")) {
                for (var a : List.of(
                        args("click", ""),
                        args("double_click", ""),
                        args("right_click", ""),
                        args("hover", ""),
                        args("scroll", "down"),
                        args("drag", "u2"),
                        args("hotkey", "win+s"),
                        args("hotkey", "ctrl+tab"),
                        args("hotkey", "ctrl+c"),
                        args("type", "first\nsecond"),
                        args("type_and_submit", "query"))) {
                    assertEquals(WindowInputSafety.Tier.ROUTINE,
                            WindowInputSafety.classify(snapshot(app, kind).put("title", "Tài liệu đã lưu — Q4.txt"), a),
                            "Expected ROUTINE for app=" + app + " kind=" + kind + " action=" + a.path("action").asText());
                }
            }
        }
    }

    @Test
    void allFourHighRiskConsequenceGroupsEscalateAndModelLabelCannotDowngrade() {
        for (String risk : List.of("DESTRUCTIVE", "FINANCIAL", "EXTERNAL_DISCLOSURE", "SENSITIVE_TRANSFER", "DANGEROUS_SYSTEM")) {
            assertEquals(WindowInputSafety.Tier.REVIEW,
                    WindowInputSafety.classify(snapshot("any", "button"), args("click", "").put("consequence", risk)));
            assertEquals(WindowInputSafety.Tier.REVIEW,
                    WindowInputSafety.classify(snapshot("any", "button").put("consequence", risk),
                            args("click", "").put("effect_class", "LOCAL_UI").put("consequence", "NONE")));
            var refSnap = snapshot("any", "button");
            ((ObjectNode) refSnap.path("refs").get(0)).put("consequence", risk);
            assertEquals(WindowInputSafety.Tier.REVIEW,
                    WindowInputSafety.classify(refSnap,
                            args("click", "").put("effect_class", "LOCAL_UI").put("consequence", "NONE")));
        }
        assertEquals(WindowInputSafety.Tier.REVIEW,
                WindowInputSafety.classify(snapshot("explorer", "listitem"),
                        args("hotkey", "shift+delete").put("effect_class", "LOCAL_UI").put("consequence", "NONE")));
    }

    @Test
    void staleOrMissingObservationIsObservationRequiredAndPrivateOrUacIsBlockedNotReview() {
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(null, args("type", "draft")));
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(snapshot("any", "edit"), args("type", "draft").put("snapshot_id", "uia_ffffffffffffffff")));
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(snapshot("any", "edit"), args("type", "draft").put("binding_id", "win_ffffffffffffffff")));
        assertEquals(WindowInputSafety.Tier.BLOCKED,
                WindowInputSafety.classify(snapshot("any", "edit").put("status", "PRIVATE"), args("type", "draft")));
        assertEquals(WindowInputSafety.Tier.BLOCKED,
                WindowInputSafety.classify(snapshot("any", "edit").put("status", "UAC_SECURE_DESKTOP"), args("click", "")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVE", "BACKGROUND"})
    void routineAuthorityIsExactOwnerDevicePayloadAndRevocablePermit(String mode) {
        var registry = new InputPermitRegistry();
        var a = args("type", "draft");
        var p = registry.issue(owner, device, run, "call", "target",
                a.path("binding_id").asText(), a.path("snapshot_id").asText(), "u1", "type", "LOCAL_UI",
                0, Instant.now().plusSeconds(60));
        a.put("permit_id", p.permitId()).put("execution_mode", mode).put("input_policy", "ROUTINE");
        assertFalse(registry.routineFor(owner, device, a));
        assertTrue(registry.authorizeRoutine(p.permitId(), snapshot("any", "edit"), a));
        assertTrue(registry.routineFor(owner, device, a));
        assertTrue(registry.matchesBoundPayload(p.permitId(), a));
        assertFalse(registry.routineFor(UUID.randomUUID(), device, a));
        assertFalse(registry.routineFor(owner, UUID.randomUUID(), a));
        assertFalse(registry.routineFor(owner, device, a.deepCopy().put("text", "tampered")));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a.deepCopy().put("text", "tampered")));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a.deepCopy().put("ref", "u9")));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a.deepCopy().put("action", "click")));
        registry.revokeForRun(run);
        assertFalse(registry.routineFor(owner, device, a));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a));
    }

    @Test
    void explicitDangerCannotForgeRoutineAndGuideNeverGrantsInput() {
        for (String mode : List.of("DRIVE", "GUIDE")) {
            var registry = new InputPermitRegistry();
            var a = args("click", "").put("consequence", "DESTRUCTIVE");
            var p = registry.issue(owner, device, run, "call", "target",
                    a.path("binding_id").asText(), a.path("snapshot_id").asText(), "u1", "click", "LOCAL_UI",
                    0, Instant.now().plusSeconds(60));
            a.put("permit_id", p.permitId()).put("execution_mode", mode).put("input_policy", "ROUTINE");
            assertFalse(registry.authorizeRoutine(p.permitId(), snapshot("any", "button"), a));
            assertFalse(registry.routineFor(owner, device, a));
            assertTrue(registry.consume(p.permitId()));
            assertFalse(registry.consume(p.permitId()));
        }
    }

    @Test
    void visualObservationMayAuthorizeRoutineCoordinatesWithoutAnyUiaRef() {
        var a = args("click", "").put("x", 12).put("y", 34);
        var s = snapshot("browser", "canvas").put("status", "VERIFIED");
        s.remove("refs");
        assertEquals(WindowInputSafety.Tier.ROUTINE, WindowInputSafety.classify(s, a));
        assertEquals(WindowInputSafety.Tier.OBSERVATION_REQUIRED,
                WindowInputSafety.classify(s.deepCopy().put("bindingId", "win_ffffffffffffffff"), a));
    }

    @Test
    void controlNamesAloneDoNotPretendToBeConsequences() {
        var s = snapshot("any", "button");
        for (String name : List.of("Install", "Delete", "Thanh toán", "Send", "cmd /c something", "Start", "Search", "任意")) {
            ((ObjectNode) s.path("refs").get(0)).put("n", name);
            assertEquals(WindowInputSafety.Tier.ROUTINE, WindowInputSafety.classify(s, args("click", "")));
        }
    }

    @Test
    void confirmedBenignSubmitMayAutoRunButConsequentialSubmitOrShiftDelCannot() {
        var a = args("type_and_submit", "search query")
                .put("effect_class", "SUBMIT_OR_WRITE")
                .put("execution_mode", "DRIVE")
                .put("input_policy", "ROUTINE")
                .put("permit_id", "inp_11111111111111111111111111111111")
                .put("consequence", "NONE");
        assertTrue(AiAutoApproval.allows("window_input_action", null, a));
        for (String risk : List.of("DESTRUCTIVE", "FINANCIAL", "EXTERNAL_DISCLOSURE", "SENSITIVE_TRANSFER", "DANGEROUS_SYSTEM")) {
            assertFalse(AiAutoApproval.allows("window_input_action", null, a.deepCopy().put("consequence", risk)));
        }
        assertFalse(AiAutoApproval.allows("window_input_action", null, a.deepCopy().put("input_policy", "REVIEW")));

        var shiftDel = args("hotkey", "shift+delete")
                .put("execution_mode", "DRIVE")
                .put("input_policy", "ROUTINE")
                .put("permit_id", "inp_11111111111111111111111111111111")
                .put("consequence", "NONE");
        assertFalse(AiAutoApproval.allows("window_input_action", null, shiftDel));
    }

    @Test
    void permitPayloadBindingIsFailClosedWriteOnceAndInvalidatedOnConsumeRevokeOrExpiry() {
        var now = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-12-22T12:00:00Z"));
        var clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var registry = new InputPermitRegistry(clock);
        var a = args("click", "").put("consequence", "DESTRUCTIVE");
        var p = registry.issue(owner, device, run, "rev_call", "target",
                a.path("binding_id").asText(), a.path("snapshot_id").asText(), "u1", "click", "LOCAL_UI",
                0, now.get().plusSeconds(30));
        a.put("permit_id", p.permitId()).put("execution_mode", "DRIVE").put("input_policy", "REVIEW");

        // Unbound permit must fail closed
        assertFalse(registry.matchesBoundPayload(p.permitId(), a));

        // Write-once bind succeeds first time, rejects both duplicate and tampered re-bind without overwriting
        assertTrue(registry.bindPayload(p.permitId(), a));
        assertTrue(registry.matchesBoundPayload(p.permitId(), a));
        assertFalse(registry.bindPayload(p.permitId(), a.deepCopy()));
        assertFalse(registry.bindPayload(p.permitId(), a.deepCopy().put("ref", "u2")));
        assertTrue(registry.matchesBoundPayload(p.permitId(), a));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a.deepCopy().put("ref", "u2")));

        // authorizeRoutine rejects a permit already bound to a different payload
        var routineArgs = args("type", "draft").put("permit_id", p.permitId())
                .put("execution_mode", "DRIVE").put("input_policy", "ROUTINE");
        assertFalse(registry.authorizeRoutine(p.permitId(), snapshot("any", "edit"), routineArgs));

        // Consume clears binding and prevents reuse
        assertTrue(registry.consume(p.permitId()));
        assertFalse(registry.isActiveFor(p.permitId(), owner, device, run, "rev_call", "target", 0));
        assertFalse(registry.matchesBoundPayload(p.permitId(), a));
        assertFalse(registry.bindPayload(p.permitId(), a));

        // Expiry clears binding and prevents match/rebind
        var pExp = registry.issue(owner, device, run, "exp_call", "target",
                a.path("binding_id").asText(), a.path("snapshot_id").asText(), "u1", "click", "LOCAL_UI",
                0, now.get().plusSeconds(10));
        var aExp = a.deepCopy().put("permit_id", pExp.permitId());
        assertTrue(registry.bindPayload(pExp.permitId(), aExp));
        now.set(now.get().plusSeconds(11));
        assertFalse(registry.isActiveFor(pExp.permitId(), owner, device, run, "exp_call", "target", 0));
        assertFalse(registry.matchesBoundPayload(pExp.permitId(), aExp));
        assertFalse(registry.bindPayload(pExp.permitId(), aExp));
    }
}
