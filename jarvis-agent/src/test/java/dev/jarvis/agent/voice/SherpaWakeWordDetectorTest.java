package dev.jarvis.agent.voice;

import com.sun.management.OperatingSystemMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_KWS_MODEL", matches = ".+")
class SherpaWakeWordDetectorTest {
    @Test
    void spotsNexaWithThePinnedNativeModel() throws Exception {
        Path model = Path.of(System.getenv("JARVIS_TEST_KWS_MODEL"));
        Path wavs = Path.of(System.getenv("JARVIS_TEST_KWS_WAV_DIR"));
        List<Path> samples;
        try (var paths = Files.list(wavs)) {
            samples = paths.filter(path -> path.toString().endsWith(".wav")).sorted().toList();
        }
        int positives = 0;
        int detections = 0;
        int negatives = 0;
        int falseTriggers = 0;
        try (WakeWordDetector detector = new SherpaWakeWordDetector(model)) {
            for (Path wav : samples) {
                boolean expected = wav.getFileName().toString().startsWith("positive-");
                int hit = firstDetection(detector, wav);
                if (expected) {
                    positives++;
                    if (hit >= 0) {
                        detections++;
                    }
                } else {
                    negatives++;
                    if (hit >= 0) {
                        falseTriggers++;
                    }
                }
                System.out.printf("KWS WAV sample=%d expected=%s detectionAtMs=%d%n", positives + negatives, expected, hit);
            }
            System.out.printf("KWS WAV summary detected=%d/%d misses=%d falseTriggers=%d/%d%n",
                    detections, positives, positives - detections, falseTriggers, negatives);
            assertTrue(positives > 0 && negatives > 0, "Positive and negative WAV files required");
            assertTrue(detections > 0, "Pinned detector must recognize Nexa in a positive fixture");
            assertEquals(0, falseTriggers);
            measureSilence(detector);
            // A single hit is only a smoke test. Evaluate a full acceptance corpus separately.
            if (positives >= 20 && negatives >= 20) {
                assertTrue(100L * detections >= 95L * positives, "Wake recall below 95% on supplied fixtures");
            }
        }
    }

    private static int firstDetection(WakeWordDetector detector, Path wav) throws Exception {
        try (var audio = AudioSystem.getAudioInputStream(wav.toFile()); var stream = detector.openStream()) {
            var format = audio.getFormat();
            assertEquals(WakeWordDetector.SAMPLE_RATE, format.getSampleRate());
            assertEquals(1, format.getChannels());
            assertEquals(16, format.getSampleSizeInBits());
            assertFalse(format.isBigEndian());
            var samples = new short[WakeWordDetector.FRAME_SAMPLES];
            var pcm = new byte[samples.length * Short.BYTES];
            int consumed = 0;
            for (int count; (count = audio.readNBytes(pcm, 0, pcm.length)) != 0; ) {
                Arrays.fill(pcm, count, pcm.length, (byte) 0);
                MicrophoneCapture.decode(pcm, samples);
                consumed += count / Short.BYTES;
                if (stream.accept(samples)) {
                    return milliseconds(consumed);
                }
            }
            Arrays.fill(samples, (short) 0);
            for (int i = 0; i < 25; i++) {
                consumed += samples.length;
                if (stream.accept(samples)) {
                    return milliseconds(consumed);
                }
            }
            return -1;
        }
    }

    private static int milliseconds(int samples) {
        return samples * 1000 / WakeWordDetector.SAMPLE_RATE;
    }

    private static void measureSilence(WakeWordDetector detector) throws IOException, InterruptedException {
        var os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        var samples = new short[WakeWordDetector.FRAME_SAMPLES];
        try (var stream = detector.openStream()) {
            long cpuStart = os.getProcessCpuTime();
            long start = System.nanoTime();
            for (int frame = 0; frame < 156; frame++) {
                assertFalse(stream.accept(samples));
                Thread.sleep(32);
            }
            double cpu = (os.getProcessCpuTime() - cpuStart) * 100.0 / (System.nanoTime() - start);
            System.out.printf(Locale.ROOT, "KWS silence: CPU=%.2f%% of one core, workingSet=%d bytes%n",
                    cpu, WakeWordTrayWindowsTest.workingSet());
        } catch (IOException | InterruptedException unavailable) {
            throw unavailable;
        } catch (Exception unavailable) {
            throw new IOException("Could not measure Windows working set", unavailable);
        }
    }
}
