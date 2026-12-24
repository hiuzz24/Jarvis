package dev.jarvis.server.tools;

import dev.jarvis.server.devices.DeviceStore;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/**
 * Authenticated loopback-only endpoint for Agent large payload uploads.
 * Protected by Agent Bearer credential (same as /ws/agent) and LocalOriginFilter (no browser Origin).
 */
@RestController
@RequestMapping("/api/v1/agent/payloads")
class AgentPayloadController {
    private final DeviceStore devices;
    private final LargePayloadStore payloads;

    AgentPayloadController(DeviceStore devices, LargePayloadStore payloads) {
        this.devices = devices;
        this.payloads = payloads;
    }

    @PutMapping("/{ref}")
    ResponseEntity<?> upload(@PathVariable String ref, HttpServletRequest request) throws IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        String credential = header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
        var identity = DeviceStore.validCredential(credential) ? devices.authenticate(credential) : java.util.Optional.<DeviceStore.Identity>empty();
        if (identity.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("code", "UNAUTHORIZED"));
        }
        String contentType = request.getHeader(HttpHeaders.CONTENT_TYPE);
        String sha256 = request.getHeader(LargePayloadProtocol.HEADER_SHA256);
        long contentLength = request.getContentLengthLong();
        try {
            var descriptor = payloads.receive(
                    identity.get().id(),
                    identity.get().ownerId(),
                    ref,
                    contentType,
                    sha256,
                    contentLength,
                    request.getInputStream(),
                    () -> false);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(descriptor);
        } catch (LargePayloadStore.PayloadException ex) {
            HttpStatus status = switch (ex.code()) {
                case SIZE_LIMIT_EXCEEDED, STAGING_QUOTA_EXCEEDED -> HttpStatus.PAYLOAD_TOO_LARGE;
                case FORBIDDEN_DEVICE, REVOKED, SCOPE_MISMATCH, CLOUD_CONSENT_REQUIRED -> HttpStatus.FORBIDDEN;
                case NOT_FOUND -> HttpStatus.NOT_FOUND;
                case ALREADY_UPLOADED -> HttpStatus.CONFLICT;
                case EXPIRED -> HttpStatus.GONE;
                case IO_FAILURE -> HttpStatus.INTERNAL_SERVER_ERROR;
                default -> HttpStatus.BAD_REQUEST;
            };
            return ResponseEntity.status(status)
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("code", ex.code().name()));
        }
    }
}
