package dev.jarvis.server.devices;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.audit.AuditEvents.Kind;
import dev.jarvis.server.tools.ToolResults;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.AgentProtocol.Heartbeat;
import dev.jarvis.shared.protocol.AgentProtocol.HeartbeatAck;
import dev.jarvis.shared.protocol.AgentProtocol.Hello;
import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AgentConnections extends TextWebSocketHandler {

    static final String IDENTITY = AgentConnections.class.getName() + ".identity";
    private static final CloseStatus REVOKED = new CloseStatus(AgentProtocol.REVOKED, "Device revoked");
    private static final CloseStatus REPLACED = new CloseStatus(AgentProtocol.REPLACED, "Socket replaced");
    private static final CloseStatus EXPIRED = new CloseStatus(4008, "Agent heartbeat timed out");
    private static final long HELLO_TIMEOUT = Duration.ofSeconds(8).toNanos();
    private static final long HEARTBEAT_TIMEOUT = Duration.ofSeconds(15).toNanos();
    private static final Logger LOG = LoggerFactory.getLogger(AgentConnections.class);

    private final ObjectMapper json = AgentProtocol.mapper();
    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private final DeviceStore devices;
    private final AuditEvents audit;

    private final ToolResults toolResults;
    private final ApplicationEventPublisher events;

    AgentConnections(DeviceStore devices, AuditEvents audit, ToolResults toolResults, ApplicationEventPublisher events) {
        this.devices = devices;
        this.audit = audit;
        this.toolResults = toolResults;
        this.events = events;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        var identity = (DeviceStore.Identity) session.getAttributes().get(IDENTITY);
        Connection previous = null;
        boolean active;
        synchronized (connections) {
            active = devices.active(identity.id());
            if (active) {
                var socket = new ConcurrentWebSocketSessionDecorator(session, 3000, 8192);
                previous = connections.put(identity.id(), new Connection(identity, socket));
            }
        }
        if (!active) {
            close(session, REVOKED);
        } else if (previous != null) {
            close(previous.socket, REPLACED);
            recordDisconnect(previous, Kind.AGENT_DISCONNECTED);
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, org.springframework.web.socket.BinaryMessage frame) {
        var identity = (DeviceStore.Identity) session.getAttributes().get(IDENTITY);
        var current = connections.get(identity.id());
        if (!ready(current) || !current.socket.getId().equals(session.getId())
                || !current.capabilities.contains(dev.jarvis.shared.protocol.VoiceAudio.CAPABILITY)) {
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        dev.jarvis.shared.protocol.VoiceAudio audio;
        try {
            audio = dev.jarvis.shared.protocol.VoiceAudio.decode(frame.getPayload());
        } catch (IllegalArgumentException invalid) {
            close(session, CloseStatus.BAD_DATA);
            return;
        }
        events.publishEvent(new VoiceAudioReceipt(identity.id(), current.id, audio));
    }

    public record VoiceAudioReceipt(UUID device, UUID connection, dev.jarvis.shared.protocol.VoiceAudio audio) {}

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage frame) throws IOException {
        if (frame.getPayloadLength() > AgentProtocol.MAX_MESSAGE_BYTES) {
            close(session, CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        Message message;
        try {
            message = json.readValue(frame.asBytes(), Message.class);
        } catch (JsonProcessingException invalid) {
            close(session, CloseStatus.BAD_DATA);
            return;
        }

        var identity = (DeviceStore.Identity) session.getAttributes().get(IDENTITY);
        if(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Event voice){
            var current=connections.get(identity.id());
            if(ready(current)&&current.socket.getId().equals(session.getId())&&current.capabilities.contains(dev.jarvis.shared.protocol.VoiceProtocol.CAPABILITY)){
                events.publishEvent(new VoiceReceipt(identity.id(),current.id,voice));return;
            }
            close(session,CloseStatus.POLICY_VIOLATION);return;
        }
        if (message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Status status) {
            var connection = connections.get(identity.id());
            if (ready(connection) && connection.socket.getId().equals(session.getId())
                    && connection.capabilities.contains(dev.jarvis.shared.protocol.SpeechProtocol.CAPABILITY)) {
                events.publishEvent(new SpeechReceipt(identity.id(), connection.id, status));
                return;
            }
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (message instanceof ApplicationProtocol.Item item) {
            var connection = connections.get(identity.id());
            if (ready(connection) && connection.socket.getId().equals(session.getId())) {
                ApplicationSnapshots.receive(identity.id(), connection.id, item);
                return;
            }
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (message instanceof ToolProtocol.Halted halted) {
            var active = connections.get(identity.id());
            if (ready(active) && active.socket.getId().equals(session.getId()) && active.haltSession != null) {
                var processed = toolResults.reconcileHalts(identity.id(), active.haltSession, halted.requestIds());
                if (!processed.isEmpty()) {
                    synchronized (active.socket) {
                        if (active.socket.isOpen()) active.socket.sendMessage(
                                new TextMessage(json.writeValueAsString(new ToolProtocol.HaltRecorded(processed))));
                    }
                }
                return;
            }
            close(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (message instanceof ToolProtocol.Accepted || message instanceof ToolProtocol.Result) {
            var connection = connections.get(identity.id());
            String frameType = message instanceof ToolProtocol.Accepted ? "Accepted" : "Result";
            UUID requestId = message instanceof ToolProtocol.Accepted accepted ? accepted.requestId()
                    : ((ToolProtocol.Result) message).requestId();
            if (!ready(connection) || !connection.socket.getId().equals(session.getId())) {
                LOG.warn("Agent WS receipt refused socket={} frame={} requestId={} code=SOCKET_NOT_CURRENT closeCode={}",
                        session.getId(), frameType, requestId, CloseStatus.POLICY_VIOLATION.getCode());
                close(session, CloseStatus.POLICY_VIOLATION.withReason("RECEIPT_REJECTED SOCKET_NOT_CURRENT"));
                return;
            }
            var rejection = toolResults.rejection(identity.id(), connection.id, message);
            if (rejection == null) {
                if (message instanceof ToolProtocol.Result) {
                    synchronized (connection.socket) {
                        if (connection.drive != null && connection.drive.request().equals(requestId))
                            connection.drive = null;
                    }
                }
                return;
            }
            LOG.warn("Agent WS receipt refused socket={} frame={} requestId={} tool={} code={} errorCode={} shape={} closeCode={}",
                    session.getId(), frameType, requestId, rejection.toolCode(), rejection.code(),
                    message instanceof ToolProtocol.Result result && result.errorCode() != null ? result.errorCode() : "",
                    rejection.shape(), CloseStatus.POLICY_VIOLATION.getCode());
            close(session, CloseStatus.POLICY_VIOLATION.withReason(
                    closeReason("RECEIPT_REJECTED " + rejection.code() + " " + rejection.toolCode())));
            return;
        }
        Connection connection;
        CloseStatus rejection = null;
        HeartbeatAck acknowledgement = null;
        boolean connected = false;
        synchronized (connections) {
            connection = connections.get(identity.id());
            if (connection == null || !connection.socket.getId().equals(session.getId())) {
                return;
            }
            if (message instanceof Hello hello && !connection.hello) {
                if (devices.hello(identity, hello.version(), hello.platform())) {
                    connection.capabilities = Set.copyOf(hello.capabilities());
                    var sessions = connection.capabilities.stream().filter(c -> c.matches("halt_[0-9a-f]{26}")).toList();
                    connection.haltSession = sessions.size() == 1 ? sessions.get(0) : null;
                    connection.lastSeen = System.nanoTime();
                    connection.hello = true;
                    connected = true;
                } else {
                    rejection = REVOKED;
                }
            } else if (message instanceof Heartbeat beat && connection.hello && beat.sequence() > connection.sequence) {
                OffsetDateTime received = OffsetDateTime.now(ZoneOffset.UTC);
                if (devices.heartbeat(identity.id(), received)) {
                    connection.sequence = beat.sequence();
                    connection.browsers=connection.capabilities.contains("personal_tab")?beat.connectedBrowsers():java.util.List.of();
                    connection.lastSeen = System.nanoTime();
                    acknowledgement = new HeartbeatAck(beat.sequence(), received.toInstant().toString(), connection.haltSession == null ? null : true);
                } else {
                    rejection = REVOKED;
                }
            } else {
                rejection = CloseStatus.POLICY_VIOLATION;
            }
        }
        if (connected) events.publishEvent(new Connected(identity.id()));
        if (rejection != null) {
            close(connection.socket, rejection);
        } else if (acknowledgement != null) {
            synchronized (connection.socket) {
                if (connection.socket.isOpen()) {
                    connection.socket.sendMessage(new TextMessage(json.writeValueAsString(acknowledgement)));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        LOG.warn("Agent WS onError socket={} closeCode={} exception={} reason={}", session.getId(),
                CloseStatus.SERVER_ERROR.getCode(), exception.getClass().getSimpleName(), cleanSocketReason(exception.getMessage()));
        disconnected(session);
        close(session, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        LOG.info("Agent WS onClose socket={} closeCode={} reason={}", session.getId(), status.getCode(), cleanSocketReason(status.getReason()));
        disconnected(session);
    }

    public boolean online(UUID id) {
        return ready(connections.get(id));
    }

    public java.util.List<String> connectedBrowsers(UUID id) {
        var current=connections.get(id);
        return ready(current)?current.browsers:java.util.List.of();
    }

    Set<String> onlineCapabilities(UUID id) {
        var connection = connections.get(id);
        return ready(connection) ? connection.capabilities : null;
    }

    public UUID toolConnection(UUID device, String code) {
        var connection = connections.get(device);
        return ready(connection) && connection.capabilities.contains(code) ? connection.id : null;
    }

    public boolean sendTool(UUID device, UUID connectionId, Message message) throws IOException {
        if (!(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Control) && !(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Start) && !(message instanceof dev.jarvis.shared.protocol.VoiceProtocol.Stop) && !(message instanceof ToolProtocol.Execute) && !(message instanceof ToolProtocol.Cancel)
                && !(message instanceof ApplicationProtocol.Refresh)
                && !(message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Begin)
                && !(message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Chunk)
                && !(message instanceof dev.jarvis.shared.protocol.SpeechProtocol.Stop)) {
            throw new IllegalArgumentException("Only server tool frames may be dispatched");
        }
        var connection = connections.get(device);
        if (connection == null || !connection.id.equals(connectionId)) {
            return false;
        }
        synchronized (connection.socket) {
            if (connections.get(device) != connection || !ready(connection)) {
                return false;
            }
            try {
                Message wire = message instanceof ToolProtocol.Execute command
                        ? forCapabilities(command, connection.capabilities) : message;
                if (wire == null) return false;
                String payload = json.writeValueAsString(wire);
                if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > AgentProtocol.MAX_MESSAGE_BYTES)
                    throw new IllegalArgumentException("Agent frame too large");
                connection.socket.sendMessage(new TextMessage(payload));
                if (wire instanceof ToolProtocol.Execute sent) {
                    // One active operation per device. Do not retain any input payload.
                    connection.drive = sent.task() != null && ToolCatalog.WINDOW_INPUT_ACTION.equals(sent.toolCode())
                            && "DRIVE".equals(sent.arguments().get("execution_mode"))
                            ? new ActiveDrive(sent.task().id(), sent.requestId(), sent.expiresAt()) : null;
                }
                return true;
            } catch (IllegalStateException closing) {
                throw new IOException("Agent socket closed during dispatch", closing);
            }
        }
    }

    static ToolProtocol.Execute forCapabilities(ToolProtocol.Execute command, Set<String> capabilities) {
        if (command.task() == null) return command;
        boolean tasks = capabilities.contains(ToolProtocol.TASK_SCOPE_CAPABILITY);
        // Legacy task metadata can be omitted. Never downgrade an Owner's single-window restriction.
        if (command.task().windowAnchor() != null
                && (!tasks || !capabilities.contains(ToolProtocol.WINDOW_SCOPE_CAPABILITY))) return null;
        return tasks ? command : new ToolProtocol.Execute(command.requestId(), command.toolCode(),
                command.arguments(), command.expiresAt());
    }

    public String haltSession(UUID device, UUID connectionId) {
        var current = connections.get(device);
        return current != null && current.id.equals(connectionId) ? current.haltSession : null;
    }

    private static String cleanSocketReason(String reason) {
        if (reason == null || ToolCatalog.containsTypeCredential(reason)) return "";
        String clean = reason.replaceAll("[\\p{Cntrl}]", " ");
        return clean.substring(0, Math.min(180, clean.length()));
    }

    private static boolean ready(Connection connection) {
        return connection != null && connection.hello && !connection.expired(System.nanoTime())
                && connection.socket.isOpen();
    }

    public record Connected(UUID device) {}

    public record Disconnected(UUID connectionId) {
    }

    public record VoiceReceipt(UUID device,UUID connection,dev.jarvis.shared.protocol.VoiceProtocol.Event event){}
    public record SpeechReceipt(UUID device, UUID connection, dev.jarvis.shared.protocol.SpeechProtocol.Status status) {}

    void revoke(UUID id) {
        Connection connection;
        synchronized (connections) {
            connection = connections.remove(id);
        }
        if (connection != null) {
            close(connection.socket, REVOKED);
            recordDisconnect(connection, Kind.AGENT_DISCONNECTED);
        }
    }

    @Scheduled(fixedDelay = 1000)
    void expireIdleConnections() {
        var expired = new ArrayList<Connection>();
        long now = System.nanoTime();
        synchronized (connections) {
            connections.values().removeIf(connection -> {
                if (!connection.expired(now)) {
                    return false;
                }
                expired.add(connection);
                return true;
            });
        }
        for (Connection connection : expired) {
            LOG.warn("Agent WS timeout device={} socket={} closeCode={} phase={}", connection.identity.id(),
                    connection.socket.getId(), EXPIRED.getCode(), connection.hello ? "heartbeat" : "hello");
            close(connection.socket, EXPIRED);
            recordDisconnect(connection, Kind.AGENT_TIMED_OUT);
        }
    }

    private void disconnected(WebSocketSession session) {
        var identity = (DeviceStore.Identity) session.getAttributes().get(IDENTITY);
        Connection removed = null;
        synchronized (connections) {
            var current = connections.get(identity.id());
            if (current != null && current.socket.getId().equals(session.getId())) {
                removed = connections.remove(identity.id());
            }
        }
        if (removed != null) {
            recordDisconnect(removed, Kind.AGENT_DISCONNECTED);
        }
    }

    private void recordDisconnect(Connection connection, Kind event) {
        if (connection.hello) {
            try {
                audit.record(event, connection.identity.ownerId(), connection.identity.id());
            } catch (org.springframework.dao.DataAccessException exception) {
                LOG.warn("Could not audit Agent disconnect for device {}", connection.identity.id());
            }
            try {
                events.publishEvent(new Disconnected(connection.id));
            } catch (org.springframework.dao.DataAccessException exception) {
                LOG.warn("Could not reconcile tools for disconnected device {}", connection.identity.id());
            }
        }
    }

    /** WebSocket close reasons are limited to 123 UTF-8 bytes; codes and tool names here are ASCII. */
    public static String closeReason(String reason) {
        String clean = reason.replaceAll("[^A-Za-z0-9_ .:-]", "");
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException ignored) {
            // The peer may already have disconnected.
        }
    }

    private record ActiveDrive(UUID turn, UUID request, String expiresAt) {}

    /**
     * Stop-only interrupt for a live native turn. Caller holds the authenticated Owner lock.
     * No execute, permit, replay or persistence. The durable fence and after-commit cancel are
     * still required, even on I/O failure. A socket change drops this in-memory route.
     */
    public boolean interruptDrive(UUID owner, UUID device, UUID turn) {
        if (device == null || turn == null) return false;
        var connection = connections.get(device);
        if (!ready(connection) || !connection.identity.ownerId().equals(owner)) return false;
        synchronized (connection.socket) {
            var active = connection.drive;
            if (active == null || !turn.equals(active.turn()) || connections.get(device) != connection) return false;
            try {
                if (!java.time.Instant.now().isBefore(java.time.Instant.parse(active.expiresAt()))) return false;
                connection.drive = null;
                boolean sent = sendTool(device, connection.id, new ToolProtocol.Cancel(active.request()));
                LOG.info("NEXA STOP_INTERRUPT request={} sent={}", active.request(), sent);
                return sent;
            } catch (IOException | RuntimeException failed) {
                LOG.warn("NEXA STOP_INTERRUPT request={} sent=false error={}", active.request(), failed.getClass().getSimpleName());
                return false;
            }
        }
    }

    /** Hides the virtual cursor on the authenticated Owner's device when a run pauses, stops or ends. */
    public boolean clearPointer(UUID owner, UUID device) {
        if (owner == null || device == null) return false;
        var connection = connections.get(device);
        if (!ready(connection) || !connection.identity.ownerId().equals(owner)) return false;
        try {
            return sendTool(device, connection.id, new ToolProtocol.Cancel(ToolCatalog.POINTER_CLEAR_REQUEST_ID));
        } catch (IOException | RuntimeException failed) {
            return false;
        }
    }

    private static final class Connection {
        ActiveDrive drive; // guarded by socket
        final DeviceStore.Identity identity;
        final WebSocketSession socket;
        final UUID id = UUID.randomUUID();
        volatile long lastSeen = System.nanoTime();
        long sequence;
        volatile boolean hello;
        volatile String haltSession;
        volatile java.util.List<String> browsers=java.util.List.of();
        Set<String> capabilities = Set.of();

        Connection(DeviceStore.Identity identity, WebSocketSession socket) {
            this.identity = identity;
            this.socket = socket;
        }

        boolean expired(long now) {
            return now - lastSeen >= (hello ? HEARTBEAT_TIMEOUT : HELLO_TIMEOUT);
        }
    }
}
