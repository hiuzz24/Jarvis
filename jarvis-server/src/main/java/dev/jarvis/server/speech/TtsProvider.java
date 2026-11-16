package dev.jarvis.server.speech;

import com.fasterxml.jackson.databind.JsonNode;

interface TtsProvider {
    Audio synthesize(String text, String voice, double speed) throws Exception;
    boolean available();
    record Audio(byte[] wav, JsonNode usage) {}
    final class Failure extends Exception {
        final String code;
        Failure(String code) { super(code); this.code = code; }
    }
}
