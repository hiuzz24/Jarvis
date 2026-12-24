package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CoordinatorProjectionTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static LoopStore.Run run(String state, long rev, long epoch, String handoffReason) {
        return new LoopStore.Run(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                state, rev, epoch, 1, 1, OffsetDateTime.now().plusMinutes(2),
                Set.of("uia_snapshot", "window_input_action"), Set.of(), false,
                NativePrompt.VERSION, NativeToolSchema.VERSION, handoffReason, 0, null, 1);
    }

    private static LoopStore.Call call(String code, String state, String resultJson) throws Exception {
        return new LoopStore.Call(
                "call-1", 0, code, JSON.readTree("{}"), "fp", "target", state,
                UUID.randomUUID(), resultJson == null ? null : JSON.readTree(resultJson));
    }

    @Test
    void mapsAllDistinctCoordinatorStatesWithoutConflatingWaitingUserAndExecuting() throws Exception {
        assertEquals("IDLE", CoordinatorProjection.idle(UUID.randomUUID(), "BACKGROUND").state());
        assertEquals("DECIDING", CoordinatorProjection.fromRun(run("THINKING", 2, 1, null), null, List.of(), "BACKGROUND").state());
        assertEquals("OBSERVING", CoordinatorProjection.fromRun(run("EXECUTING", 3, 1, null), null,
                List.of(call("uia_snapshot", "EXECUTING", null)), "BACKGROUND").state());
        assertEquals("EXECUTING", CoordinatorProjection.fromRun(run("EXECUTING", 4, 1, null), null,
                List.of(call("window_input_action", "EXECUTING", null)), "DRIVE").state());
        assertEquals("VERIFYING", CoordinatorProjection.fromRun(run("EXECUTING", 5, 1, null), null,
                List.of(call("window_input_action", "FINAL", null)), "DRIVE").state());

        var approval = CoordinatorProjection.fromRun(run("WAITING_APPROVAL", 6, 1, null), null,
                List.of(call("window_input_action", "WAITING_APPROVAL", null)), "DRIVE");
        assertEquals("WAIT_APPROVAL", approval.state());
        assertTrue(approval.approvalPending());
        assertTrue(approval.canStop());

        var ownerPause = CoordinatorProjection.fromRun(run("WAITING_USER", 7, 1, "USER_INTERVENED"), null, List.of(), "DRIVE");
        assertEquals("PAUSED_OWNER", ownerPause.state());
        assertTrue(ownerPause.canResume());

        var blocked = CoordinatorProjection.fromRun(run("WAITING_USER", 8, 1, "PRIVATE"), null, List.of(), "BACKGROUND");
        assertEquals("BLOCKED", blocked.state());
        assertFalse(blocked.canResume());

        var waitUser = CoordinatorProjection.fromRun(run("WAITING_USER", 9, 1, "CLARIFICATION"), null, List.of(), "BACKGROUND");
        assertEquals("WAIT_USER", waitUser.state());
        assertTrue(waitUser.canResume());

        var stopped = CoordinatorProjection.fromRun(run("CANCELLED", 10, 2, "CANCELLED"), null, List.of(), "DRIVE");
        assertEquals("STOPPED", stopped.state());
        assertEquals(2L, stopped.epoch());
        assertFalse(stopped.canStop());

        var unknown = CoordinatorProjection.fromRun(run("FAILED", 11, 2, "DISPATCH_INTERRUPTED"), null,
                List.of(call("window_input_action", "FINAL", "{\"status\":\"UNKNOWN\",\"effectOccurred\":\"unknown\",\"verification\":\"NONE\"}")), "DRIVE");
        assertEquals("UNKNOWN", unknown.state());
        assertEquals("unknown", unknown.effectStatus());

        var partial = CoordinatorProjection.fromRun(run("FAILED", 12, 2, "NATIVE_BATCH_STOPPED"), null, List.of(), "DRIVE");
        assertEquals("PARTIAL", partial.state());

        var done = CoordinatorProjection.fromRun(run("COMPLETED", 13, 2, null), null, List.of(), "DRIVE");
        assertEquals("COMPLETED", done.state());
        assertEquals(CoordinatorProjection.SCHEMA_VERSION, done.schemaVersion());
    }
}
