package dev.jarvis.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.AgentProtocol.Heartbeat;
import dev.jarvis.shared.protocol.AgentProtocol.HeartbeatAck;
import dev.jarvis.shared.protocol.AgentProtocol.Hello;
import dev.jarvis.shared.protocol.AgentProtocol.Message;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Session01IntegrationTest {

    private static final String SCHEMA = "s01_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String OWNER = "local-owner";
    private static final String API = "/api/v1";
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        properties.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @Test
    @Order(1)
    void ownerSetupIsAtomicAndLoginRotatesSessionAndCsrf() throws Exception {
        try (var first = new Client(); var second = new Client()) {
            assertFalse(body(first.get("/setup/status")).get("configured").asBoolean());
            assertEquals(401, first.get("/devices").statusCode());
            assertEquals(401, first.get("/devices/events").statusCode());
            assertEquals(401, first.get("/auth/me").statusCode());
            Csrf firstToken = first.csrf();
            Csrf secondToken = second.csrf();
            assertEquals(403, first.send("POST", "/setup/owner", credentials(PASSWORD), null).statusCode());
            assertTrue(firstToken.cookie().contains("HttpOnly"));
            assertTrue(firstToken.cookie().contains("SameSite=Strict"));

            var left = first.sendAsync("POST", "/setup/owner", credentials(PASSWORD), firstToken);
            var right = second.sendAsync("POST", "/setup/owner", credentials(PASSWORD), secondToken);
            assertEquals(List.of(201, 409), List.of(left.get().statusCode(), right.get().statusCode())
                    .stream().sorted().toList());
            assertTrue(body(first.get("/setup/status")).get("configured").asBoolean());
            assertEquals(1, jdbc.sql("SELECT count(*) FROM users").query(Integer.class).single());
            assertTrue(jdbc.sql("SELECT password_hash LIKE '$2a$12$%' FROM users").query(Boolean.class).single());
            assertEquals(409, first.send("POST", "/setup/owner", credentials(PASSWORD), firstToken).statusCode());
            assertEquals(401, first.send("POST", "/auth/login", credentials(UUID.randomUUID().toString()), firstToken)
                    .statusCode());

            var login = first.send("POST", "/auth/login", credentials(PASSWORD), firstToken);
            assertEquals(200, login.statusCode());
            assertFalse(login.body().contains("password"));
            String rotated = login.headers().firstValue("Set-Cookie").orElseThrow();
            assertNotEquals(cookieValue(firstToken.cookie()), cookieValue(rotated));
            assertEquals(OWNER, body(first.get("/auth/me")).get("username").asText());
            assertEquals(403, first.send("POST", "/devices/pair/start", null, firstToken).statusCode());
            assertEquals(403, first.http.send(first.request("/devices").header("Origin", "http://evil.example").build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(403, first.send("POST", "/auth/logout", null, null).statusCode());
            assertEquals(204, first.send("POST", "/auth/logout", null, first.csrf()).statusCode());
            assertEquals(401, first.get("/auth/me").statusCode());
        }
    }

    @Test
    @Order(2)
    void pairingHandlesWrongExpiredRotatedUsedAndConcurrentCodes() throws Exception {
        try (var owner = new Client(); var agent = new Client()) {
            owner.login();
            String expired = owner.code();
            assertTrue(jdbc.sql("SELECT length(code_hash) = 64 FROM device_pairing_codes").query(Boolean.class).single());
            jdbc.sql("""
                    UPDATE device_pairing_codes
                    SET created_at = clock_timestamp() - interval '6 minutes',
                        expires_at = clock_timestamp() - interval '1 second'
                    """).update();
            assertEquals(401, agent.pair(expired).statusCode());
            assertEquals(401, agent.pair("!invalid").statusCode());

            String rotated = owner.code();
            String valid = owner.code();
            assertEquals(401, agent.pair(rotated).statusCode());
            assertEquals(403, agent.http.send(agent.request("/agent/pair")
                    .header("Origin", "http://127.0.0.1:4200")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(pairBody(valid))).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            var paired = agent.pair(valid);
            assertEquals(201, paired.statusCode());
            String credential = body(paired).get("credential").asText();
            assertTrue(credential.matches("[A-Za-z0-9_-]{43}"));
            assertTrue(jdbc.sql("SELECT length(credential_hash) = 64 AND credential_hash <> ? FROM devices")
                    .param(credential).query(Boolean.class).single());
            assertEquals(401, agent.pair(valid).statusCode());

            String racing = owner.code();
            var first = agent.sendAsync("POST", "/agent/pair", pairBody(racing), null);
            var second = agent.sendAsync("POST", "/agent/pair", pairBody(racing), null);
            assertEquals(List.of(201, 401), List.of(first.get().statusCode(), second.get().statusCode())
                    .stream().sorted().toList());
            assertEquals(2, jdbc.sql("SELECT count(*) FROM devices").query(Integer.class).single());
            assertFalse(owner.get("/devices").body().contains("credential"));
        }
    }

    @Test
    @Order(3)
    void realWebSocketRequiresCredentialAndTracksHeartbeatReconnectTimeoutAndRevocation() throws Exception {
        try (var owner = new Client(); var agent = new Client()) {
            owner.login();
            var paired = agent.pair(owner.code());
            assertEquals(201, paired.statusCode());
            var device = body(paired);
            String id = device.get("deviceId").asText();
            String credential = device.get("credential").asText();

            rejectHandshake(agent, null, "", 401);
            rejectHandshake(agent, credential, "?anything=1", 403);
            var first = new SocketListener();
            WebSocket initial = socket(agent, credential, "", first).get(6, TimeUnit.SECONDS);
            try {
                assertEquals("OFFLINE", owner.status(id));
                online(initial, first, 1);
                await(() -> "ONLINE".equals(owner.status(id)), Duration.ofSeconds(4));
                var status = body(owner.get("/devices/" + id + "/status"));
                assertEquals("0.0.1", status.get("version").asText());
                assertFalse(status.get("lastHeartbeatAt").isNull());
                initial.sendClose(1000, "test disconnect").get(3, TimeUnit.SECONDS);
                await(() -> "OFFLINE".equals(owner.status(id)), Duration.ofSeconds(5));
            } finally {
                initial.abort();
            }

            var second = new SocketListener();
            WebSocket reconnected = socket(agent, credential, "", second).get(6, TimeUnit.SECONDS);
            try {
                online(reconnected, second, 1);
                await(() -> "ONLINE".equals(owner.status(id)), Duration.ofSeconds(4));
                assertEquals(4008, second.closed.get(20, TimeUnit.SECONDS));
                await(() -> "OFFLINE".equals(owner.status(id)), Duration.ofSeconds(4));
            } finally {
                reconnected.abort();
            }

            var third = new SocketListener();
            WebSocket revoked = socket(agent, credential, "", third).get(6, TimeUnit.SECONDS);
            try {
                online(revoked, third, 1);
                assertEquals(403, owner.send("DELETE", "/devices/" + id, null, null).statusCode());
                assertEquals(204, owner.send("DELETE", "/devices/" + id, null, owner.csrf()).statusCode());
                assertEquals(AgentProtocol.REVOKED, third.closed.get(5, TimeUnit.SECONDS));
                assertEquals("REVOKED", owner.status(id));
                rejectHandshake(agent, credential, "", 401);
                assertEquals(1, jdbc.sql("""
                        SELECT count(*) FROM audit_events WHERE event_type = 'DEVICE_REVOKED' AND device_id = ?
                        """).param(UUID.fromString(id)).query(Integer.class).single());
                assertEquals(1, jdbc.sql("""
                        SELECT count(*) FROM audit_events WHERE event_type = 'AGENT_TIMED_OUT' AND device_id = ?
                        """).param(UUID.fromString(id)).query(Integer.class).single());
            } finally {
                revoked.abort();
            }
        }
    }

    @Test
    @Order(4)
    void throttlesInvalidAttempts() throws Exception {
        try (var browser = new Client(); var agent = new Client()) {
            Csrf csrf = browser.csrf();
            boolean loginThrottled = false;
            for (int attempt = 0; attempt < 9; attempt++) {
                int status = browser.send("POST", "/auth/login", credentials(UUID.randomUUID().toString()), csrf)
                        .statusCode();
                assertTrue(status == 401 || status == 429);
                loginThrottled |= status == 429;
            }
            assertTrue(loginThrottled);
            boolean pairingThrottled = false;
            for (int attempt = 0; attempt < 13; attempt++) {
                int status = agent.pair("!invalid").statusCode();
                assertTrue(status == 401 || status == 429);
                pairingThrottled |= status == 429;
            }
            assertTrue(pairingThrottled);
        }
    }

    private static void online(WebSocket socket, SocketListener listener, long sequence) throws Exception {
        socket.sendText(JSON.writeValueAsString(new Hello("0.0.1", "Windows", List.of())), true)
                .get(3, TimeUnit.SECONDS);
        socket.sendText(JSON.writeValueAsString(new Heartbeat(sequence, Instant.now().toString())), true)
                .get(3, TimeUnit.SECONDS);
        String response = listener.messages.poll(5, TimeUnit.SECONDS);
        assertNotNull(response, "No acknowledgement from server");
        var ack = assertInstanceOf(HeartbeatAck.class, JSON.readValue(response, Message.class));
        assertEquals(sequence, ack.sequence());
    }

    private void rejectHandshake(Client agent, String credential, String suffix, int expected) {
        var failure = assertThrows(ExecutionException.class,
                () -> socket(agent, credential, suffix, new SocketListener()).get(6, TimeUnit.SECONDS));
        assertEquals(expected, assertInstanceOf(WebSocketHandshakeException.class, failure.getCause())
                .getResponse().statusCode());
    }

    private CompletableFuture<WebSocket> socket(Client agent, String credential, String suffix, SocketListener listener) {
        var builder = agent.http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(4));
        if (credential != null) {
            builder.header("Authorization", "Bearer " + credential);
        }
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/agent" + suffix), listener);
    }

    private static void await(BooleanSupplier predicate, Duration timeout) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        do {
            if (predicate.getAsBoolean()) {
                return;
            }
            Thread.sleep(150);
        } while (System.nanoTime() - end < 0);
        fail("Timed out waiting for device status");
    }

    private static String credentials(String password) throws Exception {
        return JSON.writeValueAsString(Map.of("username", OWNER, "password", password));
    }

    private static String pairBody(String code) throws Exception {
        return JSON.writeValueAsString(Map.of("name", "Windows Integration Test", "code", code));
    }

    private static JsonNode body(HttpResponse<String> response) throws Exception {
        return JSON.readTree(response.body());
    }

    private static String cookieValue(String cookie) {
        return cookie.split(";", 2)[0];
    }

    private record Csrf(String header, String token, String cookie) {
    }

    private final class Client implements AutoCloseable {
        final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(4)).build();

        HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + API + path))
                    .timeout(Duration.ofSeconds(8));
        }

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null);
        }

        HttpResponse<String> send(String method, String path, String data, Csrf csrf) throws Exception {
            return sendAsync(method, path, data, csrf).get(10, TimeUnit.SECONDS);
        }

        CompletableFuture<HttpResponse<String>> sendAsync(String method, String path, String data, Csrf csrf) {
            var builder = request(path);
            if (data != null) {
                builder.header("Content-Type", "application/json");
            }
            if (csrf != null) {
                builder.header(csrf.header(), csrf.token());
            }
            return http.sendAsync(builder.method(method, data == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(data)).build(), HttpResponse.BodyHandlers.ofString());
        }

        Csrf csrf() throws Exception {
            var response = get("/auth/csrf");
            assertEquals(200, response.statusCode());
            var parsed = body(response);
            return new Csrf(parsed.get("headerName").asText(), parsed.get("token").asText(),
                    response.headers().firstValue("Set-Cookie").orElse(""));
        }

        void login() throws Exception {
            assertEquals(200, send("POST", "/auth/login", credentials(PASSWORD), csrf()).statusCode());
        }

        String code() throws Exception {
            var result = send("POST", "/devices/pair/start", null, csrf());
            assertEquals(201, result.statusCode());
            return body(result).get("code").asText();
        }

        HttpResponse<String> pair(String code) throws Exception {
            return send("POST", "/agent/pair", pairBody(code), null);
        }

        String status(String id) {
            try {
                return body(get("/devices/" + id + "/status")).get("status").asText();
            } catch (Exception exception) {
                throw new AssertionError("Could not read device status", exception);
            }
        }

        @Override
        public void close() {
            http.close();
        }
    }

    private static final class SocketListener implements WebSocket.Listener {
        final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket socket) {
            socket.request(1);
        }

        @Override
        public CompletableFuture<?> onText(WebSocket socket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                messages.add(buffer.toString());
                buffer.setLength(0);
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<?> onClose(WebSocket socket, int statusCode, String reason) {
            closed.complete(statusCode);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            closed.completeExceptionally(error);
        }
    }
}
