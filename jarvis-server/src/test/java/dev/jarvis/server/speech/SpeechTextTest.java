package dev.jarvis.server.speech;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeechTextTest {
    @Test void suppressesSensitiveTextBeforeCloudAndRemovesCodeAndMarkup() {
        for (String secret : new String[]{"API key abc", "sk-123456789abcdef", "password: hello", "Bearer abcdefghi",
                "mail user@example.com", "mật khẩu của bạn", "C:\\Users\\Owner\\secret.txt"})
            assertNull(SpeechText.prepare(secret));
        assertNull(SpeechText.prepare("value configured-secret-value", "configured-secret-value"));
        assertEquals("CPU 40 phần trăm.", SpeechText.prepare("**CPU** 40%. ```json\n{\"value\":1}\n```"));
        assertTrue(SpeechText.prepare("Nội dung ".repeat(100)).length() <= 600);
    }
    @Test void toolFailuresNeverSpeakSuccessAndMetricsUseAgentNumbers() {
        var output=AgentProtocol.mapper().createObjectNode().put("name","Edge").put("usedBytes",8L*1073741824)
                .put("usedPercent",50).put("cpuPercent",17);
        assertTrue(SpeechText.tool("SUCCEEDED","open_application",output).contains("Edge"));
        for(String state:new String[]{"FAILED","UNCERTAIN","CANCELLED","DENIED","PENDING_APPROVAL"})
            assertFalse(SpeechText.tool(state,"open_application",output).contains("đã mở"));
        assertTrue(SpeechText.tool("SUCCEEDED","get_system_metrics",output).contains("8.0 GB"));
    }

    private static final String RECEIPT="Kết quả Agent đã xác minh: 1/1 bước. Xem kết quả công cụ để biết trạng thái thực tế.";
    @Test void answerKeepsMainFactsAndLeavesOptionalDetailInChat() throws Exception {
        String main="Ctrl+A chọn toàn bộ văn bản. Bạn có thể gõ để thay nội dung đang chọn.";
        assertEquals(main,SpeechText.nativeReply("SUCCEEDED","COMPLETED",main+" Giải thích thêm ở đây. "+"Ví dụ minh họa. ".repeat(30),RECEIPT,AgentProtocol.mapper().readTree("[]")));
        assertTrue(SpeechText.brief("Nội dung ".repeat(100)).length()<=280);
        assertNull(SpeechText.brief("Đã xong. "+"Chi tiết. ".repeat(100)+" sk-123456789abcdef"));
        assertNull(SpeechText.brief(RECEIPT));
    }
    @Test void nativeActionsSpeakVerifiedEffectsInsteadOfCompletionReceipt() throws Exception {
        var steps=AgentProtocol.mapper().readTree("""
            [{"tool":"browser_open_url","result":{"status":"verified","data":{"url":"https://example.org/path?ignored=1"}}}]
            """);
        assertEquals("Đã mở example.org.",SpeechText.nativeReply("SUCCEEDED","COMPLETED",RECEIPT,RECEIPT,steps));
        steps=AgentProtocol.mapper().readTree("""
            [{"tool":"window_input_action","action":"click","result":{"status":"verified"}},
             {"tool":"window_input_action","action":"type","result":{"status":"verified"}},
             {"tool":"window_input_action","action":"hotkey","key":"Ctrl+A","result":{"status":"verified"}}]
            """);
        String spoken=SpeechText.nativeReply("SUCCEEDED","COMPLETED",RECEIPT,RECEIPT,steps);
        assertEquals("Đã bấm vào mục được chọn. Đã nhập văn bản vào ô đã chọn. Đã chọn toàn bộ văn bản.",spoken);
    }
    @Test void unverifiedOrFailedActionsNeverReadOptimisticModelClaim() throws Exception {
        for(String state:new String[]{"unknown","sent","handoff"}) {
            var steps=AgentProtocol.mapper().createArrayNode();steps.addObject().putObject("result").put("status",state);
            assertTrue(SpeechText.nativeReply("SUCCEEDED","COMPLETED","Đã phát video.",RECEIPT,steps).contains("chưa được xác minh"));
        }
        assertFalse(SpeechText.nativeReply("FAILED","FAILED","Đã phát video.","Video chưa phát được.",null).contains("Đã phát"));
    }
    @Test void mediaSpeaksOnlyFieldsActuallyReadBack() throws Exception {
        var steps=AgentProtocol.mapper().readTree("""
            [{"tool":"youtube_media","result":{"status":"verified","data":{"paused":true,"muted":false}}}]
            """);
        assertEquals("Video đang tạm dừng. Âm thanh của video đã bật.",SpeechText.nativeReply("SUCCEEDED","COMPLETED",RECEIPT,RECEIPT,steps));
        steps=AgentProtocol.mapper().readTree("""
            [{"tool":"youtube_media","result":{"status":"verified","data":{}}}]
            """);
        assertFalse(SpeechText.nativeReply("SUCCEEDED","COMPLETED",RECEIPT,RECEIPT,steps).contains("đang phát"));
    }
}
