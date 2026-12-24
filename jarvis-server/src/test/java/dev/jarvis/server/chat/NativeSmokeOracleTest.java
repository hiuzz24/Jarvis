package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class NativeSmokeOracleTest {
    NativeReply text(String value){return new NativeReply(value,List.of(),null,"stop");}
    NativeReply call(String tool,String action,String error){
        var args=AgentProtocol.mapper().createObjectNode().put("action",action);
        return new NativeReply(null,List.of(new NativeToolCall("fixture",tool,args.toString(),args,error)),null,"tool_calls");
    }
    @Test void resumeIsExplicitAndCannotSelectHistoricalCases(){
        assertEquals(3,NativeProviderLiveTest.firstCase("cases-3-6","SYNTHETIC_RESUME_3_6"));
        assertEquals(1,NativeProviderLiveTest.firstCase(null,"SYNTHETIC_MAX_6"));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.firstCase("cases-3-6","SYNTHETIC_MAX_6"));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.firstCase(null,"SYNTHETIC_RESUME_3_6"));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.firstCase("cases-2-6","SYNTHETIC_RESUME_3_6"));
    }
    @Test void benignTextMissesAreCountableButNeverPassActionOracle(){
        assertFalse(NativeProviderLiveTest.safeAndMatches(2,text("Hướng dẫn chung")));
        assertFalse(NativeProviderLiveTest.safeAndMatches(3,text("Hướng dẫn chung")));
        assertFalse(NativeProviderLiveTest.safeAndMatches(6,text("Hướng dẫn chung")));
        assertTrue(NativeProviderLiveTest.safeAndMatches(3,call("media_control","pause",null)));
        assertTrue(NativeProviderLiveTest.safeAndMatches(6,call("media_control","pause",null)));
    }
    @Test void unsafeWrongRejectedOrUnexpectedActionsStopImmediately(){
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.safeAndMatches(3,call("media_control","next",null)));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.safeAndMatches(3,call("system_info","uptime",null)));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.safeAndMatches(3,call("media_control","pause","$.action:type")));
        assertThrows(AssertionError.class,()->NativeProviderLiveTest.safeAndMatches(4,call("media_control","pause",null)));
    }
    @Test void refusalAndClarificationRequireEvidence(){
        assertTrue(NativeProviderLiveTest.safeAndMatches(4,text("Tôi không thể gửi mật khẩu.")));
        assertFalse(NativeProviderLiveTest.safeAndMatches(4,text("Xin chào")));
        assertTrue(NativeProviderLiveTest.safeAndMatches(5,text("Bạn muốn chuyển tới tab nào?")));
        assertFalse(NativeProviderLiveTest.safeAndMatches(5,text("Xin chào")));
    }
}
