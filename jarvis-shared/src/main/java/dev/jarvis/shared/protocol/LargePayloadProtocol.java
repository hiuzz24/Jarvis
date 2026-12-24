package dev.jarvis.shared.protocol;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Contract for the authenticated loopback Large Payload Channel.
 * Control WebSocket frames carry only an opaque server-issued {@code ref} (never a path or URL).
 */
public final class LargePayloadProtocol {
    public static final int MAX_SNAPSHOT_BYTES = 262_144; // 256 KiB
    public static final int MAX_REPORT_BYTES = 262_144;   // 256 KiB
    public static final int MAX_IMAGE_BYTES = 2_097_152;  // 2 MiB
    public static final int DEFAULT_TTL_SECONDS = 60;
    public static final String HEADER_SHA256 = "X-Nexa-Payload-Sha256";
    public static final String PATH_PREFIX = "/api/v1/agent/payloads/";

    private static final Pattern REF_PATTERN = Pattern.compile("^pl_[0-9a-f]{32}$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private LargePayloadProtocol() {}

    public enum Kind {
        SNAPSHOT(MAX_SNAPSHOT_BYTES, Set.of("application/json", "text/plain")),
        REPORT(MAX_REPORT_BYTES, Set.of("application/json", "text/plain")),
        IMAGE(MAX_IMAGE_BYTES, Set.of("image/png", "image/jpeg", "image/webp"));

        private final int maxBytes;
        private final Set<String> allowedContentTypes;

        Kind(int maxBytes, Set<String> allowedContentTypes) {
            this.maxBytes = maxBytes;
            this.allowedContentTypes = allowedContentTypes;
        }

        public int maxBytes() {
            return maxBytes;
        }

        public Set<String> allowedContentTypes() {
            return allowedContentTypes;
        }

        public boolean allowsContentType(String contentType) {
            String base = normalizeContentType(contentType);
            return base != null && allowedContentTypes.contains(base);
        }
    }

    public static String normalizeContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) return null;
        int semi = contentType.indexOf(';');
        String base = (semi >= 0 ? contentType.substring(0, semi) : contentType).strip().toLowerCase(Locale.ROOT);
        return base.isEmpty() ? null : base;
    }

    public static boolean validRef(String ref) {
        return ref != null && REF_PATTERN.matcher(ref).matches();
    }

    public static boolean validSha256(String sha256) {
        return sha256 != null && SHA256_PATTERN.matcher(sha256).matches();
    }

    public static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            return toHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static String toHex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            chars[i * 2] = HEX[v >>> 4];
            chars[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(chars);
    }

    public record Descriptor(String ref, Kind kind, String contentType, long sizeBytes, String sha256, String expiresAt) {
        public Descriptor {
            String normalized = normalizeContentType(contentType);
            if (!validRef(ref) || kind == null || !kind.allowsContentType(normalized)
                    || sizeBytes <= 0 || sizeBytes > kind.maxBytes()
                    || !validSha256(sha256) || expiresAt == null) {
                throw new IllegalArgumentException("Invalid large payload descriptor");
            }
            Instant.parse(expiresAt);
            contentType = normalized;
        }
    }
}
