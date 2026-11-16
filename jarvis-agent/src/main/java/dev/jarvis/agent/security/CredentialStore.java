package dev.jarvis.agent.security;

import com.sun.jna.platform.win32.Crypt32Util;
import com.sun.jna.platform.win32.WinCrypt;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;

public final class CredentialStore implements AutoCloseable {

    private final Path file;
    private final FileChannel channel;
    private final FileLock lock;

    private CredentialStore(Path file, FileChannel channel, FileLock lock) {
        this.file = file;
        this.channel = channel;
        this.lock = lock;
    }

    public static CredentialStore open(Path directory) throws IOException {
        Files.createDirectories(directory);
        FileChannel channel = FileChannel.open(directory.resolve("agent.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new AlreadyRunning();
            }
            return new CredentialStore(directory.resolve("agent-credential.dpapi"), channel, lock);
        } catch (OverlappingFileLockException exception) {
            channel.close();
            throw new AlreadyRunning();
        } catch (IOException | RuntimeException exception) {
            channel.close();
            throw exception;
        }
    }

    public Optional<String> load() throws IOException {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        if (Files.size(file) > 8192) {
            throw new IOException("Invalid credential file");
        }
        byte[] secret = Crypt32Util.cryptUnprotectData(Files.readAllBytes(file), WinCrypt.CRYPTPROTECT_UI_FORBIDDEN);
        try {
            String credential = new String(secret, StandardCharsets.US_ASCII);
            if (!credential.matches("[A-Za-z0-9_-]{43}")) {
                throw new IOException("Invalid credential");
            }
            return Optional.of(credential);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    public void save(String credential) throws IOException {
        byte[] secret = credential.getBytes(StandardCharsets.US_ASCII);
        byte[] protectedBytes;
        try {
            protectedBytes = Crypt32Util.cryptProtectData(secret, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
        Path temporary = Files.createTempFile(file.getParent(), "agent-", ".dpapi");
        try {
            Files.write(temporary, protectedBytes);
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public void clear() throws IOException {
        Files.deleteIfExists(file);
    }

    @Override
    public void close() throws IOException {
        try {
            lock.release();
        } finally {
            channel.close();
        }
    }

    public static final class AlreadyRunning extends IOException {
        private AlreadyRunning() {
            super("Another Agent is already using this local profile.");
        }
    }
}
