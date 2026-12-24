package dev.jarvis.server.devices;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

class QwenAsr {
    private final URI endpoint;
    private final String key;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    QwenAsr(@Value("${QWEN_ASR_BASE_URL:${QWEN_TTS_BASE_URL:}}") String base,
            @Value("${QWEN_ASR_API_KEY:${QWEN_API_KEY:}}") String key, ObjectMapper json) {
        this.endpoint = endpoint(base);
        this.key = key.strip();
        this.json = json;
    }

    static URI endpoint(String base) {
        try {
            URI uri = URI.create(base.strip());
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().matches("[a-zA-Z0-9-]+\\.ap-southeast-1\\.maas\\.aliyuncs\\.com")
                    || uri.getRawUserInfo() != null || uri.getPort() != -1 || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !List.of("", "/").contains(uri.getRawPath())) return null;
            return uri.resolve("/compatible-mode/v1/chat/completions");
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    boolean available() {
        return endpoint != null && key.matches("[!-~]{12,256}");
    }

    static byte[] wav(byte[] pcm) {
        var wav = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short)1).putShort((short)1).putInt(16000).putInt(32000)
                .putShort((short)2).putShort((short)16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
        return wav.array();
    }

    static Map<String, Object> payload(byte[] pcm) {
        String audio = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav(pcm));
        return Map.of("model", "qwen3-asr-flash", "stream", false, "asr_options", Map.of("enable_itn", false), "messages", List.of(
                Map.of("role", "user", "content", List.of(Map.of("type", "input_audio",
                        "input_audio", Map.of("data", audio))))));
    }

    CompletableFuture<String> recognize(byte[] pcm) {
        if (!available()) return CompletableFuture.completedFuture("");
        try {
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload(pcm)))).build();
            return http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
                    .thenCompose(response -> {
                        var in = response.body();
                        return CompletableFuture.supplyAsync(() -> {
                            try (in) {
                                if (response.statusCode() != 200) return "";
                                byte[] bytes = in.readNBytes(32769);
                                return bytes.length > 32768 ? "" : transcript(json.readTree(bytes));
                            } catch (Exception invalid) {
                                return "";
                            }
                        }).orTimeout(2, TimeUnit.SECONDS).whenComplete((text, failure) -> {
                            if (failure != null) {
                                try { in.close(); } catch (java.io.IOException ignored) { }
                            }
                        });
                    }).exceptionally(failure -> "");
        } catch (Exception unavailable) {
            return CompletableFuture.completedFuture("");
        }
    }

    static String transcript(com.fasterxml.jackson.databind.JsonNode body) {
        if (body == null) return "";
        var content = body.path("choices").path(0).path("message").path("content");
        String text = (content.isArray() ? content.path(0).path("text") : content).asText("").strip();
        return text.length() <= 1000 ? text : "";
    }
}
