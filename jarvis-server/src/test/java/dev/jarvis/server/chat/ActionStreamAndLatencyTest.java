package dev.jarvis.server.chat;

import dev.jarvis.server.chat.ActionStreamEvaluator.GateState;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ActionStreamAndLatencyTest {

    @Test
    void actionStreamEvaluatorBlocksIncompleteDeltasInvalidArgsAndDependentStepsUntilVerified() {
        var evaluator = new ActionStreamEvaluator();
        var authorized = Set.of("uia_snapshot", ToolCatalog.WINDOW_INPUT_ACTION);

        // 1. Partial streamed JSON delta MUST NOT execute
        evaluator.onToolDelta("c1", "uia_snapshot", "{\"app\": \"Fix");
        assertEquals(GateState.PENDING_INCOMPLETE,
                evaluator.evaluate("c1", false, authorized, (t, a) -> true).state());
        assertEquals(GateState.PENDING_INCOMPLETE,
                evaluator.evaluate("c1", true, authorized, (t, a) -> true).state());

        // 2. Complete valid JSON passes schema + policy -> READY
        evaluator.onToolDelta("c1", null, "ture.exe\"}");
        var snapEval = evaluator.evaluate("c1", true, authorized, (t, a) -> true);
        assertEquals(GateState.READY_FOR_APPROVAL_OR_DISPATCH, snapEval.state());

        // 3. Dependent window_input_action arrives in same stream BEFORE uia_snapshot is verified -> BLOCKED!
        evaluator.onToolDelta("c2", ToolCatalog.WINDOW_INPUT_ACTION,
                "{\"binding_id\":\"win_0123456789abcdef\",\"snapshot_id\":\"uia_fedcba9876543210\",\"ref\":\"u1\",\"action\":\"click\",\"effect_class\":\"LOCAL_UI\",\"text\":\"\"}");
        var blocked = evaluator.evaluate("c2", true, authorized, (t, a) -> true);
        assertEquals(GateState.BLOCKED_ON_PRIOR_VERIFICATION, blocked.state());

        // 4. After uia_snapshot verified receipt arrives -> c2 becomes READY (still subject to Approval!)
        evaluator.markPriorStepVerified("uia_snapshot");
        var ready = evaluator.evaluate("c2", true, authorized, (t, a) -> true);
        assertEquals(GateState.READY_FOR_APPROVAL_OR_DISPATCH, ready.state());

        // 5. Policy denial blocks even valid complete calls
        evaluator.markPriorStepVerified(ToolCatalog.WINDOW_INPUT_ACTION);
        evaluator.onToolDelta("c3", ToolCatalog.WINDOW_INPUT_ACTION,
                "{\"binding_id\":\"win_0123456789abcdef\",\"snapshot_id\":\"uia_fedcba9876543210\",\"ref\":\"u1\",\"action\":\"click\",\"effect_class\":\"LOCAL_UI\",\"text\":\"\"}");
        assertEquals(GateState.REJECTED_UNAUTHORIZED,
                evaluator.evaluate("c3", true, authorized, (t, a) -> false).state());
    }

    @Test
    void loopLatencyMetricsTracksEachStageIndependentlyWithoutContent() {
        var metrics = new LoopLatencyMetrics();
        UUID runId = UUID.randomUUID();
        metrics.recordObservation(runId, 145);
        metrics.recordModel(runId, 820);
        metrics.recordValidationApproval(runId, 35);
        metrics.recordDispatch(runId, 110);
        metrics.recordVerification(runId, 90);

        var snap = metrics.snapshot(runId);
        assertEquals(145, snap.observationMs());
        assertEquals(820, snap.modelMs());
        assertEquals(35, snap.validationApprovalMs());
        assertEquals(110, snap.dispatchMs());
        assertEquals(90, snap.verificationMs());
        assertEquals(1200, snap.totalTrackedMs());

        var finished = metrics.finishAndRemove(runId);
        assertEquals(1200, finished.totalTrackedMs());
        assertEquals(0, metrics.snapshot(runId).totalTrackedMs());
    }
}
