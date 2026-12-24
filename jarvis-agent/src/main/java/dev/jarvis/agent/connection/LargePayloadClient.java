package dev.jarvis.agent.connection;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Loopback-only authenticated HTTP client for uploading large snapshots, reports, and images
 * to the Server's Large Payload Channel using the Agent's Bearer device credential.
 */
public final class LargePayloadClient {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Duration UPLOAD_TIMEOUT = Duration.ofSeconds(10);

    public static final class UploadException extends IOException {
        private final int status;
        private final String code;

        public UploadException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public int status() { return status; }
        public String code() { return code; }
    }

    private final HttpClient http;
    private final int port;

    public LargePayloadClient(HttpClient http, int port) {
        this.http = Objects.requireNonNull(http);
        this.port = port;
    }

    public Descriptor upload(String credential, String ref, Kind kind, String contentType,
                             byte[] data, BooleanSupplier permit) throws IOException, InterruptedException {
        if (permit != null && !permit.getAsBoolean()) {
            throw new UploadException(0, "CANCELLED", "Upload cancelled before dispatch");
        }
        if (credential == null || !credential.matches("[A-Za-z0-9_-]{43}")) {
            throw new UploadException(0, "INVALID_CREDENTIAL", "Invalid agent credential");
        }
        if (!LargePayloadProtocol.validRef(ref)) {
            throw new UploadException(0, "INVALID_REF", "Invalid opaque payload ref");
        }
        String normalizedType = LargePayloadProtocol.normalizeContentType(contentType);
        if (kind == null || !kind.allowsContentType(normalizedType)) {
            throw new UploadException(0, "INVALID_CONTENT_TYPE", "Disallowed content type");
        }
        if (data == null || data.length == 0 || data.length > kind.maxBytes()) {
            throw new UploadException(0, "SIZE_LIMIT_EXCEEDED", "Payload size out of bounds");
        }
        String sha256 = LargePayloadProtocol.sha256Hex(data);
        URI uri = URI.create("http://127.0.0.1:" + port + LargePayloadProtocol.PATH_PREFIX + ref);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(UPLOAD_TIMEOUT)
                .header("Authorization", "Bearer " + credential)
                .header("Content-Type", normalizedType)
                .header(LargePayloadProtocol.HEADER_SHA256, sha256)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(data))
                .build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            String errCode = extractErrorCode(response.body());
            throw new UploadException(response.statusCode(), errCode, "Payload upload failed with HTTP " + response.statusCode());
        }
        Descriptor descriptor = JSON.readValue(response.body(), Descriptor.class);
        if (!ref.equals(descriptor.ref()) || descriptor.sizeBytes() != data.length || !sha256.equals(descriptor.sha256())) {
            throw new UploadException(200, "DESCRIPTOR_MISMATCH", "Server descriptor did not match uploaded payload");
        }
        return descriptor;
    }

    private static String extractErrorCode(byte[] body) {
        if (body == null || body.length == 0) return "UPLOAD_FAILED";
        try {
            var node = JSON.readTree(new String(body, StandardCharsets.UTF_8));
            String code = node.path("code").asText("");
            return code.isEmpty() ? "UPLOAD_FAILED" : code;
        } catch (IOException ignored) {
            return "UPLOAD_FAILED";
        }
    }
}
