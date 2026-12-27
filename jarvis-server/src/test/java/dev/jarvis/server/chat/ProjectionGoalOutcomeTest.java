package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** G1: the Orb may say "done" only when the projection says goalVerified, never on COMPLETED alone. */
class ProjectionGoalOutcomeTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static LoopStore.Run run(String state) {
        return new LoopStore.Run(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), state, 9, 1, 1, 1,
                OffsetDateTime.now().plusMinutes(2), Set.of("uia_snapshot", "window_input_action"), Set.of(), false,
                NativePrompt.VERSION, NativeToolSchema.VERSION, null, 0, null, 1);
    }

    private static int n;
    private static LoopStore.Call call(String code, String result) throws Exception {
        return new LoopStore.Call("c" + (++n), n, code, JSON.readTree("{}"), "fp", "t", "FINAL", UUID.randomUUID(), JSON.readTree(result));
    }

    private static final String OBSERVED = "{\"status\":\"verified\",\"code\":\"AGENT_READBACK\",\"effectOccurred\":false,\"data\":{\"status\":\"OK\"}}";
    private static final String NOT_FOUND = "{\"status\":\"verified\",\"code\":\"AGENT_READBACK\",\"effectOccurred\":false,\"data\":{\"status\":\"NOT_FOUND\"}}";
    private static final String CLICKED = "{\"status\":\"verified\",\"code\":\"UIA_STATE_CHANGED\",\"effectOccurred\":true}";
    private static final String SENT = "{\"status\":\"failed\",\"code\":\"SENT_UNVERIFIED\",\"effectOccurred\":\"unknown\"}";

    @Test void aSuccessfulLookAtAnUnchangedPageDoesNotProveTheRequestedResult() throws Exception {
        var before=call("uia_snapshot",OBSERVED);
        var after=call("uia_snapshot",OBSERVED);
        for(var view: List.of(before,after)){
            var data=(com.fasterxml.jackson.databind.node.ObjectNode)view.result().path("data");
            data.put("app","Reader").put("title","Same page").putArray("texts").add("still loading");
        }
        var projected=CoordinatorProjection.fromRun(run("COMPLETED"), null,
            List.of(before,call("window_input_action",SENT),after), "DRIVE");
        assertFalse(projected.goalVerified(),"reading a window is not a matched objective");
    }

    private static com.fasterxml.jackson.databind.node.ObjectNode node(com.fasterxml.jackson.databind.JsonNode value) {
        return (com.fasterxml.jackson.databind.node.ObjectNode)value;
    }
    private static boolean verified(List<LoopStore.Call> calls,String goal) {
        return CoordinatorProjection.fromRun(run("COMPLETED"),null,calls,"DRIVE",false,goal).goalVerified();
    }
    @Test void onlyANewMatchingValueOnTheActedWindowCanVerify() throws Exception {
        var before=call("uia_snapshot",OBSERVED);
        var action=call("window_input_action",SENT);
        var after=call("uia_snapshot",OBSERVED);
        String first="uia_0000000000000001", second="uia_0000000000000002";
        for (var c:List.of(before,after)) {
            node(c.arguments()).put("app","reader");
            node(c.result().path("data")).put("bindingId","win_0000000000000001")
                .put("snapshotId",c==before ? first:second).put("app","reader").put("title","Initial");
        }
        node(action.arguments()).put("binding_id","win_0000000000000001").put("snapshot_id",first);
        var calls=List.of(before,action,after);
        var view=node(after.result().path("data"));
        view.put("title","Chapter 9").putArray("texts").add("Exact result");
        assertTrue(verified(calls,"text:Exact result"));
        assertTrue(verified(calls,"title:Chapter 9"));
        assertFalse(verified(calls,"text:Exact"));
        assertFalse(verified(calls,"title:Chapter 8"));
        assertFalse(verified(calls,"open"));
        assertFalse(verified(calls,null));
        var readings=view.putArray("sliders");
        var slider=readings.addObject().put("name","Level").put("min",0).put("max",100).put("value",40.5);
        assertTrue(verified(calls,"range:Level=40.50"));
        assertFalse(verified(calls,"range:Level=40"));
        slider.put("max",20);
        assertFalse(verified(calls,"range:Level=40.5"));
        slider.put("max",100);
        readings.add(slider.deepCopy());
        assertFalse(verified(calls,"range:Level=40.5"),"ambiguous control");
        node(before.result().path("data")).putArray("texts").add("Exact result");
        assertFalse(verified(calls,"text:Exact result"),"preexisting text");
        view.put("snapshotId",first);
        assertFalse(verified(calls,"title:Chapter 9"),"reused snapshot");
        view.put("snapshotId",second).put("app","other");
        assertFalse(verified(calls,"title:Chapter 9"),"different app");
        view.put("app","reader");
        node(after.arguments()).put("app","unrelated");
        assertFalse(verified(calls,"title:Chapter 9"),"different selector");
        node(after.arguments()).put("app","reader");
        assertFalse(verified(List.of(before,action,after,call("uia_snapshot",NOT_FOUND)),"title:Chapter 9"));
        assertFalse(verified(List.of(before,action,after,call("window_input_action",SENT)),"title:Chapter 9"));
    }

    @Test void theSameAppAndExactTextInASiblingWindowDoNotProveTheGoal() throws Exception {
        var before=call("uia_snapshot",OBSERVED);
        var action=call("window_input_action",SENT);
        var after=call("uia_snapshot",OBSERVED);
        var calls=List.of(before,action,after);
        String sid="uia_0000000000000001",bid="win_0000000000000001";
        for (var c:List.of(before,after)) {
            node(c.arguments()).put("app","reader");
            node(c.result().path("data")).put("app","reader").put("title","Same title")
                    .put("bindingId",bid).put("snapshotId",c==before?sid:"uia_0000000000000002");
        }
        node(action.arguments()).put("binding_id",bid).put("snapshot_id",sid).put("action","click").put("ref","u1");
        var receipt=node(action.result()).putObject("data").put("snapshotId",sid).put("bindingId",bid)
            .put("status","SENT_UNVERIFIED").put("action","click").put("ref","u1")
            .put("targetState","TRACKED").put("transition","UNKNOWN");
        var view=node(after.result().path("data"));
        view.putArray("texts").add("Exact result");
        assertFalse(verified(calls,"text:Exact result"),"missing window evidence");
        var proof=view.putObject("reactionTo").put("snapshotId",sid).put("relation","DIFFERENT");
        assertFalse(verified(calls,"text:Exact result"));
        proof.put("relation","FOREGROUND").put("snapshotId","uia_fedcba9876543210");
        assertFalse(verified(calls,"text:Exact result"));
        proof.put("snapshotId",sid);
        assertTrue(verified(calls,"text:Exact result"));
        receipt.put("targetState","GONE").put("transition","WINDOW_GONE");
        assertFalse(verified(calls,"text:Exact result"));
    }

    @Test void goalFieldIsBoundedOptionalAndUnavailableOnInput() throws Exception {
        var args=JSON.createObjectNode().put("app","reader");
        assertNull(NativeToolSchema.validationError("uia_snapshot",args));
        assertNull(NativeToolSchema.validationError("uia_snapshot",args.putNull("goal_check")));
        for(String bad:List.of("some text", "text:  ", "text:\nnext", "range:Pos=NaN", "range:Pos=1.5x",
                "range:=4","text:"+"x".repeat(140)))
            assertNotNull(NativeToolSchema.validationError("uia_snapshot",args.put("goal_check",bad)),bad);
        assertNotNull(NativeToolSchema.validationError("uia_snapshot",args.put("goal_check",42)));
        assertNull(NativeToolSchema.validationError("uia_snapshot",args.put("goal_check","title:Chapter 9")));
        assertFalse(NativeToolSchema.function("window_input_action").at("/function/parameters/properties").has("goal_check"));
        assertFalse(NativeGoal.toolArgs("uia_snapshot",args).has("goal_check"));
        assertTrue(args.has("goal_check"),"original provider message retained");
    }

    @Test
    void everyCompletedShapeMapsToOneOutcome() throws Exception {
        var observedAfter = CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("uia_snapshot", OBSERVED), call("window_input_action", CLICKED), call("uia_snapshot", OBSERVED)), "DRIVE");
        assertEquals("UNVERIFIED", observedAfter.outcome());
        assertFalse(observedAfter.goalVerified(), "no initial goal");

        var notObserved = CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("uia_snapshot", OBSERVED), call("window_input_action", CLICKED)), "DRIVE");
        assertEquals("UNVERIFIED", notObserved.outcome());
        assertFalse(notObserved.goalVerified());

        var failedReadAfter = CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("window_input_action", SENT), call("uia_snapshot", NOT_FOUND)), "DRIVE");
        assertEquals("UNVERIFIED", failedReadAfter.outcome(), "a NOT_FOUND read does not observe the target");

        var answer = CoordinatorProjection.fromRun(run("COMPLETED"), null, List.of(call("uia_snapshot", OBSERVED)), "DRIVE");
        assertEquals("ANSWERED", answer.outcome());
        assertFalse(answer.goalVerified());

        assertNull(CoordinatorProjection.fromRun(run("EXECUTING"), null, List.of(), "DRIVE").outcome());
    }

    @Test
    void onlyTheActualAgentWindowReadbackCanCompleteAnOpen() throws Exception {
        String observed = "{\"status\":\"verified\",\"code\":\"AGENT_READBACK\",\"effectOccurred\":true,\"data\":{\"windowVerified\":true}}";
        for (String withoutEvidence : List.of(observed.replace("AGENT_READBACK", "SENT_UNVERIFIED"),
                observed.replace("verified", "unknown"), observed.replace("Verified\":true", "Verified\":false"),
                observed.replace("windowVerified", "unrelated"))) {
            assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                    List.of(call("open_application", withoutEvidence)), "DRIVE", false, "open").goalVerified());
        }
        var open = call("open_application", observed);
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("browser_open_in", observed)), "DRIVE", false, "open").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(open, call("window_input_action", SENT)), "DRIVE", false, "open").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("window_input_action", SENT), open), "DRIVE", false, "open").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("CANCELLED"), null, List.of(open), "DRIVE", false, "open").goalVerified());
    }

    @Test
    void noNonCompletedStateEverCarriesGoalVerified() throws Exception {
        var calls = new ArrayList<LoopStore.Call>(List.of(call("window_input_action", CLICKED), call("uia_snapshot", OBSERVED)));
        for (String state : List.of("QUEUED", "THINKING", "VALIDATING", "WAITING_APPROVAL", "EXECUTING", "WAITING_USER",
                "CANCELLED", "FAILED", "EXPIRED", "GUIDED_HELP")) {
            var p = CoordinatorProjection.fromRun(run(state), null, calls, "DRIVE");
            assertFalse(p.goalVerified(), state);
        }
        assertFalse(CoordinatorProjection.idle(UUID.randomUUID(), "DRIVE").goalVerified());
    }
}
