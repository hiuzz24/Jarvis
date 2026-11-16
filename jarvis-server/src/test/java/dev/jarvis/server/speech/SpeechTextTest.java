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
}
