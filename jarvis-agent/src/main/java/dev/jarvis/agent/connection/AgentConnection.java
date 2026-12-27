package dev.jarvis.agent.connection;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.agent.tools.ToolRunner;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import dev.jarvis.agent.tools.InstalledApplications;
import dev.jarvis.shared.protocol.AgentProtocol.Heartbeat;
import dev.jarvis.shared.protocol.AgentProtocol.HeartbeatAck;
import dev.jarvis.shared.protocol.AgentProtocol.Hello;
import dev.jarvis.shared.protocol.AgentProtocol.Message;

import java.io.IOException;
import java.util.UUID;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class AgentConnection {

    private final URI url;
    private final int port;
    private static final int MAX_RETRY_MS = 15_000;
    private final ObjectMapper json = AgentProtocol.mapper();
    private final HttpClient http;
    private final Hello hello;
    private final ToolRunner tools = new ToolRunner();
    private final dev.jarvis.agent.voice.SpeechPlayback speech = new dev.jarvis.agent.voice.SpeechPlayback();
    private dev.jarvis.agent.voice.WakeWordTray wakeWord;
    private final dev.jarvis.agent.voice.VoiceCapture voice = new dev.jarvis.agent.voice.VoiceCapture(this::emitVoice,()->this.socket!=null&&!this.stopping&&!speech.active(),this::emitVoiceAudio);
    public void attachWakeWord(dev.jarvis.agent.voice.WakeWordTray tray){wakeWord=tray;}
    public boolean voiceBusy(){return voice.active()||speech.active();}
    private void emitVoiceAudio(dev.jarvis.shared.protocol.VoiceAudio audio) {
        var connection = socket;
        if (connection == null) return;
        try {
            synchronized (connection) {
                connection.sendBinary(audio.encode(), true).get(4, TimeUnit.SECONDS);
            }
        } catch (Exception failed) {
            emitVoice(new dev.jarvis.shared.protocol.VoiceProtocol.Event(audio.id(),"ERROR","VOICE_AGENT_DISCONNECTED"));
        } finally {
            java.util.Arrays.fill(audio.pcm(), (byte)0);
        }
    }
    public void wakeActivated(java.util.UUID id) {
        // The server rechecks the desktop lease and Groq consent before sending Start.
        emitVoice(new dev.jarvis.shared.protocol.VoiceProtocol.Event(id,"ACTIVATED",""));
    }
    private void emitVoice(dev.jarvis.shared.protocol.VoiceProtocol.Event event){var s=socket;if(s!=null)try{send(s,event);}catch(Exception failed){voice.cancel(null);}}
    private volatile boolean stopping;
    private volatile WebSocket socket;
    private volatile String activeCredential;
    private final java.util.concurrent.atomic.AtomicBoolean refreshingApps = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean refreshingBrowsers = new java.util.concurrent.atomic.AtomicBoolean();

    public AgentConnection(HttpClient http, int port, String version, String platform) {
        this.http = http;
        this.port = port;
        this.url = URI.create("ws://127.0.0.1:" + port + "/ws/agent");
        var caps = new java.util.ArrayList<>(desktopCapabilities(platform));
        caps.add("halt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 26));
        this.hello = new Hello(version, platform, caps);
    }

    static java.util.List<String> desktopCapabilities(String platform) {
        if (!"Windows".equals(platform)) return java.util.List.of();
        return java.util.stream.Stream.concat(
                dev.jarvis.shared.protocol.DesktopInteractionPolicy.TOOLS.stream().sorted(),
                java.util.stream.Stream.of(dev.jarvis.shared.protocol.VoiceProtocol.CAPABILITY,
                        dev.jarvis.shared.protocol.VoiceAudio.CAPABILITY,
                        ApplicationProtocol.CAPABILITY, ApplicationProtocol.BROWSER_CAPABILITY,
                        dev.jarvis.shared.protocol.ToolCatalog.BROWSER_NAVIGATION, dev.jarvis.shared.protocol.ToolCatalog.BROWSER_MODES,
                        dev.jarvis.shared.protocol.ToolProtocol.TASK_SCOPE_CAPABILITY,
                        dev.jarvis.shared.protocol.ToolProtocol.WINDOW_SCOPE_CAPABILITY)).toList();
    }

    private static Hello withDefaultBrowser(Hello hello) {
        if (!"Windows".equals(hello.platform())) return hello;
        try {
            String id = com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(
                    com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER,
                    "Software\\Microsoft\\Windows\\Shell\\Associations\\UrlAssociations\\https\\UserChoice","ProgId");
            return browserHello(hello,id);
        } catch (com.sun.jna.platform.win32.Win32Exception | LinkageError unavailable) {
            // A missing association must not prevent the Agent from connecting.
            return hello;
        }
    }

    static Hello browserHello(Hello hello, String id) {
        if (id == null || hello.capabilities().size() >= AgentProtocol.MAX_CAPABILITIES) return hello;
        String family = switch (id.toLowerCase(java.util.Locale.ROOT)) {
            case "bravehtml" -> "brave";
            case "chromehtml" -> "chrome";
            case "msedgehtm" -> "edge";
            default -> id.matches("(?i)FirefoxURL-[0-9a-f]{8,32}") ? "firefox" : null;
        };
        if (family == null) return hello;
        var caps = new java.util.ArrayList<>(hello.capabilities());
        caps.add(ApplicationProtocol.HTTPS_DEFAULT + family);
        return new Hello(hello.version(),hello.platform(),caps);
    }

    public java.util.concurrent.CompletableFuture<Void> registerOwnedSurface(String id,java.util.function.Supplier<com.microsoft.playwright.Page> factory,java.util.function.BooleanSupplier authorized,Runnable cleanup) {
        return tools.registerOwnedSurface(id,factory,authorized,cleanup);
    }
    public java.util.Map<String,Long> pointerDiagnostics(){return tools.pointerDiagnostics();}
    public java.util.concurrent.CompletableFuture<Void> restrictNativeProcesses(java.util.Map<Long,Long> identities){return tools.restrictNativeProcesses(identities);}
    public java.util.Map<String,Long> pointerOverlayDiagnostics(){return tools.pointerOverlayDiagnostics();}
    public boolean run(String credential) throws InterruptedException {
        int backoff = 500;
        while (!stopping) {
            Result result = connect(credential);
            if (result == Result.REVOKED) {
                System.out.println("Credential rejected or revoked. Pair again on the next launch.");
                return false;
            }
            if (result == Result.REPLACED || stopping) {
                if (!stopping) {
                    System.out.println("Agent connection replaced by another instance.");
                }
                return true;
            }
            if (result == Result.WAS_ONLINE) {
                backoff = 500;
            }
            int wait = ThreadLocalRandom.current().nextInt(backoff / 2, backoff + 1);
            System.out.println("Agent disconnected. Reconnecting in " + wait + " ms.");
            Thread.sleep(wait);
            backoff = Math.min(MAX_RETRY_MS, backoff * 2);
        }
        return true;
    }

    private Result connect(String credential) throws InterruptedException {
        var listener = new Listener();
        WebSocket connection;
        try {
            connection = http.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + credential)
                    .buildAsync(url, listener).orTimeout(6, TimeUnit.SECONDS).get();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof WebSocketHandshakeException denied
                    && denied.getResponse().statusCode() == 401) {
                return Result.REVOKED;
            }
            return Result.RETRY;
        }
        socket = connection;
        activeCredential = credential;
        tools.configureVisionUpload(http, port, () -> {
            WebSocket current = socket;
            String cred = activeCredential;
            return (current != null && !stopping && !current.isOutputClosed()) ? cred : null;
        });
        boolean online = false;
        try {
            if (stopping) {
                return Result.RETRY;
            }
            send(connection, withDefaultBrowser(hello));
            for (long sequence = 1; !stopping; sequence++) {
                CompletableFuture<HeartbeatAck> ack = listener.expect(sequence);
                send(connection, new Heartbeat(sequence, Instant.now().toString(),tools.connectedBrowsers()));
                Object outcome = CompletableFuture.anyOf(ack, listener.closed).get(7, TimeUnit.SECONDS);
                if (outcome instanceof Integer closeCode) {
                    return closed(closeCode, online);
                }
                if (outcome instanceof HeartbeatAck reply && Boolean.TRUE.equals(reply.reconcileStops())) {
                    var halted = tools.reconnectHalts(listener.reportedHalts);
                    if (!halted.isEmpty()) {
                        send(connection, new ToolProtocol.Halted(halted));
                    }
                }
                if (!online) {
                    online = true;
                    System.out.println("Agent online. Heartbeat acknowledged.");
                }
                try {
                    int closeCode = listener.closed.get(AgentProtocol.HEARTBEAT_SECONDS, TimeUnit.SECONDS);
                    return closed(closeCode, online);
                } catch (TimeoutException nextHeartbeat) {
                    // The connection remained open until the next heartbeat.
                }
            }
        } catch (ExecutionException | TimeoutException | JsonProcessingException disconnected) {
            System.err.println("NEXA Agent WS closeCode=" + listener.closed.getNow(1006)
                    + " phase=heartbeat_or_send exception=" + disconnected.getClass().getSimpleName()
                    + " timeout=" + (disconnected instanceof TimeoutException));
            return closed(listener.closed.getNow(1006), online);
        } finally {
            activeCredential = null;
            tools.clearVisionUpload();
            tools.onRouteDisconnected(connection);
            speech.stop();
            voice.cancel(null);if(wakeWord!=null)wakeWord.configure(false);
            socket = null;
            connection.abort();
        }
        return online ? Result.WAS_ONLINE : Result.RETRY;
    }

    private void send(WebSocket connection, Message message)
            throws JsonProcessingException, ExecutionException, InterruptedException, TimeoutException {
        synchronized (connection) {
            connection.sendText(json.writeValueAsString(message), true).get(4, TimeUnit.SECONDS);
        }
    }

    public void shutdown() {
        stopping = true;
        activeCredential = null;
        tools.clearVisionUpload();
        tools.close();
        speech.close();
        voice.close();
        WebSocket current = socket;
        if (current != null) {
            try {
                current.sendClose(WebSocket.NORMAL_CLOSURE, "Agent stopped").get(800, TimeUnit.MILLISECONDS);
            } catch (ExecutionException | TimeoutException ignored) {
                // Abort below if a close frame could not be sent.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                current.abort();
            }
        }
    }

    private static String safeSocketReason(String reason) {
        if (reason == null || dev.jarvis.shared.protocol.ToolCatalog.containsTypeCredential(reason)) return "";
        String clean = reason.replaceAll("[\\p{Cntrl}]", " ");
        return clean.substring(0, Math.min(180, clean.length()));
    }

    private static Result closed(int code, boolean online) {
        return switch (code) {
            case AgentProtocol.REVOKED -> Result.REVOKED;
            case AgentProtocol.REPLACED -> Result.REPLACED;
            default -> online ? Result.WAS_ONLINE : Result.RETRY;
        };
    }

    private enum Result { RETRY, WAS_ONLINE, REVOKED, REPLACED }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private volatile Expected expected;


        CompletableFuture<HeartbeatAck> expect(long sequence) {
            var response = new CompletableFuture<HeartbeatAck>();
            expected = new Expected(sequence, response);
            return response;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (text.length() + data.length() > AgentProtocol.MAX_MESSAGE_BYTES) {
                reject(webSocket);
                return null;
            }
            text.append(data);
            if (last) {
                try {
                    byte[] frame = text.toString().getBytes(StandardCharsets.UTF_8);
                    if (frame.length > AgentProtocol.MAX_MESSAGE_BYTES
                            || !receive(webSocket, json.readValue(frame, Message.class))) {
                        reject(webSocket);
                        return null;
                    }
                } catch (IOException invalid) {
                    reject(webSocket);
                    return null;
                } finally {
                    text.setLength(0);
                }
            }
            webSocket.request(1);
            return null;
        }

        private final java.util.Set<UUID> reportedHalts = java.util.concurrent.ConcurrentHashMap.newKeySet();

        private boolean receive(WebSocket connection, Message message) {
            if (message instanceof ToolProtocol.HaltRecorded receipt) {
                reportedHalts.addAll(receipt.requestIds());
                return true;
            }
            if(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Control control){
                if(wakeWord!=null)wakeWord.configure(control.enabled());
                return true;
            }
            if(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Start start){voice.start(start.id(),start.cloudAsr(),()->{if(wakeWord!=null)wakeWord.relinquish();});return true;}
            if(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Stop stop){voice.cancel(stop.id());return true;}
            if (message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Begin
                    || message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Chunk
                    || message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Stop) {
                speech.receive(message, status -> {
                    try { reply(connection, status); }
                    catch (Exception disconnected) { connection.abort(); }
                });
                return true;
            }
            if (message instanceof ApplicationProtocol.Refresh refresh) {
                boolean browsers = "browsers".equals(refresh.scope());
                var refreshing = browsers ? refreshingBrowsers : refreshingApps;
                if (!refreshing.compareAndSet(false, true)) {
                    try { send(connection, new ApplicationProtocol.Item(refresh.revision(), null, true, "DISCOVERY_BUSY")); }
                    catch (Exception disconnected) { }
                    return true;
                }
                Thread.ofVirtual().name("jarvis-applications").start(() -> {
                    try {
                        var list = browsers ? InstalledApplications.INSTANCE.refreshBrowsers()
                                : InstalledApplications.INSTANCE.refresh(refresh.portablePath());
                        for (var app : list) send(connection, new ApplicationProtocol.Item(refresh.revision(), app, false, null));
                        send(connection, new ApplicationProtocol.Item(refresh.revision(), null, true, null));
                    } catch (Exception failed) {
                        try { send(connection, new ApplicationProtocol.Item(refresh.revision(), null, true, "DISCOVERY_FAILED")); }
                        catch (Exception disconnected) { }
                    } finally { refreshing.set(false); }
                });
                return true;
            }
            if (message instanceof ToolProtocol.Execute request) {
                return tools.submit(request, connection,
                        () -> socket == connection && !stopping && !connection.isOutputClosed(),
                        reply -> reply(connection, reply));
            }
            if (message instanceof ToolProtocol.Cancel cancel) {
                tools.cancel(cancel.requestId(), connection);
                return true;
            }
            Expected pending = expected;
            return message instanceof HeartbeatAck ack && pending != null
                    && ack.sequence() == pending.sequence() && pending.response().complete(ack);
        }

        private void reply(WebSocket connection, Message message) throws IOException, InterruptedException {
            try {
                send(connection, message);
            } catch (ExecutionException | TimeoutException disconnected) {
                throw new IOException("Could not send tool response", disconnected);
            }
        }

        private void reject(WebSocket socket) {
            System.err.println("NEXA Agent WS closeCode=1007 reason=invalid_server_frame");
            closed.complete(1007);
            socket.abort();
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            System.err.println("NEXA Agent WS onClose closeCode=" + statusCode + " reason=" + safeSocketReason(reason));
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            System.err.println("NEXA Agent WS onError closeCode=1006 exception="
                    + error.getClass().getSimpleName() + " reason=" + safeSocketReason(error.getMessage()));
            closed.complete(1006);
        }

        private record Expected(long sequence, CompletableFuture<HeartbeatAck> response) {
        }
    }
}
