package dev.jarvis.server.auth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/** A launch ticket from the Windows profile running this server. No wildcard loopback login. */
final class DesktopBoot {
    private DesktopBoot() {}

    static boolean verify(String proof) {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || !System.getProperty("os.name","").startsWith("Windows")) return false;
        Path home = Path.of(local);
        if (!home.isAbsolute()) return false;
        return consume(home.resolve("NEXA").resolve("owner-boot"), proof, Instant.now());
    }

    static boolean consume(Path dir, String proof, Instant now) {
        if (proof == null || !proof.matches("[0-9a-f]{64}")) return false;
        try {
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(proof.getBytes(StandardCharsets.US_ASCII)));
            Path ticket = dir.resolve(digest + ".once");
            var attrs = Files.readAttributes(ticket, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.size()!=64 || Files.isSymbolicLink(dir)
                    || !Files.getOwner(ticket, LinkOption.NOFOLLOW_LINKS).equals(Files.getOwner(dir))) return false;
            var age = Duration.between(attrs.lastModifiedTime().toInstant(), now);
            if (age.isNegative() || age.compareTo(Duration.ofMinutes(2)) > 0) return false;
            if (!digest.equals(Files.readString(ticket, StandardCharsets.US_ASCII))) return false;
            // Only the request that atomically consumes this exact ticket can sign in.
            Files.delete(ticket);
            return true;
        } catch (IOException | SecurityException | NoSuchAlgorithmException unavailable) {
            return false;
        }
    }
}
