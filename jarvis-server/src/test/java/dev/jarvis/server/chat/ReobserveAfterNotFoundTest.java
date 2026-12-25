package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 1135 Edge run 5f2a72c0 stopped NATIVE_NO_PROGRESS while the window opened by a Taskbar click was not up yet. */
class ReobserveAfterNotFoundTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private int n;

    private LoopStore.Call read(String code, String fp, String dataStatus) {
        var result = JSON.createObjectNode().put("status", "verified").put("code", "AGENT_READBACK");
        result.putObject("data").put("status", dataStatus);
        return new LoopStore.Call("c" + n, n++, code, JSON.createObjectNode().put("app", "x"), fp, "t", "FINAL", null, result);
    }

    @Test
    void oneIdenticalReReadAfterNotFoundOrAmbiguousIsAllowedAndTheThirdIsNot() {
        for (String status : List.of("NOT_FOUND", "AMBIGUOUS", "UNAVAILABLE")) {
            var calls = new ArrayList<LoopStore.Call>();
            calls.add(read("uia_snapshot", "fp-" + status, status));
            assertFalse(LoopCoordinator.isNoProgressDuplicate(calls, "uia_snapshot", "fp-" + status), status);
            calls.add(read("uia_snapshot", "fp-" + status, status));
            assertTrue(LoopCoordinator.isNoProgressDuplicate(calls, "uia_snapshot", "fp-" + status), "third identical read: " + status);
        }
    }

    /** 1135 REAL-04 run 0c5e07f6: the page was still loading when the model looked again. */
    @Test
    void afterAnInputTheWindowIsReadAgainWhileItKeepsChangingAndNoLonger() {
        var calls = new ArrayList<LoopStore.Call>();
        calls.add(read("window_input_action", "fp-click", "SENT_UNVERIFIED"));
        for (String title : List.of("New tab", "Just a moment...", "Museum")) {
            var c = read("uia_snapshot", "fp", "OK");
            ((com.fasterxml.jackson.databind.node.ObjectNode) c.result().path("data")).put("title", title).put("snapshotId", "s" + n);
            calls.add(c);
            assertFalse(LoopCoordinator.isNoProgressDuplicate(calls, "uia_snapshot", "fp"), title);
        }
        var same = read("uia_snapshot", "fp", "OK");
        ((com.fasterxml.jackson.databind.node.ObjectNode) same.result().path("data")).put("title", "Museum").put("snapshotId", "s" + n);
        calls.add(same);
        assertTrue(LoopCoordinator.isNoProgressDuplicate(calls, "uia_snapshot", "fp"), "two equal reads in a row are no progress");
    }

    @Test
    void anIdenticalReReadOfASuccessfulObservationIsStillNoProgress() {
        var calls = List.of(read("uia_snapshot", "fp-ok", "OK"));
        assertTrue(LoopCoordinator.isNoProgressDuplicate(calls, "uia_snapshot", "fp-ok"));
        var vision = List.of(read("window_vision_read", "fp-v", "AMBIGUOUS"));
        assertFalse(LoopCoordinator.isNoProgressDuplicate(vision, "window_vision_read", "fp-v"));
    }
}
