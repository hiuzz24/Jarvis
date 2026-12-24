package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.VoiceAudio;
import java.nio.ByteBuffer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceAudioTest {
    @Test void onlyBoundedPcmAndSessionIdAreTransported() {
        UUID id=UUID.randomUUID();
        byte[] pcm=new byte[VoiceAudio.MAX_PCM];
        pcm[0]=17;
        var frame=new VoiceAudio(id,pcm).encode();
        assertEquals(VoiceAudio.MAX_FRAME,frame.remaining());
        var decoded=VoiceAudio.decode(frame);
        assertEquals(id,decoded.id());
        assertArrayEquals(pcm,decoded.pcm());
        assertThrows(IllegalArgumentException.class,()->new VoiceAudio(id,new byte[1]));
        assertThrows(IllegalArgumentException.class,()->new VoiceAudio(id,new byte[0]));
        assertThrows(IllegalArgumentException.class,()->new VoiceAudio(id,new byte[VoiceAudio.MAX_PCM+2]));
        assertThrows(IllegalArgumentException.class,()->VoiceAudio.decode(ByteBuffer.allocate(18)));
        for(byte legacy:new byte[]{1,2}) {
            frame.put(16,legacy);
            assertThrows(IllegalArgumentException.class,()->VoiceAudio.decode(frame));
        }
    }
}
