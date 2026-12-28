package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 1135 Stop run e75d5531: uia_snapshot, window_vision_read, then type on the UIA ref was refused as a stale binding. */
class BindingAfterVisionReadTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private int n;

    private LoopStore.Call call(String code, JsonNode args, ObjectNode result) {
        return new LoopStore.Call("c" + n, n++, code, args, "fp" + n, "t", "FINAL", java.util.UUID.randomUUID(), result);
    }
    private LoopStore.Call uia(String id, boolean focused, String focus) {
        var r = JSON.createObjectNode().put("status", "verified").put("code", "AGENT_READBACK");
        var d = r.putObject("data").put("status", "OK").put("bindingId", "win_" + id).put("snapshotId", "uia_" + id);
        if (focus != null) d.put("focus", focus);
        var ref = d.putArray("refs").addObject().put("r", "u1").put("k", "document").put("n", "Text editor");
        if (focused) ref.put("f", true);
        return call("uia_snapshot", JSON.createObjectNode().put("app", "notepad"), r);
    }
    private LoopStore.Call vision(String id) {
        var r = JSON.createObjectNode().put("status", "verified").put("code", "AGENT_READBACK");
        r.putObject("data").put("status", "VERIFIED").put("bindingId", "win_" + id).put("snapshotId", "uia_" + id);
        return call("window_vision_read", JSON.createObjectNode().put("app", "notepad"), r);
    }
    private LoopStore.Call click() {
        return call("window_input_action", JSON.createObjectNode().put("action", "click"),
                JSON.createObjectNode().put("status", "unknown").put("code", "SENT_UNVERIFIED"));
    }
    private static ObjectNode type(String id) {
        return JSON.createObjectNode().put("binding_id", "win_" + id).put("snapshot_id", "uia_" + id).put("ref", "u1")
                .put("action", "type").put("effect_class", "LOCAL_UI").put("text", "hello");
    }

    @Test
    void aVisionReadAfterAUiaSnapshotLeavesBothUsableUntilTheNextInput() {
        var calls = List.of(uia("a", true, "MATCHED"), vision("b"));
        var active = LoopCoordinator.latestVerifiedUiaSnapshot(calls);
        assertTrue(active.matches("win_b", "uia_b"), "newest");
        assertTrue(active.matches("win_a", "uia_a"), "the UIA snapshot before the read-only vision read");
        assertEquals("win_b", active.bindingId());
        assertFalse(LoopCoordinator.observedFocusMissing(calls, type("a")));
        var after = new java.util.ArrayList<>(calls);
        after.add(click());
        assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(after), "any dispatched input retires both");
    }

    @Test
    void aNewerUiaSnapshotStillRetiresTheOlderOne() {
        var active = LoopCoordinator.latestVerifiedUiaSnapshot(List.of(uia("a", true, null), uia("c", true, null)));
        assertFalse(active.matches("win_a", "uia_a"));
        assertTrue(active.matches("win_c", "uia_c"));
    }

    @Test
    void repairHintsNameTheCurrentObservationOrWhyFocusIsMissing() {
        var stale = JSON.createObjectNode();
        LoopCoordinator.repairHint(stale, "$.binding_id:stale_or_missing", List.of(uia("a", false, null), click(), uia("d", false, null)), type("a"));
        assertEquals("win_d", stale.path("activeObservation").path("bindingId").asText());
        assertEquals("uia_snapshot", stale.path("nextObservation").asText());

        var calls = List.of(uia("e", false, "OTHER_PROCESS"));
        assertFalse(LoopCoordinator.observedFocusMissing(calls,type("e")));
        ((com.fasterxml.jackson.databind.node.ObjectNode)calls.getFirst().result().at("/data/refs/0")).put("noBounds",true);
        assertTrue(LoopCoordinator.observedFocusMissing(calls, type("e")));
        var focus = JSON.createObjectNode();
        LoopCoordinator.repairHint(focus, "$.ref:editor_or_focus_required", calls, type("e"));
        assertEquals("OTHER_PROCESS", focus.path("focusEvidence").asText());
        assertFalse(focus.path("focusedRefObserved").asBoolean(true));
    }

    @Test void selectAllOfAnEditNeedsItsOwnFreshFocusAndSubmitNeedsReadableRef() {
        for (String chord : List.of("ctrl+a", "Control + A", "vk_0x11+vk_0x41")) {
            var all = type("z").put("action", "hotkey").put("text", chord);
            assertTrue(LoopCoordinator.observedFocusMissing(List.of(uia("z", false, null)), all));
            assertFalse(LoopCoordinator.observedFocusMissing(List.of(uia("z", true, "MATCHED")), all));
            assertTrue(LoopCoordinator.observedFocusMissing(List.of(uia("z", true, "MATCHED")), all.put("ref", "u2")));
        }
        var image = type("z").put("x", 20).put("y", 10);
        assertFalse(LoopCoordinator.observedFocusMissing(List.of(vision("z")), image));
        assertTrue(LoopCoordinator.observedFocusMissing(List.of(vision("z")), image.put("action", "type_and_submit")));
        var list = uia("z", false, null);
        ((com.fasterxml.jackson.databind.node.ObjectNode)list.result().at("/data/refs/0")).put("k", "list");
        assertFalse(LoopCoordinator.observedFocusMissing(List.of(list), type("z").put("action", "hotkey").put("text", "ctrl+a")));
    }
}
