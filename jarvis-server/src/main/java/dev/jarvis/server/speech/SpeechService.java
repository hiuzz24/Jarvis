package dev.jarvis.server.speech;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.*;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.sql.*;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;

@Service
public class SpeechService {
    @org.springframework.beans.factory.annotation.Autowired private dev.jarvis.server.chat.CloudConsents cloudConsents;
    private final JdbcClient jdbc;
    private final AgentConnections agents;
    private final TtsProvider provider;
    private final String ttsKey;
    private final String chatKey;
    private final Map<UUID, Active> active = new ConcurrentHashMap<>();
    // One bounded, expiring response per paired device; no persistent audio files.
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();
    private volatile boolean ready;

    SpeechService(JdbcClient jdbc, AgentConnections agents, TtsProvider provider,
            @Value("${QWEN_TTS_API_KEY:${QWEN_API_KEY:}}") String ttsKey,
            @Value("${QWEN_API_KEY:}") String chatKey) {
        this.jdbc = jdbc; this.agents = agents; this.provider = provider;
        this.ttsKey = ttsKey; this.chatKey = chatKey;
    }

    private void owns(UUID owner, UUID device) {
        if (!jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=? AND revoked_at IS NULL)")
                .params(device, owner).query(Boolean.class).single())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found.");
    }

    public Settings settings(UUID owner, UUID device) { owns(owner, device); return settings(device); }

    private Settings settings(UUID device) {
        return jdbc.sql("SELECT * FROM voice_settings WHERE device_id=?").param(device)
                .query((row, n) -> new Settings(row.getBoolean("enabled"), row.getBoolean("automatic"),
                        row.getBoolean("include_chat"), row.getString("voice"), row.getDouble("speed"),
                        row.getInt("volume"))).optional().orElse(new Settings(false, true, false, "longanhuan_v3.1", 1, 70));
    }

    @Transactional
    public Settings configure(UUID owner, UUID device, Settings settings) {
        owns(owner, device);
        if (!QwenTtsProvider.VOICES.contains(settings.voice()) || !Double.isFinite(settings.speed())
                || settings.speed() < 0.5 || settings.speed() > 2 || settings.volume() < 0 || settings.volume() > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid voice settings.");
        stop(owner, device);
        cache.remove(device);
        jdbc.sql("""
                INSERT INTO voice_settings(device_id,enabled,automatic,include_chat,voice,speed,volume)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT(device_id) DO UPDATE SET enabled=EXCLUDED.enabled,
                automatic=EXCLUDED.automatic,include_chat=EXCLUDED.include_chat,voice=EXCLUDED.voice,
                speed=EXCLUDED.speed,volume=EXCLUDED.volume,enabled_at=clock_timestamp(),updated_at=clock_timestamp()
                """).params(device, settings.enabled(), settings.automatic(), settings.includeChat(), settings.voice(),
                        settings.speed(), settings.volume()).update();
        return settings;
    }

    public Map<String, Object> catalog() {
        return Map.of("model", QwenTtsProvider.MODEL, "configured", provider.available(),
                "voices", List.of(Map.of("id", "longanhuan_v3.1", "name", "Long An Huan · Nữ"),
                        Map.of("id", "longanlingxin_v3.1", "name", "Long An Lingxin · Nữ"),
                        Map.of("id", "xunanchuan_v3.1", "name", "Xu Nanchuan · Nam")),
                "maxCharacters", 600, "requestsPerMinute", 6, "requestsPerDay", 60);
    }

    public List<Job> jobs(UUID owner, UUID device) {
        owns(owner, device);
        return jdbc.sql("SELECT * FROM speech_jobs WHERE device_id=? ORDER BY created_at DESC LIMIT 50")
                .param(device).query(SpeechService::job).list();
    }

    public Map<String, Object> usage(UUID owner, UUID device) {
        owns(owner, device);
        return jdbc.sql("""
                SELECT COALESCE(sum(api_calls),0) calls,COALESCE(sum(characters),0) characters,
                COALESCE(sum((usage->>'input_tokens')::bigint),0) input_tokens,
                COALESCE(sum((usage->>'output_tokens')::bigint),0) output_tokens
                FROM speech_jobs WHERE device_id=? AND created_at>=date_trunc('day',clock_timestamp())
                """).param(device).query((r,n) -> Map.<String,Object>of("calls",r.getLong("calls"),
                        "characters",r.getLong("characters"),"inputTokens",r.getLong("input_tokens"),
                        "outputTokens",r.getLong("output_tokens"))).single();
    }

    public Job test(UUID owner, UUID device) {
        owns(owner, device); requireEnabled(device);
        if (jdbc.sql("SELECT count(*) FROM speech_jobs WHERE device_id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING')")
                .param(device).query(Long.class).single() >= 4)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many speech requests.");
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO speech_jobs(id,device_id,phase) VALUES (?,?,'TEST')").params(id,device).update();
        changed(device);
        return find(id);
    }

    public synchronized void replay(UUID owner, UUID device, UUID turn) {
        owns(owner, device); requireEnabled(device);
        var audio = cache.get(device);
        if (audio == null || !Objects.equals(audio.turn(), turn) || audio.expires() < System.currentTimeMillis()) {
            // An explicit first play is useful when automatic playback is off. Never retry an existing synthesis.
            int inserted = jdbc.sql("""
                    INSERT INTO speech_jobs(id,device_id,turn_id,phase)
                    SELECT ?,a.device_id,a.id,'MANUAL' FROM ai_requests a JOIN conversations c ON c.id=a.conversation_id
                    WHERE a.id=? AND a.device_id=? AND c.owner_id=? AND a.status IN ('SUCCEEDED','FAILED')
                      AND a.created_at>clock_timestamp()-interval '5 minutes'
                      AND NOT EXISTS(SELECT 1 FROM speech_jobs j WHERE j.turn_id=a.id AND j.phase IN ('FINAL','MANUAL'))
                    ON CONFLICT(turn_id,phase) DO NOTHING
                    """).params(UUID.randomUUID(),turn,device,owner).update();
            if (inserted==1) { changed(device); return; }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Audio expired or unavailable. No automatic cloud retry.");
        }
        if (System.currentTimeMillis() - audio.lastPlay < 1500)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Wait before replaying audio.");
        stop(owner, device);
        audio.lastPlay = System.currentTimeMillis();
        var replay = new Active(UUID.randomUUID(), device, agents.toolConnection(device, SpeechProtocol.CAPABILITY));
        if (replay.connection == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent offline or unsupported.");
        // Replay is explicit, uses a new transfer ID, and never makes another cloud request.
        jdbc.sql("INSERT INTO speech_jobs(id,device_id,phase,status) VALUES (?,?,'REPLAY','SENDING')")
                .params(replay.id,device).update();
        active.put(device,replay);
        replay.worker = Thread.ofVirtual().name("speech-replay").start(() -> {
            try { send(replay, audio.bytes(), settings(device).volume()); }
            catch (Exception failed) { finish(replay, "FAILED", "AUDIO_TRANSFER_FAILED"); }
        });
    }

    private void requireEnabled(UUID device) {
        if (!settings(device).enabled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Voice Response is off.");
    }

    public void stop(UUID owner, UUID device) {
        owns(owner, device);
        jdbc.sql("UPDATE speech_jobs SET status='STOPPED',updated_at=clock_timestamp() WHERE device_id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING')")
                .param(device).update();
        Active running = active.remove(device);
        if (running != null) cancel(running);
        changed(device);
    }

    private void cancel(Active running) {
        try { agents.sendTool(running.device,running.connection,new SpeechProtocol.Stop(running.id)); }
        catch (Exception ignored) { }
        if (running.worker != null) running.worker.interrupt();
    }

    @Scheduled(fixedDelay=300, initialDelay=1500)
    void tick() {
        if (!ready) return;
        cache.entrySet().removeIf(entry -> entry.getValue().expires() < System.currentTimeMillis());
        active.values().forEach(running -> {
            var job = find(running.id);
            if (job == null || "STOPPED".equals(job.status()) || !settings(running.device).enabled()) {
                if (active.remove(running.device,running)) cancel(running);
            } else if (!running.connection.equals(agents.toolConnection(running.device,SpeechProtocol.CAPABILITY))) {
                finish(running,"FAILED","AGENT_OFFLINE"); cancel(running);
            } else if (System.currentTimeMillis()-running.started>100_000) {
                finish(running,"FAILED","AUDIO_TIMEOUT"); cancel(running);
            }
        });
        jdbc.sql("UPDATE speech_jobs SET status='FAILED',error_code='SPEECH_INTERRUPTED',updated_at=clock_timestamp() WHERE status IN ('SYNTHESIZING','SENDING','RECEIVING','SPEAKING') AND updated_at<clock_timestamp()-interval '110 seconds'").update();
        var pending = jdbc.sql("SELECT * FROM speech_jobs WHERE status='QUEUED' ORDER BY created_at LIMIT 8")
                .query(SpeechService::job).list();
        for (var job : pending) {
            if (active.size() >= 8) break;
            if (jdbc.sql("UPDATE speech_jobs SET status='SYNTHESIZING',updated_at=clock_timestamp() WHERE id=? AND status='QUEUED'")
                    .param(job.id()).update()!=1) continue;
            changed(job.deviceId());
            var running = new Active(job.id(),job.deviceId(),agents.toolConnection(job.deviceId(),SpeechProtocol.CAPABILITY));
            var previous = active.put(job.deviceId(),running);
            if (previous != null) { finish(previous,"STOPPED",null); cancel(previous); }
            running.worker = Thread.ofVirtual().name("qwen-speech").start(() -> synthesize(running,job));
        }
    }

    private void synthesize(Active running, Job job) {
        try {
            Settings settings = settings(job.deviceId());
            if (!settings.enabled() || job.createdAt().isBefore(OffsetDateTime.now().minusMinutes(2)))
                throw new TtsProvider.Failure("VOICE_DISABLED_OR_STALE");
            if (running.connection == null) throw new TtsProvider.Failure("AGENT_OFFLINE_OR_UNSUPPORTED");
            if (!provider.available()) throw new TtsProvider.Failure("TTS_CONFIG_INVALID");
            String text = "TEST".equals(job.phase()) ? "Xin chào, tôi là Jarvis. Tôi sẵn sàng hỗ trợ bạn bằng tiếng Việt." : text(job);
            text = SpeechText.prepare(text,ttsKey,chatKey);
            if (text == null) throw new TtsProvider.Failure("SPEECH_CONTENT_WITHHELD");
            if (!reserve(running,text.length())) throw new TtsProvider.Failure("TTS_LOCAL_RATE_LIMIT");
            UUID owner=jdbc.sql("SELECT owner_id FROM devices WHERE id=?").param(job.deviceId()).query(UUID.class).single();
            if(cloudConsents.get(owner,"qwen").mode()==dev.jarvis.server.chat.CloudConsents.Mode.NEVER)throw new TtsProvider.Failure("CLOUD_CONSENT_DENIED");
            var audio = provider.synthesize(text,settings.voice(),settings.speed());
            jdbc.sql("UPDATE speech_jobs SET usage=CAST(? AS jsonb) WHERE id=?")
                    .param(audio.usage().toString()).param(running.id).update();
            if (active.get(running.device)!=running || !settings(running.device).enabled()) return;
            if (cache.size() < 24 || cache.containsKey(running.device))
                cache.put(running.device,new Cached(job.turnId(),audio.wav(),System.currentTimeMillis()+300_000));
            send(running,audio.wav(),settings.volume());
        } catch (TtsProvider.Failure failure) { finish(running,"FAILED",failure.code); }
        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); finish(running,"STOPPED",null); }
        catch (Exception unavailable) { finish(running,"FAILED","TTS_UNAVAILABLE"); }
    }

    private synchronized boolean reserve(Active running, int characters) {
        if (active.get(running.device)!=running) return false;
        long minute = jdbc.sql("SELECT COALESCE(sum(api_calls),0) FROM speech_jobs WHERE created_at>clock_timestamp()-interval '1 minute'")
                .query(Long.class).single();
        long day = jdbc.sql("SELECT COALESCE(sum(api_calls),0) FROM speech_jobs WHERE created_at>=date_trunc('day',clock_timestamp())")
                .query(Long.class).single();
        if (minute>=6 || day>=60) return false;
        return jdbc.sql("UPDATE speech_jobs SET api_calls=1,characters=? WHERE id=? AND status='SYNTHESIZING' AND api_calls=0")
                .params(characters,running.id).update()==1;
    }

    private String text(Job job) throws Exception {
        return jdbc.sql("""
                SELECT a.status ai_status,a.error_code,t.status tool_status,c.code tool_code,e.output,
                  e.accepted_at,e.finished_at,m.content,task_result.content AS task_summary
                FROM ai_requests a LEFT JOIN tool_requests t ON t.id=a.tool_request_id
                LEFT JOIN tools c ON c.id=t.tool_id
                LEFT JOIN tool_executions e ON e.request_id=t.id
                LEFT JOIN messages m ON m.request_id=a.id AND m.kind='REPLY'
                LEFT JOIN agent_tasks task ON task.id=a.id
                LEFT JOIN messages task_result ON task_result.request_id=task.id AND task_result.kind='TOOL_RESULT'
                WHERE a.id=?
                """).param(job.turnId()).query((row,n) -> {
                    String summary = row.getString("task_summary");
                    if (summary != null) return summary;
                    String tool = row.getString("tool_code");
                    if (tool == null) return "SUCCEEDED".equals(row.getString("ai_status")) ? row.getString("content")
                            : "NEXA chưa hoàn tất được phản hồi. Hãy xem lỗi trong Chat.";
                    String state = row.getString("tool_status");
                    if ("PENDING".equals(job.phase()) && !"PENDING_APPROVAL".equals(state)) return null;
                    if ("SUCCEEDED".equals(state) && (row.getObject("accepted_at")==null || row.getObject("finished_at")==null)) return null;
                    try {
                        JsonNode output = row.getString("output")==null ? null : AgentProtocol.mapper().readTree(row.getString("output"));
                        return SpeechText.tool(state,tool,output);
                    } catch (Exception invalid) { return null; }
                }).optional().orElse(null);
    }

    private void send(Active running, byte[] wav, int volume) throws Exception {
        update(running.id,"SENDING",null);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(wav));
        if (!agents.sendTool(running.device,running.connection,new SpeechProtocol.Begin(running.id,wav.length,hash,volume)))
            throw new TtsProvider.Failure("AGENT_OFFLINE");
        running.receiving.get(6,TimeUnit.SECONDS);
        for (int offset=0,sequence=0; offset<wav.length; offset+=SpeechProtocol.CHUNK_BYTES,sequence++) {
            if (Thread.currentThread().isInterrupted() || active.get(running.device)!=running) throw new InterruptedException();
            byte[] chunk = Arrays.copyOfRange(wav,offset,Math.min(wav.length,offset+SpeechProtocol.CHUNK_BYTES));
            if (!agents.sendTool(running.device,running.connection,new SpeechProtocol.Chunk(running.id,sequence,
                    Base64.getEncoder().encodeToString(chunk),offset+chunk.length==wav.length)))
                throw new TtsProvider.Failure("AGENT_OFFLINE");
        }
    }

    @EventListener
    public void receipt(AgentConnections.SpeechReceipt event) {
        var running = active.get(event.device());
        if (running==null || !running.id.equals(event.status().id()) || !running.connection.equals(event.connection())) return;
        String state = event.status().state();
        if ("RECEIVING".equals(state)) { running.receiving.complete(null); update(running.id,state,null); }
        else if ("SPEAKING".equals(state)) update(running.id,state,null);
        else if ("FINISHED".equals(state) || "STOPPED".equals(state)) finish(running,state,null);
        else finish(running,"FAILED",state);
    }

    @EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void recover() {
        // A Server restart never replays outstanding speech. New chat transitions create new jobs.
        jdbc.sql("UPDATE speech_jobs SET status='STOPPED',error_code='SPEECH_INTERRUPTED',updated_at=clock_timestamp() WHERE status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING')").update();
        ready = true;
    }

    private void finish(Active running, String state, String error) {
        update(running.id,state,error); active.remove(running.device,running);
    }
    private void update(UUID id, String state, String error) {
        int count = jdbc.sql("UPDATE speech_jobs SET status=?,error_code=?,updated_at=clock_timestamp() WHERE id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING')")
                .param(state).param(error).param(id).update();
        if (count==1) { var job=find(id); if (job!=null) changed(job.deviceId()); }
    }
    private void changed(UUID device) {
        jdbc.sql("UPDATE users SET speech_revision=speech_revision+1 WHERE id=(SELECT owner_id FROM devices WHERE id=?)").param(device).update();
    }
    private Job find(UUID id) { return jdbc.sql("SELECT * FROM speech_jobs WHERE id=?").param(id).query(SpeechService::job).optional().orElse(null); }
    private static Job job(ResultSet r,int n) throws SQLException {
        return new Job(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),r.getObject("turn_id",UUID.class),
                r.getString("phase"),r.getString("status"),r.getString("error_code"),r.getInt("api_calls"),
                r.getInt("characters"),r.getObject("created_at",OffsetDateTime.class));
    }
    @PreDestroy void close() { active.values().forEach(this::cancel); active.clear(); cache.clear(); }
    public record Settings(boolean enabled,boolean automatic,boolean includeChat,String voice,double speed,int volume) {}
    public record Job(UUID id,UUID deviceId,UUID turnId,String phase,String status,String errorCode,int apiCalls,int characters,OffsetDateTime createdAt) {}
    private static final class Active {
        final UUID id,device,connection; final long started=System.currentTimeMillis();
        final CompletableFuture<Void> receiving=new CompletableFuture<>(); volatile Thread worker;
        Active(UUID id,UUID device,UUID connection) { this.id=id;this.device=device;this.connection=connection; }
    }
    private static final class Cached {
        final UUID turn; final byte[] bytes; final long expires; volatile long lastPlay;
        Cached(UUID turn,byte[] bytes,long expires) { this.turn=turn;this.bytes=bytes;this.expires=expires;this.lastPlay=System.currentTimeMillis(); }
        UUID turn(){return turn;} byte[] bytes(){return bytes;} long expires(){return expires;}
    }
}
