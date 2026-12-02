package dev.jarvis.agent.voice;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class VoiceModelPathTest {
    @Test
    void explicitAsrPropertyWinsAndIsAbsolute() {
        Path p = VoiceCapture.resolveModel("models/vosk", "D:/x/.local/wake-models/w");
        assertTrue(p.isAbsolute());
        assertTrue(p.endsWith(Path.of("models", "vosk")));
    }

    @Test
    void derivesAsrFolderFromTheWakeModelLocation() {
        Path p = VoiceCapture.resolveModel(null, "D:/jarvis/.local/wake-models/sherpa");
        assertEquals(Path.of("D:/jarvis/.local/asr-models/" + VoiceCapture.MODEL).toAbsolutePath().normalize(), p);
        assertEquals(p, VoiceCapture.resolveModel("  ", "D:/jarvis/.local/wake-models/sherpa"));
    }

    @Test
    void fallsBackToTheOldRelativeDefaultMadeAbsolute() {
        Path expected = Path.of(".local", "asr-models", VoiceCapture.MODEL).toAbsolutePath().normalize();
        assertEquals(expected, VoiceCapture.resolveModel(null, null));
        assertEquals(expected, VoiceCapture.resolveModel("", "D:/somewhere/else/model"));
    }
}
