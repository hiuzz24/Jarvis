package dev.jarvis.server.speech;
import static org.junit.jupiter.api.Assertions.*;
import static dev.jarvis.server.speech.RvcVoice.Tone.*;
import org.junit.jupiter.api.Test;

class RvcVoiceTest {
    @Test void cuesAndPrecedence() {
        assertEquals(GENTLE,RvcVoice.tone(false,false,"Chào anh."));
        assertEquals(PLAYFUL,RvcVoice.tone(false,false,"Thật sao?!"));
        assertEquals(PLAYFUL,RvcVoice.tone(false,false,"😏"));
        assertEquals(REPORT,RvcVoice.tone(false,true,"😏"));
        assertEquals(SERIOUS,RvcVoice.tone(true,true,"😏"));
        assertEquals(SERIOUS,RvcVoice.tone(false,false,"⚠️"));
    }
    @Test void workerBundled() {
        assertNotNull(RvcVoice.class.getResource("/rvc22.py"));
    }
}
