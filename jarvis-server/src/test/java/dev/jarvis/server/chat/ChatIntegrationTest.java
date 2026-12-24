package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(classes = JarvisServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"jarvis.ai.limits.cloud-requests-per-minute=60", "jarvis.ai.limits.cloud-tokens-per-day=1000000"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChatIntegrationTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final String SCHEMA = "s03_" + UUID.randomUUID().toString().replace("-", "");
    private static final String CODE = ToolProtocol.OPEN_APPLICATION;

    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @Autowired ChatStore store;
    @Autowired dev.jarvis.server.tools.ToolRegistry toolRegistry;
    @MockitoBean DeepSeekCloudProvider deepseek;
    @MockitoSpyBean dev.jarvis.server.devices.VoiceBridge voice;
    @MockitoSpyBean dev.jarvis.server.tools.ApplicationCatalog applications;

    private Browser owner;
    private Device sharedHotfixDevice;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @BeforeAll void setupOwner() throws Exception {
        owner = new Browser();
        var credentials = Map.of("username", "chat-owner", "password", UUID.randomUUID().toString());
        assertEquals(201, owner.mutate("POST", "/setup/owner", credentials, null).statusCode());
        assertEquals(200, owner.mutate("POST", "/auth/login", credentials, null).statusCode());
    }

    @BeforeEach void nativeFixture() throws Exception {
        when(deepseek.status(anyString())).thenAnswer(call -> new AiProvider.Status("deepseek",call.getArgument(0),true,null));
        when(deepseek.buildNativeRequest(anyList(),anySet())).thenReturn(JSON.createObjectNode());
        when(deepseek.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Fixture conversation reply",List.of(),null,"stop"));
    }
    @Test void persistentConsentIsOwnerProviderScopedAndRevocable()throws Exception{
        var ownerId=id(body(owner.get("/auth/me")));
        var service=new CloudConsents(jdbc);
        try {
            assertEquals(400,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","stale","dataScope",CloudConsents.SCOPE),null).statusCode());
            assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion",CloudConsents.POLICY,"dataScope",CloudConsents.SCOPE),null).statusCode());
            assertEquals(CloudConsents.Mode.ALWAYS,service.authorize(ownerId,"deepseek",false).mode());
            assertThrows(ResponseStatusException.class,()->service.authorize(ownerId,"groq",false));
            service.update(ownerId,"deepseek",CloudConsents.Mode.NEVER,CloudConsents.POLICY,CloudConsents.SCOPE);
            assertThrows(ResponseStatusException.class,()->service.authorize(ownerId,"deepseek",true));
            assertTrue(jdbc.sql("SELECT count(*) FROM owner_cloud_consent_audit WHERE owner_id=?").param(ownerId).query(Integer.class).single()>=2);
        } finally {service.update(ownerId,"deepseek",CloudConsents.Mode.ASK,CloudConsents.POLICY,CloudConsents.SCOPE);}
    }

    @Test void voiceFinalReplayProducesOneTurnAcrossConcurrentRequests()throws Exception{
        var device=pair();UUID ownerId=id(body(owner.get("/auth/me"))),session=UUID.randomUUID();
        var finalView=new dev.jarvis.server.devices.VoiceBridge.View(device.id(),session,"FINAL","Fixture voice turn",System.currentTimeMillis());
        doReturn(finalView).when(voice).requireFinal(ownerId,device.id(),session);
        var request=Map.of("id",session,"provider","deepseek","model",DeepSeekCloudProvider.MODEL,"cloudConsent",true);
        String endpoint="/voice/devices/"+device.id()+"/submit";
        try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->body(owner.mutate("POST",endpoint,request,null)));
            var two=pool.submit(()->body(owner.mutate("POST",endpoint,request,null)));
            var first=one.get();var second=two.get();assertEquals(first.path("turn").path("id"),second.path("turn").path("id"));
            UUID conversation=UUID.fromString(first.path("conversation").asText()),turn=UUID.fromString(first.path("turn").path("id").asText());
            waitFor(conversation,turn,"SUCCEEDED");
            assertEquals(1,jdbc.sql("SELECT count(*) FROM messages WHERE request_id=? AND kind='USER'").param(turn).query(Integer.class).single());
            assertEquals(1,jdbc.sql("SELECT count(*) FROM voice_submissions WHERE owner_id=? AND session_id=?").params(ownerId,session).query(Integer.class).single());
            assertEquals(204,owner.mutate("DELETE","/conversations/"+conversation,null,null).statusCode());
            assertEquals(410,owner.mutate("POST",endpoint,request,null).statusCode());
        }
    }
    @Test void consentRevisionRevokesAnAlreadyAuthorizedRequest()throws Exception{
        var ownerId=id(body(owner.get("/auth/me")));var service=new CloudConsents(jdbc);
        try{
            service.update(ownerId,"deepseek",CloudConsents.Mode.ALWAYS,CloudConsents.POLICY,CloudConsents.SCOPE);
            var conversation=conversation("Consent revision");var turn=send(conversation,Map.of("content","Consent fixture","provider","deepseek","cloudConsent",false),UUID.randomUUID());
            UUID request=id(turn);assertTrue(service.valid(request));
            service.update(ownerId,"deepseek",CloudConsents.Mode.NEVER,CloudConsents.POLICY,CloudConsents.SCOPE);
            assertFalse(service.valid(request));
        }finally{service.update(ownerId,"deepseek",CloudConsents.Mode.ASK,CloudConsents.POLICY,CloudConsents.SCOPE);}
    }
    @AfterAll void closeOwner() { if(owner!=null) owner.close(); }
    @Test void catalogExposesOnlyDeepSeekAndRetiredProvidersCannotAuthorize() throws Exception {
        var catalog=body(owner.get("/ai/providers/status"));
        assertEquals("deepseek",catalog.path("defaultProvider").asText());
        assertEquals(1,catalog.path("providers").size());
        var c=conversation("Retired provider test");
        for(var provider:List.of("qwen","gemini","groq","openrouter","mock"))
            assertEquals(400,owner.mutate("POST",path(c),Map.of("content","Synthetic greeting","provider",provider,"cloudConsent",true),UUID.randomUUID()).statusCode());
    }
    private UUID conversation(String title) throws Exception {
        var response = owner.mutate("POST", "/conversations", Map.of("title", title), null);
        assertEquals(201, response.statusCode());
        return id(body(response));
    }

    private JsonNode send(UUID conversation, Map<String, ?> input, UUID key) throws Exception {
        var response = owner.mutate("POST", path(conversation), input, key);
        assertEquals(202, response.statusCode(), response::body);
        return body(response);
    }

    private JsonNode waitFor(UUID conversation, UUID turnId, String status) throws Exception {
        String observed = "";
        for (int attempt = 0; attempt < 65; attempt++) {
            for (JsonNode turn : body(owner.get(path(conversation)))) {
                if (id(turn).equals(turnId)) {
                    observed = turn.get("status").asText();
                    if (status.equals(observed)) return turn;
                }
            }
            Thread.sleep(100);
        }
        return fail("Expected " + status + ", last status was " + observed);
    }

    private Device pair() throws Exception {
        String code = body(owner.mutate("POST", "/devices/pair/start", null, null)).get("code").asText();
        var result = owner.send("POST", "/agent/pair", Map.of("code", code, "name", "Chat test agent"), null, null);
        assertEquals(201, result.statusCode());
        var json = body(result);
        UUID id = UUID.fromString(json.get("deviceId").asText());
        assertEquals(200, owner.mutate("PUT", "/devices/" + id + "/permissions/" + CODE,
                Map.of("allowed", true), null).statusCode());
        return new Device(id, json.get("credential").asText());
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
        for (int attempt = 0; attempt < 25; attempt++) {
            if ("ONLINE".equals(body(owner.get("/devices/" + device.id() + "/status")).get("status").asText())) {
                probe.startHeartbeat();
                return probe;
            }
            Thread.sleep(100);
        }
        probe.close();
        return fail("Agent did not become online");
    }

    private static String approval(JsonNode turn, String decision) {
        return "/approvals/" + turn.path("tool").path("approval").get("id").asText() + "/" + decision;
    }

    private static String path(UUID id) {
        return "/conversations/" + id + "/messages";
    }

    private static UUID id(JsonNode json) {
        return UUID.fromString(json.get("id").asText());
    }

    private static JsonNode body(HttpResponse<String> response) throws Exception {
        return JSON.readTree(response.body());
    }

    private record Device(UUID id, String credential) {
        @Override public String toString() { return "Device[id=" + id + "]"; }
    }

    private final class Browser implements AutoCloseable {
        final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(4)).build();

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null, null);
        }

        HttpResponse<String> mutate(String method, String path, Map<String, ?> input, UUID key) throws Exception {
            return send(method, path, input, key, body(get("/auth/csrf")));
        }

        HttpResponse<String> send(String method, String path, Map<String, ?> input, UUID key, JsonNode csrf) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .timeout(Duration.ofSeconds(5));
            if (key != null) builder.header("Idempotency-Key", key.toString());
            if (csrf != null) builder.header(csrf.get("headerName").asText(), csrf.get("token").asText());
            if (input != null) builder.header("Content-Type", "application/json");
            return http.send(builder.method(method, input == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input))).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        @Override public void close() { http.close(); }
    }

    private static final class Probe implements WebSocket.Listener, AutoCloseable {
        final LinkedBlockingQueue<AgentProtocol.Message> frames = new LinkedBlockingQueue<>();
        final StringBuilder text = new StringBuilder();
        final java.util.concurrent.atomic.AtomicLong heartbeatSeq = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.ScheduledExecutorService heartbeat;
        WebSocket socket;

        synchronized void send(AgentProtocol.Message frame) throws Exception {
            socket.sendText(JSON.writeValueAsString(frame), true).get(3, TimeUnit.SECONDS);
        }

        void startHeartbeat() {
            heartbeat = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            heartbeat.scheduleAtFixedRate(() -> {
                try {
                    send(new AgentProtocol.Heartbeat(heartbeatSeq.incrementAndGet(), java.time.Instant.now().toString()));
                } catch (Exception ignored) {
                }
            }, AgentProtocol.HEARTBEAT_SECONDS, AgentProtocol.HEARTBEAT_SECONDS, TimeUnit.SECONDS);
        }

        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override public java.util.concurrent.CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                try {
                    var parsed = JSON.readValue(text.toString(), AgentProtocol.Message.class);
                    if (!(parsed instanceof AgentProtocol.HeartbeatAck)) {
                        frames.add(parsed);
                    }
                    text.setLength(0);
                } catch (java.io.IOException invalid) {
                    socket.abort();
                }
            }
            socket.request(1);
            return null;
        }

        @Override public void close() {
            if (heartbeat != null) heartbeat.shutdownNow();
            socket.abort();
        }
    }
}
