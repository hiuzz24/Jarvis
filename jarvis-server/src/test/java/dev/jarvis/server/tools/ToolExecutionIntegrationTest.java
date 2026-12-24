package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(classes = JarvisServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ToolExecutionIntegrationTest {

    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final String SCHEMA = "s02_" + UUID.randomUUID().toString().replace("-", "");
    private static final String CODE = ToolProtocol.OPEN_APPLICATION;

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;
    @Autowired ToolRequests requests;
    @Autowired ToolResults serverResults;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean ApplicationCatalog applications;
    @Autowired ToolPermissions permissions;
    @Autowired PlatformTransactionManager transactions;

    private Browser owner;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @BeforeAll
    void setupOwner() throws Exception {
        owner = new Browser();
        var credentials = Map.of("username", "tool-owner", "password", UUID.randomUUID().toString());
        assertEquals(201, owner.mutate("POST", "/setup/owner", credentials, null).statusCode());
        assertEquals(200, owner.mutate("POST", "/auth/login", credentials, null).statusCode());
    }

    @AfterAll
    void closeOwner() {
        if (owner != null) {
            owner.close();
        }
    }

    @Test
    void authenticationCsrfRegistryPermissionAndDatabaseConstraints() throws Exception {
        assertEquals("3", jdbc.sql("""
                SELECT version FROM flyway_schema_history WHERE success AND version = '3'
                """).query(String.class).single());
        assertEquals("1", jdbc.sql("SELECT metadata_value FROM app_metadata WHERE metadata_key = 'schema_baseline'")
                .query(String.class).single());
        var registry = body(owner.get("/tools"));
        assertEquals(CODE, registry.get(0).get("code").asText());
        assertTrue(registry.get(0).get("enabled").asBoolean());
        assertFalse(registry.get(0).get("inputSchema").get("additionalProperties").asBoolean());

        Device device = pair();
        try (var anonymous = new Browser(); var socket = connect(device)) {
            var input = request(device);
            assertEquals(401, anonymous.get("/tools").statusCode());
            assertEquals(401, anonymous.mutate("POST", "/tool-requests", input, UUID.randomUUID()).statusCode());
            assertEquals(403, owner.send("POST", "/tool-requests", input, UUID.randomUUID(), null)
                    .get().statusCode());
            assertEquals(403, create(input, UUID.randomUUID()).statusCode());
            assertEquals(400, create(Map.of("deviceId", device.id(), "toolCode", CODE,
                    "arguments", ToolProtocol.NOTEPAD_ARGUMENTS, "executable", "other.exe"), UUID.randomUUID()).statusCode());
            assertEquals(400, create(Map.of("deviceId", device.id(), "toolCode", "powershell",
                    "arguments", ToolProtocol.NOTEPAD_ARGUMENTS), UUID.randomUUID()).statusCode());
            assertEquals(400, create(Map.of("deviceId", device.id(), "toolCode", CODE,
                    "arguments", Map.of("appKey", "calc")), UUID.randomUUID()).statusCode());
            allow(device);

            UUID key = UUID.randomUUID();
            assertThrows(DataAccessException.class, () -> jdbc.sql("""
                    UPDATE tool_permissions SET trusted_grant_id = ?
                    WHERE device_id = ? AND tool_id = (SELECT id FROM tools WHERE code = ?)
                    """).params(UUID.randomUUID(), device.id(), CODE).update());
            var request = create(device, key);
            assertEquals("PENDING_APPROVAL", request.get("status").asText());
            UUID id = id(request);
            assertEquals(id, id(create(device, key)));
            assertEquals(409, create(Map.of("deviceId", device.id(), "toolCode", CODE,
                    "arguments", Map.of("appKey", "calc")), key).statusCode());
            assertEquals("DENIED", body(decide(request, false)).get("status").asText());
            assertEquals(409, decide(request, true).statusCode());
            assertNull(socket.frames.poll(600, TimeUnit.MILLISECONDS));
            assertThrows(DataAccessException.class, () -> jdbc.sql("""
                    UPDATE tool_requests SET status = 'RUNNING' WHERE id = ?
                    """).param(id).update());
            assertThrows(DataAccessException.class, () -> jdbc.sql("""
                    UPDATE tool_requests SET arguments = '{"appKey":"calc"}' WHERE id = ?
                    """).param(id).update());
            assertEquals(1, countAudit(id, "TOOL_REQUEST_CREATED"));
            assertEquals(1, countAudit(id, "TOOL_DENIED"));
        }
    }

    @Test
    void trustedWebsiteIsExactOwnerConfiguredAuditedAndRevocable() throws Exception {
        String code = TrustedWebsite.TOOL;
        String youtube = TrustedWebsite.YOUTUBE.url();
        Device device = pair();
        Device otherDevice = pair();
        String policy = "/devices/" + device.id() + "/permissions/" + code + "/policy";
        var grant = Map.of("mode", "TRUSTED_SCOPE", "trustedUrl", youtube);
        try (var socket = connect(device, List.of(code)); var other = connect(otherDevice, List.of(code));
             var anonymous = new Browser()) {
            assertEquals(401, anonymous.mutate("PUT", policy, grant, null).statusCode());
            assertEquals(403, owner.send("PUT", policy, grant, null, null).get().statusCode());
            assertEquals(400, owner.mutate("PUT", policy,
                    Map.of("mode", "TRUSTED_SCOPE", "trustedUrl", "https://example.com/"), null).statusCode());
            assertEquals(400, owner.mutate("PUT", policy.replace(code, "open_file"), grant, null).statusCode());
            assertEquals(403, create(website(device, youtube), UUID.randomUUID()).statusCode());
            assertEquals(200, owner.mutate("PUT", policy, Map.of("mode", "ALWAYS_ASK"), null).statusCode());
            var manual = body(create(website(device, youtube), UUID.randomUUID()));
            assertEquals("PENDING_APPROVAL", manual.path("status").asText());
            assertEquals(200, decide(manual, false).statusCode());

            assertEquals("TRUSTED_SCOPE", body(owner.mutate("PUT", policy, grant, null)).path("mode").asText());
            String otherPolicy = policy.replace(device.id().toString(), otherDevice.id().toString());
            assertEquals(200, owner.mutate("PUT", otherPolicy, Map.of("mode", "ALWAYS_ASK"), null).statusCode());
            var differentDevice = body(create(website(otherDevice, youtube), UUID.randomUUID()));
            assertEquals("PENDING_APPROVAL", differentDevice.path("status").asText());
            assertEquals(200, decide(differentDevice, false).statusCode());
            assertNull(other.frames.poll());
            for (String outOfScope : List.of(youtube + "watch?v=example", "https://github.com/")) {
                var request = body(create(website(device, outOfScope), UUID.randomUUID()));
                assertEquals("PENDING_APPROVAL", request.path("status").asText());
                assertEquals(200, decide(request, false).statusCode());
            }
            assertNull(socket.frames.poll(300, TimeUnit.MILLISECONDS));
            UUID key = UUID.randomUUID();
            var trusted = body(create(website(device, youtube), key));
            assertTrue(trusted.path("trusted").asBoolean());
            assertTrue(trusted.path("approval").isNull());
            UUID id = id(trusted);
            var execute = assertInstanceOf(ToolProtocol.Execute.class, socket.frames.poll(4, TimeUnit.SECONDS));
            assertEquals(id, execute.requestId());
            assertEquals(Map.of("url", youtube), execute.arguments());
            assertEquals(id, id(body(create(website(device, youtube), key))));
            socket.send(new ToolProtocol.Accepted(id));
            socket.send(new ToolProtocol.Result(id, new ToolProtocol.Output(JSON.valueToTree(Map.of(
                    "tabId", UUID.randomUUID().toString(), "url", youtube, "title", "YouTube", "status", 200))), null));
            awaitStatus(id, "SUCCEEDED", 5);
            assertEquals(1, countAudit(id, "TOOL_TRUSTED_QUEUED"));
            assertEquals(1, countAudit(id, "TOOL_DISPATCHED"));
            assertEquals(0, countAudit(id, "TOOL_APPROVED"));

            UUID ownerId = jdbc.sql("SELECT owner_id FROM devices WHERE id = ?").param(device.id()).query(UUID.class).single();
            // Dispatcher can first see this queued request only after the original grant has been replaced.
            UUID stale = new TransactionTemplate(transactions).execute(tx -> {
                var request = requests.create(ownerId, UUID.randomUUID(), device.id(), code,
                        JSON.valueToTree(Map.of("url", youtube)));
                permissions.setPolicy(ownerId, device.id(), code, ToolPermissions.Mode.ALWAYS_ASK, null);
                permissions.setPolicy(ownerId, device.id(), code, ToolPermissions.Mode.TRUSTED_SCOPE, youtube);
                return request.id();
            });
            awaitStatus(stale, "CANCELLED", 5);
            assertEquals("TRUST_REVOKED", detail(stale).path("errorCode").asText());
            assertNull(socket.frames.poll());
            assertEquals(200, owner.mutate("PUT", policy, Map.of("mode", "BLOCKED"), null).statusCode());
            assertEquals(403, create(website(device, youtube), UUID.randomUUID()).statusCode());
            assertTrue(detail(id).path("trusted").asBoolean());
        }
    }

    @Test
    void browserGrantPersistsAfterAgentReconnectAndCanBeRevoked() throws Exception {
        var device=pair();
        String code="browser_open_in", appId="a".repeat(64), fingerprint="b".repeat(64);
        var entry=new dev.jarvis.shared.protocol.ApplicationProtocol.Entry(appId,"Brave","Brave Software, Inc.",
                "C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe",
                "EXE","fixture",fingerprint,true,true,"","");
        org.mockito.Mockito.doReturn(entry).when(applications).find(device.id(),appId,fingerprint);
        String policy="/devices/"+device.id()+"/permissions/"+code+"/policy";
        var capabilities=List.of(dev.jarvis.shared.protocol.ToolCatalog.BROWSER_NAVIGATION,
                dev.jarvis.shared.protocol.ToolCatalog.BROWSER_MODES,dev.jarvis.shared.protocol.ToolCatalog.BROWSER_TASKS);
        String firstUrl="https://www.youtube.com/results?search_query=first";
        var first=Map.of("deviceId",device.id(),"toolCode",code,"arguments",
                Map.of("browser","brave","mode","normal","applicationId",appId,"fingerprint",fingerprint,"url",firstUrl));
        try (var socket=connect(device,capabilities)) {
            var pending=body(create(first,UUID.randomUUID()));
            assertEquals("PENDING_APPROVAL",pending.path("status").asText());
            String trust="/approvals/"+pending.path("approval").path("id").asText()+"/trust";
            assertEquals(403,owner.send("POST",trust,null,null,null).get().statusCode());
            assertEquals(200,owner.mutate("POST",trust,null,null).statusCode());
            assertEquals(409,owner.mutate("POST",trust,null,null).statusCode());
            var execute=assertInstanceOf(ToolProtocol.Execute.class,socket.frames.poll(4,TimeUnit.SECONDS));
            socket.send(new ToolProtocol.Accepted(execute.requestId()));
            socket.send(new ToolProtocol.Result(execute.requestId(),new ToolProtocol.Output(JSON.valueToTree(Map.of(
                    "url",firstUrl,"browser","brave","applicationId",appId,"launchPid",123L))),null));
            awaitStatus(execute.requestId(),"SUCCEEDED",5);
        }
        try (var socket=connect(device,capabilities)) {
            var later=Map.of("deviceId",device.id(),"toolCode",code,"arguments",
                    Map.of("browser","brave","mode","normal","applicationId",appId,"fingerprint",fingerprint,
                            "url","https://www.youtube.com/results?search_query=later"));
            var trusted=body(create(later,UUID.randomUUID()));
            assertTrue(trusted.path("trusted").asBoolean());
            assertTrue(trusted.path("approval").isNull());
            assertEquals(200,owner.mutate("PUT",policy,Map.of("mode","ALWAYS_ASK"),null).statusCode());
            assertEquals("PENDING_APPROVAL",body(create(later,UUID.randomUUID())).path("status").asText());
            assertEquals(1,jdbc.sql("SELECT count(*) FROM audit_events WHERE device_id=? AND event_type='TOOL_SCOPE_GRANTED'")
                    .param(device.id()).query(Integer.class).single());
        }
    }

    private static Map<String, ?> website(Device device, String url) {
        return Map.of("deviceId", device.id(), "toolCode", TrustedWebsite.TOOL, "arguments", Map.of("url", url));
    }

    @Test
    void concurrentApprovalDispatchesOnceAndResultMustMatchItsSocket() throws Exception {
        Device device = pair();
        Device impostor = pair();
        try (var agent = connect(device); var other = connect(impostor)) {
            allow(device);
            var request = create(device, UUID.randomUUID());
            UUID id = id(request);
            String approve = approvalPath(request, true);
            Csrf token = owner.csrf();
            var first = owner.send("POST", approve, null, null, token);
            var second = owner.send("POST", approve, null, null, token);
            assertEquals(List.of(200, 409), List.of(first.get().statusCode(), second.get().statusCode())
                    .stream().sorted().toList());
            var execute = assertInstanceOf(ToolProtocol.Execute.class, agent.frames.poll(5, TimeUnit.SECONDS));
            assertEquals(id, execute.requestId());
            assertEquals(ToolProtocol.NOTEPAD_ARGUMENTS, execute.arguments());
            assertEquals("RUNNING", status(id));
            assertNull(agent.frames.poll(300, TimeUnit.MILLISECONDS));
            other.send(new ToolProtocol.Result(id, new ToolProtocol.Output("notepad", true, 99), null));
            assertEquals(1008, other.closed.get(4, TimeUnit.SECONDS));
            assertEquals("RUNNING", status(id));

            agent.send(new ToolProtocol.Accepted(id));
            agent.send(new ToolProtocol.Result(id, new ToolProtocol.Output("notepad", true, 123), null));
            awaitStatus(id, "SUCCEEDED", 5);
            var history = body(owner.get("/tools/executions"));
            var completed = java.util.stream.StreamSupport.stream(history.spliterator(), false)
                    .filter(item -> id(item).equals(id)).findFirst().orElseThrow();
            assertEquals(123, completed.path("execution").path("output").path("processId").asInt());
            assertFalse(completed.path("execution").path("acceptedAt").isNull());
            assertEquals(1, countAudit(id, "TOOL_APPROVED"));
            assertEquals(1, countAudit(id, "TOOL_DISPATCHED"));
            assertEquals(1, countAudit(id, "TOOL_FINISHED"));
        }
    }

    @Test
    void expiredApprovalAndOfflineOrRevokedDeviceAreNeverDispatched() throws Exception {
        Device offline = pair();
        try (var socket = connect(offline)) {
            allow(offline);
            var expired = create(offline, UUID.randomUUID());
            jdbc.sql("""
                    UPDATE approvals SET created_at = clock_timestamp() - interval '121 seconds',
                        expires_at = clock_timestamp() - interval '1 second'
                    WHERE request_id = ?
                    """).param(id(expired)).update();
            int decision = decide(expired, true).statusCode();
            assertTrue(decision == 200 || decision == 409);
            awaitStatus(id(expired), "EXPIRED", 3);
            assertNull(socket.frames.poll(400, TimeUnit.MILLISECONDS));
            var pending = create(offline, UUID.randomUUID());
            socket.disconnect();
            awaitDevice(offline.id(), "OFFLINE");
            assertEquals(409, create(request(offline), UUID.randomUUID()).statusCode());
            assertEquals(200, decide(pending, true).statusCode());
            awaitStatus(id(pending), "CANCELLED", 4);
            assertEquals("AGENT_OFFLINE", detail(id(pending)).get("errorCode").asText());
            assertTrue(detail(id(pending)).get("execution").isNull());
        }

        Device revoked = pair();
        try (var socket = connect(revoked)) {
            allow(revoked);
            var pending = create(revoked, UUID.randomUUID());
            assertEquals(204, owner.mutate("DELETE", "/devices/" + revoked.id(), null, null).statusCode());
            assertEquals(AgentProtocol.REVOKED, socket.closed.get(5, TimeUnit.SECONDS));
            assertEquals(200, decide(pending, true).statusCode());
            awaitStatus(id(pending), "CANCELLED", 4);
            assertEquals("DEVICE_REVOKED", detail(id(pending)).get("errorCode").asText());
            assertNull(socket.frames.poll());
            assertEquals(409, create(request(revoked), UUID.randomUUID()).statusCode());
        }
        var refusal = assertThrows(ExecutionException.class, () -> connect(revoked));
        assertEquals(401, assertInstanceOf(WebSocketHandshakeException.class, refusal.getCause())
                .getResponse().statusCode());
    }

    @Test
    void droppedSocketReconcilesFenceOnlyAfterSameAgentProcessReportsHalt() throws Exception {
        Device device = pair();
        String same = "halt_" + "a".repeat(26);
        String different = "halt_" + "b".repeat(26);
        UUID requestId;
        try (var first = connect(device, List.of(CODE, same))) {
            allow(device);
            var request = create(device, UUID.randomUUID());
            requestId = id(request);
            assertEquals(200, decide(request, true).statusCode());
            assertEquals(requestId, assertInstanceOf(ToolProtocol.Execute.class,
                    first.frames.poll(5, TimeUnit.SECONDS)).requestId());
            first.send(new ToolProtocol.Accepted(requestId));
            first.socket.abort();
            awaitStatus(requestId, "UNCERTAIN", 7);
        }
        assertEquals("CONNECTION_LOST", detail(requestId).get("errorCode").asText());
        assertTrue(requests.hasPendingUncertainOnDevice(device.id()));
        try (var other = connect(device, List.of(CODE, different))) {
            other.send(new ToolProtocol.Halted(List.of(requestId)));
            assertInstanceOf(ToolProtocol.HaltRecorded.class, other.frames.poll(5, TimeUnit.SECONDS));
            assertTrue(requests.hasPendingUncertainOnDevice(device.id()));
            other.disconnect();
            awaitDevice(device.id(), "OFFLINE");
        }
        try (var sameAgent = connect(device, List.of(CODE, same))) {
            sameAgent.send(new ToolProtocol.Halted(List.of(requestId)));
            assertEquals(List.of(requestId), assertInstanceOf(ToolProtocol.HaltRecorded.class,
                    sameAgent.frames.poll(5, TimeUnit.SECONDS)).requestIds());
            assertFalse(requests.hasPendingUncertainOnDevice(device.id()));
            assertEquals("UNCERTAIN", status(requestId));
            assertNull(sameAgent.frames.poll(400, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    void timeoutDisconnectAndReconnectNeverReplayAnUncertainRequest() throws Exception {
        Device device = pair();
        UUID timedOut;
        jdbc.sql("UPDATE tools SET timeout_seconds = 2 WHERE code = ?").param(CODE).update();
        try {
            try (var agent = connect(device)) {
                allow(device);
                var request = create(device, UUID.randomUUID());
                timedOut = id(request);
                assertEquals(200, decide(request, true).statusCode());
                assertEquals(timedOut, assertInstanceOf(ToolProtocol.Execute.class,
                        agent.frames.poll(5, TimeUnit.SECONDS)).requestId());
                agent.send(new ToolProtocol.Accepted(timedOut));
                assertEquals(timedOut, assertInstanceOf(ToolProtocol.Cancel.class,
                        agent.frames.poll(6, TimeUnit.SECONDS)).requestId());
                awaitStatus(timedOut, "UNCERTAIN", 3);
                assertEquals("RESULT_TIMEOUT", detail(timedOut).get("errorCode").asText());
                // Late result after timeout must never overwrite UNCERTAIN or replay execution.
                agent.send(new ToolProtocol.Result(timedOut,
                        new ToolProtocol.Output("notepad", true, 1234L), null));
                assertNull(agent.frames.poll(400, TimeUnit.MILLISECONDS));
                assertEquals("UNCERTAIN", status(timedOut));
                assertEquals("RESULT_TIMEOUT", detail(timedOut).get("errorCode").asText());
            }
            try (var agent = connect(device)) {
                assertNull(agent.frames.poll(700, TimeUnit.MILLISECONDS));
                assertEquals("UNCERTAIN", status(timedOut));
                var request = create(device, UUID.randomUUID());
                assertEquals(200, decide(request, true).statusCode());
                assertEquals(id(request), assertInstanceOf(ToolProtocol.Execute.class,
                        agent.frames.poll(5, TimeUnit.SECONDS)).requestId());
                agent.disconnect();
                awaitStatus(id(request), "UNCERTAIN", 4);
                assertEquals("CONNECTION_LOST", detail(id(request)).get("errorCode").asText());
            }
            try (var agent = connect(device)) {
                assertNull(agent.frames.poll(700, TimeUnit.MILLISECONDS));
                agent.send(new ToolProtocol.Execute(UUID.randomUUID(), CODE, ToolProtocol.NOTEPAD_ARGUMENTS,
                        Instant.now().plusSeconds(10).toString()));
                assertEquals(1008, agent.closed.get(4, TimeUnit.SECONDS));
            }
        } finally {
            jdbc.sql("UPDATE tools SET timeout_seconds = 45 WHERE code = ?").param(CODE).update();
        }
    }

    @Test
    void productionDispatcherRetainsFenceAcrossRecoveryDisconnectAndConnectionReplacement() throws Exception {
        Device device = pair();
        UUID second;
        try (var agent = connect(device)) {
            allow(device);
            var first = create(device, UUID.randomUUID());
            UUID firstId = id(first);
            assertEquals(200, decide(first, true).statusCode());
            assertEquals(firstId, assertInstanceOf(ToolProtocol.Execute.class, agent.frames.poll(5, TimeUnit.SECONDS)).requestId());
            // Simulate loss of all in-memory fence state: a newly constructed component must still block.
            var restartedFence = new DeviceExecutionFence(jdbc);
            assertTrue(restartedFence.hasPendingUncertain(device.id()));
            serverResults.recover();
            awaitStatus(firstId, "UNCERTAIN", 3);
            assertTrue(restartedFence.hasPendingUncertain(device.id()));
            var next = create(device, UUID.randomUUID());
            second = id(next);
            assertEquals(200, decide(next, true).statusCode());
            assertNull(agent.frames.poll(800, TimeUnit.MILLISECONDS), "Production dispatcher must not send a second Execute before halt");
            assertEquals("QUEUED", status(second));
            agent.send(new ToolProtocol.Result(firstId, null, ToolProtocol.Error.CANCELLED));
            assertEquals(second, assertInstanceOf(ToolProtocol.Execute.class, agent.frames.poll(5, TimeUnit.SECONDS)).requestId());
            assertEquals("UNCERTAIN", status(firstId), "Halt proof must not rewrite the uncertain effect receipt");
            agent.disconnect();
            awaitStatus(second, "UNCERTAIN", 4);
            assertTrue(restartedFence.hasPendingUncertain(device.id()), "Disconnect is not halt proof");
        }
        try (var replacement = connect(device)) {
            assertNull(replacement.frames.poll(400, TimeUnit.MILLISECONDS));
            var third = create(device, UUID.randomUUID());
            assertEquals(200, decide(third, true).statusCode());
            assertNull(replacement.frames.poll(800, TimeUnit.MILLISECONDS), "Reconnect must not unlock old physical execution");
            assertEquals("QUEUED", status(id(third)));
            replacement.send(new ToolProtocol.Result(second, null, ToolProtocol.Error.CANCELLED));
            assertEquals(1008, replacement.closed.get(4, TimeUnit.SECONDS), "Replacement connection cannot acknowledge the old worker");
            assertTrue(new DeviceExecutionFence(jdbc).hasPendingUncertain(device.id()));
        }
    }

    private int countAudit(UUID id, String event) {
        return jdbc.sql("SELECT count(*) FROM audit_events WHERE tool_request_id = ? AND event_type = ?")
                .params(id, event).query(Integer.class).single();
    }

    // Local opt-in fixture. New test owner and browser profile, no production vault or model.
    @Test
    @EnabledIfEnvironmentVariable(named="NEXA_TRIAL_BROWSER",matches="edge|brave")
    @org.junit.jupiter.api.Timeout(130)
    void pairedBrowserReceiptsAcrossServer() throws Exception {
        var browser = System.getenv("NEXA_TRIAL_BROWSER");
        var device = pair();
        String policy = "/devices/" + device.id() + "/permissions/personal_tab/policy";
        assertEquals(200, owner.mutate("PUT", policy, Map.of("mode","ALWAYS_ASK"), null).statusCode());
        try (var socket = connect(device, List.of("personal_tab"))) {
            var denied = create(Map.of("deviceId",device.id(),"toolCode","personal_tab",
                    "arguments",Map.of("browser",browser,"action","focus_playing")), UUID.randomUUID());
            assertEquals(201, denied.statusCode());
            assertEquals(200, decide(body(denied), false).statusCode());
            assertNull(socket.frames.poll(300,TimeUnit.MILLISECONDS));
            var builder = new ProcessBuilder("node","tests/e2e/playing-bridge.cjs",browser,
                    System.getenv("NEXA_TRIAL_EXE"),"--server").directory(new java.io.File("..").getCanonicalFile())
                    .redirectError(ProcessBuilder.Redirect.INHERIT);
            var env = builder.environment();
            env.keySet().removeIf(k -> !java.util.Set.of("JAVA_HOME","NODE_PATH","PATH","TEMP","TMP","SYSTEMROOT",
                    "WINDIR","PROGRAMFILES","PROGRAMFILES(X86)","USERPROFILE","LOCALAPPDATA","APPDATA","COMSPEC",
                    "PATHEXT","PROGRAMDATA").contains(k.toUpperCase(java.util.Locale.ROOT)));
            env.put("CLASSPATH", java.util.Objects.requireNonNull(System.getenv("NEXA_TRIAL_AGENT_CP")));
            socket.ignoreHeartbeatAcks = true;
            var heartbeat = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            var sequence = new java.util.concurrent.atomic.AtomicLong();
            var child = builder.start();
            heartbeat.scheduleAtFixedRate(() -> {
                try {
                    socket.send(new AgentProtocol.Heartbeat(sequence.incrementAndGet(), java.time.Instant.now().toString()));
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }, 0, AgentProtocol.HEARTBEAT_SECONDS, TimeUnit.SECONDS);
            try(var fromBrowser = child.inputReader(); var toBrowser = child.outputWriter()) {
                for(String action : List.of("focus_playing","focus","pin","unpin","mute","unmute",
                        "focus_playing","focus_playing_youtube","pause","resume","speed_up","speed_down","quieter","louder")) {
                    assertEquals("ASK "+action,fromBrowser.readLine());
                    var args = new java.util.HashMap<>(Map.of("browser", browser, "action", action));
                    if(action.matches("focus|pin|unpin|mute|unmute")) args.put("query","Alpha");
                    var created = create(Map.of("deviceId",device.id(),"toolCode","personal_tab","arguments",args), UUID.randomUUID());
                    assertEquals(201,created.statusCode(),action);
                    var request = body(created);
                    assertNull(socket.frames.poll(80,TimeUnit.MILLISECONDS));
                    assertEquals(200,decide(request,true).statusCode());
                    var job=assertInstanceOf(ToolProtocol.Execute.class,socket.frames.poll(5,TimeUnit.SECONDS));
                    assertEquals(id(request),job.requestId());
                    assertEquals("personal_tab",job.toolCode());
                    assertEquals(args,job.arguments());
                    socket.send(new ToolProtocol.Accepted(job.requestId()));
                    toBrowser.write(job.arguments().get("action")+"\n");
                    toBrowser.flush();
                    var output=JSON.readTree(fromBrowser.readLine());
                    assertEquals("verified",output.path("state").asText());
                    socket.send(new ToolProtocol.Result(job.requestId(),new ToolProtocol.Output(output),null));
                    awaitStatus(job.requestId(),"SUCCEEDED",5);
                }
                assertTrue(child.waitFor(12,TimeUnit.SECONDS));
                assertEquals(0,child.exitValue());
            } finally { heartbeat.shutdownNow(); child.destroyForcibly(); }
        }
    }


    private Device pair() throws Exception {
        var code = body(owner.mutate("POST", "/devices/pair/start", null, null)).get("code").asText();
        var response = owner.send("POST", "/agent/pair", Map.of("code", code, "name", "Windows test"), null, null)
                .get(6, TimeUnit.SECONDS);
        assertEquals(201, response.statusCode());
        var json = body(response);
        var device = new Device(UUID.fromString(json.get("deviceId").asText()), json.get("credential").asText());
        assertEquals(200, owner.mutate("PUT", "/devices/" + device.id() + "/permissions/" + CODE,
                Map.of("allowed", false), null).statusCode());
        return device;
    }

    private void allow(Device device) throws Exception {
        assertEquals(200, owner.mutate("PUT", "/devices/" + device.id() + "/permissions/" + CODE,
                Map.of("allowed", true), null).statusCode());
    }

    private JsonNode create(Device device, UUID key) throws Exception {
        var response = create(request(device), key);
        assertEquals(201, response.statusCode(), response::body);
        return body(response);
    }

    private HttpResponse<String> create(Map<String, ?> input, UUID key) throws Exception {
        return owner.mutate("POST", "/tool-requests", input, key);
    }

    private static Map<String, ?> request(Device device) {
        return Map.of("deviceId", device.id(), "toolCode", CODE, "arguments", ToolProtocol.NOTEPAD_ARGUMENTS);
    }

    private HttpResponse<String> decide(JsonNode request, boolean allow) throws Exception {
        return owner.mutate("POST", approvalPath(request, allow), null, null);
    }

    private static String approvalPath(JsonNode request, boolean allow) {
        return "/approvals/" + request.get("approval").get("id").asText() + (allow ? "/approve" : "/deny");
    }

    private JsonNode detail(UUID id) throws Exception {
        return body(owner.get("/tool-requests/" + id));
    }

    private String status(UUID id) throws Exception {
        return detail(id).get("status").asText();
    }

    private void awaitStatus(UUID id, String expected, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        do {
            if (expected.equals(status(id))) {
                return;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        assertEquals(expected, status(id));
    }

    private void awaitDevice(UUID id, String expected) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            var state = body(owner.get("/devices/" + id + "/status")).get("status").asText();
            if (expected.equals(state)) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Device did not become " + expected);
    }

    private Probe connect(Device device) throws Exception {
        return connect(device, List.of(CODE));
    }

    private Probe connect(Device device, List<String> capabilities) throws Exception {
        var probe = new Probe();
        probe.socket = owner.http.newWebSocketBuilder().header("Authorization", "Bearer " + device.credential())
                .connectTimeout(Duration.ofSeconds(4))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/agent"), probe).get(5, TimeUnit.SECONDS);
        probe.send(new AgentProtocol.Hello("0.0.1", "Windows", capabilities));
        awaitDevice(device.id(), "ONLINE");
        return probe;
    }

    private static UUID id(JsonNode request) {
        return UUID.fromString(request.get("id").asText());
    }

    private static JsonNode body(HttpResponse<String> response) throws Exception {
        return JSON.readTree(response.body());
    }

    private record Device(UUID id, String credential) {
        @Override public String toString() { return "Device[id=" + id + "]"; }
    }

    private record Csrf(String header, String token) {
    }

    private final class Browser implements AutoCloseable {
        final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(4)).build();

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null, null).get(6, TimeUnit.SECONDS);
        }

        HttpResponse<String> mutate(String method, String path, Map<String, ?> input, UUID key) throws Exception {
            return send(method, path, input, key, csrf()).get(6, TimeUnit.SECONDS);
        }

        Csrf csrf() throws Exception {
            var response = get("/auth/csrf");
            assertEquals(200, response.statusCode());
            var json = body(response);
            return new Csrf(json.get("headerName").asText(), json.get("token").asText());
        }

        CompletableFuture<HttpResponse<String>> send(String method, String path, Map<String, ?> input, UUID key,
                Csrf csrf) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .timeout(Duration.ofSeconds(5));
            if (key != null) {
                request.header("Idempotency-Key", key.toString());
            }
            if (csrf != null) {
                request.header(csrf.header(), csrf.token());
            }
            if (input != null) {
                request.header("Content-Type", "application/json");
            }
            return http.sendAsync(request.method(method, input == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input))).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        @Override public void close() { http.close(); }
    }

    private static final class Probe implements WebSocket.Listener, AutoCloseable {
        final LinkedBlockingQueue<Message> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final StringBuilder fragments = new StringBuilder();
        WebSocket socket;

        volatile boolean ignoreHeartbeatAcks;
        synchronized void send(Message message) throws Exception {
            socket.sendText(JSON.writeValueAsString(message), true).get(3, TimeUnit.SECONDS);
        }

        void disconnect() throws Exception {
            if (!socket.isOutputClosed()) {
                socket.sendClose(1000, "test done").get(3, TimeUnit.SECONDS);
            }
        }

        @Override public void close() { socket.abort(); }

        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override
        public CompletableFuture<?> onText(WebSocket socket, CharSequence chunk, boolean last) {
            fragments.append(chunk);
            if (last) {
                try {
                    Message frame = JSON.readValue(fragments.toString(), Message.class);
                    if (!ignoreHeartbeatAcks || !(frame instanceof AgentProtocol.HeartbeatAck)) frames.add(frame);
                    fragments.setLength(0);
                } catch (Exception invalid) {
                    closed.completeExceptionally(invalid);
                }
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<?> onClose(WebSocket socket, int status, String reason) {
            closed.complete(status);
            return CompletableFuture.completedFuture(null);
        }

        @Override public void onError(WebSocket socket, Throwable error) { closed.completeExceptionally(error); }
    }
}
