package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/** Real PostgreSQL/Policy/Approval/ledger, synthetic provider and Agent receipts. No Windows or cloud. */
@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL",matches="jdbc:postgresql:.+") @SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod=SpringBootTest.UseMainMethod.ALWAYS, properties= {
    "nexa.agent.loop.enabled=true","jarvis.ai.limits.cloud-requests-per-minute=60"
}) class LoopPersistenceTest {
    private static final String SCHEMA="loop_"+UUID.randomUUID().toString().replace("-","");
    private static final UUID OWNER=UUID.randomUUID();
    @DynamicPropertySource static void postgres(DynamicPropertyRegistry r) {
        String url=System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url",()->url+(url.contains("?")?"&":"?")+"currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);
    }
    @Autowired JdbcClient jdbc;
    @Autowired LoopStore store;
    @Autowired LoopCoordinator loop;
    @Autowired ChatStore chats;
    @Autowired CloudConsents consents;
    @Autowired ToolRequests requests;
    @Autowired ToolHistory history;
    @Autowired ToolResults results;
    @Autowired AiUsage usage;
    @Autowired AiSettings settings;
    @Autowired PlatformTransactionManager tm;
    @Autowired ApplicationContext app;
    @Autowired ObjectMapper json;
    @MockitoBean DeepSeekCloudProvider provider;
    // Reconciliation can read this mock while the next case is being prepared.
    // Keep its answers stable and publish only the exact, active synthetic device.
    @MockitoBean(reset=org.springframework.test.context.bean.override.mockito.MockReset.NONE)
    AgentConnections agents;
    private static final Map<UUID,UUID> activeConnections = new java.util.concurrent.ConcurrentHashMap<>();
    @BeforeAll static void configureConnections(@Autowired AgentConnections registry) {
        when(registry.online(any(UUID.class))).thenAnswer(c -> activeConnections.containsKey(c.getArgument(0)));
        when(registry.toolConnection(any(UUID.class), anyString())).thenAnswer(c -> activeConnections.get(c.getArgument(0)));
    }
    @MockitoBean AiWorker worker;
    @MockitoBean(name="toolDispatcher") Object dispatcher;
    private UUID device,conversation,connection;
    private TransactionTemplate tx;
    // The temporary schema allows one Owner. Do not let a completed synthetic conversation
    // consume another test's minute. Never change limits or clear another conversation's rows.
    @org.junit.jupiter.api.AfterEach void discardSyntheticUsage() {
        if (device != null && connection != null) activeConnections.remove(device, connection);
        assertEquals(SCHEMA, jdbc.sql("SELECT current_schema()").query(String.class).single());
        jdbc.sql("""
                DELETE FROM ai_usage u USING ai_requests r
                WHERE u.request_id = r.id AND r.conversation_id = ? AND r.device_id = ? AND u.owner_id = ?
                """).params(conversation,device,OWNER).update();
    }
    @BeforeEach void seed()throws Exception {
        tx=new TransactionTemplate(tm);
        device=UUID.randomUUID();
        conversation=UUID.randomUUID();
        connection=UUID.randomUUID();
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'loop-fixture-owner','synthetic') ON CONFLICT(id) DO NOTHING").param(OWNER).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Synthetic loop')").params(conversation,OWNER).update();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Synthetic device',?)").params(device,OWNER,UUID.randomUUID().toString().replace("-","").repeat(2)).update();
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code IN ('list_open_windows','uia_snapshot','window_vision_read','window_input_action','screen_annotate')").param(device).update();
        jdbc.sql("UPDATE tools SET risk_level='LOW' WHERE code IN ('list_open_windows','uia_snapshot')").update();
        jdbc.sql("INSERT INTO app_metadata(metadata_key,metadata_value) VALUES (?,'true')").param("ai_auto_approve:"+device).update();
        assertNull(activeConnections.putIfAbsent(device, connection));
        when(provider.buildNativeRequest(anyList(),anySet())).thenAnswer(c->json.createObjectNode().set("messages",json.valueToTree(c.getArgument(0))));
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Thông tin đã sẵn sàng.",List.of(),new AiProvider.Usage(10,5),"stop"));
    }
    @Test void ownerDesktopModeSurvivesRegistryReconstructionAndIsOwnerScoped(){
        var first=new ExecutionModeRegistry(jdbc);String prior=first.get(OWNER);
        try{first.set(OWNER,"GUIDE");var fresh=new ExecutionModeRegistry(jdbc);assertEquals("GUIDE",fresh.get(OWNER));assertEquals("BACKGROUND",fresh.get(UUID.randomUUID()));}
        finally{first.set(OWNER,prior);}
    }
    @Test void newFileToolsMigrateWithoutGrantingPermissionOrAnExecutionRoute(){
        var schema=jdbc.sql("SELECT input_schema::text FROM tools WHERE code='read_text_file'").query(String.class).single();
        assertTrue(schema.contains("table"));assertTrue(schema.contains("sheet"));
        assertEquals("LOW",jdbc.sql("SELECT risk_level FROM tools WHERE code='file_preview'").query(String.class).single());
        assertFalse(jdbc.sql("SELECT default_always_ask FROM tools WHERE code='file_preview'").query(Boolean.class).single());
        assertEquals(0,jdbc.sql("SELECT count(*) FROM tool_permissions p JOIN tools t ON t.id=p.tool_id WHERE p.device_id=? AND t.code='file_preview'").param(device).query(Integer.class).single());
        assertNull(ToolCatalog.get("apply_file_preview"));assertNull(ToolCatalog.get("run_powershell"));
    }
    @Test void executionTaskMetadataUsesTheDurableRunNotTheModelsToolArguments()throws Exception{
        UUID id=run();reply(call("one","uptime"));loop.process(id);UUID tool=current(id);
        var context=loop.executionTask(tool).orElseThrow();assertEquals(id,context.id());assertEquals(chats.find(id).orElseThrow().createdAt().toInstant().toString(),context.startedAt());
    }
    @Test void existingWindowCannotOfferLaunchEvenWithDevicePermission() {
        allowTool("open_application");
        allowTool("browser_open_in");
        UUID id=run("Chỉ dùng cửa sổ Microsoft Edge InPrivate đang mở, không mở cửa sổ khác. Vào https://www.python.org/ để tra cứu.");
        var offered=store.find(id).orElseThrow().tools();
        assertTrue(offered.contains("uia_snapshot"));
        assertTrue(Collections.disjoint(offered,Set.of("open_application","browser_open_in")), offered::toString);
        assertTrue(Collections.disjoint(offered,Set.of("list_open_windows","surface_pointer","surface_snapshot")));
        loop.cancel(id);
    }

    @Test void ordinaryWindowRequestStillOffersPermittedLaunchTools() {
        allowTool("open_application");
        allowTool("browser_open_in");
        UUID id=run("Mở trình duyệt trong cửa sổ mới, vào https://www.example.org/.");
        assertTrue(store.find(id).orElseThrow().tools().containsAll(Set.of("open_application","browser_open_in")));
        loop.cancel(id);
    }

    @Test void scopeAcquiresOnlyByUiaAndRetainsTheFirstAnchorAcrossFreshBindings() throws Exception {
        UUID id=run("Chỉ dùng cửa sổ Reader đang mở. Đọc trang.");
        reply(call("first","reader"));loop.process(id);
        var initial=current(id);
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,loop.executionTask(initial).orElseThrow().windowAnchor());
        verify(provider).requestNative(anyList(),eq(Set.of("uia_snapshot")));
        verified(initial);loop.reconcile();
        reply(call("second","reader notes"));loop.process(id);
        var next=current(id);
        assertEquals("win_0123456789abcdef",loop.executionTask(next).orElseThrow().windowAnchor());
        var changed=(com.fasterxml.jackson.databind.node.ObjectNode)output("reader notes");
        changed.put("bindingId","win_2222222222222222").put("snapshotId","uia_2222222222222222");
        receiveOutput(next,changed);loop.reconcile();
        reply(call("third","reader manual"));loop.process(id);
        assertEquals("win_0123456789abcdef",loop.executionTask(current(id)).orElseThrow().windowAnchor());
        loop.cancel(id);
    }

    @Test void fabricatedShellObservationCannotLeaveTheRequestedWindow() throws Exception {
        UUID id=run("Only use the existing reader window.");
        reply(call("escape","DESKTOP_SHELL"));loop.process(id);
        assertTrue(store.calls(id).isEmpty());
        var blocked=store.find(id).orElseThrow();
        assertEquals("QUEUED",blocked.state());
        assertEquals("NATIVE_TOOL_UNAUTHORIZED",NativeRecovery.latest(blocked).code());
        assertEquals(ToolProtocol.ACQUIRE_WINDOW,ExistingWindowIntent.anchor(store.calls(id)));
        assertEquals(0,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
        loop.cancel(id);
    }

    private UUID run() { return run("Synthetic request"); }
    private UUID run(String command) {
        return tx.execute(s-> {
            chats.lockOwner(OWNER);UUID id=chats.enqueue(conversation,UUID.randomUUID(),"deepseek",DeepSeekCloudProvider.MODEL,device,command,true,null);consents.bind(id,consents.get(OWNER,"deepseek").revision());loop.create(chats.find(id).orElseThrow());return id;
        });
    }
    private NativeToolCall call(String id,String action) {
        var args=json.createObjectNode().put("app",action);
        return new NativeToolCall(id,"uia_snapshot",args.toString(),args,NativeToolSchema.validationError("uia_snapshot",args));
    }
    private NativeToolCall listWindows(String id) {
        var args=json.createObjectNode();
        return new NativeToolCall(id,"list_open_windows",args.toString(),args,NativeToolSchema.validationError("list_open_windows",args));
    }
    private String visibleReply(UUID id) {
        return jdbc.sql("SELECT content FROM messages WHERE request_id=? AND kind='REPLY'").param(id).query(String.class).single();
    }
    private void reply(NativeToolCall... calls)throws Exception {
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đang xử lý.",List.of(calls),new AiProvider.Usage(10,5),"tool_calls"));
    }
    private void approve(UUID request,boolean allow) {
        var view=history.get(OWNER,request);
        ReflectionTestUtils.invokeMethod(app.getBean("approvalService"),"decide",OWNER,view.approval().id(),allow);
    }
    private UUID current(UUID id) {
        return store.calls(id).stream().filter(c->!c.state().equals("FINAL")&&c.request()!=null).findFirst().orElseThrow().request();
    }
    private void started(UUID request) {
        tx.executeWithoutResult(s-> {
            jdbc.sql("UPDATE tool_requests SET status='RUNNING' WHERE id=? AND status='QUEUED'").param(request).update(); jdbc.sql("INSERT INTO tool_executions(id,request_id,connection_id,claimed_at,expires_at,dispatched_at) VALUES (?,?,?,clock_timestamp(),clock_timestamp()+interval '60 seconds',clock_timestamp())").params(UUID.randomUUID(),request,connection).update();
        });
    }
    private JsonNode output(String appName) {
        var out=json.createObjectNode()
                .put("status","OK")
                .put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef")
                .put("app",appName)
                .put("title","Synthetic fixture "+appName)
                .put("truncated",false);
        out.putArray("candidates");
        out.putArray("refs").addObject().put("r","u1").put("k","button").put("n","OK").putArray("p").add("invoke");
        return out;
    }
    private void verified(UUID request) {
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        var view=history.get(OWNER,request);
        JsonNode data="list_open_windows".equals(view.toolCode())
                ? json.createObjectNode().put("count",0).set("windows",json.createArrayNode())
                : output(view.arguments().path("app").asText("fixture"));
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(data),null)));
    }
    private void finishText(UUID id)throws Exception {
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Thông tin đã sẵn sàng.",List.of(),new AiProvider.Usage(10,5),"stop"));
        loop.process(id);
    }
    private UUID longContextRun(){
        UUID id=run();
        for(int i=0;i<7;i++){store.append(id,"user","Synthetic prior question "+i+"x".repeat(16000),null,null);store.append(id,"assistant","Synthetic prior answer "+i+"y".repeat(16000),null,null);}
        store.append(id,"user","Finish the current task without repeating any applied tool",null,null);return id;
    }
    @Test void contextCheckpointIsDurableAppendOnlyAndDoesNotReplayAppliedTool()throws Exception{
        UUID id=longContextRun();reply(call("once","uptime"));loop.process(id);UUID tool=current(id);verified(tool);loop.reconcile();
        int before=store.messages(id).size();finishText(id);
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());assertTrue(store.find(id).orElseThrow().historyEpoch()>1);
        assertEquals(1,store.calls(id).size());assertEquals(tool,store.calls(id).getFirst().request());assertEquals(before+1,store.messages(id).size());
        var rebuilt=new LoopStore(jdbc,json);var projected=rebuilt.modelMessages(id,rebuilt.messages(id));
        assertTrue(projected.getFirst().content().startsWith("[Durable task checkpoint]"));assertTrue(projected.stream().anyMatch(m->"once".equals(m.toolCallId())||m.content()!=null&&m.content().contains("once")),"A checkpoint may predate the action, but the projected exchange must retain it exactly once");assertTrue(projected.size()<store.messages(id).size());
        var stable=List.copyOf(projected);store.append(id,"assistant","Additional persisted evidence",null,null);var appended=rebuilt.modelMessages(id,rebuilt.messages(id));assertEquals(stable,appended.subList(0,stable.size()));
    }
    @Test void duplicateFenceSurvivesContextCheckpoint()throws Exception{
        UUID id=longContextRun();reply(call("original","uptime"));loop.process(id);verified(current(id));loop.reconcile();
        reply(call("replayDifferentId","uptime"));loop.process(id);
        // The first identical re-read of a good observation is answered without an Agent request (1135 c950e2c Edge).
        assertEquals("QUEUED",store.find(id).orElseThrow().state());assertNull(store.calls(id).get(1).request());
        reply(call("replayAgain","uptime"));loop.process(id);
        assertOnePathBlocked(id);
        var stored=new LoopStore(jdbc,json);
        assertEquals(1,NativeNavigationCycle.blocks(stored.calls(id)));
        assertNull(stored.calls(id).getLast().request());
        assertTrue(store.find(id).orElseThrow().historyEpoch()>1);
    }
    @Test void durableHistoryRetainsActualExchangeAndExcludesAnotherDevice() throws Exception {
        UUID id=run();
        reply(call("history1","uptime"));loop.process(id);
        verified(current(id));loop.reconcile();
        store.append(id,"assistant","[Unverified draft for rewrite only; not evidence]\nx",null,null);
        store.append(id,"user","Rewrite the preceding unverified draft, preserving useful non-action information.",null,null);
        finishText(id);
        UUID next=run();
        var row=chats.find(next).orElseThrow();
        var prior=chats.nativeHistory(row,null,24);
        assertEquals(1,prior.size());
        var messages=NativeConversationContext.assemble(null,prior,"Next",null).messages();
        assertTrue(messages.stream().anyMatch(m->"tool".equals(m.role()) && "history1".equals(m.toolCallId())));
        assertTrue(messages.stream().noneMatch(m->Objects.toString(m.content(),"").contains("nverified draft")),"server notes are not the Owner's words");
        assertTrue(NativeConversationContext.completeExchange(prior.getFirst().exchanges()));
        jdbc.sql("UPDATE ai_requests SET device_id=NULL WHERE id=?").param(id).update();
        assertTrue(chats.nativeHistory(row,null,24).isEmpty());
    }
    @Test void localPageLinkSurvivesInOwnerDetailsButNotInReceiptsOrNextModelContext() throws Exception {
        UUID id = tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID nonce = chats.enqueue(conversation, UUID.randomUUID(), "deepseek", DeepSeekCloudProvider.MODEL,
                    device, "Cho tôi link công khai của bài này.", true, null);
            consents.bind(nonce,consents.get(OWNER,"deepseek").revision());
            loop.create(chats.find(nonce).orElseThrow());
            return nonce;
        });
        var args = json.createObjectNode().put("app","Viewer").put("citation_for","link công khai");
        reply(new NativeToolCall("page1","uia_snapshot",args.toString(),args,null));
        loop.process(id);
        UUID request = current(id);
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        String url = "https://example.org/watch?v=-7rurBIgjgw";
        var data = (com.fasterxml.jackson.databind.node.ObjectNode) output("Viewer");
        data.put("pageHostHash",BrowserDestination.hostDigest("example.org")).put("localCitation",url);
        var result = new ToolProtocol.Result(request,new ToolProtocol.Output(data),null);
        assertFalse(results.receive(device,UUID.randomUUID(),result));
        assertNull(history.source(OWNER,device,request,data));
        assertTrue(results.receive(device,connection,result));
        var receipt = history.get(OWNER,request).execution().output();
        assertFalse(receipt.has("localCitation"));
        assertEquals(url,history.source(OWNER,device,request,receipt));
        assertNull(history.source(UUID.randomUUID(),device,request,receipt));
        assertNull(history.source(OWNER,UUID.randomUUID(),request,receipt));
        assertNull(history.source(OWNER,device,UUID.randomUUID(),receipt));
        for (String key : List.of("bindingId","snapshotId","pageHostHash")) {
            var changed = data.deepCopy().put(key,"other");
            assertNull(history.source(OWNER,device,request,changed));
        }
        loop.reconcile();
        var observed = store.calls(id).getFirst().result();
        assertEquals("[P-0123456789abcdef]",observed.path("sourceRef").asText(),observed.toString());
        assertFalse(observed.toString().contains(url));
        String answer = "Bài hướng dẫn [P-0123456789abcdef].";
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(answer,List.of(),
                new AiProvider.Usage(30,8),"stop"));
        loop.process(id);
        String reply = visibleReply(id);
        assertTrue(reply.endsWith("[1] "+url),reply);
        assertFalse(reply.contains("-7rurBlgjgw"));
        assertFalse(reply.contains("[P-"));
        assertFalse(json.valueToTree(store.messages(id)).toString().contains(url));
        UUID next = run();
        var row = chats.find(next).orElseThrow();
        var prior = chats.nativeHistory(row,null,24);
        assertEquals(1,prior.size());
        var messages = NativeConversationContext.assemble(null,prior,"Next",null).messages();
        assertFalse(json.valueToTree(messages).toString().contains(url));
        assertFalse(json.valueToTree(chats.context(row,24)).toString().contains(url));
    }

    @Test void unsolicitedOrForgedPageAddressesCannotBecomeSources() throws Exception {
        UUID id = run();
        reply(call("plain","Viewer"));
        loop.process(id);
        UUID request = current(id);
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        var data = (com.fasterxml.jackson.databind.node.ObjectNode) output("Viewer");
        data.put("pageHostHash",BrowserDestination.hostDigest("example.org")).put("localCitation","https://example.org/doc");
        var forged = data.deepCopy().put("sourceRef","[P-0123456789abcdef]");
        assertFalse(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(forged),null)));
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(data),null)));
        assertFalse(history.get(OWNER,request).execution().output().has("localCitation"));
        assertNull(history.source(OWNER,device,request,data));
        loop.reconcile();
        assertFalse(store.calls(id).getFirst().result().has("sourceRef"));
    }

    @Test void migrationAndDefaultOffKeepLegacyUnchanged() {
        assertEquals("60",jdbc.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1").query(String.class).single());
        // Single native lane handles every deepseek request; nexaTarget control turns stay isolated.
        var coordinator=new LoopCoordinator(store,chats,consents,requests,history,provider,usage,settings,json,tm,false);
        UUID nativeId=tx.execute(s-> {
            UUID r=chats.enqueue(conversation,UUID.randomUUID(),"deepseek",DeepSeekCloudProvider.MODEL,device,"Synthetic native lane",true,null);
            coordinator.create(chats.find(r).orElseThrow());return r;
        });
        assertTrue(store.exists(nativeId));
        UUID controlId=tx.execute(s-> {
            UUID r=chats.enqueue(conversation,UUID.randomUUID(),"deepseek",DeepSeekCloudProvider.MODEL,device,"Synthetic control turn",true,nativeId);
            coordinator.create(chats.find(r).orElseThrow());return r;
        });
        assertFalse(store.exists(controlId));
    }
    @Test void mixedBatchPausesAtHighAndRestartResumesExactCursor()throws Exception {
        UUID id=run();
        reply(call("low1","uptime"),call("high2","configuration"),call("low3","slow_check"));
        loop.process(id);
        UUID low=current(id);
        assertEquals(ToolState.QUEUED,history.get(OWNER,low).status());
        jdbc.sql("UPDATE tools SET risk_level='HIGH' WHERE code='uia_snapshot'").update();
        verified(low);
        loop.reconcile();
        UUID high=current(id);
        assertEquals(ToolState.PENDING_APPROVAL,history.get(OWNER,high).status());
        assertNull(store.calls(id).get(2).request());
        assertEquals(1,store.find(id).orElseThrow().requests());
        var restarted=new LoopCoordinator(new LoopStore(jdbc,json),chats,consents,requests,history,provider,usage,settings,json,tm,false);
        restarted.recover();
        restarted.reconcile();
        assertEquals(high,current(id));
        approve(high,true);
        assertThrows(RuntimeException.class,()->approve(high,true));
        verified(high);
        jdbc.sql("UPDATE tools SET risk_level='LOW' WHERE code='uia_snapshot'").update();
        restarted.reconcile();
        UUID last=current(id);
        assertNotEquals(low,last);
        assertNotEquals(high,last);
        verified(last);
        restarted.reconcile();
        finishText(id);
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        assertEquals(3,store.calls(id).size());
        assertEquals(3,jdbc.sql("SELECT count(*) FROM loop_messages WHERE request_id=? AND role='tool'").param(id).query(Integer.class).single());
        assertEquals(2,jdbc.sql("SELECT count(*) FROM ai_usage WHERE request_id=?").param(id).query(Integer.class).single());
        assertEquals("Đang xử lý.",store.messages(id).get(1).content());
    }
    @Test void denialStopsPendingCallsWithoutAnotherModelRequest()throws Exception {
        jdbc.sql("UPDATE tools SET risk_level='HIGH' WHERE code='uia_snapshot'").update();
        UUID id=run();
        reply(call("h","uptime"),call("later","configuration"));
        loop.process(id);
        approve(current(id),false);
        loop.reconcile();
        loop.reconcile();
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertNull(store.calls(id).get(1).request());
        assertEquals("APPROVAL_DENIED",store.calls(id).get(0).result().path("code").asText());
        assertEquals("NOT_EXECUTED",store.calls(id).get(1).result().path("code").asText());
        verify(provider,times(1)).requestNative(anyList(),anySet());
    }
    @Test void cancelWaitingApprovalInvalidatesLateAllowAndEpoch()throws Exception {
        jdbc.sql("UPDATE tools SET risk_level='HIGH' WHERE code='uia_snapshot'").update();
        UUID id=run();
        reply(call("h","uptime"),call("later","configuration"));
        loop.process(id);
        UUID request=current(id);
        tx.executeWithoutResult(s->loop.cancel(id));
        assertEquals(1,store.find(id).orElseThrow().epoch());
        assertThrows(RuntimeException.class,()->approve(request,true));
        loop.reconcile();
        assertEquals("CANCELLED",store.find(id).orElseThrow().state());
        assertNull(store.calls(id).get(1).request());
        assertEquals(2,jdbc.sql("SELECT count(*) FROM loop_messages WHERE request_id=? AND role='tool'").param(id).query(Integer.class).single());
    }
    @Test void consentRevokeStopsApprovalAndNoContinuation()throws Exception {
        jdbc.sql("UPDATE tools SET risk_level='HIGH' WHERE code='uia_snapshot'").update();
        UUID id=run();
        reply(call("h","uptime"));
        loop.process(id);
        UUID request=current(id);
        consents.update(OWNER,"deepseek",CloudConsents.Mode.NEVER,CloudConsents.POLICY,CloudConsents.SCOPE);
        try {
            assertFalse(loop.allows(request,OWNER,device,"uia_snapshot",call("x","uptime").arguments()));
            assertThrows(RuntimeException.class,()->approve(request,true));
            loop.reconcile();
            assertEquals("FAILED",store.find(id).orElseThrow().state());
        }
        finally {
            consents.update(OWNER,"deepseek",CloudConsents.Mode.ASK,CloudConsents.POLICY,CloudConsents.SCOPE);
        }
    }
    @Test void crashAfterDispatchUsesUnknownLedgerAndNeverReplays()throws Exception {
        UUID id=run();
        reply(call("one","uptime"),call("later","configuration"));
        loop.process(id);
        UUID request=current(id);
        started(request);
        jdbc.sql("UPDATE tool_requests SET status='UNCERTAIN',error_code='SERVER_RESTARTED' WHERE id=?").param(request).update();
        jdbc.sql("UPDATE tool_executions SET finished_at=clock_timestamp() WHERE request_id=?").param(request).update();
        loop.recover();
        loop.reconcile();
        loop.reconcile();
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        var refused=store.calls(id).getFirst().result();
        assertEquals("failed",refused.path("status").asText());
        assertEquals("EXECUTION_UNKNOWN",refused.path("code").asText());
        assertFalse(refused.path("effectOccurred").asBoolean(true));
        assertEquals("UNCERTAIN",history.get(OWNER,request).status().name());
        assertNull(store.calls(id).get(1).request());
        assertEquals(1,jdbc.sql("SELECT count(*) FROM tool_requests WHERE owner_id=? AND device_id=?").params(OWNER,device).query(Integer.class).single());
    }
    @Test void repairAllowsUntouchedSiblingOnceAndPersistsToolPath()throws Exception {
        UUID id=run();
        var bad=json.createObjectNode();
        var malformed=new NativeToolCall("bad","uia_snapshot","{}",bad,"$.app:required");
        reply(malformed,call("untouched","configuration"));
        loop.process(id);
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertTrue(store.calls(id).stream().allMatch(c->c.request()==null));
        assertEquals("$.app:required",store.calls(id).get(0).result().path("path").asText());
        reply(call("fixed","uptime"),call("sibling","configuration"));
        loop.process(id);
        assertNotNull(current(id));
        assertEquals(2,store.find(id).orElseThrow().requests());
    }
    @Test void duplicateMutationFingerprintInBatchNeverCreatesAnyToolRequest()throws Exception {
        UUID id=run();
        reply(call("a","uptime"),call("b","uptime"));
        loop.process(id);
        var rejected=store.find(id).orElseThrow();
        assertEquals("QUEUED",rejected.state());
        assertEquals("LOOP_BLOCKED",NativeRecovery.latest(rejected).wire());
        assertEquals(0,store.calls(id).size());
        assertEquals(0,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }
    @Test void actionClaimWithoutReceiptFailsInsteadOfReportingSuccess()throws Exception {
        UUID id=run();
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã mở ứng dụng.",List.of(),null,"stop"));
        loop.process(id);
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertEquals(ChatStore.State.FAILED,chats.find(id).orElseThrow().status());
        assertTrue(store.calls(id).isEmpty());
        assertTrue(visibleReply(id).contains("Chưa có kết quả Agent đã xác minh"));
        assertFalse(visibleReply(id).contains("Đã mở ứng dụng"));
    }
    @Test void actionPromiseWithoutReceiptFailsInsteadOfReportingSuccess()throws Exception {
        UUID id=run();
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Tôi sẽ mở ứng dụng.",List.of(),null,"stop"));
        loop.process(id);
        assertEquals("QUEUED",store.find(id).orElseThrow().state(),"one chance to act instead of promising");
        loop.process(id);
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertTrue(visibleReply(id).contains("không thể xác nhận thao tác đã hoàn tất"));
        assertTrue(store.calls(id).isEmpty());
    }
    @Test void actionClaimAfterOnlySchemaFailureCannotBecomeSuccess()throws Exception {
        UUID id=run();
        var bad=json.createObjectNode();
        reply(new NativeToolCall("bad","uia_snapshot","{}",bad,"$.app:required"));
        loop.process(id);
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã hoàn tất.",List.of(),null,"stop"));
        loop.process(id);
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertEquals("INVALID_ARGUMENTS",store.calls(id).get(0).result().path("code").asText());
        assertTrue(visibleReply(id).contains("Chưa có kết quả Agent đã xác minh"));
        assertEquals(0,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }
    @Test void verifiedReceiptReplacesActionClaimWithEvidenceSummary()throws Exception {
        UUID id=run();
        reply(call("read","uptime"));
        loop.process(id);
        verified(current(id));
        loop.reconcile();
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã hoàn tất.",List.of(),null,"stop"));
        loop.process(id);
        if ("QUEUED".equals(store.find(id).orElseThrow().state())) {
            when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Thông tin đã sẵn sàng.",List.of(),null,"stop"));
            loop.process(id);
        }
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        assertEquals("verified",store.calls(id).getFirst().result().path("status").asText());assertFalse(visibleReply(id).isBlank());
        assertFalse(visibleReply(id).contains("Đã hoàn tất"));
    }
    @Test void verifiedMediaReadbackUsesExistingAutoPolicyAndCompletesWithoutApproval() throws Exception {
        UUID id=run();
        reply(listWindows("state"));
        loop.process(id);
        UUID request=current(id);
        assertEquals(ToolState.QUEUED,history.get(OWNER,request).status());
        assertNull(history.get(OWNER,request).approval());
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        var output=json.createObjectNode().put("count",0);
        output.putArray("windows");
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(output),null)));
        loop.reconcile();
        assertEquals("verified",store.calls(id).getFirst().result().path("status").asText());
        assertEquals("AGENT_READBACK",store.calls(id).getFirst().result().path("code").asText());
        finishText(id);
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        assertEquals(ChatStore.State.SUCCEEDED,chats.find(id).orElseThrow().status());
        assertEquals(1,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }


    private void allowTool(String code) {
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code=? ON CONFLICT(device_id,tool_id) DO UPDATE SET allowed=true").params(device,code).update();
    }
    private NativeToolCall toolCall(String id,String code,com.fasterxml.jackson.databind.node.ObjectNode args) {
        return new NativeToolCall(id,code,args.toString(),args,NativeToolSchema.validationError(code,args));
    }
    private void receiveOutput(UUID request,com.fasterxml.jackson.databind.node.ObjectNode data) {
        started(request);assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(data),null)));
    }
    private void observeInputFixture(UUID id,String app) throws Exception {
        allowTool("uia_snapshot");allowTool("window_input_action");
        reply(toolCall("observe","uia_snapshot",json.createObjectNode().put("app",app)));loop.process(id);
        var data=json.createObjectNode().put("status","OK").put("bindingId","win_0123456789abcdef").put("snapshotId","uia_0123456789abcdef")
                .put("app",app).put("title","Synthetic input fixture").put("truncated",false);
        data.putArray("candidates");var refs=data.putArray("refs");
        refs.addObject().put("r","u1").put("k","edit").put("f",true).put("n","Draft").putArray("p").add("value");
        refs.addObject().put("r","u2").put("k","button").put("n","Submit").putArray("p").add("invoke");
        receiveOutput(current(id),data);loop.reconcile();
    }
    private com.fasterxml.jackson.databind.node.ObjectNode inputArgs(String action,String text) {
        return json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef")
                .put("ref","u1").put("action",action).put("effect_class","LOCAL_UI").put("text",text);
    }
    @Test void unauthorizedAddressCannotCreateAToolRequestEvenWithAFocusedEdit() throws Exception {
        UUID id=run("Visit https://docs.example.org/ and compare two sources");
        observeInputFixture(id,"reader");
        reply(toolCall("url","window_input_action",inputArgs("type_and_submit","https://docs.example.org/page-from-result")));
        loop.process(id);
        var denied=store.calls(id).getLast();
        assertNull(denied.request());
        assertEquals(OwnerWebLaunch.ENTRY_REFUSAL,denied.result().path("path").asText());
        assertFalse(denied.result().path("effectOccurred").asBoolean(true));
        assertTrue(denied.result().path("nextStep").asText().contains("search words"));
        loop.cancel(id);
    }

    private UUID afterAddressSubmission() throws Exception {
        String url="https://docs.example.org/one";
        UUID id=run("Visit "+url);
        observeInputFixture(id,"reader");
        reply(toolCall("url","window_input_action",inputArgs("type_and_submit",url)));
        loop.process(id);
        var action=history.get(OWNER,current(id));
        assertEquals(ToolState.QUEUED,action.status());
        var sent=json.createObjectNode().put("status","SENT_UNVERIFIED").put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef").put("ref","u1").put("action","type_and_submit")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","UNVERIFIED")
                .put("typedStatus","COMPLETE").put("submitStatus","SENT");
        receiveOutput(current(id),sent);
        loop.reconcile();
        assertEquals("uia_snapshot",store.calls(id).getLast().code());
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(store.calls(id).getLast().request()==null && System.nanoTime()<until) {
            Thread.sleep(50);loop.reconcile();
        }
        return id;
    }

    @Test void followupClickAfterAddressReadbackMustPassBothFencesWithOnlyTheBoundHost() throws Exception {
        UUID id=afterAddressSubmission();
        String host=BrowserDestination.hostDigest("docs.example.org");
        var data=json.createObjectNode().put("status","OK").put("bindingId","win_1111456789abcdef")
                .put("snapshotId","uia_1111456789abcdef").put("app","reader").put("title","Public document")
                .put("pageHostHash",host).put("truncated",false);
        data.putArray("candidates");
        data.putArray("refs").addObject().put("r","u1").put("k","button").put("n","More").putArray("p").add("invoke");
        receiveOutput(current(id),data);loop.reconcile();
        assertEquals("verified",store.calls(id).getLast().result().path("status").asText());
        var click=inputArgs("click","").put("binding_id","win_1111456789abcdef").put("snapshot_id","uia_1111456789abcdef");
        reply(toolCall("more","window_input_action",click));
        loop.process(id);
        var request=current(id);
        var view=history.get(OWNER,request);
        assertEquals(ToolState.QUEUED,view.status());
        var bound=(com.fasterxml.jackson.databind.node.ObjectNode)view.arguments().deepCopy();
        String code=view.toolCode();
        assertEquals(host,bound.path("expected_host_hash").asText());
        assertFalse(store.calls(id).getLast().arguments().has("expected_host_hash"));
        assertTrue(app.getBean(InputPermitRegistry.class).matchesBoundPayload(bound.path("permit_id").asText(),bound));
        assertTrue(loop.allows(request,OWNER,device,code,bound),"the dispatcher must accept the exact server-bound payload");
        assertFalse(loop.allows(request,OWNER,device,code,bound.deepCopy().without("expected_host_hash")));
        assertFalse(loop.allows(request,OWNER,device,code,bound.deepCopy().put("expected_host_hash",BrowserDestination.hostDigest("other.org"))));
        assertFalse(loop.allows(request,OWNER,device,code,bound.deepCopy().put("ref","u2")));
        assertFalse(loop.allows(request,OWNER,device,code,bound.deepCopy().put("snapshot_id","uia_0123456789abcdef")));
        assertFalse(loop.allows(request,OWNER,device,code,bound.deepCopy().put("binding_id","win_0123456789abcdef")));
        loop.reconcile();
        assertEquals(ToolState.QUEUED,history.get(OWNER,request).status(),"reconciliation must not cancel as TARGET_CHANGED");
        assertEquals(request,current(id));
        loop.cancel(id);
        assertFalse(loop.allows(request,OWNER,device,code,bound));
    }

    @Test void ownerAddressNeedsFreshHostEvenForARealInputReceipt() throws Exception {
        UUID id=afterAddressSubmission();
        var data=json.createObjectNode().put("status","OK").put("bindingId","win_1111456789abcdef")
                .put("snapshotId","uia_1111456789abcdef").put("app","reader").put("title","Untrusted redirected page")
                .put("pageHostHash",BrowserDestination.hostDigest("other.org")).put("truncated",false);
        data.putArray("refs");data.putArray("candidates");
        receiveOutput(current(id),data);loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals(OwnerWebLaunch.REDIRECT,result.path("code").asText());
        assertFalse(result.toString().contains("Untrusted redirected page"));
        assertTrue(store.find(id).orElseThrow().terminal());
    }

    @Test void normalQueriesAndTypingADraftWithALinkStillUseTheNormalPath() throws Exception {
        for (String action : List.of("type","type_and_submit")) {
            UUID id=run();observeInputFixture(id,"reader");
            String text="type".equals(action) ? "https://docs.example.org/keep-this-in-the-draft" : "find references to https://example.org";
            reply(toolCall("text","window_input_action",inputArgs(action,text)));
            loop.process(id);
            assertEquals(ToolState.QUEUED,history.get(OWNER,current(id)).status());
            loop.cancel(id);
        }
    }

    @Test void routineInputQueuesButEnterRequiresApprovalAndShellNeverDispatches() throws Exception {
        UUID id=run();observeInputFixture(id,"draft-editor");
        reply(toolCall("draft","window_input_action",inputArgs("type","N1081 draft")));loop.process(id);
        var view=history.get(OWNER,current(id));assertEquals(ToolState.QUEUED,view.status());assertNull(view.approval());
        assertEquals("ROUTINE",view.arguments().path("input_policy").asText());
        assertTrue(app.getBean(InputPermitRegistry.class).routineFor(OWNER,device,view.arguments()));
        loop.cancel(id);
        id=run();observeInputFixture(id,"draft-editor");
        reply(toolCall("submit","window_input_action",inputArgs("hotkey","enter").put("consequence","SENSITIVE_TRANSFER")));loop.process(id);
        view=history.get(OWNER,current(id));assertEquals(ToolState.PENDING_APPROVAL,view.status());assertNotNull(view.approval());
        assertEquals("REVIEW",view.arguments().path("input_policy").asText());
        approve(view.id(),false);loop.reconcile();assertEquals(ToolState.DENIED,history.get(OWNER,view.id()).status());
        id=run();observeInputFixture(id,"cmd");
        reply(toolCall("shell","window_input_action",inputArgs("type","synthetic")));loop.process(id);
        var call=store.calls(id).getLast();assertNotNull(call.request());assertEquals(ToolState.QUEUED,history.get(OWNER,call.request()).status());loop.cancel(id);
    }
    @Test void boundYoutubeMediaAutoQueuesAndWrongDocumentReceiptNeverVerifies() throws Exception {
        UUID id=run();
        observeInputFixture(id,"draft-editor");
        var args=json.createObjectNode()
                .put("action","show")
                .put("binding_id","win_0123456789abcdef")
                .put("snapshot_id","uia_0123456789abcdef")
                .put("ref","u1")
                .put("style","box")
                .put("color","cyan")
                .put("label","Check")
                .put("step",1)
                .put("duration_seconds",8);
        reply(toolCall("annotate","screen_annotate",args));
        loop.process(id);
        var request=current(id);
        assertNull(history.get(OWNER,request).approval());
        assertEquals(ToolState.QUEUED,history.get(OWNER,request).status());
        var bad=json.createObjectNode()
                .put("status","SHOWN")
                .put("action","show")
                .put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_fedcba9876543210")
                .put("ref","u1")
                .put("style","box")
                .put("color","cyan")
                .put("step",1)
                .put("durationSeconds",8)
                .put("visible",true);
        receiveOutput(request,bad);
        loop.reconcile();
        assertEquals("OVERLAY_TARGET_MISMATCH",history.get(OWNER,request).errorCode());
        assertEquals("EXECUTION_FAILED",store.calls(id).getLast().result().path("code").asText());
        assertNotEquals("COMPLETED",store.find(id).orElseThrow().state());
    }

    @Test void aModelThatDoesNotAnswerIsAskedAgainTwiceAndNothingIsSentToTheDesktop()throws Exception {
        var silent=new AiProvider.Failure("PROVIDER_TIMEOUT");
        var answer=new NativeReply("Thông tin đã sẵn sàng.",List.of(),new AiProvider.Usage(10,5),"stop");
        doThrow(silent).doReturn(answer).doThrow(silent,silent,silent)
                .doAnswer(i->{
                    List<NativeMessage> messages=i.getArgument(0);
                    assertTrue(messages.getLast().reportOnly());
                    return new NativeReply("Chưa có dữ liệu.",List.of(),new AiProvider.Usage(10,5),"stop");
                }).doThrow(new AiProvider.Failure("PROVIDER_AUTH")).when(provider).requestNative(anyList(),anySet());
        var restored=new LoopCoordinator(new LoopStore(jdbc,json),chats,consents,requests,history,provider,usage,settings,json,tm,true);
        UUID id=run();loop.process(id);assertEquals("QUEUED",store.find(id).orElseThrow().state());
        moveToDue(restored,id);restored.process(id);assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        UUID dead=run();loop.process(dead);
        for(int count=1;count<=2;count++) {
            var row=store.find(dead).orElseThrow();
            assertEquals("QUEUED",row.state());
            assertEquals(count,NativeRecovery.latest(row).total());
            assertEquals(count,NativeRecovery.latest(row).streak());
            moveToDue(restored,dead);
            restored.process(dead);
        }
        assertTrue(NativeRecovery.report(store.find(dead).orElseThrow()));
        restored.process(dead);
        assertEquals("FAILED",store.find(dead).orElseThrow().state());
        assertEquals("NATIVE_LOOP_BLOCKED",jdbc.sql("SELECT error_code FROM ai_requests WHERE id=?").param(dead).query(String.class).single());
        assertTrue(store.calls(dead).isEmpty());
        UUID refused=run();loop.process(refused);assertEquals("FAILED",store.find(refused).orElseThrow().state());
        assertEquals("PROVIDER_AUTH",jdbc.sql("SELECT error_code FROM ai_requests WHERE id=?").param(refused).query(String.class).single());
        verify(provider,times(7)).requestNative(anyList(),anySet());
    }
    private void moveToDue(LoopCoordinator instance,UUID id) {
        var retry=NativeRecovery.latest(store.find(id).orElseThrow());
        ReflectionTestUtils.setField(instance,"recoveryClock",java.time.Clock.fixed(
                java.time.Instant.ofEpochMilli(retry.due()),java.time.ZoneOffset.UTC));
    }
    @Test void aFullMinuteDelaysARunningTaskAndStopStillWorks()throws Exception {
        UUID id=run();reply(call("first","uptime"));loop.process(id);verified(current(id));loop.reconcile();
        jdbc.sql("INSERT INTO ai_usage(id,owner_id,model,reserved_tokens) SELECT gen_random_uuid(),?,'deepseek-flash',1 FROM generate_series(1,60)").param(OWNER).update();
        try{loop.process(id);}finally{jdbc.sql("DELETE FROM ai_usage WHERE owner_id=? AND request_id IS NULL AND reserved_tokens=1").param(OWNER).update();}
        assertEquals("QUEUED",store.find(id).orElseThrow().state());verify(provider,times(1)).requestNative(anyList(),anySet());
        loop.cancel(id);assertEquals("CANCELLED",store.find(id).orElseThrow().state());
    }
    @Test void mediaReceiptReportsSentUnverifiedAndStopsFurtherCalls()throws Exception {
        UUID id=run();
        observeInputFixture(id,"draft-editor");
        reply(toolCall("sent","window_input_action",inputArgs("type","N1081 draft")));
        loop.process(id);
        UUID request=current(id);
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        var sent=json.createObjectNode()
                .put("status","SENT_UNVERIFIED")
                .put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef")
                .put("ref","u1")
                .put("action","type")
                .put("effectClass","LOCAL_UI")
                .put("effectOccurred","unknown")
                .put("verification","UNVERIFIED");
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,new ToolProtocol.Output(sent),null)));
        loop.reconcile();
        // The only new request is the server's own look at the window.
        long end=System.nanoTime()+5_000_000_000L;
        while(store.calls(id).getLast().request()==null&&System.nanoTime()<end){Thread.sleep(50);loop.reconcile();}
        assertEquals("uia_snapshot",store.calls(id).getLast().code());
        assertEquals("SENT_UNVERIFIED",store.calls(id).get(1).result().path("code").asText());
        var after=json.createObjectNode().put("status","OK").put("bindingId","win_00000000000000aa").put("snapshotId","uia_00000000000000aa")
                .put("app","draft-editor").put("title","Synthetic input fixture").put("truncated",false);
        after.putArray("candidates");after.putArray("refs").addObject().put("r","u1").put("k","edit").put("n","Draft").putArray("p").add("value");
        receiveOutput(current(id),after);loop.reconcile();
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertEquals(3,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
        loop.reconcile();
        loop.process(id); // Same consumed action is rejected, not dispatched a second time.
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertEquals("unknown",store.calls(id).get(1).result().path("status").asText());
        assertEquals("SENT_UNVERIFIED",store.calls(id).get(1).result().path("code").asText());
        assertEquals("NATIVE_CALL_ID",NativeRecovery.latest(store.find(id).orElseThrow()).code());
        assertEquals(1,store.calls(id).stream().filter(c->"window_input_action".equals(c.code()) && c.request()!=null).count());
        assertEquals(3,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
        verify(provider,times(3)).requestNative(anyList(),anySet());
    }
    @Test void twelveCallBudgetIncludesInvalidBatchAndBlocksRepairDispatch()throws Exception {
        UUID id=run();
        var bad=json.createObjectNode();
        reply(new NativeToolCall("bad","uia_snapshot","{}",bad,"$.app:required"),
            call("a","app-a"),call("b","app-b"),call("c","app-c"),
            call("d","app-d"),call("e","app-e"),call("f","app-f"),call("g","app-g"));
        loop.process(id);
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertEquals(8,store.find(id).orElseThrow().calls());
        assertEquals(8,store.calls(id).size());
        jdbc.sql("UPDATE loop_runs SET tool_calls=? WHERE request_id=?").params(LoopStore.MAX_TOOL_CALLS,id).update();
        reply(call("repair","uptime"));
        loop.process(id);
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        assertTrue(visibleReply(id).contains("NATIVE_CALL_LIMIT"));
        assertEquals(8,store.calls(id).size());
        assertTrue(store.calls(id).stream().allMatch(c->c.request()==null));
        assertEquals(0,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }
    @Test void duplicateFingerprintInContinuationNeverCreatesAnotherRequest()throws Exception {
        UUID id=run();
        reply(call("first","uptime"));
        loop.process(id);
        verified(current(id));
        loop.reconcile();
        reply(call("duplicate","uptime"));
        loop.process(id);
        // Warn once, then refuse just that method before Agent dispatch.
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        assertEquals(1,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
        reply(call("duplicateAgain","uptime"));
        loop.process(id);
        assertOnePathBlocked(id);
        reply(call("newTarget","other reader"));
        loop.process(id);
        assertEquals(4,store.calls(id).size());
        assertNotNull(store.calls(id).getLast().request());
        assertEquals("other reader",store.calls(id).getLast().arguments().path("app").asText());
        assertEquals(2,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
        loop.cancel(id);
    }
    private void assertOnePathBlocked(UUID id) {
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        var calls=store.calls(id);
        assertEquals(3,calls.size());
        assertEquals(LoopCoordinator.UNCHANGED_OBSERVATION_PATH,calls.get(1).result().path("path").asText());
        assertTrue(NativeNavigationCycle.blocked(calls.getLast()));
        assertNull(calls.getLast().request());
        assertEquals(1,calls.getLast().result().path("blockedAttempts").asInt());
        assertFalse(calls.getLast().result().path("effectOccurred").asBoolean(true));
        assertFalse(NativeNavigationCycle.readOnly(calls));
        assertEquals(1,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }
    @Test void ninthRequestCanFinishAValidatedMultiActionTurn()throws Exception {
        UUID id=run();
        jdbc.sql("UPDATE loop_runs SET model_requests=8 WHERE request_id=?").param(id).update();
        loop.process(id);
        assertEquals("COMPLETED",store.find(id).orElseThrow().state());
        assertEquals(9,store.find(id).orElseThrow().requests());
        verify(provider).requestNative(anyList(),anySet());
    }
    @Test void requestBudgetCountsRepairAndNeverAddsFinalRequest()throws Exception {
        UUID id=run();
        jdbc.sql("UPDATE loop_runs SET model_requests=? WHERE request_id=?").params(LoopStore.MAX_MODEL_REQUESTS,id).update();
        loop.process(id);
        assertEquals("FAILED",store.find(id).orElseThrow().state());
        verify(provider,never()).requestNative(anyList(),anySet());
    }
    @Test void deadlineDuringApprovalFinalizesEveryCallAndBlocksAllow()throws Exception {
        jdbc.sql("UPDATE tools SET risk_level='HIGH' WHERE code='uia_snapshot'").update();
        UUID id=run();
        reply(call("h","uptime"),call("later","configuration"));
        loop.process(id);
        UUID request=current(id);
        jdbc.sql("UPDATE loop_runs SET deadline=clock_timestamp()-interval '1 second' WHERE request_id=?").param(id).update();
        loop.reconcile();
        assertEquals("EXPIRED",store.find(id).orElseThrow().state());
        assertThrows(RuntimeException.class,()->approve(request,true));
        assertTrue(store.calls(id).stream().allMatch(c->c.result()!=null));
    }
    @Test void lateProviderReplyAfterCancelCannotDispatch()throws Exception {
        UUID id=run();
        when(provider.requestNative(anyList(),anySet())).thenAnswer(c-> {
            tx.executeWithoutResult(s->loop.cancel(id));return new NativeReply(null,List.of(call("late","uptime")),null,"tool_calls");
        });
        loop.process(id);
        assertEquals("CANCELLED",store.find(id).orElseThrow().state());
        assertTrue(store.calls(id).isEmpty());
    }
    @Test void v44MigrationKeepsBrowserToolsAndBoundedRequestHeadroom() {
        var tools = jdbc.sql("SELECT code FROM tools WHERE code IN ('browser_snapshot','browser_click','browser_type','browser_scroll') ORDER BY code")
                .query(String.class).list();
        assertEquals(List.of("browser_click","browser_scroll","browser_snapshot","browser_type"), tools);

        var constraints = jdbc.sql("""
                SELECT c.conname
                FROM pg_constraint c
                JOIN pg_namespace n ON n.oid = c.connamespace
                WHERE n.nspname = current_schema()
                  AND c.conrelid = to_regclass(format('%I.loop_runs', current_schema()))
                  AND c.contype = 'c'
                  AND c.conname IN ('loop_runs_model_requests_check','loop_runs_tool_calls_check')
                ORDER BY c.conname
                """).query(String.class).list();
        assertEquals(List.of("loop_runs_model_requests_check","loop_runs_tool_calls_check"), constraints);

        UUID id = run();
        for (int req : List.of(6, 8, 9, 12, 20)) {
            assertEquals(1, jdbc.sql("UPDATE loop_runs SET model_requests=? WHERE request_id=?").params(req, id).update());
        }
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.sql("UPDATE loop_runs SET model_requests=129 WHERE request_id=?").param(id).update());

        for (int calls : List.of(9, 10, 11, 12, 18)) {
            assertEquals(1, jdbc.sql("UPDATE loop_runs SET tool_calls=? WHERE request_id=?").params(calls, id).update());
        }
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.sql("UPDATE loop_runs SET tool_calls=513 WHERE request_id=?").param(id).update());
    }
    @Test void v35AndV36MigrationsRegisterWebSearchAndHandoffConstraints() {
        var ws = jdbc.sql("SELECT risk_level, enabled, default_always_ask FROM tools WHERE code = 'web_search'")
                .query((r, n) -> r.getString("risk_level") + ":" + r.getBoolean("enabled") + ":" + r.getBoolean("default_always_ask"))
                .single();
        assertEquals("LOW:true:true", ws);

        UUID id = run();
        var r1 = store.find(id).orElseThrow();
        var waiting = store.transition(r1, "WAITING_USER", "PRIVATE", 2);
        assertEquals("WAITING_USER", waiting.state());
        assertEquals("PRIVATE", waiting.handoffReason());
        assertEquals(2, waiting.clarificationCount());
        assertTrue(store.findWaitingUserInConversation(OWNER, conversation).isPresent());
        assertFalse(chats.busy(conversation));

        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.sql("UPDATE loop_runs SET clarification_count=3 WHERE request_id=?").param(id).update());

        var guided = store.transition(waiting, "GUIDED_HELP", "GUIDED_HELP", 0);
        assertEquals("GUIDED_HELP", guided.state());
        chats.decision(id, "GUIDED_HELP");
        chats.decision(id, "HANDOFF");
        chats.state(chats.find(id).orElseThrow(), ChatStore.State.SUCCEEDED, null, null);

        UUID id2 = run();
        assertEquals(1, jdbc.sql("UPDATE loop_runs SET resumed_from_id=? WHERE request_id=?").params(id, id2).update());
        assertEquals(id, store.find(id2).orElseThrow().resumedFromId());

        var uiaSnap = jdbc.sql("SELECT risk_level, enabled, default_always_ask FROM tools WHERE code = 'uia_snapshot'")
                .query((r, n) -> r.getString("risk_level") + ":" + r.getBoolean("enabled") + ":" + r.getBoolean("default_always_ask"))
                .single();
        assertEquals("LOW:true:true", uiaSnap);
        var uiaInv = jdbc.sql("SELECT risk_level, enabled, default_always_ask FROM tools WHERE code = 'uia_invoke'")
                .query((r, n) -> r.getString("risk_level") + ":" + r.getBoolean("enabled") + ":" + r.getBoolean("default_always_ask"))
                .single();
        assertEquals("MEDIUM:true:true", uiaInv);
        var visionRead = jdbc.sql("SELECT risk_level, enabled, default_always_ask FROM tools WHERE code = 'window_vision_read'")
                .query((r, n) -> r.getString("risk_level") + ":" + r.getBoolean("enabled") + ":" + r.getBoolean("default_always_ask"))
                .single();
        assertEquals("HIGH:true:true", visionRead);
    }

    @Test void v38HistoryEpochCompactionMemoryAndCacheTelemetryPersistCleanly() throws Exception {
        // 1. Verify epoch table round-trip
        var anchor = java.time.OffsetDateTime.now().minusMinutes(5).withNano(0);
        store.saveEpoch(OWNER, conversation, new NativeConversationContext.EpochState(2, anchor, "- Hỏi: A | Trả lời: B"));
        var loaded = store.loadEpoch(OWNER, conversation);
        assertEquals(2, loaded.epoch());
        assertEquals("- Hỏi: A | Trả lời: B", loaded.summaryText());

        // Reset epoch to 1 for multi-turn test
        jdbc.sql("DELETE FROM loop_conversation_epochs WHERE conversation_id=?").param(conversation).update();

        // 2. First turn completes with cache telemetry (hit=512, miss=128)
        UUID t1 = run();
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Trả lời lượt 1.", List.of(), new AiProvider.Usage(640, 20, 512, 128), "stop"));
        loop.process(t1);
        var cacheRow = jdbc.sql("SELECT cache_hit_tokens, cache_miss_tokens FROM ai_usage WHERE request_id=? ORDER BY created_at DESC LIMIT 1")
                .param(t1)
                .query((r, n) -> r.getObject("cache_hit_tokens", Integer.class) + ":" + r.getObject("cache_miss_tokens", Integer.class))
                .single();
        assertEquals("512:128", cacheRow);

        // 3. Second turn in same conversation loads Turn 1 history + records NULL (unavailable, not 0) when provider omits cache fields
        UUID t2 = run();
        var t2Messages = store.messages(t2);
        assertEquals(3, t2Messages.size(), "Expected [prior_user, prior_assistant, newest_user]");
        assertEquals("Trả lời lượt 1.", t2Messages.get(1).content());
        assertEquals(1, store.find(t2).orElseThrow().historyEpoch());

        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Trả lời lượt 2.", List.of(), new AiProvider.Usage(700, 25, null, null), "stop"));
        loop.process(t2);
        var nullCacheRow = jdbc.sql("SELECT cache_hit_tokens IS NULL AS hit_null, cache_miss_tokens IS NULL AS miss_null FROM ai_usage WHERE request_id=? ORDER BY created_at DESC LIMIT 1")
                .param(t2)
                .query((r, n) -> r.getBoolean("hit_null") + ":" + r.getBoolean("miss_null"))
                .single();
        assertEquals("true:true", nullCacheRow);
    }

    @Test void multiTurnHistoryNeverDuplicatesAndRetainsVerifiedToolFallback() throws Exception {
        // Turn 1: normal chat
        UUID t1 = run();
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Chào bạn, mình sẵn sàng hỗ trợ.", List.of(), new AiProvider.Usage(20, 8), "stop"));
        loop.process(t1);
        assertEquals("COMPLETED", store.find(t1).orElseThrow().state());

        // Turn 2: verified system_info(uptime) whose final model reply triggers claimsDeviceAction fallback
        UUID t2 = run();
        reply(call("uptime_call_1", "uptime"));
        loop.process(t2);
        verified(current(t2));
        loop.reconcile();
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Máy Windows của bạn đã chạy được 2 phút.", List.of(), new AiProvider.Usage(30, 10), "stop"));
        loop.process(t2);
        if ("QUEUED".equals(store.find(t2).orElseThrow().state())) {
            when(provider.requestNative(anyList(), anySet())).thenReturn(
                    new NativeReply("Thông tin đã sẵn sàng.", List.of(), new AiProvider.Usage(10, 5), "stop"));
            loop.process(t2);
        }

        var run2 = store.find(t2).orElseThrow();
        assertEquals("COMPLETED", run2.state());
        assertNull(run2.handoffReason());
        assertEquals("verified",store.calls(t2).getFirst().result().path("status").asText());assertFalse(visibleReply(t2).isBlank());
        assertEquals("assistant", store.messages(t2).getLast().role());

        // Turn 3: verify Turn 2 tool exchange retained & zero duplication
        UUID t3 = run();
        var t3Msgs = store.messages(t3);
        assertTrue(store.messages(t2).stream().anyMatch(m -> "uptime_call_1".equals(m.toolCallId()) && "tool".equals(m.role())));
        assertEquals("assistant", t3Msgs.get(t3Msgs.size() - 2).role());
        when(provider.requestNative(anyList(), anySet())).thenReturn(
                new NativeReply("Mình vừa kiểm tra thông tin cửa sổ.", List.of(), new AiProvider.Usage(40, 12), "stop"));
        loop.process(t3);

        // Turn 4: ZERO exponential duplication across turns
        UUID t4 = run();
        var t4Msgs = store.messages(t4);
        assertEquals(1, t4Msgs.stream().filter(m -> "Chào bạn, mình sẵn sàng hỗ trợ.".equals(m.content())).count());
        assertTrue(t4Msgs.stream().filter(m -> "uptime_call_1".equals(m.toolCallId())).count() <= 1);
    }
    @Test void managedPublicReadResultContinuesNativeLoopWithoutFalseUnverified() throws Exception {
        UUID id=run();
        reply(listWindows("open"));
        loop.process(id);
        receiveOutput(current(id),json.createObjectNode().put("count",0).set("windows",json.createArrayNode()));
        loop.reconcile();
        reply(call("read","fixture"));
        loop.process(id);
        assertEquals(ToolState.QUEUED,history.get(OWNER,current(id)).status());
        receiveOutput(current(id), (com.fasterxml.jackson.databind.node.ObjectNode) output("fixture"));
        loop.reconcile();
        var call=store.calls(id).getLast();
        assertEquals("verified",call.result().path("status").asText());
        assertEquals("AGENT_READBACK",call.result().path("code").asText());
    }

    @Test void steeringSupersedesActiveRunPreservesReceiptsAndCancelProjectsStoppedLatency() throws Exception {
        allowTool("list_open_windows");
        UUID first = run();
        long epochBefore = store.find(first).orElseThrow().epoch();
        long t0 = System.nanoTime();
        loop.steerActiveRun(first, OWNER);
        double cancelMs = (System.nanoTime() - t0) / 1_000_000.0;
        System.out.printf("NEXA_METRIC backend_cancel_ack_ms=%.3f%n", cancelMs);

        var afterFirst = store.find(first).orElseThrow();
        assertEquals("CANCELLED", afterFirst.state());
        assertTrue(afterFirst.epoch() > epochBefore);
        var proj = loop.projection(OWNER, conversation);
        assertEquals("projection-v2", proj.schemaVersion());
        assertEquals("STOPPED", proj.state());
        assertFalse(proj.canStop());
    }


    @Test void rejectedFinalBriefHasOneBilledCorrectionAndNoNewToolRequests() throws Exception {
        UUID id = run();
        String bad = "Một. Hai. Ba.";
        String details = "Kết quả đối chiếu từ hai bản ghi.";
        String fixed = "Một, hai và ba.";
        String wire = json.createObjectNode().put("schemaVersion", "reply-v1").put("brief", fixed)
                .put("details", "").toString();
        var first = AiProvider.Failure.sentenceLimit(new ReplyPresentation.Draft(bad, details), new AiProvider.Usage(53,8));
        when(provider.requestNative(anyList(),anySet())).thenThrow(first).thenAnswer(call -> {
            assertTrue(call.getArgument(1,Set.class).isEmpty());
            List<NativeMessage> body = call.getArgument(0);
            assertEquals(1,body.size());
            assertTrue(body.getFirst().content().contains(bad));
            assertFalse(body.getFirst().content().contains(details));
            return NativeReply.presented(wire,List.of(),new AiProvider.Usage(33,6),"stop",json);
        });
        loop.process(id);
        var pending=store.find(id).orElseThrow();
        assertEquals("QUEUED",pending.state());
        assertTrue(pending.repairs().contains("BRIEF_SENTENCE_REWRITE"));
        assertFalse(store.write(store.messages(id)).contains(bad));
        loop.process(id);
        loop.process(id);
        var done=store.find(id).orElseThrow();
        assertEquals("COMPLETED",done.state());
        assertEquals(2,done.requests());
        assertTrue(store.calls(id).isEmpty());
        assertEquals(List.of(53,33),jdbc.sql("SELECT input_tokens FROM ai_usage WHERE request_id=? ORDER BY created_at")
                .param(id).query(Integer.class).list());
        assertEquals(14,jdbc.sql("SELECT sum(output_tokens) FROM ai_usage WHERE request_id=?").param(id).query(Integer.class).single());
        var row=chats.find(id).orElseThrow();
        assertEquals(ChatStore.State.SUCCEEDED,row.status());
        assertEquals(fixed,chats.view(row).briefReply());
        assertEquals(fixed+"\n\n"+details,row.reply());
        assertEquals(wire,store.messages(id).getLast().content());
        assertFalse(store.write(store.messages(id)).contains(bad));
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void structuredBriefPersistsWithoutLosingDetailsAndIsBoundToOwnerAndReplyHash() throws Exception {
        UUID id=run();
        String brief="Chưa quan sát màn hình. Bạn muốn chỉnh trong ứng dụng nào?";
        String details="Hướng dẫn tổng quát: Chưa có ảnh hay thao tác nào được xác minh. "+"Chi tiết synthetic. ".repeat(20);
        String raw=json.createObjectNode().put("schemaVersion","reply-v1").put("brief",brief).put("details",details).toString();
        when(provider.requestNative(anyList(),anySet())).thenReturn(NativeReply.presented(raw,List.of(),new AiProvider.Usage(10,5),"stop",json));
        loop.process(id);
        var row=chats.find(id).orElseThrow();
        assertEquals(ChatStore.State.SUCCEEDED,row.status());
        assertTrue(row.reply().contains(details.strip()));
        assertEquals(brief,chats.view(row).briefReply());
        var presentations=app.getBean(ReplyPresentationStore.class);
        assertNull(presentations.brief(UUID.randomUUID(),id,row.reply()));
        assertNull(presentations.brief(OWNER,id,row.reply()+" different"));
        assertEquals(raw,store.messages(id).getLast().content(),"Provider raw response stays append-only in history");
    }

    @Test void steeringRevokesCompletedLocalObservationLeaseWithoutRewritingVerifiedReceipt() throws Exception {
        UUID id=run();
        var args=json.createObjectNode().put("app","Synthetic fixture").put("question","Read synthetic controls").put("observe_ms",5000);
        when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
            new NativeToolCall("leased_read","window_vision_read",args.toString(),args,null)),new AiProvider.Usage(10,5),"tool_calls"));
        loop.process(id);
        assertTrue(store.calls(id).stream().anyMatch(c->!c.state().equals("FINAL")&&c.request()!=null), ()->"run="+store.find(id)+" calls="+store.calls(id));
        UUID req=current(id);
        assertEquals(ToolState.QUEUED,history.get(OWNER,req).status());
        assertNull(history.get(OWNER,req).approval());
        // Synthetic already-completed Agent receipt in this isolated schema; no native or provider operation.
        started(req);
        jdbc.sql("UPDATE tool_executions SET finished_at=clock_timestamp() WHERE request_id=?").param(req).update();
        jdbc.sql("UPDATE tool_requests SET status='SUCCEEDED' WHERE id=?").param(req).update();
        var call=store.calls(id).getFirst();
        tx.executeWithoutResult(v->store.finish(id,call,json.createObjectNode().put("status","verified").put("code","AGENT_READBACK").put("effectOccurred",false)));
        loop.steerActiveRun(id,OWNER);
        verify(agents).sendTool(eq(device),eq(connection),argThat(frame->frame instanceof ToolProtocol.Cancel c && c.requestId().equals(req)));
        assertEquals(ToolState.SUCCEEDED,history.get(OWNER,req).status());
        assertEquals("verified",store.calls(id).getFirst().result().path("status").asText());
    }

    private com.fasterxml.jackson.databind.node.ObjectNode webPage(String host, String key) {
        var page = json.createObjectNode().put("status","OK").put("app","reader").put("title","Public document")
                .put("bindingId","win_"+key).put("snapshotId","uia_"+key)
                .put("pageHostHash",BrowserDestination.hostDigest(host)).put("truncated",false);
        page.putArray("candidates");
        page.putArray("refs").addObject().put("r","u1").put("k","link").put("n","Read the next document").putArray("p").add("invoke");
        return page;
    }
    private String savedLinkMode;
    @AfterEach void restoreLinkMode() {
        if (savedLinkMode != null) app.getBean(ExecutionModeRegistry.class).set(OWNER,savedLinkMode);
    }
    private UUID requestLinkClick(String owner, String kind) throws Exception {
        return requestLinkClick(owner,kind,"DRIVE");
    }
    private UUID requestLinkClick(String owner, String kind, String mode) throws Exception {
        return requestLinkClick(owner,kind,mode,false);
    }
    private UUID requestLinkClick(String owner, String kind, String mode, boolean checkedHost) throws Exception {
        var modes = app.getBean(ExecutionModeRegistry.class);
        savedLinkMode = modes.get(OWNER);
        if (mode != null) modes.set(OWNER,mode);
        UUID id=run(owner);
        allowTool("uia_snapshot");allowTool("window_input_action");
        reply(toolCall("observe","uia_snapshot",json.createObjectNode().put("app","reader")));loop.process(id);
        var doc=webPage("www.python.org","0123456789abcdef");
        if(checkedHost) doc.put("webSafety","HTTPS").put("pageHost","www.python.org");
        receiveOutput(current(id),doc);loop.reconcile();
        reply(toolCall("visit","window_input_action",inputArgs("click","").put("link_kind",kind)));
        loop.process(id);
        return id;
    }
    private com.fasterxml.jackson.databind.node.ObjectNode documentClick() {
        var receipt=json.createObjectNode().put("status","SENT_UNVERIFIED").put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef").put("ref","u1").put("action","click")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","UNVERIFIED");
        receipt.putObject("linkTransition").put("from","www.python.org").put("to","docs.python.org").put("actual","docs.python.org");
        return receipt;
    }
    private void waitForLinkReadback(UUID id) throws Exception {
        assertEquals("uia_snapshot",store.calls(id).getLast().code(),()->String.valueOf(store.calls(id).getLast().result()));
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(store.calls(id).getLast().request()==null && System.nanoTime()<until) {
            Thread.sleep(50);loop.reconcile();
        }
        assertNotNull(store.calls(id).getLast().request());
    }
    @Test void backgroundCannotAssertADriveOnlyHostTransition() throws Exception {
        UUID id=requestLinkClick("Read a public article","PUBLIC_READING",null);
        assertEquals("BACKGROUND",history.get(OWNER,current(id)).arguments().path("execution_mode").asText());
        receiveOutput(current(id),documentClick());loop.reconcile();
        assertEquals(OwnerWebLaunch.UNREADABLE, store.calls(id).getLast().result().path("code").asText());
        assertTrue(store.find(id).orElseThrow().terminal());
        assertEquals(2,store.calls(id).size());
    }
    private UUID unreadableAfterPublicClick() throws Exception {
        UUID id=requestLinkClick("Read the next public document","PUBLIC_READING");
        receiveOutput(current(id),documentClick());
        loop.reconcile();
        waitForLinkReadback(id);
        UUID first=current(id);
        receiveOutput(first,(com.fasterxml.jackson.databind.node.ObjectNode)output("reader"));
        loop.reconcile();
        assertEquals(OwnerWebLaunch.UNREADABLE,store.calls(id).getLast().result().path("code").asText());
        assertTrue(store.addressReadAgeMillis(id,first).isPresent());
        assertTrue(store.addressReadAgeMillis(UUID.randomUUID(),first).isEmpty());
        assertTrue(store.addressReadAgeMillis(id,store.calls(id).getFirst().request()).isEmpty());
        return id;
    }
    @Test void addressRetryUsesThePreviousReceiptAcrossRestart() throws Exception {
        UUID id=unreadableAfterPublicClick();
        var restarted=new LoopCoordinator(new LoopStore(jdbc,json),chats,consents,requests,history,provider,usage,settings,json,tm,true);
        for (long minimum:List.of(2_000L,4_000L,8_000L)) {
            UUID prior=store.calls(id).getLast().request();
            reply(call("recheck"+minimum,"reader"));
            loop.process(id);
            assertEquals("EXECUTING",store.find(id).orElseThrow().state());
            restarted.recover();
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(minimum+4_000);
            while(store.calls(id).getLast().request()==null && System.nanoTime()<until) {
                restarted.reconcile();
                Thread.sleep(80);
            }
            UUID next=current(id);
            long interval=jdbc.sql("""
                    SELECT floor(extract(epoch FROM (t.created_at-e.finished_at))*1000)::bigint
                    FROM tool_requests t CROSS JOIN tool_executions e WHERE t.id=? AND e.request_id=?
                    """).params(next,prior).query(Long.class).single();
            assertTrue(interval>=minimum,"reread created after "+interval+" ms");
            System.out.printf("NEXA_METRIC address_reread_ms=%d minimum_ms=%d%n",interval,minimum);
            var data=minimum==8_000 ? webPage("docs.python.org","abcd4567890abcde")
                    : (com.fasterxml.jackson.databind.node.ObjectNode)output("reader");
            receiveOutput(next,data);
            loop.reconcile();
        }
        var calls=store.calls(id);
        assertEquals("verified",calls.getLast().result().path("status").asText());
        assertFalse(WebReadback.addressWait(calls).pending());
        assertEquals(3,WebReadback.addressWait(calls).failures());
        assertEquals(1,calls.stream().filter(c->"window_input_action".equals(c.code())).count());
        verify(provider,times(5)).requestNative(anyList(),anySet());
        loop.cancel(id);
    }
    @Test void addressRetryYieldsToSteeringBeforeDispatch() throws Exception {
        UUID id=unreadableAfterPublicClick();
        reply(call("recheck","reader"));
        loop.process(id);
        assertNull(store.calls(id).getLast().request());
        loop.steerActiveRun(id,OWNER);
        loop.reconcile();
        assertEquals("CANCELLED",store.find(id).orElseThrow().state());
        assertNull(store.calls(id).getLast().request());
        verify(provider,times(3)).requestNative(anyList(),anySet());
    }
    @Test void acceptedClickRequiresNewReadAndChangesTheHostForTheNextPermitOnly() throws Exception {
        UUID id=requestLinkClick("Read the next public release note","PUBLIC_READING");
        var request = current(id);
        var bound = (com.fasterxml.jackson.databind.node.ObjectNode)history.get(OWNER,request).arguments();
        assertEquals(BrowserDestination.hostDigest("python.org"),bound.path("expected_host_hash").asText());
        assertEquals("DRIVE",bound.path("execution_mode").asText());
        assertEquals("PUBLIC_READING",bound.path("link_policy").asText());
        assertFalse(store.calls(id).getLast().arguments().has("link_policy"));
        assertTrue(loop.allows(request,OWNER,device,"window_input_action",bound));
        assertFalse(loop.allows(request,OWNER,device,"window_input_action",bound.deepCopy().put("link_policy","HOST_ONLY")));
        assertFalse(loop.allows(request,OWNER,device,"window_input_action",bound.deepCopy().without("link_policy")));
        assertTrue(app.getBean(InputPermitRegistry.class).matchesBoundPayload(bound.path("permit_id").asText(),bound));
        receiveOutput(request,documentClick());loop.reconcile();
        waitForLinkReadback(id);
        assertFalse(loop.allows(request,OWNER,device,"window_input_action",bound));
        String newer = "abcd4567890abcde";
        receiveOutput(current(id),webPage("docs.python.org",newer));loop.reconcile();
        assertEquals("verified",store.calls(id).getLast().result().path("status").asText());
        assertFalse(store.calls(id).stream().anyMatch(c->c.result()!=null && c.result().toString().contains("docs.python.org")));
        reply(toolCall("continue","window_input_action",inputArgs("scroll","down")
                .put("binding_id","win_"+newer).put("snapshot_id","uia_"+newer)));
        loop.process(id);
        var later=history.get(OWNER,current(id)).arguments();
        assertEquals(BrowserDestination.hostDigest("docs.python.org"),later.path("expected_host_hash").asText());
        assertFalse(later.has("link_policy"));
        assertNotEquals(bound.path("permit_id"),later.path("permit_id"));
        loop.cancel(id);
    }

    private UUID sameHostHyperlinkWithCheckedRedirect() throws Exception {
        var id=requestLinkClick("Read the next public reference","PUBLIC_READING","DRIVE",true);
        var request=current(id);
        var args=history.get(OWNER,request).arguments();
        assertTrue(loop.allows(request,OWNER,device,"window_input_action",args));
        var receipt=documentClick();
        ((com.fasterxml.jackson.databind.node.ObjectNode)receipt.path("linkTransition"))
                .put("to","www.python.org").put("actual","reference.net").put("checked","HTTPS");
        receiveOutput(request,receipt);
        loop.reconcile();
        waitForLinkReadback(id);
        assertFalse(loop.allows(request,OWNER,device,"window_input_action",args));
        assertEquals(1L,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())).count());
        return id;
    }

    @Test void originalHostLinkCanSettleAtADifferentCheckedPublicDocument() throws Exception {
        var id=sameHostHyperlinkWithCheckedRedirect();
        var arrival=webPage("reference.net","abcd4567890abcde")
                .put("webSafety","HTTPS").put("pageHost","reference.net");
        arrival.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        receiveOutput(current(id),arrival);
        loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals("verified",result.path("status").asText(),result.path("code")::asText);
        assertEquals(BrowserDestination.hostDigest("reference.net"),result.path("checkedWebHost").asText());
        assertTrue(WebReadback.canAnswer("Read the next public reference",store.calls(id)));
        loop.cancel(id);
    }

    @Test void redirectProofStillRejectsAFurtherUnboundDocument() throws Exception {
        var id=sameHostHyperlinkWithCheckedRedirect();
        var different=webPage("another.org","abcd4567890abcde").put("title","Unverified arrival")
                .put("webSafety","HTTPS").put("pageHost","another.org");
        // The document is public but is not bound to the preceding action.
        different.putObject("reactionTo").put("snapshotId","uia_99994567890abcde").put("relation","FOREGROUND");
        receiveOutput(current(id),different);
        loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals(OwnerWebLaunch.REDIRECT,result.path("code").asText());
        assertFalse(result.toString().contains("Unverified arrival"));
        assertTrue(store.find(id).orElseThrow().terminal());
    }


    @Test void checkedPublicRedirectUsesTheLastHostOnlyWhenBoundToThisAction() throws Exception {
        var id=sameHostHyperlinkWithCheckedRedirect();
        var different=webPage("another.org","abcd4567890abcde").put("title","Public arrival")
                .put("webSafety","HTTPS").put("pageHost","another.org");
        different.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        receiveOutput(current(id),different);
        loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals("verified",result.path("status").asText(),result.path("code")::asText);
        assertEquals(BrowserDestination.hostDigest("another.org"),result.path("checkedWebHost").asText());
        loop.cancel(id);
    }

    @Test void checkedRedirectCannotOverrideAWarningOnTheBoundFinalPage() throws Exception {
        var id=sameHostHyperlinkWithCheckedRedirect();
        var blocked=webPage("reference.net","abcd4567890abcde").put("title","Blocked surface")
                .put("webSafety","WARNING");
        blocked.remove("pageHostHash");
        blocked.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        receiveOutput(current(id),blocked);
        loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals(WebReadback.WARNING,result.path("code").asText());
        assertFalse(result.toString().contains("Blocked surface"));
        assertTrue(store.find(id).orElseThrow().terminal());
    }

    @Test void newReadThatRedirectsElsewhereIsHiddenAndStops() throws Exception {
        UUID id=requestLinkClick("Read a public article","PUBLIC_READING");
        receiveOutput(current(id),documentClick());loop.reconcile();
        waitForLinkReadback(id);
        receiveOutput(current(id),webPage("news.python.org","abcd4567890abcde").put("title","unexpected redirect"));loop.reconcile();
        var result=store.calls(id).getLast().result();
        assertEquals(OwnerWebLaunch.REDIRECT,result.path("code").asText());
        assertFalse(result.toString().contains("unexpected redirect"));
        assertTrue(store.find(id).orElseThrow().terminal());
    }
    @Test void partialInputHandsBackControlAsPausedOwnerWithoutReissuingAPermit() throws Exception {
        UUID id = requestLinkClick("Read the document","PUBLIC_READING");
        UUID request = current(id);
        var bound=history.get(OWNER,request).arguments();
        var receipt = documentClick();
        receipt.remove("linkTransition");
        receipt.put("status","UNKNOWN").put("verification","NONE").put("reason","OWNER_INPUT_DURING_DISPATCH");
        receiveOutput(request,receipt);loop.reconcile();
        var state = store.find(id).orElseThrow();
        assertEquals("WAITING_USER",state.state());
        assertEquals("WAITING_USER",state.handoffReason());
        var calls = store.calls(id);
        assertEquals(2,calls.size());
        assertEquals("USER_INTERVENED",calls.getLast().result().at("/data/status").asText());
        assertEquals("unknown",calls.getLast().result().at("/data/effectOccurred").asText());
        var p = CoordinatorProjection.fromRun(state,chats.find(id).orElseThrow(),calls,"DRIVE");
        assertEquals("PAUSED_OWNER",p.state());
        assertTrue(p.canResume());
        assertFalse(CoordinatorProjection.fromRun(state,chats.find(id).orElseThrow(),calls,"DRIVE",true).canResume());
        assertFalse(loop.allows(request,OWNER,device,"window_input_action",bound));
        loop.reconcile();
        assertEquals(2,store.calls(id).size());
    }
    @Test void sensitiveDestinationHandsBackControlWithoutAnotherInput() throws Exception {
        UUID id=requestLinkClick("Only use this page","PUBLIC_READING");
        var req=current(id);
        var bound=history.get(OWNER,req).arguments();
        assertEquals("HOST_ONLY",bound.path("link_policy").asText());
        var refused = documentClick();
        refused.remove("linkTransition");
        refused.put("status","TARGET_MISMATCH").put("effectOccurred","false").put("verification","NONE")
                .put("reason",OwnerWebLaunch.LINK_ASK);
        receiveOutput(req,refused);loop.reconcile();
        assertEquals("WAITING_USER",store.find(id).orElseThrow().state());
        assertEquals(2,store.calls(id).size());
        assertEquals(OwnerWebLaunch.LINK_ASK,store.calls(id).getLast().result().path("code").asText());
        assertFalse(loop.allows(req,OWNER,device,"window_input_action",bound));
    }

    @Test void checkedSourceAllowsADifferentRouteButNotAnAnswerFromIt() throws Exception {
        UUID id=requestLinkClick("Only use this page","PUBLIC_READING","DRIVE",true);
        var request=current(id);
        var args=history.get(OWNER,request).arguments();
        assertEquals("PUBLIC_READING",args.path("link_policy").asText());
        assertTrue(loop.allows(request,OWNER,device,"window_input_action",args));
        var receipt=documentClick();
        ((com.fasterxml.jackson.databind.node.ObjectNode)receipt.path("linkTransition"))
                .put("to","example.org").put("actual","www.iana.org").put("checked","HTTPS");
        receiveOutput(request,receipt);loop.reconcile();
        waitForLinkReadback(id);
        var arrival=webPage("www.iana.org","abcd4567890abcde")
                .put("webSafety","HTTPS").put("pageHost","www.iana.org");
        arrival.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        receiveOutput(current(id),arrival);loop.reconcile();
        var calls=store.calls(id);
        var result=calls.getLast().result();
        assertEquals("verified",result.path("status").asText(),result.path("code")::asText);
        assertTrue(result.path("routeOnly").asBoolean());
        assertEquals(BrowserDestination.hostDigest("www.iana.org"),result.path("checkedWebHost").asText());
        assertFalse(WebReadback.canAnswer("Only use this page",calls));
        assertTrue(WebReadback.canAnswer("Only use this page",List.of(calls.getFirst())));
    }

    @Test void missingDraftSuffixUsesOneNewBoundPermitAndRejectsReplay() throws Exception {
        var modes=app.getBean(ExecutionModeRegistry.class);
        savedLinkMode=modes.get(OWNER);
        modes.set(OWNER,"DRIVE");
        UUID id=run("Enter abcdef into Draft");
        observeInputFixture(id,"draft-editor");
        reply(toolCall("first","window_input_action",inputArgs("type","abcdef")));loop.process(id);
        var initial=current(id);
        var permit=history.get(OWNER,initial).arguments();
        assertEquals("ROUTINE",permit.path("input_policy").asText());
        var sent=json.createObjectNode().put("status","SENT_UNVERIFIED")
                .put("bindingId","win_0123456789abcdef").put("snapshotId","uia_0123456789abcdef")
                .put("ref","u1").put("action","type").put("effectClass","LOCAL_UI")
                .put("effectOccurred","unknown").put("verification","UNVERIFIED")
                .put("targetState","TRACKED").put("transition","UNKNOWN");
        receiveOutput(initial,sent);loop.reconcile();waitForLinkReadback(id);
        var after=json.createObjectNode().put("status","OK").put("bindingId","win_0123456789abcdee")
                .put("snapshotId","uia_0123456789abcdee").put("app","draft-editor")
                .put("title","Synthetic input fixture").put("truncated",false);
        after.putArray("candidates");
        var refs=after.putArray("refs");
        refs.addObject().put("r","u3").put("k","edit").put("f",true).put("n","Draft").putArray("p").add("value");
        refs.addObject().put("r","u4").put("k","button").put("n","Submit").putArray("p").add("invoke");
        after.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId","uia_0123456789abcdef")
                .put("appended",3).put("appendRef","u3");
        receiveOutput(current(id),after);loop.reconcile();
        var retry=inputArgs("type","def").put("ref","u3").put("binding_id","win_0123456789abcdee")
                .put("snapshot_id","uia_0123456789abcdee");
        reply(toolCall("second","window_input_action",retry));loop.process(id);
        var c=store.calls(id).getLast();
        assertNotNull(c.request(),()->"not dispatched: "+c.result());
        var bound=(com.fasterxml.jackson.databind.node.ObjectNode) history.get(OWNER,c.request()).arguments();
        assertEquals("def",bound.path("text").asText());
        assertEquals("uia_0123456789abcdef",bound.path("retry_of").asText());
        assertNotEquals(permit.path("permit_id"),bound.path("permit_id"));
        assertTrue(loop.allows(c.request(),OWNER,device,c.code(),bound));
        assertFalse(loop.allows(c.request(),OWNER,device,c.code(),bound.deepCopy().put("text","abcdef")));
        assertFalse(loop.allows(c.request(),OWNER,device,c.code(),bound.deepCopy().without("retry_of")));
        assertFalse(loop.allows(initial,OWNER,device,c.code(),permit));
        loop.cancel(id);
        assertFalse(loop.allows(c.request(),OWNER,device,c.code(),bound));
    }

    @Test void actionLabelPersistsForProjectionStripsFromAgentAndClearsPointerOnStop() throws Exception {
        var modes = app.getBean(ExecutionModeRegistry.class);
        savedLinkMode = modes.get(OWNER);
        modes.set(OWNER, "DRIVE");
        UUID id = run("Mở Notepad rồi bấm tìm");
        observeInputFixture(id, "draft-editor");

        var labeled = inputArgs("click", "").put("action_label", "Bấm nút tìm");
        reply(toolCall("act", "window_input_action", labeled));
        loop.process(id);
        var reqId = current(id);
        var dispatched = history.get(OWNER, reqId).arguments();
        assertFalse(dispatched.has("action_label"), "action_label must never reach permits or the Agent");
        assertEquals("Bấm nút tìm", store.actionLabel(id, "act"));
        var executing = loop.projection(OWNER, conversation);
        assertEquals("EXECUTING", executing.state());
        assertEquals("Bấm nút tìm", executing.actionLabel());
        // Language mismatch filters out cleanly to null without breaking projection.
        jdbc.sql("UPDATE messages SET content=? WHERE request_id=? AND kind='USER'").params("Open Notepad and click", id).update();
        assertNull(loop.projection(OWNER, conversation).actionLabel());

        org.mockito.Mockito.clearInvocations(agents);
        loop.cancelByOwner(chats.find(id).orElseThrow());
        org.mockito.Mockito.verify(agents, org.mockito.Mockito.atLeastOnce()).clearPointer(OWNER, device);
        assertNull(loop.projection(OWNER, conversation).actionLabel());
    }

    @Test void reconnectOnlyAddsCountToTheOriginalUncertainExecution() throws Exception {
        UUID id=run();
        observeInputFixture(id,"draft-editor");
        reply(toolCall("write","window_input_action",inputArgs("type","X🦊yz-keep-private")));
        loop.process(id);
        UUID request=current(id);
        started(request);
        assertTrue(results.receive(device,connection,new ToolProtocol.Accepted(request)));
        String session="halt_"+"a".repeat(26);
        var fence=app.getBean(DeviceExecutionFence.class);
        fence.markPendingCancel(device,request,connection,session);
        results.disconnected(new AgentConnections.Disconnected(connection));
        var old=history.get(OWNER,request);
        assertEquals(ToolState.UNCERTAIN,old.status());
        assertEquals("CONNECTION_LOST",old.errorCode());
        assertNotNull(old.execution().acceptedAt());
        assertNotNull(old.execution().finishedAt());
        var count=InputInterruption.text(2,false);
        var halt=new ToolProtocol.Halted(List.of(request),Map.of(request,count));
        results.reconcileHalts(device,"halt_"+"b".repeat(26),halt);
        assertTrue(fence.hasPendingUncertain(device));
        assertNull(history.get(OWNER,request).execution().output());
        assertEquals(List.of(request),results.reconcileHalts(device,session,halt));
        assertFalse(fence.hasPendingUncertain(device));
        var after=history.get(OWNER,request);
        assertEquals(old.status(),after.status());
        assertEquals(old.errorCode(),after.errorCode());
        assertEquals(old.execution().finishedAt(),after.execution().finishedAt());
        var out=json.readTree(jdbc.sql("SELECT output::text FROM tool_executions WHERE request_id=?")
                .param(request).query(String.class).single());
        assertEquals(count,out.get("interruption"));
        assertEquals("UNKNOWN",out.path("status").asText());
        assertEquals("NONE",out.path("verification").asText());
        assertEquals(4,out.size());
        assertFalse(out.toString().contains("keep-private"));
        assertTrue(results.receive(device,connection,new ToolProtocol.Result(request,null,ToolProtocol.Error.CANCELLED,
                InputInterruption.text(4,true))));
        assertEquals(out,json.readTree(jdbc.sql("SELECT output::text FROM tool_executions WHERE request_id=?")
                .param(request).query(String.class).single()),"a duplicate must not replace the first receipt");
        loop.reconcile();
        assertEquals(1,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())).count());
        assertFalse("COMPLETED".equals(store.find(id).orElseThrow().state()));
    }

    @Test void hotkeyRepairIsTypedInTheNextModelTurnWithoutDispatchingTheBadProposal() throws Exception {
        var id=run();
        observeInputFixture(id,"draft-editor");
        var bad=inputArgs("hotkey","").putNull("text");
        reply(toolCall("malformed","window_input_action",bad));
        loop.process(id);
        var first=store.calls(id).getLast();
        assertNull(first.request());
        assertEquals("$.text:type",first.result().path("path").textValue());
        assertEquals("text",first.result().at("/inputError/field").textValue());
        assertEquals("string",first.result().at("/inputError/expectedType").textValue());
        assertEquals("type_null",first.result().at("/inputError/kind").textValue());
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        reply(toolCall("wrong_format","window_input_action",inputArgs("hotkey","hidden-value")));
        loop.process(id);
        var second=store.calls(id).getLast();
        assertNull(second.request());
        assertEquals("$.text:chord",second.result().path("path").asText());
        var repair=json.readTree(store.messages(id).getLast().content());
        assertEquals("text",repair.at("/inputError/field").asText());
        assertEquals("string",repair.at("/inputError/expectedType").asText());
        assertEquals("chord",repair.at("/inputError/kind").asText());
        assertTrue(repair.path("nextStep").asText().contains("one JSON string"));
        assertFalse(repair.toString().contains("hidden-value"));
        reply(toolCall("repaired","window_input_action",inputArgs("hotkey","left")));
        loop.process(id);
        var sent=history.get(OWNER,current(id));
        assertEquals(ToolState.QUEUED,sent.status());
        assertEquals("ROUTINE",sent.arguments().path("input_policy").asText());
        assertEquals(1L,store.calls(id).stream().filter(c->"window_input_action".equals(c.code()) && c.request()!=null).count());
        loop.cancel(id);
    }

    private UUID issueHover(String outcome,boolean dispatched) throws Exception {
        var modes=app.getBean(ExecutionModeRegistry.class);
        savedLinkMode=modes.get(OWNER);
        modes.set(OWNER,"DRIVE");
        UUID id=run("Reveal a hidden range control then adjust it.");
        observeInputFixture(id,"reader");
        reply(toolCall("show_controls","window_input_action",inputArgs("hover","slider")));
        loop.process(id);
        var sent=history.get(OWNER,current(id));
        assertEquals(ToolState.QUEUED,sent.status());
        assertEquals("DRIVE",sent.arguments().path("execution_mode").asText());
        assertEquals("ROUTINE",sent.arguments().path("input_policy").asText());
        var ack=documentClick().put("action","hover").put("reason",outcome);
        ack.remove("linkTransition");
        if (dispatched) ack.put("targetState","TRACKED").put("transition","UNKNOWN");
        else ack.put("status","STALE_TARGET").put("effectOccurred","false").put("verification","NONE");
        receiveOutput(current(id),ack);
        loop.reconcile();
        waitForLinkReadback(id);
        var after=json.createObjectNode().put("status","OK").put("bindingId","win_2222222222222222")
                .put("snapshotId","uia_2222222222222222").put("app","reader").put("title","Synthetic input fixture")
                .put("truncated",false);
        after.putArray("candidates");
        var refs=after.putArray("refs");
        refs.addObject().put("r","u1").put("k","edit").put("f",true).put("n","Draft").putArray("p").add("value");
        refs.addObject().put("r","u2").put("k","button").put("n","Submit").putArray("p").add("invoke");
        after.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        receiveOutput(current(id),after);
        loop.reconcile();
        var read=store.calls(id).getLast();
        assertEquals("NO_CHANGE",read.result().path("transition").asText(),read.result()::toString);
        assertFalse(read.result().path("requiresObservation").asBoolean(true));
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        return id;
    }

    @Test void virtualMissOnlyOffersAnotherAttemptOnAFreshObservationWithANewPermit() throws Exception {
        var id=issueHover("HOVER_VIRTUAL_STILL_HIDDEN",true);
        var prior=history.get(OWNER,store.calls(id).get(1).request()).arguments().path("permit_id").textValue();
        assertNotNull(prior);
        assertEquals(3,store.calls(id).size());
        var next=inputArgs("hover","slider").put("binding_id","win_2222222222222222").put("snapshot_id","uia_2222222222222222");
        reply(toolCall("second_hover","window_input_action",next));
        loop.process(id);
        var offered=store.calls(id).getLast();
        assertNotNull(offered.request(),()->String.valueOf(offered.result()));
        var retry=history.get(OWNER,offered.request());
        assertEquals(ToolState.QUEUED,retry.status());
        assertNotNull(retry.arguments().path("permit_id").textValue());
        assertNotEquals(prior,retry.arguments().path("permit_id").textValue());
        loop.cancel(id);
    }

    @Test void failedHoverRereadsOnceAndLetsTheModelChangeMethod() throws Exception {
        var id=issueHover("HOVER_FOREGROUND_OR_POINT_CHANGED",false);
        var alt=inputArgs("hotkey","tab").put("binding_id","win_2222222222222222").put("snapshot_id","uia_2222222222222222");
        reply(toolCall("another_method","window_input_action",alt));
        loop.process(id);
        var offered=store.calls(id).getLast();
        assertNotNull(offered.request(),()->String.valueOf(offered.result()));
        assertEquals("hotkey",history.get(OWNER,offered.request()).arguments().path("action").asText());
        assertEquals(1,store.calls(id).stream().filter(c -> "hover".equals(c.arguments().path("action").asText())).count());
        loop.cancel(id);
    }

    private static final String DOCUMENT_WINDOW="ww_"+"4".repeat(32);

    private UUID startLoadingLink() throws Exception {
        var modes=app.getBean(ExecutionModeRegistry.class);
        savedLinkMode=modes.get(OWNER);
        modes.set(OWNER,"DRIVE");
        var id=run("Consult two public references");
        allowTool("uia_snapshot");allowTool("window_input_action");
        reply(toolCall("read_start","uia_snapshot",json.createObjectNode().put("app","reader")));
        loop.process(id);
        var doc=webPage("www.example.org","0123456789abcdef").put("webSafety","HTTPS")
                .put("pageHost","www.example.org").put("webWindowKey",DOCUMENT_WINDOW);
        receiveOutput(current(id),doc);
        loop.reconcile();
        assertTrue(store.calls(id).getLast().result().hasNonNull("checkedWebHost"));
        reply(toolCall("follow_once","window_input_action",inputArgs("click","").put("link_kind","PUBLIC_READING")));
        loop.process(id);
        UUID click=current(id);
        var payload=history.get(OWNER,click).arguments();
        assertTrue(loop.allows(click,OWNER,device,"window_input_action",payload));
        var receipt=documentClick().put("reason","PUBLIC_LINK_LOADING").put("targetState","TRACKED")
                .put("transition","UNKNOWN");
        receipt.remove("linkTransition");
        receipt.putObject("pendingLink").put("from","www.example.org").put("to","docs.example.org");
        receiveOutput(click,receipt);
        loop.reconcile();
        var calls=store.calls(id);
        assertEquals(3,calls.size(),calls::toString);
        assertEquals("uia_snapshot",calls.getLast().code());
        assertNull(calls.getLast().request());
        assertEquals(1,WebReadback.addressWait(calls).failures());
        var retry=NativeRecovery.latest(store.find(id).orElseThrow());
        assertEquals(NativeRecovery.Site.DOCUMENT,retry.site());
        assertEquals("PUBLIC_LINK_LOADING",retry.code());
        assertEquals(1,retry.total());
        assertTrue(store.addressReadAgeMillis(id,click).isPresent());
        assertFalse(store.addressReadAgeMillis(UUID.randomUUID(),click).isPresent());
        assertFalse(loop.allows(click,OWNER,device,"window_input_action",payload));
        assertTrue(store.messages(id).stream().noneMatch(m->String.valueOf(m.content()).contains("docs.example.org")));
        return id;
    }

    private com.fasterxml.jackson.databind.node.ObjectNode delayedPage(String host) {
        var page=webPage(host,"abcabcabcabcabca").put("webSafety","HTTPS")
                .put("pageHost",host).put("webWindowKey",DOCUMENT_WINDOW);
        page.putObject("reactionTo").put("snapshotId","uia_0123456789abcdef").put("relation","FOREGROUND");
        return page;
    }

    private com.fasterxml.jackson.databind.node.ObjectNode loadingAgain() {
        var page=json.createObjectNode().put("status","UNAVAILABLE").put("app","").put("title","")
                .put("bindingId","").put("snapshotId","").put("truncated",false).put("reason","DOCUMENT_PENDING");
        page.putArray("refs"); page.putArray("candidates");
        return page;
    }

    private UUID dueRead(UUID id, LoopCoordinator controller,long minimum) throws Exception {
        var before=store.calls(id);
        var prior=before.get(before.size()-2).request();
        long limit=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(minimum+5000);
        while (store.calls(id).getLast().request()==null && !store.find(id).orElseThrow().terminal() && System.nanoTime()<limit) {
            controller.reconcile();
            Thread.sleep(55);
        }
        var last=store.calls(id).getLast();
        assertEquals("uia_snapshot",last.code());
        assertNotNull(last.request(),()->String.valueOf(last.result()));
        var wire=(com.fasterxml.jackson.databind.node.ObjectNode)history.get(OWNER,last.request()).arguments();
        assertEquals(DOCUMENT_WINDOW+".uia_0123456789abcdef",wire.path("read_after_link").textValue());
        assertTrue(controller.allows(last.request(),OWNER,device,"uia_snapshot",wire));
        assertFalse(controller.allows(last.request(),OWNER,device,"uia_snapshot",wire.deepCopy().without("read_after_link")));
        assertFalse(controller.allows(last.request(),OWNER,device,"uia_snapshot",wire.deepCopy().put("app","other")));
        long elapsed=jdbc.sql("""
            SELECT floor(extract(epoch FROM (t.created_at-e.finished_at))*1000)::bigint
            FROM tool_requests t CROSS JOIN tool_executions e WHERE t.id=? AND e.request_id=?
            """).params(last.request(),prior).query(Long.class).single();
        System.out.printf("NEXA_METRIC pending_link_retry_ms=%d minimum_ms=%d%n",elapsed,minimum);
        assertTrue(elapsed>=minimum,"elapsed="+elapsed);
        assertEquals(1L,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())).count());
        verify(provider,times(2)).requestNative(anyList(),anySet());
        return last.request();
    }

    @Test void slowLinkPersistsThreeBoundReadsAcrossRestartAndOnlyThenReturnsASafePage() throws Exception {
        var id=startLoadingLink();
        var restored=new LoopCoordinator(new LoopStore(jdbc,json),chats,consents,requests,history,provider,usage,settings,json,tm,true);
        restored.executionModeRegistry(app.getBean(ExecutionModeRegistry.class));
        restored.recover();
        for (long minimum:List.of(2000L,4000L,8000L)) {
            UUID read=dueRead(id,restored,minimum);
            var page=minimum==8000 ? delayedPage("reference.net") : loadingAgain();
            receiveOutput(read,page);
            restored.reconcile();
        }
        var done=store.calls(id);
        assertEquals(5,done.size());
        assertEquals("verified",done.getLast().result().path("status").asText(),done::toString);
        assertEquals(BrowserDestination.hostDigest("reference.net"),done.getLast().result().path("checkedWebHost").textValue());
        assertFalse(WebReadback.addressWait(done).pending());
        verify(provider,times(2)).requestNative(anyList(),anySet());
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        loop.cancel(id);
    }

    @Test void slowLinkNeverForwardsContentFromAnotherWindow() throws Exception {
        var id=startLoadingLink();
        var other=delayedPage("reference.net").put("title","NEVER_FORWARD").put("webWindowKey","ww_"+"a".repeat(32));
        receiveOutput(dueRead(id,loop,2000),other);
        loop.reconcile();
        assertTrue(store.find(id).orElseThrow().terminal());
        assertEquals(OwnerWebLaunch.LINK_DENIED,store.calls(id).getLast().result().path("code").textValue());
        assertTrue(store.messages(id).stream().noneMatch(m -> String.valueOf(m.content()).contains("NEVER_FORWARD")));
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void slowLinkWarningIsTerminalAndContentIsWithheld() throws Exception {
        var id=startLoadingLink();
        var blocked=delayedPage("reference.net").put("title","NEVER_FORWARD").put("webSafety","WARNING");
        blocked.remove(List.of("webWindowKey","pageHostHash","pageHost"));
        receiveOutput(dueRead(id,loop,2000),blocked);
        loop.reconcile();
        assertTrue(store.find(id).orElseThrow().terminal());
        assertEquals(WebReadback.WARNING,store.calls(id).getLast().result().path("code").textValue());
        assertTrue(store.messages(id).stream().noneMatch(m -> String.valueOf(m.content()).contains("NEVER_FORWARD")));
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void slowLinkYieldsToStopWithoutAnotherDispatch() throws Exception {
        var id=startLoadingLink();
        loop.cancel(id);
        loop.reconcile();
        assertTrue(store.find(id).orElseThrow().terminal());
        assertNull(store.calls(id).getLast().request());
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void threeUnreadablePublicLinkChecksDoNotScheduleAFourthOrCallTheModel() throws Exception {
        var id=startLoadingLink();
        for (long minimum:List.of(2000L,4000L,8000L)) {
            UUID read=dueRead(id,loop,minimum);
            receiveOutput(read,loadingAgain());
            loop.reconcile();
        }
        assertEquals(5,store.calls(id).size());
        assertEquals(OwnerWebLaunch.UNREADABLE,store.calls(id).getLast().result().path("code").textValue());
        assertTrue(store.find(id).orElseThrow().terminal());
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void busyUiaOnBoundRereadUsesOnlyRemainingDelaysAndChecksTheFinalHostAnew() throws Exception {
        var id=startLoadingLink();
        receiveOutput(dueRead(id,loop,2000),loadingAgain().put("reason","UIA_UNAVAILABLE_USE_VISION"));
        loop.reconcile();
        assertTrue(WebReadback.addressWait(store.calls(id)).pending());
        receiveOutput(dueRead(id,loop,4000),delayedPage("reference.net"));
        loop.reconcile();
        var done=store.calls(id);
        assertEquals("verified",done.getLast().result().path("status").asText());
        assertEquals(BrowserDestination.hostDigest("reference.net"),done.getLast().result().path("checkedWebHost").textValue());
        assertEquals(1,done.stream().filter(c->"window_input_action".equals(c.code()) && c.request()!=null).count());
        assertEquals("QUEUED",store.find(id).orElseThrow().state());
        verify(provider,times(2)).requestNative(anyList(),anySet());
        loop.cancel(id);
    }

    @Test void busyAllThreeTimesNeverReleasesPageOrReclicks() throws Exception {
        var id=startLoadingLink();
        for(long ms:List.of(2000L,4000L,8000L)) {
            receiveOutput(dueRead(id,loop,ms),loadingAgain().put("reason","UIA_UNAVAILABLE_USE_VISION"));
            loop.reconcile();
        }
        assertEquals(5,store.calls(id).size());
        var documentHistory=NativeRecovery.history(store.find(id).orElseThrow().repairs());
        assertEquals(List.of("PUBLIC_LINK_LOADING",OwnerWebLaunch.UNREADABLE,OwnerWebLaunch.UNREADABLE),
                documentHistory.stream().map(NativeRecovery.Event::code).toList());
        assertTrue(store.find(id).orElseThrow().terminal());
        assertEquals(OwnerWebLaunch.UNREADABLE,store.calls(id).getLast().result().path("code").asText());
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void lookalikeOnDelayedPageIsNeverReleasedEvenWithAValidWindowBinding() throws Exception {
        var id=startLoadingLink();
        var lookalike=delayedPage("example.net").put("title","NEVER_FORWARD");
        receiveOutput(dueRead(id,loop,2000),lookalike);
        loop.reconcile();
        assertTrue(store.find(id).orElseThrow().terminal());
        assertEquals(WebReadback.ALTERNATIVE,store.calls(id).getLast().result().path("code").textValue());
        assertTrue(store.messages(id).stream().noneMatch(m -> String.valueOf(m.content()).contains("NEVER_FORWARD")));
        verify(provider,times(2)).requestNative(anyList(),anySet());
    }

    @Test void unknownInputAndFailedReceiptCommitRetryOnlyTheReceiptAcrossRestart() throws Exception {
        UUID id=run();
        observeInputFixture(id,"draft-editor");
        reply(toolCall("probe","window_input_action",inputArgs("type","synthetic")));
        loop.process(id);
        UUID request=current(id);
        var unknown=json.createObjectNode().put("status","UNKNOWN").put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef").put("ref","u1").put("action","type")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","NONE");
        receiveOutput(request,unknown);
        var failOnce=spy(new LoopStore(jdbc,json));
        doThrow(new org.springframework.dao.TransientDataAccessResourceException("temporary"))
                .doCallRealMethod().when(failOnce).finish(eq(id),any(),any());
        var broken=new LoopCoordinator(failOnce,chats,consents,requests,history,provider,usage,settings,json,tm,true);
        broken.executionModeRegistry(app.getBean(ExecutionModeRegistry.class));
        broken.permitRegistry(app.getBean(InputPermitRegistry.class));
        broken.reconcile();
        var pending=store.find(id).orElseThrow();
        assertEquals("EXECUTING",pending.state());
        assertEquals(request,current(id));
        assertEquals(NativeRecovery.Step.DB,NativeRecovery.latest(pending).step());
        assertEquals(1,NativeRecovery.latest(pending).total());
        var restored=new LoopCoordinator(new LoopStore(jdbc,json),chats,consents,requests,history,provider,usage,settings,json,tm,true);
        restored.executionModeRegistry(app.getBean(ExecutionModeRegistry.class));
        restored.permitRegistry(app.getBean(InputPermitRegistry.class));
        moveToDue(restored,id);
        restored.recover();
        restored.reconcile();
        var fresh=store.find(id).orElseThrow();
        assertEquals("QUEUED",fresh.state());
        assertEquals(2,NativeRecovery.latest(fresh).total());
        assertEquals(NativeRecovery.Step.UNCERTAIN,NativeRecovery.latest(fresh).step());
        assertTrue(NativeRecovery.needsRead(store.calls(id)));
        assertEquals("unknown",store.calls(id).getLast().result().path("effectOccurred").asText());
        verify(provider,times(2)).requestNative(anyList(),anySet());
        when(provider.requestNative(anyList(),anySet())).thenAnswer(inv->{
            Set<String> offered=inv.getArgument(1);
            assertFalse(offered.contains("window_input_action"));
            assertTrue(offered.contains("uia_snapshot"));
            return new NativeReply("",List.of(toolCall("again","window_input_action",inputArgs("type","synthetic"))),
                    new AiProvider.Usage(10,1),"tool_calls");
        });
        restored.process(id);
        restored.reconcile();
        assertTrue(NativeRecovery.needsRead(store.calls(id)));
        assertEquals(1,store.calls(id).stream().filter(c->"window_input_action".equals(c.code())&&c.request()!=null).count());
        assertEquals(2,jdbc.sql("SELECT count(*) FROM tool_requests WHERE device_id=?").param(device).query(Integer.class).single());
    }
}
