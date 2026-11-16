package dev.jarvis.agent.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs(OS.WINDOWS)
class CredentialStoreTest {

    @TempDir
    Path directory;

    @Test
    void dpapiProtectsAndRestoresCredentialAcrossStoreInstances() throws Exception {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String credential = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        try (var store = CredentialStore.open(directory)) {
            assertTrue(store.load().isEmpty());
            assertThrows(CredentialStore.AlreadyRunning.class, () -> CredentialStore.open(directory));
            store.save(credential);
        }
        byte[] disk = Files.readAllBytes(directory.resolve("agent-credential.dpapi"));
        assertFalse(new String(disk, StandardCharsets.ISO_8859_1).contains(credential));
        try (var reopened = CredentialStore.open(directory)) {
            assertTrue(reopened.load().filter(credential::equals).isPresent());
            reopened.clear();
            assertTrue(reopened.load().isEmpty());
        }
    }
}
