package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CuaDesktopBackendTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    private static String tinyPngBase64(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    static final class StubCuaNative implements CuaSdkTransport.NativeBinding {
        final AtomicInteger actionCalls = new AtomicInteger();
        String lastTool;
        JsonNode lastArgs;
        String screenshotB64;
        int winX = -1920, winY = 100, winW = 1200, winH = 800;
        boolean failNextAction;
        boolean failMcpAction;

        @Override public void ensureStarted() {}
        @Override public JsonNode metadata() { return JSON.createObjectNode().put("driver_version", "0.84.1-stub"); }

        @Override
        public CuaSdkTransport.StartResult invokeStart(String toolName, byte[] argsBytes, CuaSdkTransport.CompletionHandler onDone) {
            try {
                lastTool = toolName;
                lastArgs = JSON.readTree(argsBytes);
                if ("list_windows".equals(toolName)) {
                    ObjectNode sc = JSON.createObjectNode();
                    ArrayNode wins = sc.putArray("windows");
                    wins.addObject()
                            .put("window_id", 4242L)
                            .put("pid", ProcessHandle.current().pid())
                            .put("app_name", "FixtureApp")
                            .put("title", "Synthetic Cua Window")
                            .put("is_focused", true);
                    ObjectNode res = JSON.createObjectNode();
                    res.set("structuredContent", sc);
                    onDone.onDone(0, res.toString(), "");
                } else if ("get_window_state".equals(toolName)) {
                    ObjectNode sc = JSON.createObjectNode();
                    sc.put("snapshot_id", "s00000001");
                    sc.putObject("bounds").put("x", winX).put("y", winY).put("width", winW).put("height", winH);
                    sc.put("screenshot_width", 960).put("screenshot_height", 640);
                    ArrayNode els = sc.putArray("elements");
                    els.addObject().put("role", "edit").put("name", "Search").put("focused", true).put("enabled", true);
                    ObjectNode res = JSON.createObjectNode();
                    res.set("structuredContent", sc);
                    if (screenshotB64 != null) {
                        res.putArray("content").addObject().put("type", "image").put("data", screenshotB64);
                    }
                    onDone.onDone(0, res.toString(), "");
                } else {
                    actionCalls.incrementAndGet();
                    if (failMcpAction) {
                        var failure = JSON.createObjectNode().put("isError", true);
                        failure.putObject("structuredContent").putObject("error")
                                .put("code", "FOREGROUND_REJECTED").put("message", "Windows rejected activation");
                        failure.putArray("content").addObject().put("type", "text")
                                .put("text", "Search coordinates could not be dispatched.");
                        onDone.onDone(0, failure.toString(), "");
                    } else if (failNextAction) {
                        onDone.onDone(6, "", "SIMULATED_TARGET_ERROR");
                    } else {
                        ObjectNode res = JSON.createObjectNode();
                        res.putObject("structuredContent").put("delivery_mode", "foreground").put("effect", "unverifiable");
                        onDone.onDone(0, res.toString(), "");
                    }
                }
                return new CuaSdkTransport.StartResult(0, "h_" + toolName, onDone, "");
            } catch (Exception e) {
                return new CuaSdkTransport.StartResult(6, null, null, e.getMessage());
            }
        }

        @Override public void operationCancel(Object opHandle) {}
        @Override public void operationRelease(Object opHandle) {}
        @Override
        public CuaSdkTransport.StartResult shutdownStart(CuaSdkTransport.CompletionHandler onDone) {
            onDone.onDone(0, "{}", "");
            return new CuaSdkTransport.StartResult(0, "sd", onDone, "");
        }
        @Override public void destroy() {}
    }

    @Test
    void coordinateMappingSupportsDpiScalingAndNegativeMultiMonitorOrigin() {
        var rec = new CuaDesktopBackend.WindowRecord(
                100L, 200L, 300L, "app", "title",
                new Bounds(-1920, 100, 1200, 800), 1.25,
                960, 640, 960, 640, "win_1", "uia_1", "IMAGE_PIXELS", "s1", Instant.now(), List.of("u1"));
        int[] origin = CuaDesktopBackend.mapImagePointToDesktop(rec, 0, 0);
        assertArrayEquals(new int[]{-1920, 100}, origin);
        int[] mid = CuaDesktopBackend.mapImagePointToDesktop(rec, 480, 320);
        assertArrayEquals(new int[]{-1320, 500}, mid);
        assertNull(CuaDesktopBackend.mapImagePointToDesktop(rec, -1, 10));
        assertNull(CuaDesktopBackend.mapImagePointToDesktop(rec, 960, 10));
        assertNull(CuaDesktopBackend.mapImagePointToDesktop(rec, 10, 640));
    }

    @Test
    void enforcesBackgroundPermitReplayLockedDesktopAndHonestSentUnverifiedReceipt() throws Exception {
        StubCuaNative fake = new StubCuaNative();
        fake.screenshotB64 = tinyPngBase64(960, 640);
        CuaSdkTransport transport = new CuaSdkTransport(fake, List::of);
        boolean[] unlocked = {true};
        CuaDesktopBackend backend = new CuaDesktopBackend(transport, null, () -> unlocked[0], () -> "test");
        backend.configureUploaderForTest((ref, jpeg, permit) ->
                new LargePayloadProtocol.Descriptor(ref, LargePayloadProtocol.Kind.IMAGE, "image/jpeg",
                        jpeg.length, LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString()));

        JsonNode listOut = backend.listOpenWindows(() -> true, null);
        assertTrue(ToolCatalog.validOutput("list_open_windows", listOut), "list_open_windows validOutput: " + listOut);

        JsonNode uiaOut = backend.uiaSnapshot("FixtureApp", 0, 64, () -> true);
        assertTrue(ToolCatalog.validOutput("uia_snapshot", uiaOut), "uia_snapshot validOutput: " + uiaOut);

        JsonNode cap = backend.windowVisionRead("FixtureApp", "pl_0123456789abcdef0123456789abcdef", 0, true, () -> true);
        assertEquals("CAPTURED", cap.path("status").asText());
        assertEquals("IMAGE_PIXELS", cap.path("coordinateSpace").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", cap), "window_vision_read validOutput: " + cap);
        String bid = cap.path("bindingId").asText();
        String sid = cap.path("snapshotId").asText();

        // BACKGROUND refused
        var bg = backend.windowInputAction(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1", "action", "click",
                "effect_class", "LOCAL_UI", "text", "", "x", "100", "y", "100",
                "execution_mode", "BACKGROUND", "permit_id", "inp_00000000000000000000000000000001"
        ), () -> true, () -> true);
        assertEquals("BACKGROUND_UNSUPPORTED", bg.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", bg), "bg validOutput: " + bg);
        assertEquals(0, fake.actionCalls.get());

        // Missing permit refused
        var noPermit = backend.windowInputAction(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1", "action", "click",
                "effect_class", "LOCAL_UI", "text", "", "x", "100", "y", "100",
                "execution_mode", "DRIVE"
        ), () -> true, () -> true);
        assertEquals("PERMIT_REQUIRED", noPermit.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", noPermit), "noPermit validOutput: " + noPermit);
        assertEquals(0, fake.actionCalls.get());

        // Locked desktop refused
        unlocked[0] = false;
        var locked = backend.windowInputAction(Map.of(
                "binding_id", bid, "snapshot_id", sid, "ref", "u1", "action", "click",
                "effect_class", "LOCAL_UI", "text", "", "x", "100", "y", "100",
                "execution_mode", "DRIVE", "permit_id", "inp_00000000000000000000000000000002"
        ), () -> true, () -> true);
        assertEquals("UAC_SECURE_DESKTOP", locked.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", locked), "locked validOutput: " + locked);
        unlocked[0] = true;

        // Valid DRIVE pixel click maps multi-monitor coords and returns honest SENT_UNVERIFIED
        Map<String, String> okArgs = new LinkedHashMap<>();
        okArgs.put("binding_id", bid);
        okArgs.put("snapshot_id", sid);
        okArgs.put("ref", "u1");
        okArgs.put("action", "click");
        okArgs.put("effect_class", "LOCAL_UI");
        okArgs.put("text", "");
        okArgs.put("x", "480");
        okArgs.put("y", "320");
        okArgs.put("execution_mode", "DRIVE");
        okArgs.put("permit_id", "inp_00000000000000000000000000000003");
        var okRes = backend.windowInputAction(okArgs, () -> true, () -> true);
        assertEquals("SENT_UNVERIFIED", okRes.path("status").asText());
        assertEquals("unknown", okRes.path("effectOccurred").asText());
        assertEquals("UNVERIFIED", okRes.path("verification").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", okRes), "okRes validOutput: " + okRes);
        assertEquals(480, fake.lastArgs.path("x").asInt());
        assertEquals(320, fake.lastArgs.path("y").asInt());

        // Replaying same permit refused with 0 extra dispatch
        var replay = backend.windowInputAction(okArgs, () -> true, () -> true);
        assertEquals("PERMIT_REPLAYED", replay.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", replay), "replay validOutput: " + replay);
        assertEquals(1, fake.actionCalls.get());

        var retryObservation = backend.windowVisionRead("FixtureApp", "pl_0123456789abcdef0123456789abcdef", 0, false, () -> true);
        okArgs.put("binding_id", retryObservation.path("bindingId").asText());
        okArgs.put("snapshot_id", retryObservation.path("snapshotId").asText());
        okArgs.put("permit_id", "inp_00000000000000000000000000000004");
        fake.failMcpAction = true;
        var error = backend.windowInputAction(okArgs, () -> true, () -> true);
        assertEquals("UNKNOWN", error.path("status").asText());
        assertEquals("unknown", error.path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", error));
        assertEquals(List.of("FOREGROUND_REJECTED", "Windows rejected activation",
                        "Search coordinates could not be dispatched."),
                JSON.convertValue(error.path("errorDetail").path("messages"), List.class));

        backend.close();
    }

    @Test
    void desktopShellSelectsSingleHighestPriorityWindowWithoutAmbiguity() throws Exception {
        CuaSdkTransport.NativeBinding multiShell = new CuaSdkTransport.NativeBinding() {
            @Override public void ensureStarted() {}
            @Override public JsonNode metadata() { return JSON.createObjectNode().put("driver_version", "0.84.1-stub"); }
            @Override
            public CuaSdkTransport.StartResult invokeStart(String toolName, byte[] argsBytes, CuaSdkTransport.CompletionHandler onDone) {
                ObjectNode res = JSON.createObjectNode();
                if ("list_windows".equals(toolName)) {
                    ArrayNode wins = res.putObject("structuredContent").putArray("windows");
                    long pid = ProcessHandle.current().pid();
                    wins.addObject().put("window_id", 10L).put("pid", pid).put("app_name", "explorer.exe").put("title", "Program Manager");
                    wins.addObject().put("window_id", 20L).put("pid", pid).put("app_name", "StartMenuExperienceHost.exe").put("title", "Start");
                    wins.addObject().put("window_id", 30L).put("pid", pid).put("app_name", "SearchHost.exe").put("title", "Search").put("is_focused", true);
                } else {
                    ObjectNode sc = res.putObject("structuredContent");
                    sc.put("snapshot_id", "s_shell");
                    sc.putObject("bounds").put("x", 0).put("y", 0).put("width", 800).put("height", 600);
                    sc.putArray("elements").addObject().put("role", "edit").put("name", "Search").put("focused", true);
                }
                onDone.onDone(0, res.toString(), "");
                return new CuaSdkTransport.StartResult(0, "h_" + toolName, onDone, "");
            }
            @Override public void operationCancel(Object opHandle) {}
            @Override public void operationRelease(Object opHandle) {}
            @Override
            public CuaSdkTransport.StartResult shutdownStart(CuaSdkTransport.CompletionHandler onDone) {
                onDone.onDone(0, "{}", "");
                return new CuaSdkTransport.StartResult(0, "sd", onDone, "");
            }
            @Override public void destroy() {}
        };
        CuaDesktopBackend backend = new CuaDesktopBackend(new CuaSdkTransport(multiShell, List::of), null, () -> true, () -> "shell");
        JsonNode out = backend.uiaSnapshot("DESKTOP_SHELL", 0, 32, () -> true);
        assertEquals("OK", out.path("status").asText(), "Expected single prioritized shell window, got: " + out);
        assertEquals("SearchHost", out.path("app").asText(), "same app label as the native inspector");
        backend.close();
    }
}
