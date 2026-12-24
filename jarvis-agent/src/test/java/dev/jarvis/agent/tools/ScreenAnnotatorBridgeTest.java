package dev.jarvis.agent.tools;

import com.sun.net.httpserver.HttpServer;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlayBackend;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlaySpec;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ScreenAnnotatorBridgeTest {

    private static OverlaySpec sampleSpec() {
        return new OverlaySpec(
                new Bounds(150, 300, 300, 75),
                new Bounds(0, 0, 1920, 1080),
                new Bounds(150, 225, 240, 45),
                new Point(150, 300),
                new Point(300, 330),
                "box",
                "cyan",
                "Hướng dẫn",
                1,
                8);
    }

    @Test
    void convertsPhysicalCoordsToLogicalDpiAndRejectsNonLoopbackOrigins() {
        assertFalse(TauriOverlayBridgeBackend.isLoopbackOrigin("https://example.com"));
        assertFalse(TauriOverlayBridgeBackend.isLoopbackOrigin("http://127.0.0.1:80/evil"));
        assertTrue(TauriOverlayBridgeBackend.isLoopbackOrigin("http://127.0.0.1:8080"));

        OverlayBackend noop = new OverlayBackend() {
            @Override public boolean show(OverlaySpec spec, BooleanSupplier permit) { return true; }
            @Override public void clear() {}
            @Override public void close() {}
        };
        var bridge = new TauriOverlayBridgeBackend("http://127.0.0.1:8080", "tok", 1.5, 0, 0, noop);
        var payload = bridge.toLogicalPayload(sampleSpec());
        assertEquals(100.0, payload.at("/shapes/0/x").asDouble(), 0.01);
        assertEquals(200.0, payload.at("/shapes/0/y").asDouble(), 0.01);
        assertEquals(200.0, payload.at("/shapes/0/w").asDouble(), 0.01);
        assertEquals(50.0, payload.at("/shapes/0/h").asDouble(), 0.01);
        assertEquals(100.0, payload.at("/notes/0/x").asDouble(), 0.01);
    }

    @Test
    void postsWithAuthHeaderAndFallsBackToWpfOnBridgeError() throws Exception {
        AtomicReference<String> receivedToken = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/_desktop/overlay/state", ex -> {
            receivedToken.set(ex.getRequestHeaders().getFirst("X-Jarvis-Desktop-Token"));
            ex.sendResponseHeaders(200, 0);
            ex.close();
        });
        server.createContext("/_desktop/overlay/clear", ex -> {
            ex.sendResponseHeaders(200, 0);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            AtomicBoolean fallbackShown = new AtomicBoolean(false);
            AtomicBoolean fallbackCleared = new AtomicBoolean(false);
            OverlayBackend fallback = new OverlayBackend() {
                @Override public boolean show(OverlaySpec spec, BooleanSupplier permit) {
                    fallbackShown.set(true);
                    return true;
                }
                @Override public void clear() { fallbackCleared.set(true); }
                @Override public void close() {}
            };

            var okBridge = new TauriOverlayBridgeBackend("http://127.0.0.1:" + port, "secret-token", 1.0, 0, 0, fallback);
            assertTrue(okBridge.show(sampleSpec(), () -> true));
            assertEquals("secret-token", receivedToken.get());
            assertFalse(fallbackShown.get());
            okBridge.clear();
            assertTrue(fallbackCleared.get());

            // Missing token must fail closed to fallback instead of sending unauthenticated traffic.
            var noToken = new TauriOverlayBridgeBackend("http://127.0.0.1:" + port, "", 1.0, 0, 0, fallback);
            assertTrue(noToken.show(sampleSpec(), () -> true));
            assertTrue(fallbackShown.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void bridgeFailureClearsRemoteBeforeFallbackAndRecoversWithoutDualOverlay() throws Exception {
        java.util.concurrent.atomic.AtomicInteger stateStatus = new java.util.concurrent.atomic.AtomicInteger(500);
        java.util.concurrent.atomic.AtomicInteger remoteClears = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/_desktop/overlay/state", ex -> {
            int st = stateStatus.get();
            ex.sendResponseHeaders(st, 0);
            ex.close();
        });
        server.createContext("/_desktop/overlay/clear", ex -> {
            remoteClears.incrementAndGet();
            ex.sendResponseHeaders(200, 0);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            AtomicBoolean fallbackVisible = new AtomicBoolean(false);
            OverlayBackend fallback = new OverlayBackend() {
                @Override public boolean show(OverlaySpec spec, BooleanSupplier permit) {
                    fallbackVisible.set(true);
                    return true;
                }
                @Override public boolean isVisible() { return fallbackVisible.get(); }
                @Override public void clear() { fallbackVisible.set(false); }
                @Override public void close() { fallbackVisible.set(false); }
            };
            var bridge = new TauriOverlayBridgeBackend("http://127.0.0.1:" + port, "tok-1", 1.25, -1920, 0, fallback);
            // 1. Bridge returns 500 -> clears remote best-effort, shows WPF fallback (never both).
            assertTrue(bridge.show(sampleSpec(), () -> true));
            assertEquals(1, remoteClears.get());
            assertTrue(fallbackVisible.get());

            // 2. Bridge recovers (200) -> clears WPF fallback before activating Tauri overlay.
            stateStatus.set(200);
            assertTrue(bridge.show(sampleSpec(), () -> true));
            assertFalse(fallbackVisible.get());
            assertTrue(bridge.isVisible());

            // 3. Explicit clear clears both sides.
            bridge.clear();
            assertFalse(bridge.isVisible());
            assertEquals(2, remoteClears.get());
        } finally {
            server.stop(0);
        }
    }
}
