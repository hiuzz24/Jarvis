package dev.jarvis.agent.voice;

import org.junit.jupiter.api.Test;
import javax.sound.sampled.*;
import static org.junit.jupiter.api.Assertions.*;

class MicrophoneSettingsTest {
    @Test void commandMeterClearsAndNeverShowsAnIdleReading() {
        AudioInput.clearLevel();
        assertTrue(AudioInput.level() < -80);
        AudioInput.level(.1);
        assertEquals(-20, AudioInput.level());
        AudioInput.level(0);
        assertEquals(-80, AudioInput.level());
        AudioInput.clearLevel();
        assertTrue(AudioInput.level() < -80);
    }

    @Test void selectedDeviceIsSessionLocalAndNeverFallsBackSilently() {
        var old = System.getProperty("jarvis.microphone.name");
        try {
            AudioInput.select("unavailable-" + java.util.UUID.randomUUID());
            assertTrue(AudioInput.selected().startsWith("unavailable-"));
            assertThrows(LineUnavailableException.class,
                () -> AudioInput.line(new AudioFormat(16000,16,1,true,false)));
            assertEquals(old,System.getProperty("jarvis.microphone.name"));
        } finally {
            AudioInput.select(null);
        }
    }
}
