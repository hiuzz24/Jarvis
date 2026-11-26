package dev.jarvis.server.devices;

import dev.jarvis.server.chat.ChatChanges;
import dev.jarvis.server.tools.ToolHistory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
class DeviceEvents {

    private static final int MAX_STREAMS = 12;
    private final Map<UUID, Stream> streams = new HashMap<>();
    private final SessionRepository<? extends Session> sessions;
    private final DeviceStatus statuses;

    private final ToolHistory tools;
    private final ChatChanges chats;
    private final VoiceBridge voice;

    DeviceEvents(SessionRepository<? extends Session> sessions, DeviceStatus statuses, ToolHistory tools,
            ChatChanges chats,VoiceBridge voice) {
        this.voice=voice;
        this.sessions = sessions;
        this.statuses = statuses;
        this.tools = tools;
        this.chats = chats;
    }

    SseEmitter open(UUID ownerId, String sessionId) {
        UUID id = UUID.randomUUID();
        var emitter = new SseEmitter(0L);
        emitter.onCompletion(() -> remove(id));
        emitter.onTimeout(() -> remove(id));
        emitter.onError(error -> remove(id));
        synchronized (streams) {
            if (streams.size() >= MAX_STREAMS) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many status streams.");
            }
            streams.put(id, new Stream(ownerId, sessionId, emitter));
        }
        return emitter;
    }

    @Scheduled(fixedDelay = 1000)
    void sendSnapshots() {
        Map<UUID, Stream> current;
        synchronized (streams) {
            current = Map.copyOf(streams);
        }
        var snapshots = new HashMap<UUID, List<DeviceStatus.View>>();
        var histories = new HashMap<UUID, List<ToolHistory.View>>();
        var chatRevisions = new HashMap<UUID, Long>();
        var taskStatuses = new HashMap<UUID, List<ChatChanges.TaskStatus>>();
        for (var entry : current.entrySet()) {
            Stream stream = entry.getValue();
            try {
                if (!authenticated(stream)) {
                    remove(entry.getKey());
                    stream.emitter.complete();
                    continue;
                }
                var devices = snapshots.computeIfAbsent(stream.ownerId, statuses::list);
                var history = histories.computeIfAbsent(stream.ownerId, tools::list);
                boolean sent = false;
                var voiceSnapshot=voice.list(stream.ownerId);
                if(!voiceSnapshot.equals(stream.lastVoice)){stream.emitter.send(SseEmitter.event().name("voice.status").data(voiceSnapshot));stream.lastVoice=voiceSnapshot;sent=true;}
                if (!devices.equals(stream.last)) {
                    stream.emitter.send(SseEmitter.event().name("agent.status").data(devices).reconnectTime(1500));
                    stream.last = devices;
                    sent = true;
                }
                if (!history.equals(stream.lastTools)) {
                    stream.emitter.send(SseEmitter.event().name("tool.status").data(history));
                    stream.lastTools = history;
                    sent = true;
                }
                long revision = chatRevisions.computeIfAbsent(stream.ownerId, chats::revision);
                if (revision != stream.lastChatRevision) {
                    stream.emitter.send(SseEmitter.event().name("chat.status").data(Map.of("revision", revision)));
                    stream.lastChatRevision = revision;
                    sent = true;
                }
                var tasks = taskStatuses.computeIfAbsent(stream.ownerId, chats::taskStatuses);
                if (!tasks.equals(stream.lastTasks)) {
                    stream.emitter.send(SseEmitter.event().name("task.status").data(tasks));
                    stream.lastTasks = tasks;
                    sent = true;
                }
                long speechRevision = chats.speechRevision(stream.ownerId);
                if (speechRevision != stream.lastSpeechRevision) {
                    stream.emitter.send(SseEmitter.event().name("speech.status").data(Map.of("revision",speechRevision)));
                    stream.lastSpeechRevision = speechRevision;
                    sent = true;
                }
                if (sent) {
                    stream.idleTicks = 0;
                } else if (++stream.idleTicks >= 5) {
                    stream.emitter.send(SseEmitter.event().name("stream.keepalive").data("{}"));
                    stream.idleTicks = 0;
                }
            } catch (IOException | IllegalStateException | DataAccessException disconnected) {
                remove(entry.getKey());
                stream.emitter.complete();
            }
        }
    }

    private boolean authenticated(Stream stream) {
        Session session = sessions.findById(stream.sessionId);
        SecurityContext context = session == null ? null
                : session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return context != null && context.getAuthentication() != null
                && context.getAuthentication().isAuthenticated()
                && stream.ownerId.toString().equals(context.getAuthentication().getName());
    }

    private void remove(UUID id) {
        synchronized (streams) {
            streams.remove(id);
        }
    }

    private static final class Stream {
        final UUID ownerId;
        final String sessionId;
        final SseEmitter emitter;
        List<DeviceStatus.View> last;
        List<ToolHistory.View> lastTools;
        long lastChatRevision = -1;
        List<VoiceBridge.View> lastVoice=List.of();
        List<ChatChanges.TaskStatus> lastTasks = List.of();
        long lastSpeechRevision = -1;
        int idleTicks;

        Stream(UUID ownerId, String sessionId, SseEmitter emitter) {
            this.ownerId = ownerId;
            this.sessionId = sessionId;
            this.emitter = emitter;
        }
    }
}
