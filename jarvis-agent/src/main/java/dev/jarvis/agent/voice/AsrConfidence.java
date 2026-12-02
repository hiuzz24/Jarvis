package dev.jarvis.agent.voice;

import com.fasterxml.jackson.databind.JsonNode;

/** Decides whether a Vosk result is trustworthy enough to be sent on as a command. Text is never logged. */
final class AsrConfidence {
    static final String PROPERTY = "jarvis.asr.minConfidence";
    static final double DEFAULT_MINIMUM = 0.55;
    /** A single word is the typical shape of a hallucination on noise, so it must be much more certain. */
    static final double SINGLE_WORD_MINIMUM = 0.80;

    private AsrConfidence() {}

    record Score(int words, double average) {}

    /** Average per-word confidence from a result produced with {@code setWords(true)}; 1.0 when no word data exists. */
    static Score score(JsonNode result) {
        JsonNode words = result.path("result");
        if (!words.isArray() || words.isEmpty()) {
            String text = result.path("text").asText("").strip();
            return new Score(text.isEmpty() ? 0 : text.split("\\s+").length, 1.0);
        }
        double sum = 0;
        int counted = 0;
        for (JsonNode word : words) {
            if (word.path("conf").isNumber()) {
                sum += Math.max(0, Math.min(1, word.path("conf").asDouble()));
                counted++;
            }
        }
        return new Score(words.size(), counted == 0 ? 1.0 : sum / counted);
    }

    static double minimum() {
        try {
            String raw = System.getProperty(PROPERTY);
            if (raw == null || raw.isBlank()) return DEFAULT_MINIMUM;
            return Math.max(0.0, Math.min(1.0, Double.parseDouble(raw.strip())));
        } catch (NumberFormatException invalid) {
            return DEFAULT_MINIMUM;
        }
    }

    static boolean acceptable(Score score, double minimum) {
        if (score.words() <= 0) return false;
        double required = score.words() == 1 ? Math.max(minimum, SINGLE_WORD_MINIMUM) : minimum;
        return score.average() >= required;
    }
}
