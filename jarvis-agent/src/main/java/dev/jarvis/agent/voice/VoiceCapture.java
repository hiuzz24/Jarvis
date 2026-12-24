package dev.jarvis.agent.voice;

import dev.jarvis.shared.protocol.VoiceAudio;
import dev.jarvis.shared.protocol.VoiceProtocol;
import javax.sound.sampled.*;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Single post-activation command. No recognizer, file or audio buffering in standby. */
public final class VoiceCapture implements AutoCloseable {
    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private static final int FRAME = 3200; // 100 ms
    private final Consumer<VoiceProtocol.Event> events;
    private final BooleanSupplier available;
    private final Consumer<VoiceAudio> audio;
    @FunctionalInterface interface Input { TargetDataLine openLine(AudioFormat format) throws LineUnavailableException; }
    private final Input microphone;
    private final AtomicBoolean active = new AtomicBoolean();
    private volatile TargetDataLine line;
    private volatile Thread worker;
    private volatile boolean closed;
    private volatile UUID session;

    public VoiceCapture(Consumer<VoiceProtocol.Event> events, BooleanSupplier available, Consumer<VoiceAudio> audio) {
        this(events, () -> available.getAsBoolean() && WindowsDesktop.unlocked(), audio, AudioInput::line);
    }

    VoiceCapture(Consumer<VoiceProtocol.Event> events, BooleanSupplier permitted, Consumer<VoiceAudio> audio, Input microphone) {
        this.microphone = microphone;
        this.audio = audio;
        this.events = events;
        this.available = permitted;
    }

    public static void logModels() {
        System.err.println("NEXA ASR: Groq Whisper via Server. Capture inputs=" + AudioInput.inputs().size());
    }

    public boolean active() { return active.get(); }

    public synchronized void start(UUID id, boolean allowed, Runnable relinquishWake) {
        if (closed) return;
        if (!allowed) {
            emit(id, "ERROR", "GROQ_CONSENT_REQUIRED");
            return;
        }
        if (worker != null && worker.isAlive()) {
            if (!id.equals(session)) emit(id, "ERROR", "VOICE_BUSY");
            return;
        }
        active.set(true);
        session = id;
        worker = Thread.ofVirtual().name("nexa-asr").start(() -> capture(id, relinquishWake));
    }

    private void emit(UUID id, String state, String code) {
        events.accept(new VoiceProtocol.Event(id, state, code));
    }

    private boolean permitted() { return active.get() && !closed && available.getAsBoolean(); }

    private void capture(UUID id, Runnable relinquishWake) {
        byte[] pcm = new byte[VoiceAudio.MAX_PCM];
        try {
            if (!permitted()) { emit(id, "ERROR", "VOICE_DEVICE_UNAVAILABLE"); return; }
            relinquishWake.run();
            if (!permitted()) { emit(id, "CANCELLED", ""); return; }
            int size = 0;
            var window = new SpeechWindow(Boolean.getBoolean("nexa.voice.fastEndpoint"));
            try (var input = microphone.openLine(FORMAT)) {
                line = input;
                input.open(FORMAT, 16000);
                if (!permitted()) { emit(id, "CANCELLED", ""); return; }
                input.start();
                long end = System.nanoTime() + 15_000_000_000L;
                emit(id, "LISTENING", "");
                while (permitted() && System.nanoTime() < end && size + FRAME <= pcm.length) {
                    if (input.available() < FRAME) { Thread.sleep(10); continue; }
                    if (input.read(pcm, size, FRAME) != FRAME) {
                        emit(id, "ERROR", "MICROPHONE_UNAVAILABLE");
                        return;
                    }
                    double energy = 0;
                    for (int i = size; i < size + FRAME; i += 2) {
                        short value = (short)((pcm[i] & 255) | (pcm[i+1] << 8));
                        energy += (double)value * value;
                    }
                    size += FRAME;
                    double rms = Math.sqrt(energy / (FRAME / 2)) / 32768.0;
                    AudioInput.level(rms);
                    // Only during consented capture. No PCM or transcript in this indicator.
                    if (size % (FRAME * 5) == 0 && permitted()) {
                        int level = Math.clamp((AudioInput.level() + 60) / 5, 0, 9);
                        emit(id, "PARTIAL", "LEVEL_" + level);
                    }
                    if (window.add(rms)) break;
                }
            } finally {
                line = null;
                AudioInput.clearLevel();
            }
            if (!permitted()) { emit(id, "CANCELLED", ""); return; }
            if (!window.voiced()) { emit(id, "ERROR", "NO_SPEECH"); return; }
            audio.accept(new VoiceAudio(id, Arrays.copyOf(pcm, size)));
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            emit(id, "CANCELLED", "");
        } catch (LineUnavailableException | SecurityException denied) {
            emit(id, "ERROR", "MICROPHONE_UNAVAILABLE");
        } catch (RuntimeException | LinkageError failed) {
            if (active.get()) emit(id, "ERROR", "ASR_RECOGNITION_FAILED");
            else emit(id, "CANCELLED", "");
        } finally {
            Arrays.fill(pcm, (byte)0);
            active.set(false);
        }
    }

    public synchronized void cancel(UUID id) {
        if (id != null && !id.equals(session)) return;
        active.set(false);
        var input = line;
        if (input != null) input.close();
        if (worker != null) worker.interrupt();
    }

    @Override public synchronized void close() { closed = true; cancel(null); }
}
