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

    @Test void onlyAnActualOwnerInterruptionCanProduceAPauseAndStopAlwaysWins() throws Exception {
        var waiting = run("WAITING_USER",9,2,"WAITING_USER");
        String interrupted = "{\"status\":\"waiting_user\",\"code\":\"WAITING_USER\",\"data\":{\"status\":\"USER_INTERVENED\"}}";
        var input = call("window_input_action","FINAL",interrupted);
        var skipped = call("window_input_action","FINAL","{\"status\":\"cancelled\",\"code\":\"NOT_EXECUTED\"}");
        var background = call("window_input_action","FINAL",interrupted.replace("USER_INTERVENED","BACKGROUND_UNSUPPORTED"));
        var projection = CoordinatorProjection.fromRun(waiting,null,List.of(input,skipped),"DRIVE");
        assertEquals("PAUSED_OWNER",projection.state());
        assertTrue(projection.canResume());
        assertFalse(CoordinatorProjection.fromRun(waiting,null,List.of(input,skipped),"DRIVE",true).canResume());
        for (var calls : List.of(List.of(input,background),List.of(call("uia_snapshot","FINAL",interrupted)),
                List.of(call("window_input_action","EXECUTING",interrupted)),List.of(background))) {
            assertEquals("WAIT_USER",CoordinatorProjection.fromRun(waiting,null,calls,"DRIVE").state());
        }
        var stopped = CoordinatorProjection.fromRun(run("CANCELLED",10,3,"WAITING_USER"),null,List.of(input),"DRIVE");
        assertEquals("STOPPED",stopped.state());
        assertFalse(stopped.canResume());
    }

    @Test void getAndPauseNegotiateLabelsWithoutChangingActionAuthority() throws Exception {
        var owner = UUID.randomUUID();
        var auth = new org.springframework.security.authentication.TestingAuthenticationToken(owner.toString(), null);
        var turns = org.mockito.Mockito.mock(AiTurns.class);
        var worker = org.mockito.Mockito.mock(AiWorker.class);
        var loops = org.mockito.Mockito.mock(LoopCoordinator.class);
        var controller = new ChatController(null, turns, null, worker, null, null, loops);
        var current = CoordinatorProjection.fromRun(run("EXECUTING", 5, 1, null), null,
                List.of(call("window_input_action", "EXECUTING", null)), "DRIVE", false, null, "Bấm nút tìm");
        var device = UUID.randomUUID();
        var conversation = UUID.randomUUID();
        var paused = CoordinatorProjection.fromRun(run("WAITING_USER", 6, 1, "OWNER_PAUSED"),
                null, List.of(), "DRIVE");
        org.mockito.Mockito.when(loops.projection(owner, conversation)).thenReturn(current);
        org.mockito.Mockito.when(turns.pause(owner, current.runId(), device)).thenReturn(paused);
        var latest = controller.projection(auth, conversation, "projection-v2").getBody();
        assertEquals("projection-v2", latest.schemaVersion());
        assertEquals("Bấm nút tìm", latest.actionLabel());
        for (String client : new String[]{null, "projection-v1", "projection-unknown"}) {
            var legacy = controller.projection(auth, conversation, client).getBody();
            assertEquals("projection-v1", legacy.schemaVersion());
            var expected = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.valueToTree(current);
            expected.remove("actionLabel");
            expected.put("schemaVersion", "projection-v1");
            assertEquals(expected, JSON.valueToTree(legacy));
        }
        var request = new ChatController.Pause(device);
        assertEquals("projection-v1", controller.pause(auth, current.runId(), request, null).schemaVersion());
        assertEquals(paused, controller.pause(auth, current.runId(), request, "projection-v2"));
    }

    @Test void actionLabelAppearsOnlyWhileExecuting() throws Exception {
        var executing = CoordinatorProjection.fromRun(
                run("EXECUTING", 4, 1, null), null,
                List.of(call("window_input_action", "EXECUTING", null)), "DRIVE", false, null, "Bấm nút tìm");
        assertEquals("EXECUTING", executing.state());
        assertEquals("Bấm nút tìm", executing.actionLabel());
        assertFalse(JSON.writeValueAsString(CoordinatorProjection.idle(UUID.randomUUID(), "DRIVE")).contains("actionLabel"));

        assertNull(CoordinatorProjection.fromRun(
                run("EXECUTING", 5, 1, null), null,
                List.of(call("uia_snapshot", "EXECUTING", null)), "DRIVE", false, null, "Đang đọc").actionLabel());
        assertNull(CoordinatorProjection.fromRun(
                run("EXECUTING", 6, 1, null), null,
                List.of(call("window_input_action", "FINAL", null)), "DRIVE", false, null, "Bấm nút tìm").actionLabel());
        assertNull(CoordinatorProjection.fromRun(
                run("CANCELLED", 7, 2, "CANCELLED"), null, List.of(), "DRIVE", false, null, "Bấm nút tìm").actionLabel());
        assertNull(CoordinatorProjection.fromRun(
                run("COMPLETED", 8, 2, null), null, List.of(), "DRIVE", false, null, "Bấm nút tìm").actionLabel());
        assertNull(CoordinatorProjection.fromRun(
                run("WAITING_USER", 9, 2, "OWNER_PAUSED"), null, List.of(), "DRIVE", false, null, "Bấm nút tìm").actionLabel());
    }
}
