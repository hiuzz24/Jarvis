package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Real dispatch, policy and receipts with a stub transport and provider.
 * Each concrete suite supplies its own PostgreSQL schema via DynamicPropertySource.
 * The single owner in each schema retains normal rate accounting across all its tests.
 */
@SpringBootTest(classes = dev.jarvis.server.JarvisServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"nexa.agent.loop.enabled=true", "jarvis.ai.limits.cloud-requests-per-minute=60", "spring.datasource.hikari.maximum-pool-size=3"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class VisionIntegrationSupport {
    final UUID OWNER = UUID.randomUUID();

    static void bindPostgres(DynamicPropertyRegistry r, String schema) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        r.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas", () -> schema);
    }

    @Autowired JdbcClient jdbc;
    @Autowired LoopStore store;
    @Autowired private AiUsage usage;
    @Autowired LoopCoordinator loop;
    @Autowired ChatStore chats;
    @Autowired CloudConsents consents;
    @Autowired ToolRequests requests;
    @Autowired ToolHistory history;
    @Autowired ToolResults results;
    @Autowired LargePayloadStore payloads;
    @Autowired ExecutionModeRegistry executionModes;
    @Autowired PlatformTransactionManager tm;
    @Autowired ApplicationContext app;
    @Autowired ObjectMapper json;
    @MockitoBean DeepSeekCloudProvider provider;
    @MockitoBean AgentConnections agents;
    @MockitoBean AiWorker worker;

    UUID device, conversation, connection;
    TransactionTemplate tx;
    private Object realDispatcher;
    final Map<UUID, List<ToolProtocol.Execute>> dispatchedByRequest = new ConcurrentHashMap<>();

    @BeforeEach
    void seed() throws Exception {
        tx = new TransactionTemplate(tm);
        realDispatcher = app.getBean("toolDispatcher");
        // Background ticks would take requests from a test tick, and call the mocks while a test is stubbing them.
        app.getBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class)
                .getScheduledTasks().forEach(org.springframework.scheduling.config.ScheduledTask::cancel);
        ReflectionTestUtils.setField(realDispatcher, "ready", false);
        dispatchedByRequest.clear();
        reset(provider, agents);
        jdbc.sql("DELETE FROM device_execution_fences").update();
        device = UUID.randomUUID();
        conversation = UUID.randomUUID();
        connection = UUID.randomUUID();
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'vision-auto-owner','synthetic') ON CONFLICT(id) DO NOTHING")
                .param(OWNER).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Vision Auto-Approval Integration')")
                .params(conversation, OWNER).update();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Synthetic PC',?)")
                .params(device, OWNER, UUID.randomUUID().toString().replace("-", "").repeat(2)).update();
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code IN ('uia_snapshot','window_vision_read','window_input_action','surface_pointer')")
                .param(device).update();
        jdbc.sql("INSERT INTO app_metadata(metadata_key,metadata_value) VALUES (?,'true')")
                .param("ai_auto_approve:" + device).update();
        consents.update(OWNER, "deepseek", CloudConsents.Mode.ALWAYS, CloudConsents.POLICY, CloudConsents.SCOPE);
        executionModes.set(OWNER, "DRIVE");
        when(agents.online(device)).thenReturn(true);
        when(agents.toolConnection(eq(device), anyString())).thenReturn(connection);
        when(agents.sendTool(eq(device), eq(connection), any(ToolProtocol.Execute.class))).thenAnswer(inv -> {
            ToolProtocol.Execute cmd = inv.getArgument(2);
            dispatchedByRequest.computeIfAbsent(cmd.requestId(), ignored -> new CopyOnWriteArrayList<>()).add(cmd);
            return true;
        });
        when(provider.buildNativeRequest(anyList(), anySet()))
                .thenAnswer(c -> json.createObjectNode().set("messages", json.valueToTree(c.getArgument(0))));
    }

    synchronized void runDispatcherTick() {
        ReflectionTestUtils.setField(realDispatcher, "ready", true);
        try {
            ReflectionTestUtils.invokeMethod(realDispatcher, "tick");
        } finally {
            ReflectionTestUtils.setField(realDispatcher, "ready", false);
        }
    }

    List<ToolProtocol.Execute> dispatched(UUID req) {
        return dispatchedByRequest.getOrDefault(req, List.of());
    }

    UUID run() {
        return tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID id = chats.enqueue(conversation, UUID.randomUUID(), "deepseek",
                    DeepSeekCloudProvider.MODEL, device, "Synthetic vision read task", true, null);
            consents.bind(id, consents.get(OWNER, "deepseek").revision());
            loop.create(chats.find(id).orElseThrow());
            return id;
        });
    }

    void replyVision(String callId, String appName, String question) throws Exception {
        var args = json.createObjectNode().put("app", appName).put("question", question).put("observe_ms", 0);
        var tc = new NativeToolCall(callId, "window_vision_read", args.toString(), args,
                NativeToolSchema.validationError("window_vision_read", args));
        when(provider.requestNative(anyList(), anySet()))
                .thenReturn(new NativeReply("Inspect", List.of(tc), new AiProvider.Usage(10, 5), "tool_calls"));
    }

    UUID currentReq(UUID runId) {
        return store.calls(runId).stream().filter(c -> !c.state().equals("FINAL") && c.request() != null)
                .findFirst().orElseThrow(() -> new AssertionError("no open request; minuteFull=" + usage.minuteIsFull(OWNER)
                        + " usageRows=" + jdbc.sql("SELECT count(*) FROM ai_usage WHERE owner_id=?").param(OWNER).query(Integer.class).single()
                        + " run=" + store.find(runId).map(LoopStore.Run::state) + " calls=" + store.calls(runId).size())).request();
    }

    byte[] tinyJpeg() throws Exception {
        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(40, 120, 200));
        g.fillRect(0, 0, 32, 24);
        g.dispose();
        var baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpg", baos));
        return baos.toByteArray();
    }

    com.fasterxml.jackson.databind.node.ObjectNode uiaSnap(String bid, String sid, String... kindNameRef) {
        var snap = json.createObjectNode().put("status", "OK").put("bindingId", bid).put("snapshotId", sid)
                .put("app", "any-app").put("title", "Wizard").put("truncated", false);
        snap.putArray("candidates");
        var refs = snap.putArray("refs");
        for (int i = 0; i < kindNameRef.length; i += 3)
            refs.addObject().put("r", kindNameRef[i + 2]).put("k", kindNameRef[i]).put("n", kindNameRef[i + 1]).putArray("p").add("invoke");
        return snap;
    }

    com.fasterxml.jackson.databind.node.ObjectNode clickArgs(String bid, String sid, String ref) {
        return json.createObjectNode().put("binding_id", bid).put("snapshot_id", sid).put("ref", ref)
                .put("action", "click").put("effect_class", "LOCAL_UI").put("text", "");
    }

    void answer(UUID req, com.fasterxml.jackson.databind.JsonNode out) throws Exception {
        assertTrue(results.receive(device, connection, new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(req, new ToolProtocol.Output(out), null)));
        loop.reconcile();
    }

    com.fasterxml.jackson.databind.node.ObjectNode clickVerified(com.fasterxml.jackson.databind.JsonNode args) {
        return json.createObjectNode().put("status", "VERIFIED").put("bindingId", args.path("binding_id").asText())
                .put("snapshotId", args.path("snapshot_id").asText()).put("ref", args.path("ref").asText())
                .put("action", "click").put("effectClass", "LOCAL_UI").put("effectOccurred", "true")
                .put("verification", "APP_STATE_CHANGED").putNull("reason");
    }

    UUID observedRun(com.fasterxml.jackson.databind.JsonNode snap) throws Exception {
        return observedRun(snap,null);
    }
    UUID observedRun(com.fasterxml.jackson.databind.JsonNode snap,String goal) throws Exception {
        UUID id = run();
        var obsArgs = json.createObjectNode().put("app", "any-app");
        if (goal!=null) obsArgs.put("goal_check",goal);
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Obs", List.of(new NativeToolCall("obs1", "uia_snapshot", obsArgs.toString(), obsArgs, null)),
                        new AiProvider.Usage(5, 5), "tool_calls"));
        loop.process(id);
        UUID obsReq = currentReq(id);
        runDispatcherTick();
        assertFalse(history.get(OWNER,obsReq).arguments().has("goal_check"));
        answer(obsReq, snap);
        return id;
    }

    void replyChain(com.fasterxml.jackson.databind.JsonNode... steps) throws Exception {
        var calls = new ArrayList<NativeToolCall>();
        for (int i = 0; i < steps.length; i++)
            calls.add(new NativeToolCall("step" + (i + 1), "window_input_action", steps[i].toString(), steps[i], null));
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Chain", calls, new AiProvider.Usage(5, 5), "tool_calls"));
    }

    com.fasterxml.jackson.databind.node.ObjectNode clickSentUnverified(com.fasterxml.jackson.databind.JsonNode args) {
        return json.createObjectNode().put("status", "SENT_UNVERIFIED").put("bindingId", args.path("binding_id").asText())
                .put("snapshotId", args.path("snapshot_id").asText()).put("ref", args.path("ref").asText())
                .put("action", "click").put("effectClass", "LOCAL_UI").put("effectOccurred", "unknown")
                .put("verification", "UNVERIFIED").put("reason", "CUA_ACCEPTED_NEEDS_OBSERVATION");
    }

    void captureForPixelAction(UUID id,String bid,String sid) throws Exception {
        replyVision("view3","any-app","What is shown?");
        loop.process(id);
        UUID image=currentReq(id);
        runDispatcherTick();
        String ref=history.get(OWNER,image).arguments().path("payload_ref").asText();
        byte[] jpeg=tinyJpeg();
        String sha=LargePayloadProtocol.sha256Hex(jpeg);
        payloads.receive(device,OWNER,ref,"image/jpeg",sha,jpeg.length,new ByteArrayInputStream(jpeg),()->false);
        var capture=json.createObjectNode().put("status","CAPTURED").put("bindingId",bid)
                .put("snapshotId",sid).put("ref","u1").put("coordinateSpace","IMAGE_PIXELS")
                .put("payloadRef",ref).put("sha256",sha).put("sizeBytes",jpeg.length)
                .put("width",32).put("height",24).put("app","any-app").put("title","Wizard");
        capture.putArray("candidates");
        when(provider.describeImage(eq("What is shown?"),any(byte[].class)))
                .thenReturn(new DeepSeekCloudProvider.Description("A visible search field.",new AiProvider.Usage(50,10)));
        answer(image,capture);
        loop.reconcile();
    }

    UUID awaitAutoRead(UUID id) throws Exception {
        long end=System.nanoTime()+5_000_000_000L;
        while(!store.find(id).orElseThrow().terminal() && store.calls(id).getLast().request()==null && System.nanoTime()<end) {
            Thread.sleep(50);
            loop.reconcile();
        }
        assertEquals("uia_snapshot",store.calls(id).getLast().code(),"a verified selector is required for the auto-read");
        return currentReq(id);
    }
}
