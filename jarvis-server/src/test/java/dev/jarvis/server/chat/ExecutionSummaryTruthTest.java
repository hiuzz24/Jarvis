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
    @Test void readOnlySuccessIsNotGoalCompletionAndUnknownIsNotRetried() {
        var calls=List.of(read("a","uia_snapshot","OK"));
        assertTrue(LoopCoordinator.summary(calls,null).contains("Chưa có bằng chứng"));
        assertTrue(LoopCoordinator.summary(calls,"UNKNOWN").contains("không tự bấm lại"));
        assertTrue(LoopCoordinator.summary(calls,"CLOUD_TOKEN_BUDGET").contains("trước khi hoàn tất"));
        assertTrue(LoopCoordinator.summary(List.of(),"NATIVE_NO_PROGRESS").contains("không tự lặp lại"));
    }
}
