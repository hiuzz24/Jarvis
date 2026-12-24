package dev.jarvis.agent.voice;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class MicrophoneCapture implements WakeWordController.Capture {
    private final WakeWordDetector.Stream stream;
    private final TargetDataLine line;
    private final short[] samples = new short[WakeWordDetector.FRAME_SAMPLES];
    private final byte[] pcm = new byte[samples.length * Short.BYTES];

    private MicrophoneCapture(WakeWordDetector.Stream stream, TargetDataLine line) {
        this.stream = stream;
        this.line = line;
    }

    static WakeWordController.OpenCapture using(Supplier<WakeWordDetector> model) {
        return new WakeWordController.OpenCapture() {
            private WakeWordDetector detector;

            @Override
            public WakeWordController.Capture open(BooleanSupplier allowed) throws LineUnavailableException {
                if (!allowed.getAsBoolean()) {
                    return null;
                }
                if (detector == null) {
                    detector = model.get();
                }
                return MicrophoneCapture.open(detector, allowed);
            }

            @Override
            public void close() {
                if (detector != null) {
                    WakeWordDetector previous = detector;
                    detector = null;
                    previous.close();
                }
            }
        };
    }

    private static MicrophoneCapture open(WakeWordDetector detector, BooleanSupplier allowed)
            throws LineUnavailableException {
        if (!allowed.getAsBoolean()) {
            return null;
        }
        var format = new AudioFormat(WakeWordDetector.SAMPLE_RATE, 16, 1, true, false);
        TargetDataLine line = AudioInput.line(format);
        WakeWordDetector.Stream stream = null;
        boolean started = false;
        try {
            line.open(format, WakeWordDetector.FRAME_SAMPLES * Short.BYTES * 4);
            stream = detector.openStream();
            if (!allowed.getAsBoolean()) {
                return null;
            }
            var capture = new MicrophoneCapture(stream, line);
            line.start();
            started = true;
            return capture;
        } finally {
            if (!started) {
                close(line, stream);
            }
        }
    }

    @Override
    public boolean detected(BooleanSupplier allowed) {
        // Windows DirectAudio marks a capture line running only after the first read.
        if (!line.isOpen()) {
            throw new IllegalStateException("Microphone stopped");
        }
        if (line.available() < pcm.length || !allowed.getAsBoolean()) {
            return false;
        }
        try {
            int count = line.read(pcm, 0, pcm.length);
            if (count != pcm.length || !allowed.getAsBoolean()) {
                return false;
            }
            decode(pcm, samples);
            double energy = 0;
            for (short sample : samples) energy += (double)sample * sample;
            AudioInput.level(Math.sqrt(energy / samples.length) / 32768.0);
            return stream.accept(samples);
        } finally {
            Arrays.fill(pcm, (byte) 0);
            Arrays.fill(samples, (short) 0);
        }
    }

    static void decode(byte[] pcm, short[] samples) {
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
        }
    }

    @Override
    public void close() {
        AudioInput.clearLevel();
        close(line, stream);
    }

    private static void close(TargetDataLine line, WakeWordDetector.Stream stream) {
        try {
            line.close();
        } finally {
            if (stream != null) {
                stream.close();
            }
        }
    }
}
