package dev.jarvis.shared.protocol;

import java.nio.ByteBuffer;
import java.util.UUID;

/** One bounded 16 kHz mono PCM16LE command. V2 contains no client transcript. */
public record VoiceAudio(UUID id, byte[] pcm) {
    public static final String CAPABILITY = "voice.cloud_asr_v2";
    public static final int MAX_PCM = 16000 * 2 * 15;
    private static final int HEADER = 17;
    // Never interpret a legacy transcript or error as PCM (v1 used 1 or 2 in this byte).
    private static final byte PCM_ONLY = 0;
    public static final int MAX_FRAME = HEADER + MAX_PCM;

    public VoiceAudio {
        if (id == null || pcm == null || pcm.length == 0 || pcm.length > MAX_PCM || pcm.length % 2 != 0)
            throw new IllegalArgumentException("Invalid voice recording");
    }

    public ByteBuffer encode() {
        return ByteBuffer.allocate(HEADER + pcm.length)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits())
                .put(PCM_ONLY).put(pcm).flip();
    }

    public static VoiceAudio decode(ByteBuffer source) {
        var frame = source.asReadOnlyBuffer();
        if (frame.remaining() < HEADER + 2 || frame.remaining() > MAX_FRAME)
            throw new IllegalArgumentException();
        UUID id = new UUID(frame.getLong(), frame.getLong());
        if (frame.get() != PCM_ONLY) throw new IllegalArgumentException();
        byte[] pcm = new byte[frame.remaining()];
        frame.get(pcm);
        return new VoiceAudio(id, pcm);
    }
}
