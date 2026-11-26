package dev.jarvis.agent;

import dev.jarvis.agent.connection.AgentConnection;
import dev.jarvis.agent.connection.PairingClient;
import dev.jarvis.agent.security.CredentialStore;
import dev.jarvis.agent.system.Platform;
import dev.jarvis.agent.voice.WakeWordTray;
import dev.jarvis.shared.AgentStatus;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;

public final class JarvisAgentApplication {

    private JarvisAgentApplication() {
    }

    public static void main(String[] args) {
        String platform = Platform.current();
        System.out.println("NEXA Desktop Agent started");
        System.out.println("Platform: " + platform);
        System.out.println("Status: " + AgentStatus.INITIALIZED);

        int port;
        try {
            port = Integer.parseInt(System.getProperty("jarvis.agent.port", "8080"));
            if (port < 1 || port > 65535) {
                throw new NumberFormatException("Out of range");
            }
        } catch (NumberFormatException invalid) {
            System.out.println("Invalid local NEXA server port.");
            return;
        }

        try (CredentialStore store = openStore();
             HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build()) {
            String credential = load(store);
            if (credential == null) {
                credential = new PairingClient(http, port).pair(deviceName());
                if (credential == null) {
                    return;
                }
                save(store, credential);
            }

            String version = JarvisAgentApplication.class.getPackage().getImplementationVersion();
            var connection = new AgentConnection(http, port, version == null ? "0.0.1" : version, platform);
            Thread main = Thread.currentThread();
            try (WakeWordTray wakeWord = "Windows".equals(platform) ? WakeWordTray.start(main::interrupt,connection::wakeActivated,connection::voiceBusy) : null) {
                connection.attachWakeWord(wakeWord);
                Thread shutdown = new Thread(() -> {
                    if (wakeWord != null) {
                        wakeWord.close();
                    }
                    connection.shutdown();
                }, "jarvis-shutdown");
                Runtime.getRuntime().addShutdownHook(shutdown);
                try {
                    if (!connection.run(credential) && store != null) {
                        store.clear();
                    }
                } finally {
                    connection.shutdown();
                    try {
                        Runtime.getRuntime().removeShutdownHook(shutdown);
                    } catch (IllegalStateException stopping) {
                        // Ctrl+C has already started JVM shutdown.
                    }
                }
            }
        } catch (CredentialStore.AlreadyRunning running) {
            System.out.println(running.getMessage());
        } catch (IOException unavailable) {
            System.out.println("Agent could not complete the local request. Check the NEXA server and local storage.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static CredentialStore openStore() throws CredentialStore.AlreadyRunning {
        String local = System.getenv("LOCALAPPDATA");
        if ("Windows".equals(Platform.current()) && local != null && !local.isBlank()) {
            String override = System.getenv("JARVIS_AGENT_STATE_DIR");
            Path directory = override == null || override.isBlank() ? Path.of(local, "JARVIS") : Path.of(override);
            try {
                return CredentialStore.open(directory);
            } catch (CredentialStore.AlreadyRunning running) {
                throw running;
            } catch (IOException | RuntimeException unavailable) {
                // Pairing can still use a credential held in memory.
            }
        }
        System.out.println("Protected credential storage unavailable. Pair again on the next launch.");
        return null;
    }

    private static String load(CredentialStore store) {
        if (store != null) {
            try {
                return store.load().orElse(null);
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                System.out.println("Saved credential could not be unlocked. Pair again.");
            }
        }
        return null;
    }

    private static void save(CredentialStore store, String credential) {
        if (store != null) {
            try {
                store.save(credential);
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                System.out.println("Protected credential could not be saved. Pair again on the next launch.");
            }
        }
    }

    private static String deviceName() {
        String name = System.getenv("COMPUTERNAME");
        if (name != null && name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._-]{0,99}")) {
            return name;
        }
        return "NEXA Desktop Agent";
    }
}
