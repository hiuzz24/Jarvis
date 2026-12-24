package dev.jarvis.server.devices;

import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.audit.AuditEvents.Kind;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static dev.jarvis.shared.protocol.AgentProtocol.PairResponse;

@Service
public class DeviceStore {

    private static final String CODE_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String FIELDS = """
            id, name, agent_version, platform, last_heartbeat_at, revoked_at,
            (SELECT md5(coalesce(string_agg(p.tool_id::text || ':' ||
                 coalesce(p.trusted_grant_id::text, ''), ',' ORDER BY p.tool_id), ''))
             FROM tool_permissions p WHERE p.device_id = devices.id AND p.allowed) AS permission_revision
            """;

    private final JdbcClient jdbc;
    private final AuditEvents audit;

    DeviceStore(JdbcClient jdbc, AuditEvents audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public PairCode createCode(UUID ownerId) {
        jdbc.sql("SELECT id FROM users WHERE id = ? FOR UPDATE").param(ownerId).query(UUID.class).single();
        jdbc.sql("""
                UPDATE device_pairing_codes SET cancelled_at = clock_timestamp()
                WHERE owner_id = ? AND consumed_at IS NULL AND cancelled_at IS NULL
                  AND expires_at > clock_timestamp()
                """).param(ownerId).update();
        String raw = generateCode();
        OffsetDateTime expires = jdbc.sql("""
                INSERT INTO device_pairing_codes (id, owner_id, code_hash, expires_at)
                VALUES (?, ?, ?, clock_timestamp() + interval '5 minutes')
                RETURNING expires_at
                """).params(UUID.randomUUID(), ownerId, hash(raw)).query(OffsetDateTime.class).single();
        audit.record(Kind.PAIR_CODE_CREATED, ownerId, null);
        return new PairCode(String.join("-", raw.substring(0, 4), raw.substring(4, 8),
                raw.substring(8, 12), raw.substring(12, 16)), expires);
    }

    @Transactional
    public Optional<PairResponse> pair(String code, String name) {
        var ownerId = jdbc.sql("""
                UPDATE device_pairing_codes SET consumed_at = clock_timestamp()
                WHERE code_hash = ? AND consumed_at IS NULL AND cancelled_at IS NULL
                  AND expires_at > clock_timestamp()
                RETURNING owner_id
                """).param(hash(code)).query(UUID.class).optional();
        if (ownerId.isEmpty()) {
            audit.record(Kind.PAIR_FAILED, null, null);
            return Optional.empty();
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String credential = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        UUID deviceId = UUID.randomUUID();
        jdbc.sql("INSERT INTO devices (id, owner_id, name, credential_hash) VALUES (?, ?, ?, ?)")
                .params(deviceId, ownerId.get(), name, hash(credential)).update();
        audit.record(Kind.DEVICE_PAIRED, ownerId.get(), deviceId);
        return Optional.of(new PairResponse(deviceId, credential));
    }

    List<Device> list(UUID ownerId) {
        return jdbc.sql("SELECT " + FIELDS + " FROM devices WHERE owner_id = ? ORDER BY paired_at DESC, id")
                .param(ownerId).query(DeviceStore::readDevice).list();
    }

    Device find(UUID ownerId, UUID id) {
        return jdbc.sql("SELECT " + FIELDS + " FROM devices WHERE owner_id = ? AND id = ?")
                .params(ownerId, id).query(DeviceStore::readDevice).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found."));
    }

    @Transactional
    public void revoke(UUID ownerId, UUID id) {
        find(ownerId, id);
        int changed = jdbc.sql("""
                UPDATE devices SET revoked_at = clock_timestamp(), credential_hash = NULL
                WHERE id = ? AND owner_id = ? AND revoked_at IS NULL
                """).params(id, ownerId).update();
        if (changed == 1) {
            audit.record(Kind.DEVICE_REVOKED, ownerId, id);
        }
    }

    public Optional<Identity> authenticate(String credential) {
        return jdbc.sql("SELECT id, owner_id FROM devices WHERE credential_hash = ? AND revoked_at IS NULL")
                .param(hash(credential))
                .query((row, index) -> new Identity(row.getObject("id", UUID.class), row.getObject("owner_id", UUID.class)))
                .optional();
    }

    boolean active(UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM devices WHERE id = ? AND revoked_at IS NULL)")
                .param(id).query(Boolean.class).single();
    }

    @Transactional
    public boolean hello(Identity identity, String version, String platform) {
        int changed = jdbc.sql("""
                UPDATE devices SET agent_version = ?, platform = ? WHERE id = ? AND revoked_at IS NULL
                """).params(version, platform, identity.id()).update();
        if (changed == 1) {
            audit.record(Kind.AGENT_CONNECTED, identity.ownerId(), identity.id());
        }
        return changed == 1;
    }

    boolean heartbeat(UUID id, OffsetDateTime receivedAt) {
        return jdbc.sql("UPDATE devices SET last_heartbeat_at = ? WHERE id = ? AND revoked_at IS NULL")
                .params(receivedAt, id).update() == 1;
    }

    public static boolean validCredential(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}");
    }

    private static Device readDevice(ResultSet row, int index) throws SQLException {
        return new Device(row.getObject("id", UUID.class), row.getString("name"), row.getString("agent_version"),
                row.getString("platform"), row.getObject("last_heartbeat_at", OffsetDateTime.class),
                row.getObject("revoked_at", OffsetDateTime.class), row.getString("permission_revision"));
    }

    private static String generateCode() {
        var code = new StringBuilder(16);
        for (int index = 0; index < 16; index++) {
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    public record Identity(UUID id, UUID ownerId) {
    }

    record Device(UUID id, String name, String version, String platform,
                  OffsetDateTime lastHeartbeatAt, OffsetDateTime revokedAt, String permissionRevision) {
    }

    record PairCode(String code, OffsetDateTime expiresAt) {
        @Override
        public String toString() {
            return "PairCode[expiresAt=" + expiresAt + "]";
        }
    }
}
