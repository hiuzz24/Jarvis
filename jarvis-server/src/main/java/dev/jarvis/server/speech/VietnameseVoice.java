package dev.jarvis.server.speech;

import com.k2fsa.sherpa.onnx.*;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.*;
import java.nio.file.*;
import javax.sound.sampled.*;
import dev.jarvis.shared.protocol.SpeechProtocol;
import org.springframework.stereotype.Component;

/** Local VAIS1000 (CC BY 4.0), Piper voice by Michael Hansen, via Sherpa ONNX.
 * https://huggingface.co/rhasspy/piper-voices/blob/main/vi/vi_VN/vais1000/medium/MODEL_CARD */
@Component
final class VietnameseVoice implements TtsProvider {
    private final Path root = Path.of(System.getProperty("nexa.voice.models", ".local/voice-models"))
        .resolve("vits-piper-vi_VN-vais1000-medium-int8").toAbsolutePath();
    private final Path model = root.resolve("vi_VN-vais1000-medium.onnx");
    private final Path tokens = root.resolve("tokens.txt");
    private final Path data = root.resolve("espeak-ng-data");
    private OfflineTts engine;
    private final RvcVoice rvc = new RvcVoice();
    boolean rvcEnabled() { return rvc.available(); }

    Audio contextual(String text, String voice, double speed, RvcVoice.Tone tone) throws Exception {
        if (rvcEnabled()) {
            try { return rvc.speak(text,speed,tone); }
            catch (IOException failure) {
                org.slf4j.LoggerFactory.getLogger(VietnameseVoice.class).warn("RVC unavailable, using local Piper");
                Audio backup=synthesize(text,voice,speed);
                return new Audio(backup.wav(),JsonNodeFactory.instance.objectNode().put("local",true)
                    .put("engine","vais1000").put("fallback",true));
            }
        }
        return synthesize(text,voice,speed);
    }

    public boolean available() {
        return rvcEnabled() || piperAvailable();
    }
    private boolean piperAvailable() {
        return System.getProperty("os.name").startsWith("Windows") && Files.isRegularFile(model)
            && Files.isRegularFile(tokens) && Files.isRegularFile(data.resolve("phondata"));
    }

    @Override public synchronized Audio synthesize(String text, String voice, double speed) throws Exception {
        if (!piperAvailable()) throw new Failure("TTS_DISABLED");
        try {
            if (engine == null) {
                var vits = OfflineTtsVitsModelConfig.builder().setModel(model.toString())
                    .setTokens(tokens.toString()).setDataDir(data.toString()).build();
                var config = OfflineTtsModelConfig.builder().setVits(vits).build();
                engine = new OfflineTts(OfflineTtsConfig.builder().setModel(config).build());
            }
            var audio = engine.generate(text, 0, (float)speed);
            return new Audio(wav(audio.getSamples(), audio.getSampleRate()),
                JsonNodeFactory.instance.objectNode().put("local",true));
        } catch (LinkageError error) { throw new Failure("TTS_UNAVAILABLE"); }
    }

    static byte[] wav(float[] samples, int rate) throws Exception {
        if (rate <= 0 || samples.length == 0) throw new Failure("EMPTY_AUDIO");
        long frames = samples.length * 24000L / rate;
        if (frames < 1 || frames * 2 + 44 > SpeechProtocol.MAX_BYTES) throw new Failure("AUDIO_TOO_LONG");
        var pcm = java.nio.ByteBuffer.allocate((int)frames * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i=0; i<frames; i++) {
            double x = i * (double)rate / 24000;
            int j = (int)x;
            double y = samples[j] + (x-j)*(samples[Math.min(j+1,samples.length-1)]-samples[j]);
            pcm.putShort((short)Math.round(Math.max(-1,Math.min(1,y))*32767));
        }
        var format = new AudioFormat(24000,16,1,true,false);
        try (var input = new AudioInputStream(new ByteArrayInputStream(pcm.array()), format, frames)) {
            var out = new ByteArrayOutputStream();
            AudioSystem.write(input, AudioFileFormat.Type.WAVE, out);
            return out.toByteArray();
        }
    }

    @jakarta.annotation.PreDestroy synchronized void close() {
        rvc.close();
        if (engine != null) { engine.release(); engine = null; }
    }
}
