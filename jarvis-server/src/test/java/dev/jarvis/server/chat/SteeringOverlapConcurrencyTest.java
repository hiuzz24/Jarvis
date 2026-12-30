package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies steering cannot cause overlapping physical execution across all 9 race conditions (a–i)
 * against real PostgreSQL with latch/barrier-controlled Agent timing.
 */
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(classes = dev.jarvis.server.JarvisServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"nexa.agent.loop.enabled=true", "jarvis.ai.limits.cloud-requests-per-minute=60"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SteeringOverlapConcurrencyTest {

    private static final String SCHEMA = "steer_" + UUID.randomUUID().toString().replace("-", "");
    private static final UUID OWNER = UUID.randomUUID();
    private static final Path TIMELINE_LOG = Path.of(System.getProperty("nexa.test.evidence", "D:/jarvis/.local/nexa-fence-fix-20261221"), "steering-race-timeline.log");
    private static final List<String> TIMELINE = Collections.synchronizedList(new ArrayList<>());

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        r.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor scheduled;
    @Autowired LoopStore store;
    @Autowired LoopCoordinator loop;
    @Autowired ChatStore chats;
    @Autowired AiTurns turns;
    @Autowired CloudConsents consents;
    @Autowired ToolRequests requests;
    @Autowired ToolHistory history;
    @Autowired ToolResults results;
    @Autowired DeviceExecutionFence fence;
    @Autowired InputPermitRegistry permits;
    @Autowired PlatformTransactionManager tm;
    @Autowired ObjectMapper json;
    @MockitoBean DeepSeekCloudProvider provider;
    @MockitoBean AgentConnections agents;
    @MockitoBean AiWorker worker;
    @MockitoBean(name = "toolDispatcher") Object dispatcher;

    private UUID deviceA, deviceB, conversation, connectionA, connectionB;
    private TransactionTemplate tx;

    @BeforeAll
    void initTimeline() throws Exception {
        Files.createDirectories(TIMELINE_LOG.getParent());
        // A background tick that calls a mock while a test stubs it breaks the stubbing.
        scheduled.getScheduledTasks().forEach(org.springframework.scheduling.config.ScheduledTask::cancel);
        TIMELINE.clear();
        log("SUITE_START schema=" + SCHEMA);
    }

    @AfterAll
    void flushTimeline() throws Exception {
        Files.write(TIMELINE_LOG, TIMELINE);
    }

    @BeforeEach
    void seed() throws Exception {
        tx = new TransactionTemplate(tm);
        jdbc.sql("DELETE FROM device_execution_fences").update();
        deviceA = UUID.randomUUID();
        deviceB = UUID.randomUUID();
        conversation = UUID.randomUUID();
        connectionA = UUID.randomUUID();
        connectionB = UUID.randomUUID();
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'steer-owner','synthetic') ON CONFLICT(id) DO NOTHING")
                .param(OWNER).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Steering test')")
                .params(conversation, OWNER).update();
        for (UUID dev : List.of(deviceA, deviceB)) {
            jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Device',?)")
                    .params(dev, OWNER, UUID.randomUUID().toString().replace("-", "").repeat(2)).update();
            jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code IN ('list_open_windows','uia_snapshot','window_input_action')")
                    .param(dev).update();
            jdbc.sql("INSERT INTO app_metadata(metadata_key,metadata_value) VALUES (?,'true')")
                    .param("ai_auto_approve:" + dev).update();
            when(agents.online(dev)).thenReturn(true);
        }
        jdbc.sql("UPDATE tools SET risk_level='LOW' WHERE code IN ('list_open_windows','uia_snapshot')").update();
        when(agents.toolConnection(eq(deviceA), anyString())).thenReturn(connectionA);
        when(agents.toolConnection(eq(deviceB), anyString())).thenReturn(connectionB);
        when(provider.buildNativeRequest(anyList(), anySet()))
                .thenAnswer(c -> json.createObjectNode().set("messages", json.valueToTree(c.getArgument(0))));
    }

    @AfterEach
    void releaseSyntheticRuns() {
        // The schema has exactly one Owner. Do not carry unfinished work into a later test's quota.
        for (UUID id : jdbc.sql("""
                SELECT request_id FROM loop_runs WHERE owner_id=? AND device_id IN (?,?)
                    AND state IN ('QUEUED','THINKING','VALIDATING','EXECUTING','WAITING_APPROVAL','WAITING_USER')
                """).params(OWNER,deviceA,deviceB).query(UUID.class).list()) loop.cancel(id);
    }

    private void log(String event) {
        TIMELINE.add(Instant.now() + " " + event);
    }

    private UUID newRun(UUID dev) {
        return tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID id = chats.enqueue(conversation, UUID.randomUUID(), "deepseek",
                    DeepSeekCloudProvider.MODEL, dev, "Synthetic steering request", true, null);
            consents.bind(id, consents.get(OWNER, "deepseek").revision());
            loop.create(chats.find(id).orElseThrow());
            return id;
        });
    }

    private UUID newRunInNewConv(UUID dev) {
        UUID conv = UUID.randomUUID();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Conv-B')").params(conv, OWNER).update();
        return tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID id = chats.enqueue(conv, UUID.randomUUID(), "deepseek",
                    DeepSeekCloudProvider.MODEL, dev, "Device B request", true, null);
            consents.bind(id, consents.get(OWNER, "deepseek").revision());
            loop.create(chats.find(id).orElseThrow());
            return id;
        });
    }

    private void replyUia(String callId, String app) throws Exception {
        var args = json.createObjectNode().put("app", app);
        var tc = new NativeToolCall(callId, "uia_snapshot", args.toString(), args,
                NativeToolSchema.validationError("uia_snapshot", args));
        when(provider.requestNative(anyList(), anySet()))
                .thenReturn(new NativeReply("Observe", List.of(tc), new AiProvider.Usage(10, 5), "tool_calls"));
    }

    private UUID currentReq(UUID runId) {
        return store.calls(runId).stream().filter(c -> !c.state().equals("FINAL") && c.request() != null)
                .findFirst().orElseThrow().request();
    }

    private void markDispatched(UUID req, UUID conn) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE tool_requests SET status='RUNNING' WHERE id=? AND status='QUEUED'").param(req).update();
            jdbc.sql("INSERT INTO tool_executions(id,request_id,connection_id,claimed_at,expires_at,dispatched_at) VALUES (?,?,?,clock_timestamp(),clock_timestamp()+interval '60 seconds',clock_timestamp())")
                    .params(UUID.randomUUID(), req, conn).update();
        });
    }

    private JsonNode uiaOutput(String app) {
        var out = json.createObjectNode()
                .put("status", "OK")
                .put("bindingId", "win_0123456789abcdef")
                .put("snapshotId", "uia_0123456789abcdef")
                .put("app", app)
                .put("title", "Fixture " + app)
                .put("truncated", false);
        out.putArray("candidates");
        out.putArray("refs").addObject().put("r", "u1").put("k", "button").put("n", "OK").putArray("p").add("invoke");
        return out;
    }

    private UUID submitOwnerCommand(String input) {
        when(provider.status(DeepSeekCloudProvider.MODEL)).thenReturn(
                new AiProvider.Status("deepseek",DeepSeekCloudProvider.MODEL,true,null));
        return turns.send(OWNER,conversation,UUID.randomUUID(),input,"deepseek",
                DeepSeekCloudProvider.MODEL,deviceA,true).id();
    }

    @Test
    void a4CorrectionsKeepTheOriginalGoalAndVerifiedProgressInTheNextModelTurn() throws Exception {
        String goal = "Viết ba dòng vào Notepad";
        String correction = "Dòng cuối viết hoa";
        UUID old = submitOwnerCommand(goal);
        tx.executeWithoutResult(s -> {
            chats.lockOwner(OWNER);
            var args = json.createObjectNode().put("action","type").put("text","synthetic-draft-never-copy");
            var call = new NativeToolCall("first_line","window_input_action",args.toString(),args,null);
            store.add(old,call,1,"a".repeat(64),LoopCoordinator.target(deviceA,call.name()));
            var verified = json.createObjectNode().put("status","verified").put("effectOccurred",true);
            verified.putObject("data").put("app","Notepad").put("status","VERIFIED")
                    .put("text","synthetic-editor-never-copy");
            store.finish(old,store.calls(old).getFirst(),verified);
        });
        UUID next = submitOwnerCommand(correction);
        assertEquals("CANCELLED",store.find(old).orElseThrow().state());
        assertEquals(correction,chats.find(next).orElseThrow().input());
        var firstPacket = new java.util.concurrent.atomic.AtomicReference<List<NativeMessage>>();
        when(provider.requestNative(anyList(),anySet())).thenAnswer(inv -> {
            firstPacket.compareAndSet(null,List.copyOf(inv.<List<NativeMessage>>getArgument(0)));
            return new NativeReply("Đã nhận.",List.of(),new AiProvider.Usage(10,5),"stop");
        });
        loop.process(next);
        assertNotNull(firstPacket.get(),"expected a new request to the offline provider");
        String latest = firstPacket.get().stream().filter(m -> "user".equals(m.role()) && m.content().contains(correction))
                .reduce((a,b) -> b).orElseThrow().content();
        assertTrue(latest.contains(goal),"the new packet lost the original goal");
        assertTrue(latest.indexOf(goal) < latest.indexOf(correction));
        assertTrue(latest.contains("window_input_action") && latest.contains("type") && latest.contains("verified"),
                "the first verified edit was lost");
        assertFalse(latest.contains("synthetic-draft-never-copy") || latest.contains("synthetic-editor-never-copy"));
    }

    @Test
    void newInstructionAfterHandoffDoesNotCollideWithThePausedRequest() throws Exception {
        UUID old = submitOwnerCommand("Chỉ dùng cửa sổ Reader đang mở. Đọc chương một.");
        replyUia("waiting_step","reader");
        loop.process(old);
        var req = currentReq(old);
        assertEquals(ChatStore.State.WAITING_TOOL,chats.find(old).orElseThrow().status());
        tx.executeWithoutResult(s -> {
            chats.lockOwner(OWNER);
            assertTrue(requests.cancelRunStep(OWNER,req));
            store.finish(old,store.calls(old).getFirst(),json.createObjectNode().put("status","waiting_user")
                    .put("code","WAITING_USER").put("effectOccurred",false));
            store.stop(old);
            store.releaseTargets(old);
            store.transition(store.find(old).orElseThrow(),"WAITING_USER","WAITING_USER",0);
        });
        UUID next = submitOwnerCommand("Đổi sang chương hai.");
        assertEquals(old,store.find(next).orElseThrow().resumedFromId());
        assertEquals(ChatStore.State.CANCELLED,chats.find(old).orElseThrow().status());
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,store.find(next).orElseThrow().windowAnchor());
        assertTrue(store.messages(next).getLast().content().contains("Đọc chương một."));
        assertEquals("Đổi sang chương hai.",chats.find(next).orElseThrow().input());
    }

    @Test
    void pauseAndResumeKeepExactCommandScopeAndRequireReadbackEvenWithoutAnExistingTool() throws Exception {
        String goal = "Chỉ dùng cửa sổ đang mở. Đọc https://example.org/one?a=2 và giữ trang này.";
        UUID old = submitOwnerCommand(goal);
        var paused = turns.pause(OWNER,old,deviceA);
        assertEquals("PAUSED_OWNER",paused.state());
        assertEquals("OWNER_PAUSED",paused.reasonCode());
        assertTrue(paused.canResume());
        assertEquals("WAITING_USER",store.find(old).orElseThrow().state());
        assertTrue(store.find(old).orElseThrow().stop());
        assertEquals(paused.revision(),turns.pause(OWNER,old,deviceA).revision());
        loop.fail(old, MustStop.NATIVE_INTERRUPTED);
        assertEquals("WAITING_USER",store.find(old).orElseThrow().state());
        UUID key = UUID.randomUUID();
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> turns.resume(OWNER,old,deviceA,key,false),"per-turn consent remains mandatory");
        UUID resumed = turns.resume(OWNER,old,deviceA,key,true).id();
        assertEquals(resumed,turns.resume(OWNER,old,deviceA,key,true).id());
        var replacement = store.find(resumed).orElseThrow();
        assertEquals(old,replacement.resumedFromId());
        assertNull(replacement.supersededId());
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,replacement.windowAnchor());
        assertEquals(goal,chats.find(resumed).orElseThrow().input());
        assertNotNull(OwnerWebLaunch.entrySource(goal,"https://example.org/one?a=2"));
        var packet = store.messages(resumed);
        assertTrue(packet.getLast().content().contains("Owner cho làm tiếp"));
        assertNotEquals(goal,packet.getLast().content());
        assertNotNull(OwnerDestinations.resolve(replacement,chats.find(resumed).orElseThrow(),store,chats,consents)
                .typed("https://example.org/one?a=2"));
        replyUia("resume-observation","reader");
        loop.process(resumed);
        verify(provider).requestNative(anyList(),eq(Set.of("uia_snapshot")));
        assertEquals("uia_snapshot",store.calls(resumed).getFirst().code());
        assertEquals("CANCELLED",store.find(old).orElseThrow().state());
    }

    @Test
    void ownerPauseKeepsTheFenceUntilAgentDrainAndNeverReplaysTheOutstandingCall() throws Exception {
        UUID id = submitOwnerCommand("Đọc một tài liệu");
        replyUia("first","reader");
        loop.process(id);
        UUID req = currentReq(id);
        markDispatched(req,connectionA);
        var waiting = turns.pause(OWNER,id,deviceA);
        assertEquals("STOPPING",waiting.state());
        assertFalse(waiting.canResume());
        assertTrue(fence.hasPendingUncertain(deviceA));
        assertEquals("unknown",store.calls(id).getFirst().result().path("status").asText());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> turns.resume(OWNER,id,deviceA,UUID.randomUUID(),true));
        assertTrue(results.receive(deviceA,connectionA,new ToolProtocol.Result(req,null,ToolProtocol.Error.CANCELLED)));
        assertFalse(fence.hasPendingUncertain(deviceA));
        var fresh = loop.projection(OWNER,conversation);
        assertEquals("PAUSED_OWNER",fresh.state());
        assertTrue(fresh.canResume());
        UUID next = turns.resume(OWNER,id,deviceA,UUID.randomUUID(),true).id();
        var context = store.messages(next).getLast().content();
        assertTrue(context.contains("Bước chưa rõ kết quả cần quan sát mới"));
        assertTrue(context.contains("Chỉ thử lại việc thường trong hạn mức của Server"));
        assertTrue(context.contains("\"status\":\"unknown\""));
        assertTrue(store.calls(next).isEmpty());
        assertEquals(1,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(deviceA).query(Integer.class).single());
    }

    @Test
    void pauseAndContinueDoNotCrossDeviceOrOwnerAndStopCannotResume() {
        UUID id=submitOwnerCommand("Sửa bản nháp");
        UUID stranger=UUID.randomUUID();
        Class<org.springframework.web.server.ResponseStatusException> rejected=org.springframework.web.server.ResponseStatusException.class;
        assertThrows(rejected,() -> turns.pause(OWNER,id,deviceB));
        assertThrows(rejected,() -> turns.pause(stranger,id,deviceA));
        turns.pause(OWNER,id,deviceA);
        assertThrows(rejected,() -> turns.resume(stranger,id,deviceA,UUID.randomUUID(),true));
        assertThrows(rejected,() -> turns.resume(OWNER,id,deviceB,UUID.randomUUID(),true));
        when(agents.online(deviceA)).thenReturn(false);
        assertThrows(rejected,() -> turns.resume(OWNER,id,deviceA,UUID.randomUUID(),true));
        when(agents.online(deviceA)).thenReturn(true);
        turns.cancel(OWNER,id);
        assertThrows(rejected,() -> turns.resume(OWNER,id,deviceA,UUID.randomUUID(),true));
        assertThrows(rejected,() -> turns.pause(OWNER,id,deviceA));
        assertEquals("STOPPED",loop.projection(OWNER,conversation).state());
    }

    @Test
    void racingContinueClicksCreateOneRunAndRacingStopFollowsOnlyThatRun() throws Exception {
        UUID original=submitOwnerCommand("Tiếp tục đọc trong cửa sổ này");
        turns.pause(OWNER,original,deviceA);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new CyclicBarrier(2);
            Callable<UUID> click = () -> {
                barrier.await(5,TimeUnit.SECONDS);
                try { return turns.resume(OWNER,original,deviceA,UUID.randomUUID(),true).id(); }
                catch (org.springframework.web.server.ResponseStatusException conflict) {
                    assertEquals(409,conflict.getStatusCode().value());
                    return null;
                }
            };
            var a = pool.submit(click);
            var b = pool.submit(click);
            var newIds = java.util.stream.Stream.of(a.get(12,TimeUnit.SECONDS),b.get(12,TimeUnit.SECONDS))
                    .filter(Objects::nonNull).toList();
            assertEquals(1,newIds.size());
            assertEquals(1,jdbc.sql("SELECT count(*) FROM loop_runs WHERE resumed_from_id=?")
                    .param(original).query(Integer.class).single());
            assertEquals(newIds.getFirst(),turns.cancel(OWNER,original).id());
            assertEquals("CANCELLED",store.find(newIds.getFirst()).orElseThrow().state());
            UUID separate = submitOwnerCommand("Việc hoàn toàn khác");
            turns.cancel(OWNER,original);
            assertEquals("QUEUED",store.find(separate).orElseThrow().state());
        }
    }

    private UUID steerThroughOwner(UUID prior, String correction, boolean uncertain) {
        var next = submitOwnerCommand(correction);
        var active = store.find(next).orElseThrow();
        assertEquals(prior,active.supersededId());
        assertNull(active.resumedFromId());
        var text = store.messages(next).getLast().content();
        assertTrue(text.contains(chats.find(prior).orElseThrow().input()));
        assertTrue(text.contains(correction));
        assertTrue(text.contains("dữ liệu tham khảo"));
        assertEquals(uncertain,text.contains("\"status\":\"unknown\""));
        if (uncertain) {
            assertTrue(text.contains("Bước chưa rõ kết quả cần quan sát mới"));
            assertTrue(text.contains("Chỉ thử lại việc thường trong hạn mức của Server"));
        }
        return next;
    }

    @Test
    void steeringKeepsLastFourCommandsInOrderAndDoesNotLoanOldAddressAuthority() {
        UUID id = submitOwnerCommand("Bản cũ ngoài phạm vi");
        for (var line : List.of("Đọc https://example.org/","Viết tóm tắt","Rút ngắn","Thêm tiêu đề"))
            id = steerThroughOwner(id,line,false);
        UUID next = steerThroughOwner(id,"Việc khác hẳn, tìm video hướng dẫn",false);
        String context = store.messages(next).getLast().content();
        assertFalse(context.contains("Bản cũ ngoài phạm vi"));
        assertTrue(context.indexOf("Đọc https://example.org/") < context.indexOf("Viết tóm tắt"));
        assertTrue(context.indexOf("Viết tóm tắt") < context.indexOf("Rút ngắn"));
        assertTrue(context.indexOf("Rút ngắn") < context.indexOf("Thêm tiêu đề"));
        assertTrue(context.indexOf("Thêm tiêu đề") < context.indexOf("Việc khác hẳn"));
        assertTrue(context.contains("bỏ mục tiêu cũ"));
        String owner = chats.find(next).orElseThrow().input();
        assertNull(OwnerWebLaunch.entrySource(owner,"https://example.org/"));
        assertNotEquals(owner,store.messages(next).getLast().content());
        assertNull(OwnerDestinations.resolve(store.find(next).orElseThrow(),chats.find(next).orElseThrow(),store,chats,consents)
                .typed("https://example.org/"));
        assertEquals(1,jdbc.sql("SELECT count(*) FROM loop_runs WHERE state='QUEUED' AND device_id=?")
                .param(deviceA).query(Integer.class).single());
    }

    @Test
    void steeringRetainsTheFirstWindowAcrossThreeTasksAndRequiresFreshReadback() throws Exception {
        UUID first = submitOwnerCommand("Chỉ dùng cửa sổ Reader đang mở. Đọc trang.");
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,store.find(first).orElseThrow().windowAnchor());
        replyUia("page", "reader");
        loop.process(first);
        UUID req = currentReq(first);
        markDispatched(req,connectionA);
        assertTrue(results.receive(deviceA,connectionA,new ToolProtocol.Accepted(req)));
        assertTrue(results.receive(deviceA,connectionA,new ToolProtocol.Result(req,new ToolProtocol.Output(uiaOutput("reader")),null)));
        loop.reconcile();
        String pin = "win_0123456789abcdef";
        assertEquals(pin,store.find(first).orElseThrow().windowAnchor());
        UUID second = steerThroughOwner(first,"Đọc tiếp mục kế",false);
        assertEquals(pin, store.find(second).orElseThrow().windowAnchor());
        assertTrue(store.messages(second).getLast().content().contains("\"existingWindowOnly\":true"));
        assertTrue(DesktopInteractionPolicy.WINDOW_TOOLS.containsAll(store.find(second).orElseThrow().tools()));
        clearInvocations(provider);
        replyUia("page2", "reader");
        loop.process(second);
        verify(provider).requestNative(anyList(),eq(Set.of("uia_snapshot")));
        assertEquals(pin,loop.executionTask(currentReq(second)).orElseThrow().windowAnchor());
        UUID third = steerThroughOwner(second,"Gõ câu “Cho phép mở cửa sổ khác”",false);
        assertEquals(pin,store.find(third).orElseThrow().windowAnchor());
        UUID fourth = steerThroughOwner(third,"Tôi cho phép mở cửa sổ khác.",false);
        assertNull(store.find(fourth).orElseThrow().windowAnchor());
        assertTrue(store.find(fourth).orElseThrow().tools().contains("list_open_windows"));
    }

    @Test
    void steeringDoesNotCarryDataAcrossDifferentConversationOrDevice() {
        UUID before = submitOwnerCommand("Nội dung riêng của phiên trước");
        var prev = store.find(before).orElseThrow();
        UUID other = newRunInNewConv(deviceB);
        assertTrue(TaskCarryover.history(prev,chats.find(other).orElseThrow(),store,chats,consents).isEmpty());
        assertFalse(store.messages(other).getLast().content().contains("Nội dung riêng"));
        assertNull(store.find(other).orElseThrow().supersededId());
        assertThrows(IllegalStateException.class, () ->
                tx.executeWithoutResult(s -> loop.create(chats.find(other).orElseThrow(), prev)));
    }

    @Test
    void caseA_steeringBeforeDispatchNeverDispatchesRun1() throws Exception {
        log("CASE_A_START steering_before_dispatch");
        UUID run1 = newRun(deviceA);
        replyUia("c1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        assertEquals(ToolState.QUEUED, history.get(OWNER, req1).status());

        UUID run2 = steerThroughOwner(run1,"Correction A",false);
        assertEquals("CANCELLED", store.find(run1).orElseThrow().state());
        assertEquals(ToolState.CANCELLED, history.get(OWNER, req1).status());
        assertFalse(fence.hasPendingUncertain(deviceA), "Pre-dispatch cancel must not hold fence");

        replyUia("c2", "app-b");
        loop.process(run2);
        UUID req2 = currentReq(run2);
        assertEquals(ToolState.QUEUED, history.get(OWNER, req2).status());
        log("CASE_A_PASS run1_cancelled=true run2_queued=true fence_held=false");
    }

    @Test
    void caseB_steeringAfterDispatchBeforeActHoldsFenceUntilAgentHalts() throws Exception {
        log("CASE_B_START steering_after_dispatch_before_act");
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();

        UUID run1 = newRun(deviceA);
        replyUia("b1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);
        concurrent.incrementAndGet();
        maxConcurrent.accumulateAndGet(concurrent.get(), Math::max);

        // Steer while Agent received Execute but has NOT returned Result yet
        UUID run2 = steerThroughOwner(run1,"Correction B",true);
        assertEquals("CANCELLED", store.find(run1).orElseThrow().state());
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status());
        assertTrue(fence.hasPendingUncertain(deviceA), "Fence must stay held until Agent confirms halt");
        log("CASE_B_FENCE_HELD req1=" + req1 + " status=UNCERTAIN");

        // Run 2 must NOT dispatch while fence is held
        replyUia("b2", "app-b");
        loop.process(run2);
        assertEquals("WAITING_USER", store.find(run2).orElseThrow().state());
        assertEquals("STEERING_HANDOFF_UNCERTAIN", store.calls(run2).getLast().result().path("code").asText());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(deviceA).query(Integer.class).single());

        // Agent finally confirms halt via terminal Result(CANCELLED)
        concurrent.decrementAndGet();
        assertTrue(results.receive(deviceA, connectionA, new ToolProtocol.Result(req1, null, ToolProtocol.Error.CANCELLED)));
        assertFalse(fence.hasPendingUncertain(deviceA), "Positive Agent halt clears fence");
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status(), "UNCERTAIN must never be overwritten");
        assertEquals(1, maxConcurrent.get());
        log("CASE_B_PASS maxConcurrent=" + maxConcurrent.get() + " fence_cleared_on_agent_halt=true");
    }

    @Test
    void caseC_steeringMidExecutionWithBarrierZeroOverlap() throws Exception {
        log("CASE_C_START steering_mid_execution_barrier");
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        CountDownLatch agentEntered = new CountDownLatch(1);
        CountDownLatch allowAgentExit = new CountDownLatch(1);

        UUID run1 = newRun(deviceA);
        replyUia("m1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);

        ExecutorService exec = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = exec.submit(() -> {
                int c = active.incrementAndGet();
                maxActive.accumulateAndGet(c, Math::max);
                agentEntered.countDown();
                try {
                    assertTrue(allowAgentExit.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    active.decrementAndGet();
                    results.receive(deviceA, connectionA, new ToolProtocol.Result(req1, null, ToolProtocol.Error.CANCELLED));
                }
            });

            assertTrue(agentEntered.await(5, TimeUnit.SECONDS));
            UUID run2 = steerThroughOwner(run1,"Correction C",true);
            assertTrue(fence.hasPendingUncertain(deviceA));

            // Attempt Run 2 while Run 1 is still inside barrier
            replyUia("m2", "app-b");
            loop.process(run2);
            assertEquals("WAITING_USER", store.find(run2).orElseThrow().state());

            // Release Run 1 Agent thread
            allowAgentExit.countDown();
            f1.get(5, TimeUnit.SECONDS);
            assertFalse(fence.hasPendingUncertain(deviceA));

            // Run 3 after confirmed halt proceeds cleanly with zero overlap
            UUID run3 = newRun(deviceA);
            replyUia("m3", "app-c");
            loop.process(run3);
            UUID req3 = currentReq(run3);
            assertEquals(ToolState.QUEUED, history.get(OWNER, req3).status());
            assertEquals(1, maxActive.get());
            log("CASE_C_PASS maxActive=" + maxActive.get());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void caseD_steeringDuringReadbackPreservesUnknownAndReceipt() throws Exception {
        log("CASE_D_START steering_during_readback");
        UUID run1 = newRun(deviceA);
        replyUia("d1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);
        assertTrue(results.receive(deviceA, connectionA, new ToolProtocol.Accepted(req1)));

        UUID run2 = steerThroughOwner(run1,"Correction D",true);
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status());

        // Late readback SUCCEEDED must NOT overwrite UNCERTAIN
        assertTrue(results.receive(deviceA, connectionA,
                new ToolProtocol.Result(req1, new ToolProtocol.Output(uiaOutput("app-a")), null)));
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status());
        assertEquals("TASK_CANCELLED", history.get(OWNER, req1).errorCode());
        assertFalse(fence.hasPendingUncertain(deviceA));
        log("CASE_D_PASS uncertain_preserved=true late_success_ignored=true");
    }

    @Test
    void caseE_unackedAgentNeverTimesOutIntoOverlappingInput() throws Exception {
        log("CASE_E_START unacked_agent_stays_fenced");
        UUID run1 = newRun(deviceA);
        replyUia("e1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);
        UUID run2 = steerThroughOwner(run1,"Correction E",true);

        Thread.sleep(250);
        assertTrue(fence.hasPendingUncertain(deviceA), "Fence must NEVER auto-expire on timer");

        replyUia("e2", "app-b");
        loop.process(run2);
        var r2 = store.find(run2).orElseThrow();
        assertEquals("WAITING_USER", r2.state());
        assertEquals("STEERING_HANDOFF_UNCERTAIN", store.calls(run2).getLast().result().path("code").asText());
        var proj = loop.projection(OWNER, conversation);
        assertEquals("WAIT_USER", proj.state());
        assertEquals("STEERING_HANDOFF_UNCERTAIN", proj.reasonCode());
        assertFalse(proj.canResume(), "Cannot auto-resume while prior physical action is unacked");
        log("CASE_E_PASS fence_never_auto_expired=true proj_state=" + proj.state());
    }

    @Test
    void caseF_lateAndDuplicateCallbacksDoNotReviveSupersededRun() throws Exception {
        log("CASE_F_START late_duplicate_callbacks");
        UUID run1 = newRun(deviceA);
        replyUia("f1", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);
        UUID run2 = steerThroughOwner(run1,"Correction F",true);
        long epochAfterSteer = store.find(run1).orElseThrow().epoch();

        assertTrue(results.receive(deviceA, connectionA, new ToolProtocol.Accepted(req1)));
        assertTrue(results.receive(deviceA, connectionA,
                new ToolProtocol.Result(req1, new ToolProtocol.Output(uiaOutput("app-a")), null)));
        assertTrue(results.receive(deviceA, connectionA,
                new ToolProtocol.Result(req1, new ToolProtocol.Output(uiaOutput("app-a")), null)));

        assertEquals("CANCELLED", store.find(run1).orElseThrow().state());
        assertEquals(epochAfterSteer, store.find(run1).orElseThrow().epoch());
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status());
        assertEquals("QUEUED", store.find(run2).orElseThrow().state());
        log("CASE_F_PASS superseded_run_not_revived=true");
    }

    @Test
    void caseG_rapidConsecutiveSteeringKeepsOnlyLatestActive() throws Exception {
        log("CASE_G_START rapid_consecutive_steering");
        UUID run1 = newRun(deviceA);
        UUID run2 = steerThroughOwner(run1,"Correction G",false);
        UUID run3 = steerThroughOwner(run2,"Correction G3",false);
        assertTrue(store.messages(run3).getLast().content().contains("Synthetic steering request"));

        assertEquals("CANCELLED", store.find(run1).orElseThrow().state());
        assertEquals("CANCELLED", store.find(run2).orElseThrow().state());
        assertEquals("QUEUED", store.find(run3).orElseThrow().state());
        replyUia("g3", "app-final");
        loop.process(run3);
        assertEquals(ToolState.QUEUED, history.get(OWNER, currentReq(run3)).status());
        log("CASE_G_PASS active_run=" + run3);
    }

    @Test
    void caseH_multiDeviceIsolationNotBlockedByDeviceAFence() throws Exception {
        log("CASE_H_START multi_device_isolation");
        UUID runA = newRun(deviceA);
        replyUia("ha", "app-a");
        loop.process(runA);
        UUID reqA = currentReq(runA);
        markDispatched(reqA, connectionA);
        UUID run2 = steerThroughOwner(runA,"Correction H",true);
        assertTrue(fence.hasPendingUncertain(deviceA));
        assertFalse(fence.hasPendingUncertain(deviceB), "Device B must NOT be blocked by Device A fence");

        UUID runB = newRunInNewConv(deviceB);
        assertNull(store.find(runB).orElseThrow().supersededId());
        assertFalse(store.messages(runB).getLast().content().contains("Correction H"));
        replyUia("hb", "app-b");
        loop.process(runB);
        assertEquals(ToolState.QUEUED, history.get(OWNER, currentReq(runB)).status());
        log("CASE_H_PASS deviceB_unblocked=true");
    }

    @Test
    void caseI_staleEpochAndRevokedPermitsCannotReviveProjection() throws Exception {
        log("CASE_I_START stale_epoch_and_projection");
        UUID run1 = newRun(deviceA);
        long epoch0 = store.find(run1).orElseThrow().epoch();
        var issued = permits.issue(OWNER, deviceA, run1, "call1", deviceA + ":uia",
                "win_0123456789abcdef", "uia_0123456789abcdef", "u1", "click", "LOCAL_UI",
                epoch0, Instant.now().plusSeconds(60));
        assertTrue(permits.isActiveFor(issued.permitId(), OWNER, deviceA, run1, "call1", deviceA + ":uia", epoch0));

        loop.steerActiveRun(run1, OWNER);
        assertFalse(permits.isActiveFor(issued.permitId(), OWNER, deviceA, run1, "call1", deviceA + ":uia", epoch0));
        assertTrue(store.find(run1).orElseThrow().epoch() > epoch0);

        var proj = loop.projection(OWNER, conversation);
        assertEquals("projection-v2", proj.schemaVersion());
        assertEquals("STOPPED", proj.state());
        assertFalse(proj.canStop());
        var prior = store.find(run1).orElseThrow();
        var summary = TaskCarryover.summarize(TaskCarryover.history(prior, chats.find(run1).orElseThrow(),
                store, chats, consents),false,"DRIVE");
        assertTrue(summary.contains("Synthetic steering request"));
        assertFalse(summary.contains(issued.permitId().toString()));
        log("CASE_I_PASS old_permit_revoked=true proj_state=" + proj.state());
    }

    @Test
    void disconnectAndFreshComponentDoNotReleaseUnconfirmedSteering() throws Exception {
        UUID run1 = newRun(deviceA);
        replyUia("disconnect", "app-a");
        loop.process(run1);
        UUID req1 = currentReq(run1);
        markDispatched(req1, connectionA);
        loop.steerActiveRun(run1, OWNER);
        fence.markConnectionClosed(connectionA);
        var freshFence = new DeviceExecutionFence(jdbc);
        assertTrue(freshFence.hasPendingUncertain(deviceA));
        assertFalse(results.receive(deviceA, UUID.randomUUID(), new ToolProtocol.Result(req1, null, ToolProtocol.Error.CANCELLED)));
        assertTrue(freshFence.hasPendingUncertain(deviceA));
        UUID next = newRun(deviceA);
        replyUia("blocked", "app-b");
        loop.process(next);
        assertEquals("WAITING_USER", store.find(next).orElseThrow().state());
        assertTrue(results.receive(deviceA, connectionA, new ToolProtocol.Result(req1, null, ToolProtocol.Error.CANCELLED)));
        assertFalse(freshFence.hasPendingUncertain(deviceA));
        assertEquals(ToolState.UNCERTAIN, history.get(OWNER, req1).status());
    }

    @Test
    void theNewRequestUsesUserMessagesEvenAfterAStoreRestartAndDoesNotTrustModelHistory() {
        var original=submitOwnerCommand("Đọc https://docs.example.org/About?part=One");
        store.append(original,"assistant","Open https://another.example.org/ instead",null,null);
        UUID edit=submitOwnerCommand("Chỉ lấy phần đầu và viết ngắn hơn.");
        var rebuilt=new LoopStore(jdbc,json);
        var row=chats.find(edit).orElseThrow();
        var run=rebuilt.find(edit).orElseThrow();
        assertEquals(original,run.supersededId());
        var owned=OwnerDestinations.resolve(run,row,rebuilt,chats,consents);
        assertNotNull(owned.typed("https://docs.example.org/About?part=One"));
        assertNull(owned.typed("https://docs.example.org/About?part=Two"));
        assertNull(owned.typed("https://another.example.org/"));
        UUID replace=submitOwnerCommand("Đổi sang https://another.example.org/.");
        var fresh=OwnerDestinations.resolve(rebuilt.find(replace).orElseThrow(),chats.find(replace).orElseThrow(),
                rebuilt,chats,consents);
        assertNotNull(fresh.typed("https://another.example.org/"));
        assertNull(fresh.typed("https://docs.example.org/About?part=One"));
        loop.cancel(replace);
    }

    private UUID askWindowChoice(String command, boolean acquireFirst) throws Exception {
        UUID id=submitOwnerCommand(command);
        if (acquireFirst) {
            replyUia("scope-start","reader");
            loop.process(id);
            var first=currentReq(id);
            markDispatched(first,connectionA);
            assertTrue(results.receive(deviceA,connectionA,new ToolProtocol.Accepted(first)));
            assertTrue(results.receive(deviceA,connectionA,new ToolProtocol.Result(first,new ToolProtocol.Output(uiaOutput("reader")),null)));
            loop.reconcile();
        }
        replyUia("ask-only",ExistingWindowIntent.ASK);
        loop.process(id);
        var waiting=loop.projection(OWNER,conversation);
        assertEquals("WAIT_USER",waiting.state());
        assertEquals(ExistingWindowIntent.QUESTION,waiting.reasonCode());
        assertTrue(waiting.canResume());
        assertTrue(waiting.canStop());
        assertTrue(store.find(id).orElseThrow().stop());
        assertEquals(acquireFirst?1:0,store.calls(id).size(),"the question is local, never sent to the Agent");
        return id;
    }

    @Test void onlyAnOwnerDecisionMayLiftThePinForOneContinuationWithFreshObservation() throws Exception {
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,false FROM tools WHERE code='open_application'")
                .param(deviceA).update();
        String command="Chỉ dùng cửa sổ Reader đang mở. Đọc https://example.org/info.";
        var old=askWindowChoice(command,true);
        var key=UUID.randomUUID();
        var denied=org.springframework.web.server.ResponseStatusException.class;
        var allow=ExistingWindowIntent.Choice.ALLOW;
        assertThrows(denied,()->turns.resume(OWNER,old,deviceA,key,true));
        assertThrows(denied,()->turns.chooseWindow(OWNER,old,deviceB,key,true,allow));
        assertThrows(denied,()->turns.chooseWindow(UUID.randomUUID(),old,deviceA,key,true,allow));
        assertThrows(denied,()->turns.chooseWindow(OWNER,old,deviceA,key,false,allow));
        assertEquals("win_0123456789abcdef",store.find(old).orElseThrow().windowAnchor());
        UUID next=turns.chooseWindow(OWNER,old,deviceA,key,true,allow).id();
        assertEquals(next,turns.chooseWindow(OWNER,old,deviceA,key,true,allow).id());
        assertThrows(denied,()->turns.chooseWindow(OWNER,old,deviceA,key,true,ExistingWindowIntent.Choice.KEEP));
        assertThrows(denied,()->turns.chooseWindow(OWNER,old,deviceA,UUID.randomUUID(),true,allow));
        var run=store.find(next).orElseThrow();
        assertEquals(old,run.resumedFromId());
        assertEquals(command,chats.find(next).orElseThrow().input());
        assertNull(run.windowAnchor());
        assertFalse(ExistingWindowIntent.limited(run,command));
        assertTrue(run.tools().contains("list_open_windows"));
        assertFalse(run.tools().contains("open_application"),"scope alone cannot grant an absent permission");
        assertNotNull(OwnerDestinations.resolve(run,chats.find(next).orElseThrow(),store,chats,consents)
                .typed("https://example.org/info"));
        clearInvocations(provider);
        replyUia("new-observation","reader");
        loop.process(next);
        verify(provider).requestNative(anyList(),eq(Set.of("uia_snapshot","window_vision_read")));
        assertNull(loop.executionTask(currentReq(next)).orElseThrow().windowAnchor());
        assertEquals(1,store.calls(next).size());
        turns.cancel(OWNER,old);
        assertEquals("CANCELLED",store.find(next).orElseThrow().state());
    }

    @Test void keepingTheWindowRetainsItsOpaquePinAndRejectsARepeatedModelRequest() throws Exception {
        var old=askWindowChoice("Chỉ dùng cửa sổ Reader đang mở. Đọc chương một.",true);
        var next=turns.chooseWindow(OWNER,old,deviceA,UUID.randomUUID(),true,ExistingWindowIntent.Choice.KEEP).id();
        var scope=store.find(next).orElseThrow();
        assertEquals(ExistingWindowIntent.Choice.KEEP,scope.windowDecision());
        assertEquals("win_0123456789abcdef",scope.windowAnchor());
        assertTrue(DesktopInteractionPolicy.WINDOW_TOOLS.containsAll(scope.tools()));
        replyUia("repeated",ExistingWindowIntent.ASK);
        loop.process(next);
        var refused=store.find(next).orElseThrow();
        assertEquals("QUEUED",refused.state());
        assertEquals(ExistingWindowIntent.Choice.KEEP,refused.windowDecision());
        assertEquals("WINDOW_SCOPE_UNCHANGED",NativeRecovery.latest(refused).code());
        assertTrue(store.calls(next).isEmpty());
        assertEquals("win_0123456789abcdef",store.find(next).orElseThrow().windowAnchor());
    }

    @Test void stopOverrulesWindowChoiceAndAnOrdinaryPauseCannotGrantIt() throws Exception {
        var old=askWindowChoice("Chỉ dùng cửa sổ đang mở. Kiểm tra.",false);
        var denied=org.springframework.web.server.ResponseStatusException.class;
        turns.cancel(OWNER,old);
        assertThrows(denied,()->turns.chooseWindow(OWNER,old,deviceA,UUID.randomUUID(),true,ExistingWindowIntent.Choice.ALLOW));
        assertEquals("CANCELLED",store.find(old).orElseThrow().state());
        var other=submitOwnerCommand("Chỉ dùng cửa sổ đang mở. Đọc tiếp.");
        turns.pause(OWNER,other,deviceA);
        assertThrows(denied,()->turns.chooseWindow(OWNER,other,deviceA,UUID.randomUUID(),true,ExistingWindowIntent.Choice.ALLOW));
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,store.find(other).orElseThrow().windowAnchor());
    }

    @Test void steeringInterruptingWindowChoicePauseResumeAndCheckConstraint() throws Exception {
        var denied=org.springframework.web.server.ResponseStatusException.class;
        var allow=ExistingWindowIntent.Choice.ALLOW;
        var keep=ExistingWindowIntent.Choice.KEEP;
        String pin="win_0123456789abcdef";

        // (a) Steering interrupting WINDOW_SCOPE_CHOICE without release inherits the pin and rejects stale choice.
        var askKeep=askWindowChoice("Chỉ dùng cửa sổ Reader đang mở. Đọc phần một.",true);
        var steeredKeep=submitOwnerCommand("Đọc tiếp phần hai");
        assertEquals("CANCELLED",store.find(askKeep).orElseThrow().state());
        assertEquals(askKeep,store.find(steeredKeep).orElseThrow().resumedFromId());
        assertEquals(pin,store.find(steeredKeep).orElseThrow().windowAnchor());
        assertEquals(409,assertThrows(denied,()->turns.chooseWindow(OWNER,askKeep,deviceA,UUID.randomUUID(),true,allow)).getStatusCode().value());
        turns.cancel(OWNER,steeredKeep);

        // (b) Steering interrupting WINDOW_SCOPE_CHOICE with explicit release lifts the pin and rejects stale choice.
        var askRelease=askWindowChoice("Chỉ dùng cửa sổ Reader đang mở. Đọc phần một.",true);
        var steeredRelease=submitOwnerCommand("Tôi cho phép mở cửa sổ khác.");
        assertEquals("CANCELLED",store.find(askRelease).orElseThrow().state());
        assertNull(store.find(steeredRelease).orElseThrow().windowAnchor());
        assertEquals(409,assertThrows(denied,()->turns.chooseWindow(OWNER,askRelease,deviceA,UUID.randomUUID(),true,keep)).getStatusCode().value());
        turns.cancel(OWNER,steeredRelease);

        // (c) OWNER_PAUSED + resume after ALLOW keeps windowDecision=ALLOW and windowAnchor=null.
        var askAllowPause=askWindowChoice("Chỉ dùng cửa sổ Reader đang mở. Đọc phần ba.",true);
        var allowed=turns.chooseWindow(OWNER,askAllowPause,deviceA,UUID.randomUUID(),true,allow).id();
        assertEquals(allow,store.find(allowed).orElseThrow().windowDecision());
        assertNull(store.find(allowed).orElseThrow().windowAnchor());
        turns.pause(OWNER,allowed,deviceA);
        var resumedAllow=turns.resume(OWNER,allowed,deviceA,UUID.randomUUID(),true).id();
        assertEquals(allow,store.find(resumedAllow).orElseThrow().windowDecision());
        assertNull(store.find(resumedAllow).orElseThrow().windowAnchor());
        turns.cancel(OWNER,resumedAllow);

        // (d) OWNER_PAUSED + resume after KEEP before acquisition preserves ACQUIRE_WINDOW.
        var askKeepPause=askWindowChoice("Chỉ dùng cửa sổ đang mở. Kiểm tra.",false);
        var kept=turns.chooseWindow(OWNER,askKeepPause,deviceA,UUID.randomUUID(),true,keep).id();
        assertEquals(keep,store.find(kept).orElseThrow().windowDecision());
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,store.find(kept).orElseThrow().windowAnchor());
        turns.pause(OWNER,kept,deviceA);
        var resumedKeep=turns.resume(OWNER,kept,deviceA,UUID.randomUUID(),true).id();
        assertEquals(keep,store.find(resumedKeep).orElseThrow().windowDecision());
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,store.find(resumedKeep).orElseThrow().windowAnchor());

        // (e) V60 DB CHECK constraint loop_valid_window_decision rejects inconsistent pairs.
        var checkFail=org.springframework.dao.DataIntegrityViolationException.class;
        assertThrows(checkFail,()->jdbc.sql("UPDATE loop_runs SET window_decision='ALLOW', window_anchor=? WHERE request_id=?")
                .params(pin,resumedKeep).update());
        assertThrows(checkFail,()->jdbc.sql("UPDATE loop_runs SET window_decision='KEEP', window_anchor=NULL WHERE request_id=?")
                .param(resumedKeep).update());
        turns.cancel(OWNER,resumedKeep);
    }
}
