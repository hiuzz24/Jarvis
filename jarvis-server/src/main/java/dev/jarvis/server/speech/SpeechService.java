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
    private final JdbcClient jdbc;
    private final AgentConnections agents;
    private final TtsProvider provider;
    private final String ttsKey;
    private final String chatKey;
    private final Map<UUID, Active> active = new ConcurrentHashMap<>();
    // One bounded, expiring response per paired device; no persistent audio files.
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();
    private volatile boolean ready;

    @org.springframework.beans.factory.annotation.Autowired
    SpeechService(JdbcClient jdbc,AgentConnections agents,TtsProvider provider){this(jdbc,agents,provider,"","");}

    SpeechService(JdbcClient jdbc, AgentConnections agents, TtsProvider provider,
            String ttsKey,
            String chatKey) {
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
                .query((row, n) -> new Settings(provider.available() && row.getBoolean("enabled"), provider.available() && row.getBoolean("automatic"),
                        row.getBoolean("include_chat"), rvcEnabled()?"rvc22":row.getString("voice"), row.getDouble("speed"),
                        row.getInt("volume"))).optional().orElse(new Settings(false, true, false, "disabled", 1, 70));
    }

    @Transactional
    public Settings configure(UUID owner, UUID device, Settings settings) {
        owns(owner, device);
        if (settings.enabled() && !provider.available()) throw new ResponseStatusException(HttpStatus.GONE,"TTS_DISABLED");
        if (!settings.voice().matches("[A-Za-z0-9_.-]{1,80}") || !Double.isFinite(settings.speed())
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

    public boolean localVoiceAvailable() { return provider.available(); }

    private boolean rvcEnabled() { return provider instanceof VietnameseVoice v && v.rvcEnabled(); }
    public Map<String,Object> catalog() {
        if(rvcEnabled()) return Map.of("model","rvc22","configured",true,
            "voices",List.of(Map.of("id","rvc22","name","Tiếng Việt · RVC 2.2")),
            "maxCharacters",600,"requestsPerMinute",0,"requestsPerDay",0);
        boolean local=provider.available();
        return Map.of("model",local?"vais1000":"none","configured",local,
            "voices",local?List.of(Map.of("id","vais1000","name","Tiếng Việt · VAIS1000")):List.of(),
            "maxCharacters",600,"requestsPerMinute",0,"requestsPerDay",0);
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
        replay(owner, device, turn, true);
    }

    public synchronized void replayCached(UUID owner, UUID device, UUID turn) {
        replay(owner, device, turn, false);
    }

    private void replay(UUID owner, UUID device, UUID turn, boolean allowSynthesis) {
        owns(owner, device); requireEnabled(device);
        var audio = cache.get(device);
        if (audio == null || !Objects.equals(audio.turn(), turn) || audio.expires() < System.currentTimeMillis()) {
            if (!allowSynthesis) throw new ResponseStatusException(HttpStatus.CONFLICT, "Audio expired or unavailable.");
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
        Runnable startReplay = () -> {
            active.put(device, replay);
            replay.worker = Thread.ofVirtual().name("speech-replay").start(() -> {
                try { send(replay, audio.bytes(), settings(device).volume()); }
                catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); finishSafely(replay, "STOPPED", null); }
                catch (Exception failed) { finishSafely(replay, "FAILED", "AUDIO_TRANSFER_FAILED"); }
            });
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { startReplay.run(); }
                    });
        } else {
            startReplay.run();
        }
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
            } else if (running.connection == null || !running.connection.equals(agents.toolConnection(running.device,SpeechProtocol.CAPABILITY))) {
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
            running.worker = Thread.ofVirtual().name("speech-worker").start(() -> synthesize(running,job));
        }
    }

    private void synthesize(Active running, Job job) {
        try {
            Settings settings = settings(job.deviceId());
            if (!settings.enabled() || job.createdAt().isBefore(OffsetDateTime.now().minusMinutes(2)))
                throw new TtsProvider.Failure("VOICE_DISABLED_OR_STALE");
            if (running.connection == null) throw new TtsProvider.Failure("AGENT_OFFLINE_OR_UNSUPPORTED");
            if (!provider.available()) throw new TtsProvider.Failure("TTS_CONFIG_INVALID");
            String text = "TEST".equals(job.phase()) ? "Xin chào, tôi là Nexa. Tôi sẵn sàng hỗ trợ bạn bằng tiếng Việt." : text(job);
            text = SpeechText.prepare(text,ttsKey,chatKey);
            if (text == null) throw new TtsProvider.Failure("SPEECH_CONTENT_WITHHELD");
            if (!reserve(running,text.length())) throw new TtsProvider.Failure("TTS_LOCAL_RATE_LIMIT");
            if(Boolean.getBoolean("NEXA_SPEECH_TEST_DIAGNOSTICS")) {
                String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                org.slf4j.LoggerFactory.getLogger(SpeechService.class).info("Speech selection phase={} characters={} sha256={}",job.phase(),text.length(),digest);
            }
            var audio = provider instanceof VietnameseVoice voice && voice.rvcEnabled()
                ? voice.contextual(text,settings.voice(),settings.speed(),tone(job,text))
                : provider.synthesize(text,settings.voice(),settings.speed());
            if(Boolean.getBoolean("NEXA_SPEECH_TEST_DIAGNOSTICS"))
                org.slf4j.LoggerFactory.getLogger(SpeechService.class).info("Speech output job={} engine={} tone={} bytes={}",
                    job.id(),audio.usage().path("engine").asText(),audio.usage().path("tone").asText(),audio.wav().length);
            jdbc.sql("UPDATE speech_jobs SET usage=CAST(? AS jsonb) WHERE id=?")
                    .param(audio.usage().toString()).param(running.id).update();
            if (Thread.currentThread().isInterrupted() || active.get(running.device)!=running || !settings(running.device).enabled()) {
                finishSafely(running,"STOPPED",null);
                return;
            }
            if (cache.size() < 24 || cache.containsKey(running.device))
                cache.put(running.device,new Cached(job.turnId(),audio.wav(),System.currentTimeMillis()+300_000));
            send(running,audio.wav(),settings.volume());
        } catch (TtsProvider.Failure failure) { finishSafely(running,"FAILED",failure.code); }
        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); finishSafely(running,"STOPPED",null); }
        catch (Exception unavailable) { finishSafely(running,"FAILED","TTS_UNAVAILABLE"); }
    }

    private synchronized boolean reserve(Active running, int characters) {
        if (active.get(running.device)!=running) return false;
        return jdbc.sql("UPDATE speech_jobs SET characters=? WHERE id=? AND status='SYNTHESIZING' AND api_calls=0")
                .params(characters,running.id).update()==1;
    }

    // Delivery only. Never classify user commands or change permissions.
    private RvcVoice.Tone tone(Job job, String reply) {
        if ("PENDING".equals(job.phase())) return RvcVoice.Tone.SERIOUS;
        if (job.turnId()==null) return RvcVoice.tone(false,false,reply);
        return jdbc.sql("""
            SELECT a.status <> 'SUCCEEDED' OR (r.state IS NOT NULL AND r.state <> 'COMPLETED')
                OR (t.status IS NOT NULL AND t.status <> 'SUCCEEDED') AS attention,
              a.tool_request_id IS NOT NULL OR EXISTS (SELECT 1 FROM loop_calls c WHERE c.request_id=a.id)
                OR EXISTS (SELECT 1 FROM agent_tasks x WHERE x.id=a.id) AS task
            FROM ai_requests a LEFT JOIN loop_runs r ON r.request_id=a.id
            LEFT JOIN tool_requests t ON t.id=a.tool_request_id WHERE a.id=?
            """).param(job.turnId()).query((row,n)->RvcVoice.tone(row.getBoolean("attention"),
                row.getBoolean("task"),reply)).optional().orElse(RvcVoice.Tone.SERIOUS);
    }

    private String text(Job job) throws Exception {
        return jdbc.sql("""
                SELECT a.status ai_status,a.error_code,t.status tool_status,c.code tool_code,e.output,
                  e.accepted_at,e.finished_at,coalesce(presentation.brief,m.content) AS content,task_result.content AS task_summary,native.state AS native_state,
                  (SELECT coalesce(jsonb_agg(jsonb_build_object('tool',lc.tool_code,'action',lc.arguments->>'action',
                    'key',CASE WHEN lc.arguments->>'action'='hotkey' THEN lc.arguments->>'text' END,'result',lc.result) ORDER BY lc.ordinal),'[]'::jsonb)
                    FROM loop_calls lc WHERE lc.request_id=a.id)::text AS native_steps
                FROM ai_requests a LEFT JOIN loop_runs native ON native.request_id=a.id
                LEFT JOIN tool_requests t ON t.id=a.tool_request_id
                LEFT JOIN tools c ON c.id=t.tool_id
                LEFT JOIN tool_executions e ON e.request_id=t.id
                LEFT JOIN messages m ON m.request_id=a.id AND m.kind='REPLY'
                LEFT JOIN reply_presentations presentation ON presentation.request_id=a.id
                  AND presentation.reply_sha256=encode(sha256(convert_to(m.content,'UTF8')),'hex')
                LEFT JOIN agent_tasks task ON task.id=a.id
                LEFT JOIN messages task_result ON task_result.request_id=task.id AND task_result.kind='TOOL_RESULT'
                WHERE a.id=?
                """).param(job.turnId()).query((row,n) -> {
                    String summary = row.getString("task_summary");
                    if (row.getString("native_state")!=null && !"PENDING".equals(job.phase())) {
                        try {
                            return SpeechText.nativeReply(row.getString("ai_status"),row.getString("native_state"),row.getString("content"),summary,
                                AgentProtocol.mapper().readTree(row.getString("native_steps")));
                        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { return null; }
                    }
                    if (summary != null) return SpeechText.brief(summary);
                    String tool = row.getString("tool_code");
                    if (tool == null) return "SUCCEEDED".equals(row.getString("ai_status")) ? SpeechText.brief(row.getString("content"))
                            : "NEXA chưa hoàn tất được phản hồi. Hãy xem lỗi trong Chat.";
                    String state = row.getString("tool_status");
                    if ("PENDING".equals(job.phase()) && !"PENDING_APPROVAL".equals(state)) return null;
                    if ("SUCCEEDED".equals(state) && (row.getObject("accepted_at")==null || row.getObject("finished_at")==null)) return null;
                    try {
                        JsonNode output = row.getString("output")==null ? null : AgentProtocol.mapper().readTree(row.getString("output"));
                        return SpeechText.brief(SpeechText.tool(state,tool,output));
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
    private void finishSafely(Active running, String state, String error) {
        active.remove(running.device, running);
        boolean interrupted = Thread.interrupted();
        try {
            update(running.id, state, error);
        } catch (RuntimeException dbFailure) {
            org.slf4j.LoggerFactory.getLogger(SpeechService.class)
                    .warn("Speech cleanup DB update failed job={} state={} error={}",
                            running.id, state, dbFailure.getClass().getSimpleName());
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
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
