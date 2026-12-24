package dev.jarvis.server.devices;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VoiceStatusTest {
    private static VoiceBridge.View view(String state, String transcript, long at) {
        return new VoiceBridge.View(UUID.randomUUID(), UUID.randomUUID(), state, transcript, at);
    }

    @Test
    void neverExposesTranscriptAndOnlyKeepsWellFormedErrorCodes() {
        assertNull(VoiceBridge.observe(null, 1000));
        var final_ = VoiceBridge.observe(view("FINAL", "mở youtube ở brave", 400), 1000);
        assertEquals("FINAL", final_.state());
        assertEquals(600, final_.ageMs());
        assertNull(final_.errorCode());
        assertFalse(final_.toString().contains("youtube"));

        assertEquals("ASR_UNAVAILABLE", VoiceBridge.observe(view("ERROR", "ASR_UNAVAILABLE", 0), 5).errorCode());
        assertNull(VoiceBridge.observe(view("ERROR", "C:\\Users\\x\\secret path", 0), 5).errorCode());
        assertNull(VoiceBridge.observe(view("ERROR", "mở youtube", 0), 5).errorCode());
        assertEquals(0, VoiceBridge.observe(view("LISTENING", "", 2000), 1000).ageMs());
    }
}
