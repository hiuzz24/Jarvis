package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 1135 Stop run fcf96896 asked for the same refused key 14 times, each time bound to a new snapshot. */
class RepeatedRefusalTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static LoopStore.Call key(int n, String key, String code) {
        var args = JSON.createObjectNode().put("binding_id", "win_" + n).put("snapshot_id", "uia_" + n)
                .put("ref", "u1").put("action", "hotkey").put("text", key);
        return new LoopStore.Call("c" + n, n, "window_input_action", args, "fp" + n, "t", "FINAL", null,
                JSON.createObjectNode().put("status", "failed").put("code", code));
    }

    @Test
    void aNewSnapshotDoesNotHideThatTheSameStepWasAlreadyRefused() {
        var now = key(9, "win", "PENDING");
        assertEquals(2, LoopCoordinator.sameRefusals(List.of(key(1, "win", "STALE_UIA_SNAPSHOT"),
                key(2, "win", "STALE_UIA_SNAPSHOT"), now), now, "STALE_UIA_SNAPSHOT"));
        assertEquals(0, LoopCoordinator.sameRefusals(List.of(key(1, "esc", "STALE_UIA_SNAPSHOT"),
                key(2, "win", "AGENT_READBACK"), now), now, "STALE_UIA_SNAPSHOT"));
    }
}
