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

    @Test
    void everyCompletedShapeMapsToOneOutcome() throws Exception {
        var observedAfter = CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("uia_snapshot", OBSERVED), call("window_input_action", CLICKED), call("uia_snapshot", OBSERVED)), "DRIVE");
        assertEquals("VERIFIED", observedAfter.outcome());
        assertTrue(observedAfter.goalVerified());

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
                    List.of(call("open_application", withoutEvidence)), "DRIVE").goalVerified());
        }
        var open = call("open_application", observed);
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("browser_open_in", observed)), "DRIVE").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(open, call("window_input_action", SENT)), "DRIVE").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("COMPLETED"), null,
                List.of(call("window_input_action", SENT), open), "DRIVE").goalVerified());
        assertFalse(CoordinatorProjection.fromRun(run("CANCELLED"), null, List.of(open), "DRIVE").goalVerified());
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
