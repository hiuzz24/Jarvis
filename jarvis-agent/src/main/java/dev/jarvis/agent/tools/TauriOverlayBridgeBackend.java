package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlayBackend;
import dev.jarvis.agent.tools.ScreenAnnotator.OverlaySpec;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Authenticated loopback bridge from Windows Agent to Tauri universal overlay.
 * Always falls back cleanly to WpfOverlayBackend when bridge token/endpoint fails,
 * converts physical pixel coords to monitor-local logical DPI coords, and never
 * grants input permissions or suppresses target-validity checks.
 */
final class TauriOverlayBridgeBackend implements OverlayBackend {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String origin;
    private final String desktopToken;
    private final double scaleFactor;
    private final int monitorOriginX;
    private final int monitorOriginY;
    private final HttpClient http;
    private final OverlayBackend fallback;
    private volatile boolean usingFallback;
    private volatile boolean visible;

    TauriOverlayBridgeBackend(
            String origin,
            String desktopToken,
            double scaleFactor,
            int monitorOriginX,
            int monitorOriginY,
            OverlayBackend fallback) {
        if (!isLoopbackOrigin(origin)) {
            throw new IllegalArgumentException("Overlay bridge requires a loopback HTTP origin.");
        }
        this.origin = origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
        this.desktopToken = desktopToken == null ? "" : desktopToken.strip();
        this.scaleFactor = (Double.isFinite(scaleFactor) && scaleFactor >= 0.5 && scaleFactor <= 4.0) ? scaleFactor : 1.0;
        this.monitorOriginX = monitorOriginX;
        this.monitorOriginY = monitorOriginY;
        this.fallback = Objects.requireNonNull(fallback, "fallback");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(400))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    static boolean isLoopbackOrigin(String raw) {
        if (raw == null || raw.isBlank()) return false;
        try {
            URI u = URI.create(raw.strip());
            return "http".equalsIgnoreCase(u.getScheme())
                    && "127.0.0.1".equals(u.getHost())
                    && u.getPort() >= 1024
                    && u.getUserInfo() == null
                    && (u.getPath() == null || u.getPath().isEmpty() || "/".equals(u.getPath()))
                    && u.getQuery() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    ObjectNode toLogicalPayload(OverlaySpec spec) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode shapes = root.putArray("shapes");
        ObjectNode shape = shapes.addObject();
        shape.put("id", "agent-shape-1");
        String kind = switch (spec.style()) {
            case "circle" -> "circle";
            case "arrow" -> "arrow";
            default -> "box";
        };
        shape.put("kind", kind);
        double bx = toLogicalX(spec.targetBox().left());
        double by = toLogicalY(spec.targetBox().top());
        double bw = spec.targetBox().width() / scaleFactor;
        double bh = spec.targetBox().height() / scaleFactor;
        shape.put("x", "circle".equals(kind) ? bx + bw / 2.0 : bx);
        shape.put("y", "circle".equals(kind) ? by + bh / 2.0 : by);
        shape.put("w", bw);
        shape.put("h", bh);
        if ("arrow".equals(kind) && spec.arrowFrom() != null && spec.arrowTo() != null) {
            shape.put("x", toLogicalX(spec.arrowFrom().x));
            shape.put("y", toLogicalY(spec.arrowFrom().y));
            shape.put("x2", toLogicalX(spec.arrowTo().x));
            shape.put("y2", toLogicalY(spec.arrowTo().y));
        }
        shape.put("color", switch (spec.color()) {
            case "amber" -> "#f59e0b";
            case "emerald" -> "#10b981";
            case "rose" -> "#f43f5e";
            default -> "#0ea5e9";
        });

        ArrayNode notes = root.putArray("notes");
        if (spec.label() != null && !spec.label().isBlank() && spec.badgeRect() != null) {
            ObjectNode note = notes.addObject();
            note.put("id", "agent-note-1");
            note.put("x", toLogicalX(spec.badgeRect().left()));
            note.put("y", toLogicalY(spec.badgeRect().top()));
            note.put("text", spec.label());
            note.put("theme", "light");
            note.put("placement", "anchored");
        }

        ObjectNode cursor = root.putObject("cursor");
        if (spec.cursorCue() != null && spec.cursorCue().pointerTip() != null) {
            cursor.put("visible", true);
            cursor.put("x", toLogicalX(spec.cursorCue().pointerTip().x));
            cursor.put("y", toLogicalY(spec.cursorCue().pointerTip().y));
            cursor.put("clicking", "ACTING".equals(spec.cursorCue().state()));
            cursor.put("stale", false);
            cursor.put("label", "NEXA");
        } else {
            cursor.put("visible", false);
            cursor.put("x", 0);
            cursor.put("y", 0);
            cursor.put("clicking", false);
            cursor.put("stale", false);
            cursor.put("label", "NEXA");
        }
        return root;
    }

    private double toLogicalX(int physicalX) {
        return (physicalX - monitorOriginX) / scaleFactor;
    }

    private double toLogicalY(int physicalY) {
        return (physicalY - monitorOriginY) / scaleFactor;
    }

    static OverlayBackend fromEnvironment(OverlayBackend fallback) {
        String token = System.getenv("NEXA_OVERLAY_BRIDGE_TOKEN");
        if (token == null || token.isBlank()) return fallback;
        String url = System.getenv("NEXA_OVERLAY_BRIDGE_URL");
        if (url == null || url.isBlank()) url = "http://127.0.0.1:8080";
        if (!isLoopbackOrigin(url)) return fallback;
        double scale = parseEnvDouble("NEXA_OVERLAY_SCALE", 1.0);
        int ox = parseEnvInt("NEXA_OVERLAY_ORIGIN_X", 0);
        int oy = parseEnvInt("NEXA_OVERLAY_ORIGIN_Y", 0);
        return new TauriOverlayBridgeBackend(url, token, scale, ox, oy, fallback);
    }

    private static double parseEnvDouble(String key, double def) {
        try {
            String raw = System.getenv(key);
            return raw == null || raw.isBlank() ? def : Double.parseDouble(raw.strip());
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static int parseEnvInt(String key, int def) {
        try {
            String raw = System.getenv(key);
            return raw == null || raw.isBlank() ? def : Integer.parseInt(raw.strip());
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    @Override
    public boolean show(OverlaySpec spec, BooleanSupplier permit) throws Exception {
        if (permit == null || !permit.getAsBoolean()) return false;
        if (desktopToken.isEmpty()) {
            usingFallback = true;
            return fallback.show(spec, permit);
        }
        try {
            String body = JSON.writeValueAsString(toLogicalPayload(spec));
            HttpRequest req = HttpRequest.newBuilder(URI.create(origin + "/_desktop/overlay/state"))
                    .timeout(Duration.ofMillis(600))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Origin", origin)
                    .header("Sec-Fetch-Site", "same-origin")
                    .header("X-Jarvis-Desktop-Token", desktopToken)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                if (usingFallback) {
                    fallback.clear();
                    usingFallback = false;
                }
                visible = true;
                return true;
            }
        } catch (Exception ignored) {
            // Fall through cleanly to WPF fallback.
        }
        sendRemoteClearBestEffort();
        visible = false;
        usingFallback = true;
        return fallback.show(spec, permit);
    }

    private void sendRemoteClearBestEffort() {
        if (desktopToken.isEmpty()) return;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(origin + "/_desktop/overlay/clear"))
                    .timeout(Duration.ofMillis(400))
                    .header("Origin", origin)
                    .header("Sec-Fetch-Site", "same-origin")
                    .header("X-Jarvis-Desktop-Token", desktopToken)
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // Best effort; fallback is cleared independently.
        }
    }

    @Override
    public boolean isVisible() {
        return usingFallback ? fallback.isVisible() : visible;
    }

    @Override
    public void clear() {
        visible = false;
        sendRemoteClearBestEffort();
        fallback.clear();
        usingFallback = false;
    }

    @Override
    public void close() {
        clear();
        fallback.close();
    }
}
