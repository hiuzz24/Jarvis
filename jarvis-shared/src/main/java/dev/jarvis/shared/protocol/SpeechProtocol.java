package dev.jarvis.shared.protocol;

import java.util.UUID;
import java.util.Set;

/** Bounded WAV transfer on the paired socket. No URLs, paths or credentials reach the Agent. */
public final class SpeechProtocol {
    public static final String CAPABILITY = "speech_output_v8";
    public static final int MAX_BYTES = 4_000_000;
    public static final int CHUNK_BYTES = 1800;
    private SpeechProtocol() {}

    public record Begin(UUID id, int bytes, String sha256, int volume) implements AgentProtocol.Message {
        public Begin {
            if (id == null || bytes < 44 || bytes > MAX_BYTES || sha256 == null
                    || !sha256.matches("[a-f0-9]{64}") || volume < 0 || volume > 100)
                throw new IllegalArgumentException("Invalid speech header");
        }
    }
    public record Chunk(UUID id, int sequence, String data, boolean last) implements AgentProtocol.Message {
        public Chunk {
            if (id == null || sequence < 0 || sequence > MAX_BYTES / CHUNK_BYTES + 1 || data == null
                    || data.length() > 2400 || !data.matches("[A-Za-z0-9+/]+={0,2}"))
                throw new IllegalArgumentException("Invalid speech chunk");
        }
    }
    public record Stop(UUID id) implements AgentProtocol.Message {}
    public record Status(UUID id, String state) implements AgentProtocol.Message {
        public Status {
            if (id == null || !Set.of("RECEIVING", "SPEAKING", "FINISHED", "STOPPED", "AUDIO_INVALID",
                    "AUDIO_TIMEOUT", "PLAYBACK_FAILED", "PLAYBACK_UNAVAILABLE").contains(state))
                throw new IllegalArgumentException("Invalid speech status");
        }
    }
}
