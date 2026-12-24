package dev.jarvis.server.auth;

import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.audit.AuditEvents.Kind;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

@Service
class OwnerService {

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final AuditEvents audit;
    private final String dummyHash;

    OwnerService(JdbcClient jdbc, PasswordEncoder passwords, AuditEvents audit) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.audit = audit;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    boolean configured() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM users)").query(Boolean.class).single();
    }

    @Transactional
    public Owner create(String username, String password) {
        if (configured()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Owner setup is complete.");
        }
        String normalized = normalize(username);
        if (!normalized.matches("[a-z0-9][a-z0-9._-]{2,63}") || !validPassword(password, 12)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Use a 3–64 character username and a password of at least 12 characters and at most 72 UTF-8 bytes.");
        }

        UUID id = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO users (id, username, password_hash) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """).params(id, normalized, passwords.encode(password)).update();
        if (inserted != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Owner setup is complete.");
        }
        audit.record(Kind.OWNER_CREATED, id, null);
        return new Owner(id, normalized);
    }

    Owner authenticate(String username, String password) {
        String normalized = normalize(username);
        var account = jdbc.sql("SELECT id, username, password_hash FROM users WHERE username = ?")
                .param(normalized)
                .query((row, index) -> new Account(row.getObject("id", UUID.class), row.getString("username"),
                        row.getString("password_hash")))
                .optional();
        String hash = account.map(Account::hash).orElse(dummyHash);
        boolean matches = passwords.matches(validPassword(password, 1) ? password : "", hash);
        if (!matches || account.isEmpty()) {
            audit.record(Kind.LOGIN_FAILED, account.map(Account::id).orElse(null), null);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password.");
        }
        Account owner = account.orElseThrow();
        audit.record(Kind.LOGIN_SUCCEEDED, owner.id(), null);
        return new Owner(owner.id(), owner.username());
    }

    Owner desktopOwner() {
        var owner = jdbc.sql("SELECT id, username FROM users WHERE owner_slot")
                .query((row, index) -> new Owner(row.getObject("id", UUID.class), row.getString("username")))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        audit.record(Kind.LOGIN_SUCCEEDED, owner.id(), null);
        return owner;
    }

    Owner get(UUID id) {
        return jdbc.sql("SELECT id, username FROM users WHERE id = ?").param(id)
                .query((row, index) -> new Owner(row.getObject("id", UUID.class), row.getString("username")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private static String normalize(String username) {
        return username.strip().toLowerCase(Locale.ROOT);
    }

    static boolean validPassword(String password, int minimumCharacters) {
        return password.codePointCount(0, password.length()) >= minimumCharacters
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    record Owner(UUID id, String username) {
    }

    private record Account(UUID id, String username, String hash) {
    }
}
