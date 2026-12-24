package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * Ephemeral, scope-bound staging store for the Large Payload Channel.
 * Enforces byte limits before allocation and during streaming, verifies SHA-256,
 * isolates by owner/device/run/call/target, revokes on cancel/run-end, and sweeps on restart.
 */
@Service
public class LargePayloadStore {
    static final long MAX_TOTAL_STAGING_BYTES = 16L * 1024 * 1024; // 16 MiB total cap

    public enum ErrorCode {
        INVALID_REF,
        INVALID_CONTENT_TYPE,
        SIZE_LIMIT_EXCEEDED,
        STAGING_QUOTA_EXCEEDED,
        NOT_FOUND,
        FORBIDDEN_DEVICE,
        ALREADY_UPLOADED,
        EXPIRED,
        REVOKED,
        HASH_MISMATCH,
        SIZE_MISMATCH,
        NOT_READY,
        SCOPE_MISMATCH,
        CLOUD_CONSENT_REQUIRED,
        IO_FAILURE
    }

    public static final class PayloadException extends RuntimeException {
        private final ErrorCode code;

        public PayloadException(ErrorCode code, String message) {
            super(message);
            this.code = code;
        }

        public ErrorCode code() {
            return code;
        }
    }

    public record Allocation(String ref, Kind kind, String contentType, long maxBytes, Instant expiresAt) {}

    public record StoredPayload(String ref, Kind kind, String contentType, long sizeBytes,
                                String sha256, Instant expiresAt, byte[] bytes) {}

    private enum State { ALLOCATED, READY, REVOKED }

    private static final class Entry {
        final String ref;
        final UUID ownerId;
        final UUID deviceId;
        final UUID runId;
        final String callId;
        final String targetRef;
        final Kind kind;
        final String contentType;
        final long maxBytes;
        final Instant expiresAt;
        volatile State state = State.ALLOCATED;
        boolean uploading;
        long actualBytes;
        String sha256;

        Entry(String ref, UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef,
              Kind kind, String contentType, long maxBytes, Instant expiresAt) {
            this.ref = ref;
            this.ownerId = ownerId;
            this.deviceId = deviceId;
            this.runId = runId;
            this.callId = callId;
            this.targetRef = targetRef;
            this.kind = kind;
            this.contentType = contentType;
            this.maxBytes = maxBytes;
            this.expiresAt = expiresAt;
        }
    }

    private final Path stagingDir;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, com.fasterxml.jackson.databind.JsonNode> boundVisionPayloads = new ConcurrentHashMap<>();
    private final Object allocationLock = new Object();

    @Autowired
    public LargePayloadStore(@Value("${nexa.payload.staging-dir:}") String configuredDir) {
        this(resolveStagingDir(configuredDir), Clock.systemUTC());
    }

    LargePayloadStore(Path stagingDir, Clock clock) {
        this.stagingDir = Objects.requireNonNull(stagingDir);
        this.clock = Objects.requireNonNull(clock);
    }

    private static Path resolveStagingDir(String configuredDir) {
        if (configuredDir != null && !configuredDir.isBlank()) {
            return Path.of(configuredDir.strip()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("java.io.tmpdir"), "nexa-payload-staging").toAbsolutePath().normalize();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void cleanAbandonedOnStartup() {
        entries.clear();
        boundVisionPayloads.clear();
        try {
            Files.createDirectories(stagingDir);
            try (var stream = Files.list(stagingDir)) {
                stream.forEach(path -> {
                    if (Files.isRegularFile(path)) {
                        try { Files.deleteIfExists(path); } catch (IOException ignored) {}
                    }
                });
            }
        } catch (IOException ignored) {
            // Directory will be recreated on next allocation.
        }
    }

    @Scheduled(fixedDelay = 15_000)
    public void sweepExpired() {
        Instant now = clock.instant();
        for (var it = entries.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next().getValue();
            if (!now.isBefore(entry.expiresAt) || entry.state == State.REVOKED) {
                synchronized (entry) {
                    entry.state = State.REVOKED;
                    boundVisionPayloads.remove(entry.ref);
                    deleteFiles(entry.ref);
                }
                it.remove();
            }
        }
    }

    public Allocation allocate(UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef,
                               Kind kind, String contentType, long maxBytes) {
        return allocate(ownerId, deviceId, runId, callId, targetRef, kind, contentType, maxBytes,
                java.time.Duration.ofSeconds(LargePayloadProtocol.DEFAULT_TTL_SECONDS));
    }

    public Allocation allocate(UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef,
                               Kind kind, String contentType, long maxBytes, java.time.Duration ttl) {
        if (ownerId == null || deviceId == null || runId == null
                || callId == null || callId.isBlank() || targetRef == null || targetRef.isBlank() || kind == null) {
            throw new PayloadException(ErrorCode.SCOPE_MISMATCH, "Missing payload scope");
        }
        String normalizedType = LargePayloadProtocol.normalizeContentType(contentType);
        if (!kind.allowsContentType(normalizedType)) {
            throw new PayloadException(ErrorCode.INVALID_CONTENT_TYPE, "Disallowed content type for " + kind);
        }
        if (maxBytes <= 0 || maxBytes > kind.maxBytes()) {
            throw new PayloadException(ErrorCode.SIZE_LIMIT_EXCEEDED, "Declared size exceeds limit for " + kind);
        }
        long ttlSeconds = ttl == null ? LargePayloadProtocol.DEFAULT_TTL_SECONDS : Math.clamp(ttl.getSeconds(), 1L, 180L);
        synchronized (allocationLock) {
            sweepExpired();
            long reserved = 0;
            for (Entry existing : entries.values()) {
                if (existing.state != State.REVOKED) {
                    reserved += existing.state == State.READY ? existing.actualBytes : existing.maxBytes;
                }
            }
            if (reserved + maxBytes > MAX_TOTAL_STAGING_BYTES) {
                throw new PayloadException(ErrorCode.STAGING_QUOTA_EXCEEDED, "Staging quota exceeded");
            }
            byte[] raw = new byte[16];
            random.nextBytes(raw);
            String ref = "pl_" + LargePayloadProtocol.toHex(raw);
            Instant expiresAt = clock.instant().plusSeconds(ttlSeconds);
            Entry entry = new Entry(ref, ownerId, deviceId, runId, callId, targetRef, kind, normalizedType, maxBytes, expiresAt);
            entries.put(ref, entry);
            return new Allocation(ref, kind, normalizedType, maxBytes, expiresAt);
        }
    }

    public Descriptor receive(UUID deviceId, UUID ownerId, String ref, String contentType,
                              String expectedSha256, long contentLength, InputStream body, BooleanSupplier cancelled) {
        if (!LargePayloadProtocol.validRef(ref)) {
            throw new PayloadException(ErrorCode.INVALID_REF, "Invalid payload ref");
        }
        if (!LargePayloadProtocol.validSha256(expectedSha256)) {
            throw new PayloadException(ErrorCode.HASH_MISMATCH, "Invalid SHA-256 header");
        }
        Entry entry = entries.get(ref);
        if (entry == null) {
            throw new PayloadException(ErrorCode.NOT_FOUND, "Payload ref not found");
        }
        synchronized (entry) {
            if (!entry.deviceId.equals(deviceId) || !entry.ownerId.equals(ownerId)) {
                throw new PayloadException(ErrorCode.FORBIDDEN_DEVICE, "Device mismatch");
            }
            if (entry.state == State.REVOKED) {
                throw new PayloadException(ErrorCode.REVOKED, "Payload revoked");
            }
            if (!clock.instant().isBefore(entry.expiresAt)) {
                entry.state = State.REVOKED;
                boundVisionPayloads.remove(ref);
                deleteFiles(ref);
                entries.remove(ref, entry);
                throw new PayloadException(ErrorCode.EXPIRED, "Payload expired");
            }
            if (entry.state == State.READY || entry.uploading) {
                throw new PayloadException(ErrorCode.ALREADY_UPLOADED, "Payload already uploaded");
            }
            String normalizedType = LargePayloadProtocol.normalizeContentType(contentType);
            if (!entry.contentType.equals(normalizedType)) {
                throw new PayloadException(ErrorCode.INVALID_CONTENT_TYPE, "Content-Type mismatch");
            }
            if (contentLength > entry.maxBytes) {
                throw new PayloadException(ErrorCode.SIZE_LIMIT_EXCEEDED, "Content-Length exceeds limit");
            }
            entry.uploading = true;
        }

        Path tmpFile = stagingFile(ref, ".tmp");
        Path binFile = stagingFile(ref, ".bin");
        long totalRead = 0;
        String computedHex;
        try {
            Files.createDirectories(stagingDir);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            try (OutputStream out = Files.newOutputStream(tmpFile)) {
                int read;
                while ((read = body.read(buffer)) != -1) {
                    if (entry.state == State.REVOKED || (cancelled != null && cancelled.getAsBoolean())) {
                        entry.state = State.REVOKED;
                        throw new PayloadException(ErrorCode.REVOKED, "Upload cancelled");
                    }
                    if (!clock.instant().isBefore(entry.expiresAt)) {
                        throw new PayloadException(ErrorCode.EXPIRED, "Upload expired");
                    }
                    totalRead += read;
                    if (totalRead > entry.maxBytes) {
                        throw new PayloadException(ErrorCode.SIZE_LIMIT_EXCEEDED, "Stream exceeded maxBytes");
                    }
                    digest.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
            }
            if (totalRead == 0 || (contentLength >= 0 && totalRead != contentLength)) {
                throw new PayloadException(ErrorCode.SIZE_MISMATCH, "Payload size mismatch");
            }
            computedHex = LargePayloadProtocol.toHex(digest.digest());
            if (!MessageDigest.isEqual(
                    computedHex.getBytes(StandardCharsets.US_ASCII),
                    expectedSha256.getBytes(StandardCharsets.US_ASCII))) {
                throw new PayloadException(ErrorCode.HASH_MISMATCH, "SHA-256 mismatch");
            }
            synchronized (entry) {
                if (entry.state == State.REVOKED || (cancelled != null && cancelled.getAsBoolean())) {
                    entry.state = State.REVOKED;
                    throw new PayloadException(ErrorCode.REVOKED, "Revoked before commit");
                }
                if (!clock.instant().isBefore(entry.expiresAt)) {
                    throw new PayloadException(ErrorCode.EXPIRED, "Expired before commit");
                }
                Files.move(tmpFile, binFile, StandardCopyOption.REPLACE_EXISTING);
                entry.actualBytes = totalRead;
                entry.sha256 = computedHex;
                entry.state = State.READY;
                entry.uploading = false;
                return new Descriptor(entry.ref, entry.kind, entry.contentType, totalRead, computedHex, entry.expiresAt.toString());
            }
        } catch (PayloadException ex) {
            cleanupFailedUpload(entry, tmpFile);
            throw ex;
        } catch (IOException | NoSuchAlgorithmException ex) {
            cleanupFailedUpload(entry, tmpFile);
            throw new PayloadException(ErrorCode.IO_FAILURE, "Failed to persist payload");
        }
    }

    public boolean isAllocatedFor(String ref, UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef) {
        if (!LargePayloadProtocol.validRef(ref)) return false;
        Entry entry = entries.get(ref);
        if (entry == null) return false;
        synchronized (entry) {
            return entry.state != State.REVOKED
                    && clock.instant().isBefore(entry.expiresAt)
                    && Objects.equals(entry.ownerId, ownerId)
                    && Objects.equals(entry.deviceId, deviceId)
                    && Objects.equals(entry.runId, runId)
                    && Objects.equals(entry.callId, callId)
                    && Objects.equals(entry.targetRef, targetRef);
        }
    }

    public StoredPayload readLocal(String ref, UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef) {
        if (!LargePayloadProtocol.validRef(ref)) {
            throw new PayloadException(ErrorCode.INVALID_REF, "Invalid payload ref");
        }
        Entry entry = entries.get(ref);
        if (entry == null) {
            throw new PayloadException(ErrorCode.NOT_FOUND, "Payload ref not found");
        }
        synchronized (entry) {
            if (entry.state == State.REVOKED) {
                throw new PayloadException(ErrorCode.REVOKED, "Payload revoked");
            }
            if (!clock.instant().isBefore(entry.expiresAt)) {
                entry.state = State.REVOKED;
                boundVisionPayloads.remove(ref);
                deleteFiles(ref);
                entries.remove(ref, entry);
                throw new PayloadException(ErrorCode.EXPIRED, "Payload expired");
            }
            if (!entry.ownerId.equals(ownerId) || !entry.deviceId.equals(deviceId)
                    || !entry.runId.equals(runId) || !entry.callId.equals(callId)
                    || !entry.targetRef.equals(targetRef)) {
                throw new PayloadException(ErrorCode.SCOPE_MISMATCH, "Scope mismatch");
            }
            if (entry.state != State.READY) {
                throw new PayloadException(ErrorCode.NOT_READY, "Payload not ready");
            }
            try {
                byte[] bytes = Files.readAllBytes(stagingFile(ref, ".bin"));
                if (bytes.length != entry.actualBytes || !entry.sha256.equals(LargePayloadProtocol.sha256Hex(bytes))) {
                    entry.state = State.REVOKED;
                    deleteFiles(ref);
                    entries.remove(ref, entry);
                    throw new PayloadException(ErrorCode.HASH_MISMATCH, "Stored payload integrity check failed");
                }
                return new StoredPayload(entry.ref, entry.kind, entry.contentType, entry.actualBytes,
                        entry.sha256, entry.expiresAt, bytes);
            } catch (IOException ex) {
                throw new PayloadException(ErrorCode.IO_FAILURE, "Failed to read payload");
            }
        }
    }

    public StoredPayload readForCloud(String ref, UUID ownerId, UUID deviceId, UUID runId, String callId, String targetRef,
                                      boolean cloudConsentValid, boolean imageConsentValid) {
        if (!cloudConsentValid) {
            throw new PayloadException(ErrorCode.CLOUD_CONSENT_REQUIRED, "Cloud consent required");
        }
        Entry entry = LargePayloadProtocol.validRef(ref) ? entries.get(ref) : null;
        if (entry != null && entry.kind == Kind.IMAGE && !imageConsentValid) {
            throw new PayloadException(ErrorCode.CLOUD_CONSENT_REQUIRED, "Explicit image consent required");
        }
        return readLocal(ref, ownerId, deviceId, runId, callId, targetRef);
    }

    /**
     * Write-once server-owned authorization binding a pre-allocated IMAGE payload ref
     * to the exact validated {@code window_vision_read} arguments for one owner/device/run/call/target.
     */
    public boolean authorizeVisionRead(String ref, UUID ownerId, UUID deviceId, UUID runId, String callId,
                                       String targetRef, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (!LargePayloadProtocol.validRef(ref) || ownerId == null || deviceId == null || runId == null
                || callId == null || callId.isBlank() || targetRef == null || targetRef.isBlank()
                || arguments == null || !arguments.isObject()) {
            return false;
        }
        if (dev.jarvis.shared.protocol.ToolCatalog.arguments("window_vision_read", arguments) == null
                || !ref.equals(arguments.path("payload_ref").asText(""))) {
            return false;
        }
        Entry entry = entries.get(ref);
        if (entry == null) return false;
        synchronized (entry) {
            if (entry.state == State.REVOKED || !clock.instant().isBefore(entry.expiresAt)
                    || entry.kind != Kind.IMAGE
                    || !Objects.equals(entry.ownerId, ownerId)
                    || !Objects.equals(entry.deviceId, deviceId)
                    || !Objects.equals(entry.runId, runId)
                    || !Objects.equals(entry.callId, callId)
                    || !Objects.equals(entry.targetRef, targetRef)) {
                return false;
            }
            return boundVisionPayloads.putIfAbsent(ref, arguments.deepCopy()) == null;
        }
    }

    /** Fail-closed check used by ToolRequests and ToolDispatcher for auto-queued {@code window_vision_read}. */
    public boolean visionAuthorizedFor(UUID ownerId, UUID deviceId, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (ownerId == null || deviceId == null || arguments == null || !arguments.isObject()) {
            return false;
        }
        String ref = arguments.path("payload_ref").asText("");
        if (!LargePayloadProtocol.validRef(ref)) return false;
        Entry entry = entries.get(ref);
        if (entry == null) return false;
        synchronized (entry) {
            if (entry.state == State.REVOKED || !clock.instant().isBefore(entry.expiresAt)
                    || entry.kind != Kind.IMAGE
                    || !Objects.equals(entry.ownerId, ownerId)
                    || !Objects.equals(entry.deviceId, deviceId)) {
                return false;
            }
            var expected = boundVisionPayloads.get(ref);
            return expected != null && expected.equals(arguments);
        }
    }

    /** Fail-closed exact argument binding check for {@code window_vision_read}. */
    public boolean matchesBoundVisionPayload(String ref, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (!LargePayloadProtocol.validRef(ref) || arguments == null) return false;
        Entry entry = entries.get(ref);
        if (entry == null) return false;
        synchronized (entry) {
            if (entry.state == State.REVOKED || !clock.instant().isBefore(entry.expiresAt)) {
                return false;
            }
            var expected = boundVisionPayloads.get(ref);
            return expected != null && expected.equals(arguments);
        }
    }

    public void revoke(String ref) {
        if (ref == null) return;
        boundVisionPayloads.remove(ref);
        Entry entry = entries.remove(ref);
        if (entry != null) {
            synchronized (entry) {
                entry.state = State.REVOKED;
                deleteFiles(ref);
            }
        }
    }

    public int revokeForRun(UUID runId) {
        if (runId == null) return 0;
        int count = 0;
        for (var it = entries.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next().getValue();
            if (runId.equals(entry.runId)) {
                synchronized (entry) {
                    entry.state = State.REVOKED;
                    boundVisionPayloads.remove(entry.ref);
                    deleteFiles(entry.ref);
                }
                it.remove();
                count++;
            }
        }
        return count;
    }

    public int revokeForDevice(UUID deviceId) {
        if (deviceId == null) return 0;
        int count = 0;
        for (var it = entries.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next().getValue();
            if (deviceId.equals(entry.deviceId)) {
                synchronized (entry) {
                    entry.state = State.REVOKED;
                    boundVisionPayloads.remove(entry.ref);
                    deleteFiles(entry.ref);
                }
                it.remove();
                count++;
            }
        }
        return count;
    }

    Path stagingDir() {
        return stagingDir;
    }

    private void cleanupFailedUpload(Entry entry, Path tmpFile) {
        try { Files.deleteIfExists(tmpFile); } catch (IOException ignored) {}
        synchronized (entry) {
            entry.uploading = false;
            if (entry.state == State.REVOKED) {
                deleteFiles(entry.ref);
                entries.remove(entry.ref, entry);
            }
        }
    }

    private Path stagingFile(String ref, String suffix) {
        if (!LargePayloadProtocol.validRef(ref)) {
            throw new PayloadException(ErrorCode.INVALID_REF, "Invalid ref");
        }
        return stagingDir.resolve(ref + suffix).normalize();
    }

    private void deleteFiles(String ref) {
        try { Files.deleteIfExists(stagingDir.resolve(ref + ".tmp")); } catch (IOException ignored) {}
        try { Files.deleteIfExists(stagingDir.resolve(ref + ".bin")); } catch (IOException ignored) {}
    }
}
