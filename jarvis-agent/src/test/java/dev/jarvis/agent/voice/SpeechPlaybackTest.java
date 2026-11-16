package dev.jarvis.agent.voice;

import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.security.MessageDigest;
import static org.junit.jupiter.api.Assertions.*;

class SpeechPlaybackTest {
    @Test void rejectsMissingOutOfOrderAndCorruptChunksWithoutPlayback() throws Exception {
        var id=UUID.randomUUID();var states=new ArrayList<SpeechProtocol.Status>();
        byte[] bytes=new byte[44];
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        try(var playback=new SpeechPlayback()) {
            var header=new SpeechProtocol.Begin(id,44,hash,50);
            assertTrue(AgentProtocol.mapper().writeValueAsBytes(new SpeechProtocol.Chunk(id,0,
                    Base64.getEncoder().encodeToString(new byte[1800]),false)).length<4096);
            playback.receive(header,states::add);
            playback.receive(new SpeechProtocol.Chunk(id,1,Base64.getEncoder().encodeToString(bytes),true),states::add);
            assertEquals(List.of("RECEIVING","AUDIO_INVALID"),states.stream().map(SpeechProtocol.Status::state).toList());
            playback.receive(header,states::add);assertEquals(2,states.size()); // repeated transfer ID never replays
            assertThrows(Exception.class,()->SpeechPlayback.decode(bytes));
        }
    }
}
