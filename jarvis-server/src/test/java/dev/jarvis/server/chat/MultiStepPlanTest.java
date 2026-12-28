package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MultiStepPlanTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BID = "win_0000000000000001", SID = "uia_0000000000000001";

    @AfterEach void reset() { MultiStepPlan.overrideForTest(null); System.clearProperty(MultiStepPlan.FLAG_PROPERTY); }

    private static ObjectNode snap(String title, String... kindNameRef) {
        var s = JSON.createObjectNode().put("status", "OK").put("bindingId", BID).put("snapshotId", SID)
                .put("app", "any-app").put("title", title).put("truncated", false);
        var refs = s.putArray("refs");
        for (int i = 0; i < kindNameRef.length; i += 3)
            refs.addObject().put("r", kindNameRef[i + 2]).put("k", kindNameRef[i]).put("n", kindNameRef[i + 1]).putArray("p").add("invoke");
        return s;
    }

    private static NativeToolCall step(String id, String ref, String action) {
        var a = JSON.createObjectNode().put("binding_id", BID).put("snapshot_id", SID).put("ref", ref)
                .put("action", action).put("effect_class", "LOCAL_UI").put("text", "scroll".equals(action) ? "down" : "");
        return new NativeToolCall(id, "window_input_action", a.toString(), a, null);
    }

    private static NativeToolCall with(NativeToolCall c, String key, String value) {
        var a = (ObjectNode) c.arguments();
        a.put(key, value);
        return new NativeToolCall(c.id(), c.name(), a.toString(), a, null);
    }

    @Test
    void flagIsOffUnlessTurnedOn() {
        System.clearProperty(MultiStepPlan.FLAG_PROPERTY);
        if (System.getenv(MultiStepPlan.FLAG_ENV) == null) assertFalse(MultiStepPlan.enabled());
        System.setProperty(MultiStepPlan.FLAG_PROPERTY, "true");
        assertTrue(MultiStepPlan.enabled());
        System.setProperty(MultiStepPlan.FLAG_PROPERTY, "yes");
        assertFalse(MultiStepPlan.enabled(), "only the literal true turns it on");
    }

    @Test
    void acceptsTwoOrThreeRoutineStepsOnUniqueNamedControls() {
        var s = snap("Wizard", "button", "Next", "u1", "list", "Items", "u2", "button", "Finish", "u3");
        assertNull(MultiStepPlan.rejection(List.of(step("a", "u1", "click"), step("b", "u3", "click")), s));
        assertNull(MultiStepPlan.rejection(List.of(step("a", "u2", "scroll"), step("b", "u1", "double_click"), step("c", "u3", "click")), s));
    }

    @Test
    void refusesEverythingOutsideTheRoutineEnvelope() {
        var s = snap("Wizard", "button", "Next", "u1", "button", "Finish", "u2", "button", "OK", "u3", "button", "OK", "u4", "button", "", "u5");
        var a = step("a", "u1", "click");
        assertEquals("CHAIN_TOO_SHORT", MultiStepPlan.rejection(List.of(a), s));
        assertEquals("CHAIN_TOO_LONG", MultiStepPlan.rejection(List.of(a, step("b", "u2", "click"), step("c", "u1", "double_click"), step("d", "u2", "double_click"), step("e", "u1", "click")), s));
        assertEquals("CHAIN_ACTION_NOT_ROUTINE", MultiStepPlan.rejection(List.of(a, step("b", "u2", "type")), s));
        assertEquals("CHAIN_ACTION_NOT_ROUTINE", MultiStepPlan.rejection(List.of(a, step("b", "u2", "hotkey")), s));
        assertEquals("CHAIN_EFFECT_NOT_LOCAL_UI", MultiStepPlan.rejection(List.of(a, with(step("b", "u2", "click"), "effect_class", "SUBMIT_OR_WRITE")), s));
        assertEquals("CHAIN_POLICY_NOT_ROUTINE", MultiStepPlan.rejection(List.of(a, with(step("b", "u2", "click"), "input_policy", "REVIEW")), s));
        assertEquals("CHAIN_STEP_CONSEQUENCE", MultiStepPlan.rejection(List.of(a, with(step("b", "u2", "click"), "consequence", "DESTRUCTIVE")), s));
        var xy = (ObjectNode) step("b", "u2", "click").arguments(); xy.put("x", 10);
        assertEquals("CHAIN_COORDINATES", MultiStepPlan.rejection(List.of(a, new NativeToolCall("b", "window_input_action", xy.toString(), xy, null)), s));
        assertEquals("CHAIN_REF_NOT_UNIQUE", MultiStepPlan.rejection(List.of(a, step("b", "u3", "click")), s), "two OK buttons");
        assertEquals("CHAIN_REF_NOT_UNIQUE", MultiStepPlan.rejection(List.of(a, step("b", "u5", "click")), s), "no name");
        assertEquals("CHAIN_MIXED_OBSERVATION", MultiStepPlan.rejection(List.of(a, with(step("b", "u2", "click"), "snapshot_id", "uia_0000000000000002")), s));
        var obs = JSON.createObjectNode().put("app", "x");
        assertEquals("CHAIN_NON_INPUT_STEP", MultiStepPlan.rejection(List.of(a, new NativeToolCall("b", "uia_snapshot", obs.toString(), obs, null)), s));
        assertEquals("CHAIN_RESERVED_ID", MultiStepPlan.rejection(List.of(a, step(MultiStepPlan.CHECK_PREFIX + "x", "u2", "click")), s));
        var risky = snap("Wizard", "button", "Next", "u1", "button", "Finish", "u2");
        ((ObjectNode) risky.path("refs").get(1)).put("consequence", "DESTRUCTIVE");
        assertEquals("CHAIN_REF_CONSEQUENCE", MultiStepPlan.rejection(List.of(a, step("b", "u2", "click")), risky));
        var window = snap("Wizard", "button", "Next", "u1", "button", "Finish", "u2").put("consequence", "FINANCIAL");
        assertEquals("CHAIN_WINDOW_CONSEQUENCE", MultiStepPlan.rejection(List.of(a, step("b", "u2", "click")), window));
        assertEquals("CHAIN_NEEDS_OK_SNAPSHOT", MultiStepPlan.rejection(List.of(a, step("b", "u2", "click")), null));
    }

    @Test
    void remapFollowsKindAndNameAndStopsOnAnyDoubt() {
        var before = snap("Wizard", "button", "Next", "u1", "button", "Finish", "u2");
        var moved = snap("Wizard", "text", "Step 2", "u1", "button", "Back", "u2", "button", "Finish", "u3");
        var ok = MultiStepPlan.remap(before, moved, "u2");
        assertTrue(ok.ok());
        assertEquals("u3", ok.ref());
        assertEquals("CHECK_TITLE_CHANGED", MultiStepPlan.remap(before, snap("Done", "button", "Finish", "u1"), "u2").reason());
        assertEquals("CHECK_APP_CHANGED", MultiStepPlan.remap(before, snap("Wizard", "button", "Finish", "u1").put("app", "other"), "u2").reason());
        assertEquals("CHECK_REF_GONE", MultiStepPlan.remap(before, snap("Wizard", "button", "Close", "u1"), "u2").reason());
        assertEquals("CHECK_REF_MAYBE_TRUNCATED", MultiStepPlan.remap(before, snap("Wizard", "button", "Close", "u1").put("truncated", true), "u2").reason());
        assertEquals("CHECK_REF_AMBIGUOUS", MultiStepPlan.remap(before, snap("Wizard", "button", "Finish", "u1", "button", "Finish", "u2"), "u2").reason());
        var risky = snap("Wizard", "button", "Finish", "u1");
        ((ObjectNode) risky.path("refs").get(0)).put("consequence", "EXTERNAL_DISCLOSURE");
        assertEquals("CHECK_REF_CONSEQUENCE", MultiStepPlan.remap(before, risky, "u2").reason());
        assertEquals("CHECK_SNAPSHOT_NOT_OK", MultiStepPlan.remap(before, null, "u2").reason());
        assertEquals("CHECK_SNAPSHOT_NOT_OK", MultiStepPlan.remap(before, snap("Wizard").put("status", "PRIVATE"), "u2").reason());
    }

    @Test
    void reboundChangesOnlyTheObservationFields() {
        var args = step("b", "u2", "click").arguments();
        var fresh = snap("Wizard").put("bindingId", "win_0000000000000009").put("snapshotId", "uia_0000000000000009");
        var out = MultiStepPlan.rebound(args, fresh, "u7");
        assertEquals("win_0000000000000009", out.path("binding_id").asText());
        assertEquals("uia_0000000000000009", out.path("snapshot_id").asText());
        assertEquals("u7", out.path("ref").asText());
        assertEquals("click", out.path("action").asText());
        assertEquals("LOCAL_UI", out.path("effect_class").asText());
        assertEquals(args.size(), out.size());
    }

    @Test
    void checkIdsAreReservedAndValidCallIds() {
        String id = MultiStepPlan.checkId(UUID.randomUUID(), "step2");
        assertTrue(MultiStepPlan.isCheckId(id));
        assertTrue(id.matches("[A-Za-z0-9_-]{1,160}"));
        assertFalse(MultiStepPlan.isCheckId("step2"));
    }

    @Test void fourDecidedStepsIncludeDraftAndNavigationButNeverSubmitOrReplay() {
        var s=snap("Form","button","Options","u1","edit","Draft","u2","button","Preview","u3");
        var a=step("a","u1","click");
        var b=with(step("b","u1","hotkey"),"text","Tab");
        var c=with(step("c","u2","type"),"text","Local draft");
        var d=step("d","u3","click");
        assertNull(MultiStepPlan.rejection(List.of(a,b,c,d),s));
        assertEquals("CHAIN_FOCUS_REQUIRED",MultiStepPlan.rejection(List.of(b,c),s));
        ((ObjectNode)s.at("/refs/0")).put("f",true);
        assertNull(MultiStepPlan.rejection(List.of(b,c),s));
        for (String chord:List.of("Tab","Shift+Tab","Ctrl+Left","Ctrl+End","Home","right","page_down"))
            assertTrue(MultiStepPlan.navigation(chord),chord);
        for (String chord:List.of("Enter","Shift+Delete","Alt+Tab","Ctrl+Tab","Ctrl+V","F5","Win+R","Ctrl++A"))
            assertEquals("CHAIN_ACTION_NOT_ROUTINE",MultiStepPlan.rejection(List.of(a,with(step("other","u1","hotkey"),"text",chord)),s));
        for (String content:List.of("draft\ncommit","password: hunter227","\t"))
            assertEquals("CHAIN_ACTION_NOT_ROUTINE",MultiStepPlan.rejection(List.of(a,with(step("other","u2","type"),"text",content)),s));
        assertEquals("CHAIN_ACTION_NOT_ROUTINE",MultiStepPlan.rejection(List.of(a,with(step("other","u2","type_and_submit"),"text","draft")),s));
        assertEquals("CHAIN_EDITOR_REQUIRED",MultiStepPlan.rejection(List.of(a,with(step("other","u1","type"),"text","draft")),s));
        assertEquals("CHAIN_SERVER_FIELD",MultiStepPlan.rejection(List.of(a,with(d,"chain_from","FIRST")),s));
    }

    @Test void chainIsAdvertisedOnlyToAnActiveDriveRun() {
        MultiStepPlan.overrideForTest(true);
        for (String mode:List.of("DRIVE","BACKGROUND","GUIDE")) {
            String facts=NativeRuntimeContext.project(List.of(),mode,true,null,false).getLast().content();
            assertEquals("DRIVE".equals(mode),facts.contains("\"routineInputChain\":true"));
        }
        assertFalse(NativeRuntimeContext.project(List.of(),"DRIVE",true,null,false,0,null,List.of(),true)
                .getLast().content().contains("routineInputChain"));
        MultiStepPlan.overrideForTest(false);
        assertFalse(NativeRuntimeContext.project(List.of(),"DRIVE",true,null,false).getLast().content().contains("routineInputChain"));
    }

    @Test void aRestartAReservedGapOrAHiddenCheckCannotAuthorizeAnOrphanedStep() {
        var first=new LoopStore.Call("first",1,"window_input_action",null,"f","t","FINAL",UUID.randomUUID(),null);
        var next=new LoopStore.Call("next",3,"window_input_action",null,"f","t","PENDING",null,null);
        var obs=new LoopStore.Call("obs",0,"uia_snapshot",null,"f","t","FINAL",UUID.randomUUID(),null);
        var prior=JSON.createObjectNode();
        prior.putObject("data").putObject("reactionTo").put("snapshotId",SID);
        var check=new LoopStore.Call("nxchk_x",2,"uia_snapshot",null,"f","t","FINAL",UUID.randomUUID(),prior);
        assertTrue(MultiStepPlan.missingPlan(List.of(obs,first,next),next));
        assertTrue(MultiStepPlan.missingPlan(List.of(obs,first,check,next),next));
        assertTrue(MultiStepPlan.missingPlan(List.of(obs,first,next),first));
        assertFalse(MultiStepPlan.missingPlan(List.of(obs,first),first));
        assertNull(MultiStepPlan.previousSnapshot(List.of(obs,first),first));
        assertEquals("FIRST",MultiStepPlan.previousSnapshot(List.of(obs,first,next),first));
        assertEquals(SID,MultiStepPlan.previousSnapshot(List.of(obs,first,check,next),next));
    }
}
