package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic regressions for the two saved user failures; no provider or desktop input. */
class ExecutionSummaryTruthTest {
    private static LoopStore.Call read(String id, String tool, String outcome) {
        var json=AgentProtocol.mapper();
        var result=json.createObjectNode().put("status","verified");
        result.putObject("data").put("status",outcome).put("effectOccurred",false);
        return new LoopStore.Call(id,0,tool,json.createObjectNode(),"","","FINAL",null,result);
    }
    @Test void authenticatedNegativeReadbacksNeverBecomeCompletedSteps() {
        var calls=List.of(read("a","list_open_windows","OK"),
                read("b","uia_snapshot","AMBIGUOUS"),read("c","uia_snapshot","OK"),
                read("d","uia_snapshot","NOT_FOUND"));
        var text=LoopCoordinator.summary(calls,"NATIVE_NO_PROGRESS");
        assertTrue(text.startsWith("Chưa hoàn tất:"));
        assertTrue(text.contains("cửa sổ đích"));
        assertFalse(text.contains("4/4"));
        assertFalse(text.contains("đã xác minh"));
        assertTrue(LoopCoordinator.needsVisibleEvidence(calls,"Đã mở ứng dụng."));
    }
    @Test void ambiguousTypingTargetCannotBeReportedAsTwoSuccessfulSteps() {
        var text=LoopCoordinator.summary(List.of(read("a","list_open_windows","OK"),
                read("b","uia_snapshot","AMBIGUOUS")),"NATIVE_NO_PROGRESS");
        assertTrue(text.contains("tránh thao tác nhầm"));
        assertFalse(text.contains("2/2"));
    }
    /** 1135 Edge run f072b1f8 reached the goal but only answered "no evidence yet". */
    @Test void theOwnerSeesWhatWasObservedAfterTheLastEffectAndNothingWithoutIt() {
        var json=AgentProtocol.mapper();
        var click=json.createObjectNode().put("status","unknown").put("code","SENT_UNVERIFIED").put("effectOccurred","unknown");
        var effect=new LoopStore.Call("e",0,"window_input_action",json.createObjectNode(),"","","FINAL",null,click);
        var seen=json.createObjectNode().put("status","verified").put("effectOccurred",false);
        seen.putObject("data").put("status","VERIFIED").put("title","Vietnam - Wikipedia").put("description","Có, tiêu đề **History** hiển thị.");
        var look=new LoopStore.Call("l",1,"window_vision_read",json.createObjectNode(),"","","FINAL",null,seen);
        assertEquals("Quan sát sau thao tác cuối, cửa sổ \"Vietnam - Wikipedia\": Có, tiêu đề History hiển thị.",
                LoopCoordinator.observedOutcome(List.of(effect,look)));
        assertNull(LoopCoordinator.observedOutcome(List.of(look,effect)));
        var read=json.createObjectNode().put("status","verified").put("effectOccurred",false);
        var window=read.putObject("data").put("status","OK").put("title","Calculator");
        var snap=new LoopStore.Call("s",1,"uia_snapshot",json.createObjectNode(),"","","FINAL",null,read);
        assertEquals("Quan sát sau thao tác cuối, cửa sổ \"Calculator\": đang mở.",LoopCoordinator.observedOutcome(List.of(effect,snap)));
        window.putArray("texts").add("Calculator").add("Display is 6,000");
        assertEquals("Quan sát sau thao tác cuối, cửa sổ \"Calculator\": Calculator · Display is 6,000",LoopCoordinator.observedOutcome(List.of(effect,snap)));
        assertFalse(LoopCoordinator.needsVisibleEvidence(List.of(effect,snap),"Máy tính hiển thị 6.000."));
        assertTrue(LoopCoordinator.needsVisibleEvidence(List.of(snap,effect),"Máy tính hiển thị 6.000."),"nothing was observed after the last action");
        window.put("status","NOT_FOUND");
        assertNull(LoopCoordinator.observedOutcome(List.of(effect,snap)));
        assertNull(LoopCoordinator.observedOutcome(List.of(look)));
    }
    @Test void readOnlySuccessIsNotGoalCompletionAndUnresolvedEffectsAreReportedStopped() {
        var calls=List.of(read("a","uia_snapshot","OK"));
        assertTrue(LoopCoordinator.summary(calls,null).contains("Chưa có bằng chứng"));
        for (String status : List.of("UNKNOWN", "SENT_UNVERIFIED")) {
            String stopped = LoopCoordinator.summary(calls, status);
            assertTrue(stopped.endsWith("Chưa xác minh được kết quả. NEXA đã dừng."), stopped);
            assertFalse(stopped.contains("đã hoàn tất"));
        }
        assertTrue(LoopCoordinator.summary(calls,"CLOUD_TOKEN_BUDGET").contains("trước khi hoàn tất"));
        assertTrue(LoopCoordinator.summary(List.of(),"NATIVE_NO_PROGRESS").contains("không tự lặp lại"));
    }
}
