package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class WindowsFilesReadWindowsTest {
    private static Path owned(Path path) throws Exception {
        Path actual = path.toRealPath();
        assertTrue(actual.startsWith(Path.of("D:/jarvis/.local").toRealPath()), "Fixture must stay on task storage");
        return actual;
    }

    @Test void readsUnicodeCsvAsDataWithoutChangingSource(@TempDir Path temp) throws Exception {
        Path root = owned(temp);
        Path csv = root.resolve("dữ liệu.csv");
        String data = "name,value\n\"dòng một\\nhai\",\"=HYPERLINK(\"\"https://example.com\"\")\"\n";
        Files.writeString(csv, data);
        byte[] before = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(csv));
        var result = WindowsFiles.readTextAtRoot(root, Map.of("path", "dữ liệu.csv"), () -> true);
        assertEquals(data, result.path("text").asText());
        assertFalse(result.path("truncated").asBoolean());
        assertTrue(ToolCatalog.validOutput("read_text_file", result));
        assertArrayEquals(before, MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(csv)));
    }

    @Test void rejectsTraversalAbsoluteAndBinaryPaths(@TempDir Path temp) throws Exception {
        Path root = owned(temp);
        Files.writeString(root.resolve("inside.txt"), "synthetic");
        Files.write(root.resolve("binary.csv"), new byte[]{'a', 0, 'b'});
        for (String path : new String[]{"../outside.txt", "D:/outside.txt", "//server/share/x.txt", "binary.csv"}) {
            assertThrows(ToolFailure.class, () -> WindowsFiles.readTextAtRoot(root, Map.of("path", path), () -> true), path);
        }
    }

    @Test void revokedPermitStopsBeforeReturningData(@TempDir Path temp) throws Exception {
        Path root = owned(temp);
        Files.writeString(root.resolve("inside.txt"), "synthetic");
        for (int revokeAt : new int[]{1, 2, 3}) {
            AtomicInteger calls = new AtomicInteger();
            assertThrows(ToolFailure.class, () -> WindowsFiles.readTextAtRoot(root,
                    Map.of("path", "inside.txt"), () -> calls.incrementAndGet() < revokeAt));
            assertEquals(revokeAt, calls.get());
        }
    }

    @Test void junctionCannotEscapeAuthorizedRoot(@TempDir Path temp) throws Exception {
        Path parent = owned(temp);
        Path root = Files.createDirectory(parent.resolve("allowed")).toRealPath();
        Path outside = Files.createDirectory(parent.resolve("outside")).toRealPath();
        Files.writeString(outside.resolve("secret.txt"), "synthetic outside root");
        Path link = root.resolve("escape");
        assertTrue(link.toAbsolutePath().normalize().startsWith(parent));
        var process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), outside.toString())
                .redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS), "Fixture junction setup timed out");
            assertEquals(0, process.exitValue(), "Fixture junction creation failed");
            assertThrows(ToolFailure.class, () -> WindowsFiles.readTextAtRoot(root,
                    Map.of("path", "escape/secret.txt"), () -> true));
            assertTrue(Files.exists(outside.resolve("secret.txt")));
        } finally {
            if (process.isAlive()) process.destroyForcibly();
            // Delete only this exact junction, never enumerate or recursively remove its target.
            Files.deleteIfExists(link);
        }
    }
}
