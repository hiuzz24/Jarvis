package dev.jarvis.server.speech;

import org.junit.jupiter.api.Test;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class QwenTtsProviderTest {
    @Test void onlyAcceptsSingaporeWorkspaceHttpsHost() {
        assertNotNull(QwenTtsProvider.endpoint("https://workspace.ap-southeast-1.maas.aliyuncs.com/"));
        for(String url:new String[]{"http://workspace.ap-southeast-1.maas.aliyuncs.com", "https://localhost",
                "https://workspace.ap-southeast-1.maas.aliyuncs.com:443", "https://evil.com/", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
                "https://workspace.ap-southeast-1.maas.aliyuncs.com/path", "https://user@workspace.ap-southeast-1.maas.aliyuncs.com/"})
            assertNull(QwenTtsProvider.endpoint(url));
    }
    @Test void collectsOrderedSseChunksAndRequiresFinalMarkerAndWavHeader() throws Exception {
        var provider=new QwenTtsProvider("","");
        byte[] wav=java.util.HexFormat.of().parseHex(
                "52494646bfffff7f57415645666d74201000000001000100c05d000080bb000002001000646174619bffff7f0400");
        String event="data: {\"output\":{\"audio\":{\"data\":\""+Base64.getEncoder().encodeToString(wav)+"\"}}}\n\n";
        String end="data: {\"output\":{\"finish_reason\":\"stop\"},\"usage\":{\"input_tokens\":10,\"secret\":\"hidden\"}}\n\n";
        var audio=provider.parseEvents(event+end);
        var header=java.nio.ByteBuffer.wrap(audio.wav()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(38, header.getInt(4));
        assertEquals(2, header.getInt(40));
        assertEquals(10,audio.usage().path("input_tokens").asInt());
        assertFalse(audio.usage().has("secret"));
        assertThrows(TtsProvider.Failure.class,()->provider.parseEvents(event));
        assertThrows(TtsProvider.Failure.class,()->provider.parseEvents(end));
    }
}
