package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.agent.connection.AgentConnection;
import dev.jarvis.agent.tools.ToolRunner;
import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.devices.DeviceStore;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Real loopback integration test (0 DeepSeek / 0 cloud outbound):
 * Drives REAL Server (AgentPayloadController, LargePayloadStore, AgentConnections /ws/agent,
 * ToolDispatcher, LoopCoordinator, DeviceStore, PostgreSQL) <-> REAL AgentConnection <-> ToolRunner
 * <-> WindowsTools <-> WindowsVisionCapture <-> LargePayloadClient using the PRODUCTION uploader
 * wired by AgentConnection.connect() (NO configureLocalSink, NO mocked AgentConnections).
 */
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(classes = JarvisServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"nexa.agent.loop.enabled=true", "jarvis.ai.limits.cloud-requests-per-minute=60", "spring.datasource.hikari.maximum-pool-size=3"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VisionLoopbackUploadIntegrationTest {

    private static final String SCHEMA = "visloop_" + UUID.randomUUID().toString().replace("-", "");
    private static final UUID OWNER = UUID.randomUUID();
    private static final Path REPORT_LOG = Path.of(System.getProperty(
            "nexa.vision.loopback.log",
            "D:\\jarvis\\.local\\nexa-1134-fixes-20261223\\loopback-upload.log"));
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        String url = System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        r.add("spring.datasource.username", () -> System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password", () -> System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @LocalServerPort int port;
    @Autowired JdbcClient jdbc;
    @Autowired DeviceStore devices;
    @Autowired AgentConnections connections;
    @Autowired LoopStore store;
    @Autowired LoopCoordinator loop;
    @Autowired ChatStore chats;
    @Autowired CloudConsents consents;
    @Autowired ToolHistory history;
    @Autowired LargePayloadStore payloads;
    @Autowired ExecutionModeRegistry executionModes;
    @Autowired PlatformTransactionManager tm;
    @Autowired ApplicationContext app;
    @Autowired ObjectMapper json;
    @MockitoBean DeepSeekCloudProvider provider;
    @MockitoBean AiWorker worker;

    private TransactionTemplate tx;
    private UUID conversation;
    private Object realDispatcher;

    @BeforeAll
    void init() throws Exception {
        Files.createDirectories(REPORT_LOG.getParent());
        LOG.clear();
        LOG.add(Instant.now() + " SUITE_START mode=REAL_LOOPBACK_ZERO_CLOUD schema=" + SCHEMA);
    }

    @AfterAll
    void flushLog() throws Exception {
        Files.write(REPORT_LOG, LOG);
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(tm);
        realDispatcher = app.getBean("toolDispatcher");
        // Background ticks would take requests from a test tick, and call the mocks while a test is stubbing them.
        app.getBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class)
                .getScheduledTasks().forEach(org.springframework.scheduling.config.ScheduledTask::cancel);
        ReflectionTestUtils.setField(realDispatcher, "ready", false);
        reset(provider);
        jdbc.sql("DELETE FROM device_execution_fences").update();
        conversation = UUID.randomUUID();
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'visloop-owner','synthetic') ON CONFLICT(id) DO NOTHING")
                .param(OWNER).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Vision Loopback Upload')")
                .params(conversation, OWNER).update();
        consents.update(OWNER, "deepseek", CloudConsents.Mode.ALWAYS, CloudConsents.POLICY, CloudConsents.SCOPE);
        executionModes.set(OWNER, "DRIVE");
        when(provider.buildNativeRequest(anyList(), anySet()))
                .thenAnswer(c -> json.createObjectNode().set("messages", json.valueToTree(c.getArgument(0))));
    }

    private AgentProtocol.PairResponse pairDevice(String name) {
        Object code = devices.createCode(OWNER);
        String rawCode = (String) ReflectionTestUtils.invokeMethod(code, "code");
        var pair = devices.pair(rawCode.replace("-", ""), name).orElseThrow();
        jdbc.sql("INSERT INTO tool_permissions(id,device_id,tool_id,allowed) SELECT gen_random_uuid(),?,id,true FROM tools WHERE code='window_vision_read'")
                .param(pair.deviceId()).update();
        jdbc.sql("INSERT INTO app_metadata(metadata_key,metadata_value) VALUES (?,'true')")
                .param("ai_auto_approve:" + pair.deviceId()).update();
        return pair;
    }

    private byte[] tinyJpeg() throws Exception {
        BufferedImage img = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(15, 130, 210));
        g.fillRect(0, 0, 32, 24);
        g.dispose();
        var baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpg", baos));
        return baos.toByteArray();
    }

    private void injectSyntheticCaptureOnly(Object visionObj, byte[] jpegBytes) throws Exception {
        // Keep the PRODUCTION uploader wired by AgentConnection.connect() completely untouched!
        Class<?> visionClass = visionObj.getClass();
        Class<?> candidateClass = Class.forName("dev.jarvis.agent.tools.WindowsUiaInspector$WindowCandidate");
        Constructor<?> candCtor = candidateClass.getDeclaredConstructor(
                long.class, int.class, long.class, String.class, String.class,
                boolean.class, boolean.class, boolean.class, boolean.class, boolean.class);
        candCtor.setAccessible(true);
        Object fakeWin = candCtor.newInstance(
                7001L, 4321, 1000L, "C:\\Apps\\SampleApp.exe", "Sample Window",
                true, false, false, false, false);

        Class<?> sourceIface = Class.forName("dev.jarvis.agent.tools.WindowsUiaInspector$WindowSource");
        Object fakeSource = Proxy.newProxyInstance(
                sourceIface.getClassLoader(),
                new Class<?>[]{sourceIface},
                (proxy, method, args) -> switch (method.getName()) {
                    case "listTopLevelWindows" -> List.of(fakeWin);
                    case "findWindow" -> (args != null && args.length == 1 && Long.valueOf(7001L).equals(args[0]))
                            ? Optional.of(fakeWin) : Optional.empty();
                    case "foregroundHwnd" -> 7001L;
                    case "desktopShellRole", "desktopShellIdentity" ->
                            Enum.valueOf((Class<Enum>) Class.forName("dev.jarvis.agent.tools.WindowsUiaInspector$ShellRole"), "NONE");
                    case "desktopWindow", "windowBounds" -> Optional.empty();
                    case "windowAtPoint" -> 7001L;
                    default -> null;
                });

        Class<?> frameClass = Class.forName("dev.jarvis.agent.tools.WindowsVisionCapture$CapturedFrame");
        Constructor<?> frameCtor = frameClass.getDeclaredConstructor(byte[].class, int.class, int.class);
        frameCtor.setAccessible(true);

        Class<?> capturerIface = Class.forName("dev.jarvis.agent.tools.WindowsVisionCapture$ScreenCapturer");
        Object fakeCapturer = Proxy.newProxyInstance(
                capturerIface.getClassLoader(),
                new Class<?>[]{capturerIface},
                (proxy, method, args) -> {
                    if ("captureClient".equals(method.getName())) {
                        return frameCtor.newInstance(jpegBytes.clone(), 32, 24);
                    }
                    return null;
                });

        Class<?> privacyIface = Class.forName("dev.jarvis.agent.tools.WindowsVisionCapture$PasswordSurfaceCheck");
        Object fakePrivacy = Proxy.newProxyInstance(
                privacyIface.getClassLoader(),
                new Class<?>[]{privacyIface},
                (proxy, method, args) -> false);

        for (String[] pair : new String[][]{
                {"windowSource", "src"},
                {"capturer", "cap"},
                {"privacyCheck", "priv"},
                {"unlocked", "unl"},
                {"uiaInspector", "null"}}) {
            Field f = visionClass.getDeclaredField(pair[0]);
            f.setAccessible(true);
            switch (pair[1]) {
                case "src" -> f.set(visionObj, fakeSource);
                case "cap" -> f.set(visionObj, fakeCapturer);
                case "priv" -> f.set(visionObj, fakePrivacy);
                case "unl" -> f.set(visionObj, (java.util.function.BooleanSupplier) () -> true);
                case "null" -> f.set(visionObj, null);
            }
        }
    }

    private Object extractVision(AgentConnection agentConn) {
        Object toolRunner = ReflectionTestUtils.getField(agentConn, "tools");
        Object windowsTools = ReflectionTestUtils.getField(toolRunner, "tools");
        return ReflectionTestUtils.getField(windowsTools, "vision");
    }

    private void runDispatcherTick() {
        ReflectionTestUtils.setField(realDispatcher, "ready", true);
        try {
            ReflectionTestUtils.invokeMethod(realDispatcher, "tick");
        } finally {
            ReflectionTestUtils.setField(realDispatcher, "ready", false);
        }
    }

    private UUID startRun(UUID deviceId) {
        return tx.execute(s -> {
            chats.lockOwner(OWNER);
            UUID id = chats.enqueue(conversation, UUID.randomUUID(), "deepseek",
                    DeepSeekCloudProvider.MODEL, deviceId, "Read SampleApp screen", true, null);
            consents.bind(id, consents.get(OWNER, "deepseek").revision());
            loop.create(chats.find(id).orElseThrow());
            return id;
        });
    }

    private void replyVision(String callId, String appName) throws Exception {
        var args = json.createObjectNode().put("app", appName).put("question", "What is on screen?").put("observe_ms", 0);
        var tc = new NativeToolCall(callId, "window_vision_read", args.toString(), args,
                NativeToolSchema.validationError("window_vision_read", args));
        when(provider.requestNative(anyList(), anySet()))
                .thenReturn(new NativeReply("Inspect", List.of(tc), new AiProvider.Usage(10, 5), "tool_calls"));
    }

    private boolean awaitTrue(java.util.function.BooleanSupplier cond, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) return true;
            Thread.sleep(50L);
        }
        return cond.getAsBoolean();
    }

    @Test
    void realAgentConnectionUploadsImageOverAuthenticatedLoopbackAndRevokesAfterCloudStub() throws Exception {
        var pair = pairDevice("LoopbackPC-Valid");
        byte[] jpeg = tinyJpeg();
        var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build();
        var agent = new AgentConnection(http, port, "0.0.1-test", "Windows");
        injectSyntheticCaptureOnly(extractVision(agent), jpeg);

        Thread agentThread = new Thread(() -> {
            try {
                agent.run(pair.credential());
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "test-agent-loopback-valid");
        agentThread.setDaemon(true);
        agentThread.start();
        try {
            assertTrue(awaitTrue(() -> connections.online(pair.deviceId())
                    && connections.toolConnection(pair.deviceId(), "window_vision_read") != null, 10_000),
                    "Real AgentConnection must connect and authenticate over loopback /ws/agent");

            UUID runId = startRun(pair.deviceId());
            replyVision("vis_loopback_ok", "SampleApp");
            loop.process(runId);
            UUID reqId = store.calls(runId).getFirst().request();
            assertNotNull(reqId);
            assertEquals(ToolState.QUEUED, history.get(OWNER, reqId).status());
            String ref = history.get(OWNER, reqId).arguments().path("payload_ref").asText();
            assertTrue(LargePayloadProtocol.validRef(ref));

            // Dispatch via real ToolDispatcher over real WebSocket to real AgentConnection
            runDispatcherTick();

            assertTrue(awaitTrue(() -> history.get(OWNER, reqId).status() == ToolState.SUCCEEDED
                    || history.get(OWNER, reqId).status() == ToolState.FAILED, 10_000),
                    "Agent must complete window_vision_read over real loopback");

            var view = history.get(OWNER, reqId);
            assertEquals(ToolState.SUCCEEDED, view.status(), "Expected SUCCEEDED, got errorCode=" + view.errorCode());
            assertEquals("CAPTURED", view.execution().output().path("status").asText());
            assertEquals(ref, view.execution().output().path("payloadRef").asText());
            assertEquals(LargePayloadProtocol.sha256Hex(jpeg), view.execution().output().path("sha256").asText());

            byte[][] seenBytes = new byte[1][];
            when(provider.describeImage(eq("What is on screen?"), any(byte[].class))).thenAnswer(inv -> {
                seenBytes[0] = ((byte[]) inv.getArgument(1)).clone();
                return new DeepSeekCloudProvider.Description("Loopback JPEG observed.", new AiProvider.Usage(40, 10));
            });

            loop.reconcile();
            verify(provider, times(1)).describeImage(eq("What is on screen?"), any(byte[].class));
            assertArrayEquals(jpeg, seenBytes[0], "Server must pass exact uploaded JPEG bytes to provider");
            assertFalse(payloads.isAllocatedFor(ref, OWNER, pair.deviceId(), runId, "vis_loopback_ok", pair.deviceId() + ":vision"));
            loop.cancel(runId);
            LOG.add(Instant.now() + " LOOPBACK_VALID_PASS status=SUCCEEDED bytes=" + jpeg.length + " cloudStub=1 payloadRevoked=true");
        } finally {
            agent.shutdown();
            agentThread.join(TimeUnit.SECONDS.toMillis(3));
        }
    }

    @Test
    void unconfiguredUploaderReturnsUploadUnconfiguredWithZeroHttpAndZeroCloudCalls() throws Exception {
        byte[] jpeg = tinyJpeg();
        try (var runner = new ToolRunner()) {
            Object windowsTools = ReflectionTestUtils.getField(runner, "tools");
            Object vision = ReflectionTestUtils.getField(windowsTools, "vision");
            injectSyntheticCaptureOnly(vision, jpeg);

            var req = new ToolProtocol.Execute(
                    UUID.randomUUID(),
                    "window_vision_read",
                    Map.of("app", "SampleApp", "question", "Check", "observe_ms", "0",
                            "payload_ref", "pl_0123456789abcdef0123456789abcdef"),
                    Instant.now().plusSeconds(30).toString());
            var result = ReflectionTestUtils.invokeMethod(windowsTools, "run", req,
                    (java.util.function.BooleanSupplier) () -> true,
                    (java.util.function.BooleanSupplier) () -> true);
            var toolRes = (ToolProtocol.Result) result;
            assertNull(toolRes.output());
            assertEquals(ToolProtocol.Error.UPLOAD_UNCONFIGURED, toolRes.errorCode());
            verify(provider, never()).describeImage(anyString(), any());
            LOG.add(Instant.now() + " UNCONFIGURED_UPLOAD_PASS errorCode=UPLOAD_UNCONFIGURED cloudStub=0");
        }
    }

    @Test
    void revokedCredentialReturnsUploadUnauthorizedFromRealServerEndpoint() throws Exception {
        var pair = pairDevice("LoopbackPC-Revoked");
        byte[] jpeg = tinyJpeg();
        var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build();
        try (var runner = new ToolRunner()) {
            Object windowsTools = ReflectionTestUtils.getField(runner, "tools");
            Object vision = ReflectionTestUtils.getField(windowsTools, "vision");
            injectSyntheticCaptureOnly(vision, jpeg);
            runner.configureVisionUpload(http, port, pair::credential);

            String ref = payloads.allocate(OWNER, pair.deviceId(), UUID.randomUUID(), "vis_rev",
                    pair.deviceId() + ":vision", LargePayloadProtocol.Kind.IMAGE, "image/jpeg",
                    1_048_576, Duration.ofSeconds(60)).ref();

            // Revoke credential in real DeviceStore/PostgreSQL BEFORE Agent uploads
            devices.revoke(OWNER, pair.deviceId());

            var req = new ToolProtocol.Execute(
                    UUID.randomUUID(),
                    "window_vision_read",
                    Map.of("app", "SampleApp", "question", "Check", "observe_ms", "0", "payload_ref", ref),
                    Instant.now().plusSeconds(30).toString());
            var toolRes = (ToolProtocol.Result) ReflectionTestUtils.invokeMethod(windowsTools, "run", req,
                    (java.util.function.BooleanSupplier) () -> true,
                    (java.util.function.BooleanSupplier) () -> true);
            assertNull(toolRes.output());
            assertEquals(ToolProtocol.Error.UPLOAD_UNAUTHORIZED, toolRes.errorCode());
            verify(provider, never()).describeImage(anyString(), any());

            // Clearing upload after disconnect reverts cleanly to UPLOAD_UNCONFIGURED
            runner.clearVisionUpload();
            var afterClear = (ToolProtocol.Result) ReflectionTestUtils.invokeMethod(windowsTools, "run", req,
                    (java.util.function.BooleanSupplier) () -> true,
                    (java.util.function.BooleanSupplier) () -> true);
            assertEquals(ToolProtocol.Error.UPLOAD_UNCONFIGURED, afterClear.errorCode());
            LOG.add(Instant.now() + " REVOKED_CREDENTIAL_PASS errorCode=UPLOAD_UNAUTHORIZED afterClear=UPLOAD_UNCONFIGURED cloudStub=0");
        }
    }

    @Test
    void revokedPermitCancelsUploadWithoutSendingBytes() throws Exception {
        var pair = pairDevice("LoopbackPC-Cancel");
        byte[] jpeg = tinyJpeg();
        var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build();
        try (var runner = new ToolRunner()) {
            Object windowsTools = ReflectionTestUtils.getField(runner, "tools");
            Object vision = ReflectionTestUtils.getField(windowsTools, "vision");
            injectSyntheticCaptureOnly(vision, jpeg);
            runner.configureVisionUpload(http, port, pair::credential);

            String ref = payloads.allocate(OWNER, pair.deviceId(), UUID.randomUUID(), "vis_cancel",
                    pair.deviceId() + ":vision", LargePayloadProtocol.Kind.IMAGE, "image/jpeg",
                    1_048_576, Duration.ofSeconds(60)).ref();

            var permit = new AtomicBoolean(false);
            var req = new ToolProtocol.Execute(
                    UUID.randomUUID(),
                    "window_vision_read",
                    Map.of("app", "SampleApp", "question", "Check", "observe_ms", "0", "payload_ref", ref),
                    Instant.now().plusSeconds(30).toString());
            var toolRes = (ToolProtocol.Result) ReflectionTestUtils.invokeMethod(windowsTools, "run", req,
                    (java.util.function.BooleanSupplier) permit::get,
                    (java.util.function.BooleanSupplier) permit::get);
            assertNull(toolRes.output());
            assertEquals(ToolProtocol.Error.CANCELLED, toolRes.errorCode());
            verify(provider, never()).describeImage(anyString(), any());
            LOG.add(Instant.now() + " CANCELLED_PERMIT_PASS errorCode=CANCELLED cloudStub=0");
        }
    }
}
