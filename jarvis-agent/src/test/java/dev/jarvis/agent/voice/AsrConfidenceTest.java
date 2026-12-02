package dev.jarvis.agent.voice;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AsrConfidenceTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static AsrConfidence.Score score(String json) throws Exception {
        return AsrConfidence.score(JSON.readTree(json));
    }

    @Test
    void averagesPerWordConfidenceAndCountsWords() throws Exception {
        var s = score("{\"text\":\"mở youtube\",\"result\":[{\"word\":\"mở\",\"conf\":1.0},{\"word\":\"youtube\",\"conf\":0.5}]}");
        assertEquals(2, s.words());
        assertEquals(0.75, s.average(), 1e-9);
    }

    @Test
    void withoutWordDataItDoesNotInventAFailure() throws Exception {
        var s = score("{\"text\":\"mở youtube ở brave\"}");
        assertEquals(4, s.words());
        assertEquals(1.0, s.average(), 1e-9);
        assertEquals(0, score("{\"text\":\"\"}").words());
    }

    @Test
    void rejectsDoubtfulAndEmptyResultsAndDemandsMoreForASingleWord() throws Exception {
        double min = AsrConfidence.DEFAULT_MINIMUM;
        assertTrue(AsrConfidence.acceptable(score("{\"result\":[{\"conf\":0.9},{\"conf\":0.8}]}"), min));
        assertFalse(AsrConfidence.acceptable(score("{\"result\":[{\"conf\":0.4},{\"conf\":0.5}]}"), min));
        // one word at 0.7 would pass the normal minimum but is the typical shape of noise "giúp"
        assertFalse(AsrConfidence.acceptable(score("{\"result\":[{\"conf\":0.7}]}"), min));
        assertTrue(AsrConfidence.acceptable(score("{\"result\":[{\"conf\":0.95}]}"), min));
        assertFalse(AsrConfidence.acceptable(new AsrConfidence.Score(0, 1.0), min));
    }

    @Test
    void minimumIsConfigurableAndClamped() {
        String old = System.getProperty(AsrConfidence.PROPERTY);
        try {
            System.clearProperty(AsrConfidence.PROPERTY);
            assertEquals(AsrConfidence.DEFAULT_MINIMUM, AsrConfidence.minimum());
            System.setProperty(AsrConfidence.PROPERTY, "0.7");
            assertEquals(0.7, AsrConfidence.minimum(), 1e-9);
            System.setProperty(AsrConfidence.PROPERTY, "7");
            assertEquals(1.0, AsrConfidence.minimum(), 1e-9);
            System.setProperty(AsrConfidence.PROPERTY, "abc");
            assertEquals(AsrConfidence.DEFAULT_MINIMUM, AsrConfidence.minimum());
        } finally {
            if (old == null) System.clearProperty(AsrConfidence.PROPERTY); else System.setProperty(AsrConfidence.PROPERTY, old);
        }
    }
}
