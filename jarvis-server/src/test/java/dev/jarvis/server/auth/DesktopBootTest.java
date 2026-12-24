package dev.jarvis.server.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import static org.junit.jupiter.api.Assertions.*;

class DesktopBootTest {
    @Test void onlyFreshMatchingSingleUseProof(@TempDir Path dir) throws Exception {
        String proof = "a".repeat(64);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(proof.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        Path file = dir.resolve(digest + ".once");
        Files.writeString(file,digest);
        var now = Files.getLastModifiedTime(file).toInstant();
        assertFalse(DesktopBoot.consume(dir,null,now));
        assertFalse(DesktopBoot.consume(dir,"../",now));
        assertFalse(DesktopBoot.consume(dir,digest,now));
        assertFalse(DesktopBoot.consume(dir,proof,now.plusSeconds(121)));
        assertFalse(DesktopBoot.consume(dir,proof,now.minusSeconds(1)));
        assertTrue(DesktopBoot.consume(dir,proof,now));
        assertFalse(DesktopBoot.consume(dir,proof,now));
    }
}
