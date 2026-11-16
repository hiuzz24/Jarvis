package dev.jarvis.server.speech;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.SpeechProtocol;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Official Qwen-Audio HTTP SSE API, distinct from Chat Completions. */
@Component
final class QwenTtsProvider implements TtsProvider {
    static final String MODEL = "qwen-audio-3.1-tts-flash";
    static final List<String> VOICES = List.of("longanhuan_v3.1", "longanlingxin_v3.1", "xunanchuan_v3.1");
    private final URI endpoint;
    private final String key;
    private final ObjectMapper json = AgentProtocol.mapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    QwenTtsProvider(@Value("${QWEN_TTS_BASE_URL:}") String base,
            @Value("${QWEN_TTS_API_KEY:${QWEN_API_KEY:}}") String key) {
        this.endpoint = endpoint(base);
        this.key = key == null ? "" : key.strip();
    }

    static URI endpoint(String base) {
        try {
            URI uri = URI.create(base.strip());
            if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getPort() != -1
                    || uri.getQuery() != null || uri.getFragment() != null || uri.getHost() == null
                    || !uri.getHost().matches("[a-zA-Z0-9-]+\\.ap-southeast-1\\.maas\\.aliyuncs\\.com")
                    || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) return null;
            return uri.resolve("/api/v1/services/audio/tts/SpeechSynthesizer");
        } catch (RuntimeException invalid) { return null; }
    }

    @Override public boolean available() { return endpoint != null && key != null && key.matches("[!-~]{12,256}"); }

    @Override public Audio synthesize(String text, String voice, double speed) throws Exception {
        if (!available()) throw new Failure("TTS_CONFIG_INVALID");
        if (text.isBlank() || text.length() > 600 || !VOICES.contains(voice) || speed < 0.5 || speed > 2)
            throw new Failure("TTS_INPUT_INVALID");
        var input = Map.of("text", text, "voice", voice, "format", "wav", "sample_rate", 24000,
                "rate", speed, "language_hints", List.of("vi"), "instruction", "Speak Vietnamese clearly and naturally.");
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(40))
                .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .header("X-DashScope-SSE", "enable")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of("model", MODEL, "input", input))))
                .build();
        var responseFuture = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        try {
            var response = responseFuture.get(42, TimeUnit.SECONDS);
            try (var body = response.body()) {
                if (response.statusCode() != 200) throw new Failure(switch (response.statusCode()) {
                    case 401, 403 -> "TTS_AUTH";
                    case 402 -> "TTS_QUOTA";
                    case 429 -> "TTS_RATE_LIMIT_OR_QUOTA";
                    default -> "TTS_CLOUD_UNAVAILABLE";
                });
                var reader = new FutureTask<>(() -> body.readNBytes(10_000_001));
                Thread.ofVirtual().name("tts-response").start(reader);
                byte[] bytes;
                try { bytes = reader.get(42, TimeUnit.SECONDS); }
                finally { reader.cancel(true); }
                if (bytes.length > 10_000_000) throw new Failure("TTS_AUDIO_TOO_LARGE");
                return parseEvents(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (TimeoutException timeout) { throw new Failure("TTS_TIMEOUT"); }
        finally { responseFuture.cancel(true); }
    }

    Audio parseEvents(String body) throws Exception {
        var audio = new ByteArrayOutputStream();
        JsonNode usage = json.createObjectNode();
        boolean finished = false;
        for (String event : body.replace("\r\n", "\n").split("\n\n")) {
            String data = event.lines().filter(line -> line.startsWith("data:"))
                    .map(line -> line.substring(5).stripLeading()).collect(java.util.stream.Collectors.joining("\n"));
            if (data.isBlank()) continue;
            var value = json.readTree(data);
            if (value.hasNonNull("code")) {
                String code = value.path("code").asText().toLowerCase(Locale.ROOT);
                throw new Failure(code.contains("quota") ? "TTS_QUOTA" : "TTS_RESPONSE_INVALID");
            }
            String chunk = value.path("output").path("audio").path("data").asText("");
            if (!chunk.isEmpty()) {
                byte[] bytes = Base64.getDecoder().decode(chunk);
                if (audio.size() + bytes.length > SpeechProtocol.MAX_BYTES) throw new Failure("TTS_AUDIO_TOO_LARGE");
                audio.write(bytes);
            }
            if (value.path("usage").isObject()) {
                var clean = json.createObjectNode();
                for (String field : List.of("input_tokens", "output_tokens", "total_tokens", "characters"))
                    if (value.path("usage").path(field).isIntegralNumber()) clean.set(field, value.path("usage").get(field));
                usage = clean;
            }
            if ("stop".equals(value.path("output").path("finish_reason").asText())) finished = true;
        }
        byte[] wav = audio.toByteArray();
        if (!finished || wav.length < 44 || wav[0] != 'R' || wav[1] != 'I' || wav[2] != 'F' || wav[3] != 'F'
                || wav[8] != 'W' || wav[9] != 'A' || wav[10] != 'V' || wav[11] != 'E')
            throw new Failure("TTS_RESPONSE_INVALID");
        finalizeWav(wav);
        return new Audio(wav, usage);
    }

    private static void finalizeWav(byte[] wav) throws Failure {
        var header = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        // DashScope's streaming PCM WAV has placeholder lengths until the final event.
        if (header.getInt(12) != 0x20746d66 || header.getInt(16) != 16
                || header.getShort(20) != 1 || header.getShort(22) != 1 || header.getInt(24) != 24000
                || header.getShort(32) != 2 || header.getShort(34) != 16 || header.getInt(36) != 0x61746164
                || wav.length <= 44 || (wav.length - 44) % 2 != 0)
            throw new Failure("TTS_RESPONSE_INVALID");
        int dataLength = header.getInt(40);
        int riffLength = header.getInt(4);
        if (riffLength == 0x7fffffbf && dataLength == 0x7fffff9b) {
            header.putInt(4, wav.length - 8);
            header.putInt(40, wav.length - 44);
        } else if (riffLength != wav.length - 8 || dataLength != wav.length - 44) {
            throw new Failure("TTS_RESPONSE_INVALID");
        }
    }
}
