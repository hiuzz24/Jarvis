package dev.jarvis.agent.voice;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

final class SherpaWakeWordDetector implements WakeWordDetector {
    static final String MODEL = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01";
    private static final String SUFFIX = "-epoch-12-avg-2-chunk-16-left-64.int8.onnx";
    private static final String KEYWORDS = "/wake-word/nexa.txt";
    private static final List<String> REQUIRED = List.of("encoder" + SUFFIX, "decoder" + SUFFIX, "joiner" + SUFFIX,
            "tokens.txt");

    private final KeywordSpotter spotter;

    static boolean available(Path directory) {
        return REQUIRED.stream().allMatch(file -> Files.isRegularFile(directory.resolve(file)));
    }

    SherpaWakeWordDetector(Path directory) {
        if (!available(directory)) {
            throw new IllegalArgumentException("Wake word model files are missing");
        }
        var transducer = OnlineTransducerModelConfig.builder()
                .setEncoder(directory.resolve("encoder" + SUFFIX).toString())
                .setDecoder(directory.resolve("decoder" + SUFFIX).toString())
                .setJoiner(directory.resolve("joiner" + SUFFIX).toString()).build();
        var model = OnlineModelConfig.builder().setTransducer(transducer)
                .setTokens(directory.resolve("tokens.txt").toString())
                .setProvider("cpu").setNumThreads(1).setDebug(false).build();
        var features = FeatureConfig.builder().setSampleRate(SAMPLE_RATE).setFeatureDim(80).build();
        spotter = loadSpotter(model, features);
    }

    private static KeywordSpotter loadSpotter(OnlineModelConfig model, FeatureConfig features) {
        // The JNI constructor reads the keyword file synchronously.
        try (var keywords = SherpaWakeWordDetector.class.getResourceAsStream(KEYWORDS)) {
            if (keywords == null) throw new IOException("Missing Nexa keyword resource");
            Path file = Files.createTempFile("nexa-keyword-", ".txt");
            try {
                Files.copy(keywords, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return new KeywordSpotter(KeywordSpotterConfig.builder()
                        .setFeatureConfig(features).setOnlineModelConfig(model)
                        .setKeywordsFile(file.toString())
                        .setMaxActivePaths(8).setNumTrailingBlanks(1)
                        .setKeywordsScore(1.0f).setKeywordsThreshold(0.25f).build());
            } finally {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException locked) {
                    file.toFile().deleteOnExit();
                }
            }
        } catch (IOException unavailable) {
            throw new UncheckedIOException("Unable to load the Nexa wake keyword", unavailable);
        }
    }

    @Override
    public Stream openStream() {
        return new DetectionStream(spotter.createStream());
    }

    @Override
    public void close() {
        spotter.release();
    }

    private final class DetectionStream implements Stream {
        private final OnlineStream stream;
        private final float[] waveform = new float[FRAME_SAMPLES];

        private DetectionStream(OnlineStream stream) {
            this.stream = stream;
        }

        @Override
        public boolean accept(short[] pcm) {
            if (pcm.length != waveform.length) {
                throw new IllegalArgumentException("Unexpected wake word PCM frame length");
            }
            try {
                for (int i = 0; i < pcm.length; i++) {
                    waveform[i] = pcm[i] / 32768.0f;
                }
                stream.acceptWaveform(waveform, SAMPLE_RATE);
                while (spotter.isReady(stream)) {
                    spotter.decode(stream);
                    if ("NEXA".equals(spotter.getResult(stream).getKeyword())) {
                        spotter.reset(stream);
                        return true;
                    }
                }
                return false;
            } finally {
                Arrays.fill(waveform, 0);
            }
        }

        @Override
        public void close() {
            stream.release();
        }
    }
}
