package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ToolResults;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CandidateStopProjectionAndNetworkBlockTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static LoopStore.Run run(String state) {
        return new LoopStore.Run(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), state,
                1L, 1L, 0, 0, OffsetDateTime.now().plusMinutes(5),
                Set.of("window_input_action"), Set.of(), false,
                "native-v1.36", "native-tools-v1.33");
    }

    private static LoopStore.Call call(ObjectNode result) {
        return new LoopStore.Call("c1", 0, "window_input_action", JSON.createObjectNode(), "fp", "tgt", "FINAL", null, result);
    }

    @Test
    void cancelledRunProjectsStoppingWhileFencePendingThenStoppedOnceHalted() {
        LoopStore.Run r = run("CANCELLED");
        CoordinatorProjection stopping = CoordinatorProjection.fromRun(r, null, List.of(), "DRIVE", true);
        assertEquals("STOPPING", stopping.state());
        assertEquals("AWAITING_AGENT_QUIESCENCE", stopping.reasonCode());
        assertFalse(stopping.canStop());
        assertFalse(stopping.canResume());

        CoordinatorProjection stopped = CoordinatorProjection.fromRun(r, null, List.of(), "DRIVE", false);
        assertEquals("STOPPED", stopped.state());
        assertFalse(stopped.canStop());
        assertFalse(stopped.canResume());
    }

    @Test
    void stopFailedResultProjectsFailedAndPreventsClearingFence() {
        ObjectNode stopFail = JSON.createObjectNode()
                .put("status", "STOP_FAILED")
                .put("reason", "STOP_UNQUIESCED")
                .put("operationStillAlive", true);
        LoopStore.Run r = run("CANCELLED");
        CoordinatorProjection failed = CoordinatorProjection.fromRun(r, null, List.of(call(stopFail)), "DRIVE", true);
        assertEquals("FAILED", failed.state());
        assertEquals("STOP_FAILED", failed.reasonCode());
        assertFalse(failed.canResume());

        ToolProtocol.Result agentResult = new ToolProtocol.Result(
                UUID.randomUUID(), new ToolProtocol.Output(stopFail), null);
        assertTrue(ToolResults.reportsStopUnquiesced(agentResult));

        ObjectNode cleanCancel = JSON.createObjectNode()
                .put("status", "CANCELLED")
                .put("reason", "CANCELLED")
                .put("effectOccurred", "false")
                .put("verification", "NONE");
        ToolProtocol.Result cleanResult = new ToolProtocol.Result(
                UUID.randomUUID(), new ToolProtocol.Output(cleanCancel), null);
        assertFalse(ToolResults.reportsStopUnquiesced(cleanResult));
    }

    @Test
    void candidateCloudBlockRejectsMissingOrNonLoopbackStubWithZeroNetworkCalls() {
        DeepSeekSettings settings = new DeepSeekSettings("sk-fake-never-used-1234567890");
        AiSettings ai = new AiSettings(null);
        HttpClient failHttp = HttpClient.newHttpClient();
        DeepSeekCloudProvider provider = new DeepSeekCloudProvider(settings, ai, JSON, failHttp);

        // Block enabled with NO stub URL -> immediately fails closed
        provider.configureCandidateMode(true, "");
        assertFalse(provider.status(DeepSeekCloudProvider.MODEL).available());
        AiProvider.Failure f1 = assertThrows(AiProvider.Failure.class, () ->
                provider.requestNative(List.of(NativeMessage.user("hello")), Set.of()));
        assertEquals("CLOUD_MODEL_BLOCKED_IN_CANDIDATE", f1.code());

        // Block enabled with NON-loopback URL -> immediately rejected
        provider.configureCandidateMode(true, "https://api.deepseek.com/beta/chat/completions");
        assertFalse(provider.status(DeepSeekCloudProvider.MODEL).available());
        AiProvider.Failure f2 = assertThrows(AiProvider.Failure.class, () ->
                provider.requestNative(List.of(NativeMessage.user("hello")), Set.of()));
        assertEquals("CLOUD_MODEL_BLOCKED_IN_CANDIDATE", f2.code());

        AiProvider.Failure f3 = assertThrows(AiProvider.Failure.class, () ->
                provider.describeImage("what is visible?", new byte[]{1, 2, 3}));
        assertEquals("CLOUD_MODEL_BLOCKED_IN_CANDIDATE", f3.code());

        // Block enabled with loopback URL -> reported available without cloud key
        provider.configureCandidateMode(true, "http://127.0.0.1:18089/chat/completions");
        assertTrue(provider.status(DeepSeekCloudProvider.MODEL).available());
    }
}
