package dev.jarvis.server.devices;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QwenAsrTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void formatsAudioForMultilingualRecognition() throws Exception {
        byte[] pcm = {1, 2, 3, 4};
        var payload = json.valueToTree(QwenAsr.payload(pcm));
        assertEquals("qwen3-asr-flash", payload.path("model").asText());
        assertFalse(payload.path("asr_options").has("language"));
        var content = payload.path("messages").path(0).path("content").path(0);
        assertEquals("input_audio", content.path("type").asText());
        String uri = content.path("input_audio").path("data").asText();
        assertTrue(uri.startsWith("data:audio/wav;base64,"));
        byte[] wav = Base64.getDecoder().decode(uri.substring(uri.indexOf(',') + 1));
        var header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, header.getShort(22));
        assertEquals(16000, header.getInt(24));
        assertEquals(16, header.getShort(34));
        assertEquals(4, header.getInt(40));
        assertArrayEquals(pcm, java.util.Arrays.copyOfRange(wav, 44, wav.length));
        assertEquals("mở YouTube ở Brave", QwenAsr.transcript(json.readTree(
                "{\"choices\":[{\"message\":{\"content\":\"mở YouTube ở Brave\"}}]}")));
        assertEquals("", QwenAsr.transcript(json.readTree("{\"error\":{}}")));
    }

    @Test void usesOnlyTheSingaporeWorkspaceRoute() {
        assertEquals("/compatible-mode/v1/chat/completions",
                QwenAsr.endpoint("https://workspace.ap-southeast-1.maas.aliyuncs.com").getPath());
        assertNull(QwenAsr.endpoint("https://workspace.ap-southeast-1.maas.aliyuncs.com.example.org"));
        assertNull(QwenAsr.endpoint("https://workspace.ap-southeast-1.maas.aliyuncs.com?x=y"));
        assertNull(QwenAsr.endpoint("http://workspace.ap-southeast-1.maas.aliyuncs.com"));
    }
}
