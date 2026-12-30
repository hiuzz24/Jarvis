package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.connection.LargePayloadClient;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.SliderTarget;
import dev.jarvis.agent.tools.SliderAction.Gap;
import dev.jarvis.agent.tools.WindowsUiaInspector.Slider;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.WindowInputSafety;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Cua Driver v0.84.1 desktop backend sitting behind DesktopControlBackend.
 * All NEXA safety invariants (owner/device scope, permit single-use, execution_mode,
 * unlocked desktop, private surface, consequence guard, authenticated payload upload,
 * no-replay, and Stop/quiescence) remain enforced here before invoking Cua SDK.
 * Never falls back silently to nexa_native after a potentially mutating action.
 */
final class CuaDesktopBackend implements DesktopControlBackend {
    static final String ID = "cua_sdk";
    private static final com.fasterxml.jackson.databind.ObjectMapper UIA_JSON = dev.jarvis.shared.protocol.AgentProtocol.mapper();
    private static final int MAX_SEEN_PERMITS = 256;
    private static final int MAX_IMAGE_DIM = WindowsVisionCapture.MAX_DIMENSION;
    private static final int MAX_JPEG_BYTES = WindowsVisionCapture.MAX_JPEG_BYTES;

    record WindowRecord(
            long hwnd,
            long pid,
            long processStartEpochMs,
            String app,
            String title,
            Bounds windowBounds,
            double scaleFactor,
            int imageWidth,
            int imageHeight,
            int sdkWidth,
            int sdkHeight,
            String bindingId,
            String snapshotId,
            String coordinateSpace,
            String cuaSnapshotId,
            Instant capturedAt,
            List<String> validRefs,
            Bounds nativeBounds,
            List<Slider> sliders) {
        WindowRecord(long hwnd,long pid,long processStartEpochMs,String app,String title,Bounds windowBounds,
                     double scaleFactor,int imageWidth,int imageHeight,int sdkWidth,int sdkHeight,String bindingId,
                     String snapshotId,String coordinateSpace,String cuaSnapshotId,Instant capturedAt,List<String> validRefs,
                     Bounds nativeBounds) {
            this(hwnd,pid,processStartEpochMs,app,title,windowBounds,scaleFactor,imageWidth,imageHeight,sdkWidth,
                    sdkHeight,bindingId,snapshotId,coordinateSpace,cuaSnapshotId,capturedAt,validRefs,nativeBounds,List.of());
        }
        WindowRecord(long hwnd,long pid,long processStartEpochMs,String app,String title,Bounds windowBounds,
                     double scaleFactor,int imageWidth,int imageHeight,int sdkWidth,int sdkHeight,String bindingId,
                     String snapshotId,String coordinateSpace,String cuaSnapshotId,Instant capturedAt,List<String> validRefs) {
            this(hwnd,pid,processStartEpochMs,app,title,windowBounds,scaleFactor,imageWidth,imageHeight,sdkWidth,
                    sdkHeight,bindingId,snapshotId,coordinateSpace,cuaSnapshotId,capturedAt,validRefs,windowBounds);
        }
    }

    private final CuaSdkTransport transport;
    private WindowsUiaInspector.WindowSource liveWindows;
    private HoverPointer hoverPointer;
    private SliderAction.Probe rangeProbe=SliderAction::inspect;
    private SliderAction.Probe keyProbe=SliderAction::measureKey;
    private final RangeKeyEffect rangeKeys=new RangeKeyEffect();
    void useRangeProbeForTest(SliderAction.Probe probe) { rangeProbe=keyProbe=probe; }
    void hoverPointer(HoverPointer pointer) { this.hoverPointer = pointer; }
    private final WindowsUiaInspector.PowerShellUiaBackend liveUia = new WindowsUiaInspector.PowerShellUiaBackend();
    private final Map<WindowRecord, Map<String, String>> controlTargets = new ConcurrentHashMap<>();
    private record ObservedEdit(String id, boolean focused, String kind) {}
    private final Map<WindowRecord, Map<String, ObservedEdit>> editableTargets = new ConcurrentHashMap<>();
    private final ScreenAnnotator annotator;
    private final BooleanSupplier unlockedProbe;
    private final Supplier<String> defaultSessionPrefix;
    private final AtomicInteger sessionSeq = new AtomicInteger(1);
    private final AtomicLong seq = new AtomicLong(1);
    private volatile String sessionLabel;
    private volatile WindowsVisionCapture.PayloadUploader uploader = (ref, jpeg, permit) -> {
        throw new LargePayloadClient.UploadException(0, "UPLOAD_UNCONFIGURED", "Vision payload uploader is not configured");
    };
    private volatile ExistingWindowScope.Filter processAllow = new ExistingWindowScope.Filter(w -> true, null);
    private volatile boolean windowOnly;
    private volatile java.util.function.Consumer<NativePointerOverlay.Event> pointerObserver;

    private final Map<String, WindowRecord> observations = new ConcurrentHashMap<>();
    private final Set<String> seenPermits = Collections.newSetFromMap(new LinkedHashMap<>(64, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_SEEN_PERMITS;
        }
    });

    CuaDesktopBackend(Path dllPath, Path profileDir, ScreenAnnotator annotator) {
        this(new CuaSdkTransport(new CuaSdkTransport.JnaNativeBinding(dllPath, profileDir)),
                annotator, WindowsDesktop::unlocked, () -> "nexa-cua-" + UUID.randomUUID().toString().substring(0, 8));
        this.liveWindows = new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());
    }

    CuaDesktopBackend(
            CuaSdkTransport transport,
            ScreenAnnotator annotator,
            BooleanSupplier unlockedProbe,
            Supplier<String> sessionPrefix) {
        this.transport = Objects.requireNonNull(transport);
        this.annotator = annotator;
        this.unlockedProbe = unlockedProbe == null ? WindowsDesktop::unlocked : unlockedProbe;
        this.defaultSessionPrefix = sessionPrefix == null ? () -> "nexa-cua" : sessionPrefix;
        this.sessionLabel = this.defaultSessionPrefix.get() + "-s1";
    }

    void configureUploaderForTest(WindowsVisionCapture.PayloadUploader customUploader) {
        if (customUploader != null) {
            this.uploader = customUploader;
        }
    }

    @Override
    public String backendId() {
        return ID;
    }

    @Override
    public String transportName() {
        return CuaSdkTransport.TRANSPORT_NAME;
    }

    private Map<String, Object> withSession(Map<String, Object> args) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("session", sessionLabel);
        if (args != null) m.putAll(args);
        return m;
    }

    private static JsonNode structuredContent(JsonNode resultJson) {
        if (resultJson == null || !resultJson.isObject()) return null;
        if (resultJson.has("structuredContent") && resultJson.get("structuredContent").isObject()) {
            return resultJson.get("structuredContent");
        }
        JsonNode content = resultJson.path("content");
        if (content.isArray()) {
            for (JsonNode item : content) {
                if ("text".equals(item.path("type").asText())) {
                    String txt = item.path("text").asText("");
                    if (!txt.isBlank()) {
                        try {
                            return dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(txt);
                        } catch (Exception ignored) {
                            // Keep searching other blocks
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String extractImageBase64(JsonNode resultJson) {
        if (resultJson == null) return null;
        JsonNode content = resultJson.path("content");
        if (content.isArray()) {
            for (JsonNode item : content) {
                if ("image".equals(item.path("type").asText()) && item.hasNonNull("data")) {
                    return item.path("data").asText();
                }
            }
        }
        return null;
    }

    @Override
    public JsonNode listOpenWindows(BooleanSupplier permitted, Predicate<WindowInfo> allow) throws Exception {
        WindowsTools.check(permitted);
        CuaSdkTransport.InvokeResult res = transport.invoke("list_windows", withSession(Map.of("on_screen_only", false)), 15_000L, false);
        if (!res.ok()) {
            throw new ToolFailure(res.cancelled() ? ToolProtocol.Error.CANCELLED : ToolProtocol.Error.NATIVE_ERROR);
        }
        JsonNode sc = structuredContent(res.resultJson());
        JsonNode arr = sc == null ? null : (sc.has("windows") ? sc.get("windows") : sc.get("items"));
        ArrayNode windows = WindowsTools.JSON.arrayNode();
        if (arr != null && arr.isArray()) {
            for (JsonNode w : arr) {
                long hwnd = w.path("window_id").asLong(0);
                int pid = w.path("pid").asInt(0);
                String title = w.path("title").asText("");
                String app = w.path("app_name").asText("");
                if (hwnd <= 0 || pid <= 0) continue;
                WindowInfo info = new WindowInfo(hwnd, pid, true, false, false, false, app, title);
                if (allow != null && !allow.test(info)) continue;
                // Same row contract as the native list: <=10 rows (Server accepts <=12), redacted
                // titles of <=60 chars, untitled windows skipped. 20 raw rows were rejected with WS 1008.
                String appLabel = WindowTools.appName(app);
                String titleLabel = WindowTools.clean(title);
                if (appLabel.isEmpty() || titleLabel.isEmpty() || ToolCatalog.sensitive(appLabel)) continue;
                ObjectNode row = WindowsTools.JSON.objectNode();
                row.put("app", appLabel);
                row.put("title", titleLabel);
                windows.add(row);
                if (windows.size() >= WindowTools.MAX_WINDOWS) break;
            }
        }
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("count", windows.size());
        out.set("windows", windows);
        return out;
    }

    @Override
    public JsonNode uiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted) throws Exception {
        return uiaSnapshot(app, offset, limit, permitted, false);
    }

    @Override
    public JsonNode uiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted, boolean cite) throws Exception {
        WindowsTools.check(permitted);
        if (!unlockedProbe.getAsBoolean()) {
            return emptyUiaResult("UAC_SECURE_DESKTOP", "DESKTOP_LOCKED_OR_UAC");
        }
        if (liveWindows != null) {
            return nativeUiaSnapshot(app, offset, limit, permitted, cite);
        }
        List<JsonNode> matches = findMatchingWindows(app);
        if (matches.isEmpty()) return emptyUiaResult("NOT_FOUND", "WINDOW_NOT_FOUND");
        if (matches.size() > 1) return emptyUiaResult("AMBIGUOUS", "MULTIPLE_WINDOWS_MATCH");

        JsonNode w = matches.get(0);
        long hwnd = w.path("window_id").asLong(0);
        int pid = w.path("pid").asInt(0);
        String appName = w.path("app_name").asText("");
        String title = w.path("title").asText("");
        if (PrivateSurfacePolicy.isPrivate(appName, title)) {
            return emptyUiaResult("PRIVATE", "PRIVATE_SURFACE");
        }
        CuaSdkTransport.InvokeResult res = transport.invoke("get_window_state", withSession(Map.of(
                "pid", pid,
                "window_id", hwnd,
                "include_screenshot", false,
                "include_accessibility_tree", true
        )), 25_000L, false);
        if (!res.ok()) {
            return emptyUiaResult(res.cancelled() ? "UNAVAILABLE" : "NOT_FOUND",
                    res.errorCode() == null ? "CUA_OBSERVE_FAILED" : res.errorCode());
        }
        JsonNode sc = structuredContent(res.resultJson());
        if (sc == null || res.resultJson().path("isError").asBoolean(false)) {
            return emptyUiaResult("UNAVAILABLE", "CUA_EMPTY_STATE");
        }
        String bid = newBindingId();
        String sid = newSnapshotId();
        ArrayNode refs = WindowsTools.JSON.arrayNode();
        List<String> validRefs = new ArrayList<>();
        JsonNode rawRows = sc.has("elements") ? sc.get("elements") : sc.path("accessibility_tree");
        int idx = 0;
        if (rawRows != null && rawRows.isArray()) {
            for (JsonNode el : rawRows) {
                idx++;
                if (idx <= offset) continue;
                if (refs.size() >= Math.max(1, Math.min(256, limit))) break;
                String r = "u" + (refs.size() + 1);
                String kind = normalizeControlKind(el.path("role").asText(el.path("control_type").asText("other")));
                ObjectNode rn = WindowsTools.JSON.objectNode();
                rn.put("r", r);
                rn.put("k", kind);
                rn.put("n", ToolCatalog.shortPrivateLabel(el.path("name").asText(el.path("title").asText(""))));
                ArrayNode patterns = rn.putArray("p");
                if ("edit".equals(kind) || "document".equals(kind) || "combo".equals(kind)) {
                    patterns.add("value");
                } else if ("checkbox".equals(kind) || "radio".equals(kind)) {
                    patterns.add("toggle");
                } else {
                    patterns.add("invoke");
                }
                rn.put("f", el.path("focused").asBoolean(el.path("is_focused").asBoolean(false)));
                refs.add(rn);
                validRefs.add(r);
            }
        }
        Bounds bounds = readBounds(sc, w);
        long startMs = processStartMs(pid);
        observations.put(obsKey(bid, sid), new WindowRecord(
                hwnd, pid, startMs, appName, title, bounds,
                sc.path("frame_scale").asDouble(1.0),
                sc.path("screenshot_width").asInt(bounds.width()),
                sc.path("screenshot_height").asInt(bounds.height()), bounds.width(), bounds.height(),
                bid, sid, "UIA_REF", sc.path("snapshot_id").asText(""), Instant.now(), validRefs));

        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", "OK");
        out.put("bindingId", bid);
        out.put("snapshotId", sid);
        out.put("app", WindowsUiaInspector.safeApp(appName));
        out.put("title", WindowsUiaInspector.safeTitle(title));
        out.set("refs", refs);
        out.set("candidates", WindowsTools.JSON.arrayNode());
        out.put("truncated", false);
        return out;
    }

    private JsonNode nativeUiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted, boolean cite) throws Exception {
        WindowsUiaInspector.WindowCandidate target;
        if ("DESKTOP_SHELL".equalsIgnoreCase(app.strip())) {
            target = selectDesktopShell();
        } else {
            var matches = resolveWindows(app, permitted);
            if (matches.size() > 1) return ambiguousUiaResult(matches);
            target = matches.isEmpty() ? null : liveWindows
                    .findWindow(matches.get(0).path("window_id").asLong()).orElse(null);
            if (target != null && target.pid() != matches.get(0).path("pid").asInt()) {
                return emptyUiaResult("NOT_FOUND", "WINDOW_IDENTITY_CHANGED");
            }
        }
        if (target == null) return withForeground(emptyUiaResult("NOT_FOUND", "WINDOW_NOT_FOUND"));
        return targetSnapshot(target,offset,limit,permitted,cite,null);
    }

    @Override public JsonNode readAfterLink(WindowsUiaInspector.WindowCandidate target,String outgoing,
                                            BooleanSupplier permitted) throws Exception {
        WindowsTools.check(permitted);
        if (!unlockedProbe.getAsBoolean() || target==null || outgoing==null || liveWindows==null)
            throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        return targetSnapshot(target,0,256,permitted,false,outgoing);
    }

    private JsonNode targetSnapshot(WindowsUiaInspector.WindowCandidate target,int offset,int limit,
                                    BooleanSupplier permitted,boolean cite,String outgoing) throws Exception {
        if (!target.visible() || target.iconic() || !processAllow.test(target)) {
            return emptyUiaResult("NOT_FOUND", "WINDOW_NOT_FOUND");
        }
        if (target.elevated() || PrivateSurfacePolicy.isPrivate(target.exePath(), target.title())) {
            return emptyUiaResult("PRIVATE", "PRIVATE_SURFACE");
        }
        return PendingDocumentRead.read(permitted,() -> readTargetSnapshot(target,offset,limit,permitted,cite,outgoing));
    }

    private JsonNode readTargetSnapshot(WindowsUiaInspector.WindowCandidate target,int offset,int limit,
                                        BooleanSupplier permitted,boolean cite,String outgoing) throws Exception {
        var snapshot=readScopedUia(target, offset, Math.min(limit, 256), permitted, cite);
        if (outgoing==null && "NONE".equals(liveUia.lastFocusEvidence) && liveWindows.foregroundHwnd() == target.hwnd()
                && snapshot.state() == WindowsUiaInspector.SnapshotState.OK
                && snapshot.refs().stream().anyMatch(r -> editableKind(r.kind()))) {
            // A surface that just opened (Search) takes a moment to focus its box; one more read here saves the model
            // a rejected type, a click and another observation.
            Thread.sleep(300);
            snapshot = readScopedUia(target, offset, Math.min(limit, 256), permitted, cite);
        }
        if (outgoing!=null && snapshot.state()==WindowsUiaInspector.SnapshotState.ELEVATED)
            return emptyUiaResult("UAC_SECURE_DESKTOP","ELEVATED_WINDOW");
        if (PendingDocumentRead.awaiting(outgoing,snapshot))
            return emptyUiaResult("UNAVAILABLE","DOCUMENT_PENDING");
        String focusEvidence = liveUia.lastFocusEvidence;
        var texts = liveUia.lastTexts;
        if (snapshot.state() != WindowsUiaInspector.SnapshotState.OK) {
            return emptyUiaResult(snapshot.state() == WindowsUiaInspector.SnapshotState.PRIVATE ? "PRIVATE" :
                    "UNAVAILABLE", snapshot.state().name());
        }
        var bounds = liveWindows.windowBounds(target).orElse(null);
        if (bounds == null) return emptyUiaResult("NOT_FOUND", "WINDOW_BOUNDS_UNAVAILABLE");
        var bid = newBindingId();
        var sid = newSnapshotId();
        // Same wire packing as the native inspector: allowed kinds/patterns, redacted labels, consequence
        // analysis, paging and byte budget. A Cua-specific packer emitted receipts the Server rejects (WS 1008)
        // and dropped the consequence evidence that Approval relies on.
        var packed = WindowsUiaInspector.pack(bid, sid, WindowsUiaInspector.safeApp(target.exePath()),
                WindowsUiaInspector.safeTitle(target.title()), liveWindows.desktopShellRole(target),
                snapshot, offset, ref -> true);
        var runtimeIds = new LinkedHashMap<String, String>();
        var edits = new LinkedHashMap<String, ObservedEdit>();
        packed.refTargets().forEach((ref, t) -> runtimeIds.put(ref, t.runtimeId()));
        for (var row : packed.out().path("refs")) {
            var ref = row.path("r").asText();
            if (editableKind(row.path("k").asText()) && runtimeIds.containsKey(ref)) {
                edits.put(ref, new ObservedEdit(runtimeIds.get(ref), row.path("f").asBoolean(false), row.path("k").asText()));
            }
        }
        var record = new WindowRecord(target.hwnd(), target.pid(), target.processStartEpochMs(),
                target.exePath(), target.title(), bounds, 1.0, bounds.width(), bounds.height(), bounds.width(), bounds.height(), bid, sid,
                "UIA_REF", "", Instant.now(), List.copyOf(runtimeIds.keySet()),bounds,snapshot.sliders());
        observations.put(obsKey(bid, sid), record);
        editableTargets.put(record, Map.copyOf(edits));
        controlTargets.put(record, Map.copyOf(runtimeIds));
        withFocusEvidence(packed.out(), focusEvidence);
        withTexts(packed.out(), texts);
        if (cite && snapshot.citation() != null && unlockedProbe.getAsBoolean()) {
            WindowsTools.check(permitted);
            var current = liveTarget(record);
            if (current != null && current.hwnd() == record.hwnd() && current.processStartEpochMs() > 0
                    && Objects.equals(current.exePath(), record.app()) && Objects.equals(current.title(), record.title())
                    && liveWindows.foregroundHwnd() == record.hwnd() && !PrivateSurfacePolicy.isPrivate(current.exePath(), current.title())) {
                packed.out().put("localCitation", snapshot.citation().address());
                if (!ToolCatalog.validOutput("uia_snapshot", packed.out())) packed.out().remove("localCitation");
            }
        }
        System.out.println("NEXA uia snapshot focus=" + Objects.toString(focusEvidence, "ABSENT") + " focusedEditables=" + edits.values().stream().filter(ObservedEdit::focused).count());
        return packed.out();
    }

    private WindowsUiaInspector.SnapshotResult readScopedUia(WindowsUiaInspector.WindowCandidate target,
            int offset, int limit, BooleanSupplier permitted) throws Exception {
        return readScopedUia(target, offset, limit, permitted, false);
    }

    private WindowsUiaInspector.SnapshotResult readScopedUia(WindowsUiaInspector.WindowCandidate target,
            int offset, int limit, BooleanSupplier permitted, boolean cite) throws Exception {
        var snapshot = liveUia.readSnapshotPage(target, offset, limit, permitted, cite);
        if (snapshot.state() == WindowsUiaInspector.SnapshotState.STALE) {
            var live = liveWindows.findWindow(target.hwnd()).orElse(null);
            if (live != null && live.pid() == target.pid() && live.processStartEpochMs() == target.processStartEpochMs()
                    && live.visible() && !live.iconic() && !live.elevated() && processAllow.test(live)) {
                return liveUia.readManagedSnapshot(live, offset, limit, permitted);
            }
        }
        return snapshot;
    }

    /** The bound window, only while it is still the one observed and input to it is allowed. */
    private WindowsUiaInspector.WindowCandidate liveTarget(WindowRecord rec) {
        var target = liveWindows == null ? null : liveWindows.findWindow(rec.hwnd()).orElse(null);
        return target == null || target.pid() != rec.pid() || target.processStartEpochMs() != rec.processStartEpochMs()
                || !target.visible() || target.iconic() || target.elevated() || !processAllow.test(target) ? null : target;
    }

    /** Acts on a control through UI Automation, without the Owner's pointer. False means nothing was sent. */
    interface UiaAction {
        boolean send(WindowsUiaInspector.WindowCandidate target, String runtimeId, String pattern, String value,
                String direction, BooleanSupplier permitted, ScrollReadback scroll) throws Exception;
    }

    private volatile UiaAction uiaAction = (target, runtimeId, pattern, value, direction, permitted, scroll) -> {
        var out = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                target, "invoke", runtimeId, pattern, value, direction, permitted, 8);
        boolean sent=out.exitCode()==0 && out.stdout().contains("\"status\"");
        if (sent && scroll!=null) {
            try {
                scroll.measure(runtimeId,UIA_JSON.readTree(out.stdout()));
            } catch (java.io.IOException | RuntimeException unusable) {
                // Losing optional telemetry must not cause a second wheel dispatch.
                return true;
            }
        }
        return sent;
    };

    void useUiaActionForTest(UiaAction action) { this.uiaAction = action; }

    record RefPoint(int[] desktop,RefGap gap,String refusal,boolean alternate,String buttonScope) {
        RefPoint(int[] desktop,RefGap gap,String refusal,boolean alternate) { this(desktop,gap,refusal,alternate,null); }
        RefPoint(int[] desktop,RefGap gap) { this(desktop,gap,null,false); }
        static RefPoint at(int x,int y) { return new RefPoint(new int[]{x,y},null); }
    }

    private volatile ElementClick.Probe hitProbe=ElementClick::inspect;

    private RefPoint resolveObservedPoint(WindowRecord rec, String ref, String id, boolean click,
                                         List<Point> required, BooleanSupplier permitted) throws Exception {
        var target = liveTarget(rec);
        if (id == null) return pointUnavailable(RefGap.REF_UNBOUND);
        if (target == null) return pointUnavailable(RefGap.TARGET_UNAVAILABLE);
        if (click) {
            var hit=hitProbe.read(target,id,null,required,permitted);
            if (hit.reason()!=null) return new RefPoint(null,null,hit.reason(),false);
            return new RefPoint(new int[]{hit.point().x,hit.point().y},null,null,hit.alternate(),hit.buttonScope());
        }
        // Scroll and hover use the existing coordinates and have no click authority.
        var probe = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                target, "probe_control", id, null, null, null, permitted, 8);
        if (probe.exitCode() != 0) return pointUnavailable(RefGap.PROBE_FAILED);
        if (!probe.stdout().startsWith("{"))
            return pointUnavailable("PRIVATE".equals(probe.stdout().strip()) ? RefGap.PRIVATE : RefGap.PROBE_UNREADABLE);
        var data = UIA_JSON.readTree(probe.stdout());
        var gap = pointGap(data);
        if (gap != null) return pointUnavailable(gap);
        int x = data.path("l").asInt() + data.path("w").asInt() / 2;
        int y = data.path("t").asInt() + data.path("h").asInt() / 2;
        return liveWindows.windowAtPoint(x, y) == target.hwnd() ? RefPoint.at(x,y) : pointUnavailable(RefGap.POINT_WINDOW_MISMATCH);
    }

    enum RefGap { REF_UNBOUND, TARGET_UNAVAILABLE, PROBE_FAILED, PROBE_UNREADABLE, PRIVATE, DISABLED,
                  NO_BOUNDS, POINT_WINDOW_MISMATCH, TIMEOUT }

    static RefGap pointGap(JsonNode probe) {
        if (probe.path("pw").asBoolean()) return RefGap.PRIVATE;
        if (!probe.path("enabled").asBoolean()) return RefGap.DISABLED;
        return probe.path("w").asInt() <= 0 || probe.path("h").asInt() <= 0 ? RefGap.NO_BOUNDS : null;
    }

    private static RefPoint pointUnavailable(RefGap reason) {
        // Never log the probe contents: the control value can include private user text.
        System.out.println("NEXA Cua UIA ref gap=" + reason);
        return new RefPoint(null,reason);
    }

    /** Outcome of preparing the SDK frame for a UIA-ref click: a point, or the exact reason and SDK evidence. */
    record ClickFrame(int[] point, String reason, ObjectNode detail, int[] desktopPoint,
                      Bounds sdkBounds, int width, int height, Bounds liveBounds) {
        static ClickFrame failed(String reason, ObjectNode detail) {
            return new ClickFrame(null,reason,detail,null,null,0,0,null);
        }
        ClickFrame at(int[] desktop) { return new ClickFrame(point,reason,detail,desktop,sdkBounds,width,height,liveBounds); }
        List<Point> landing() {
            return ElementClick.landing(new Point(desktopPoint[0],desktopPoint[1]),sdkBounds,width,height,point);
        }
    }

    /** Native single left click for the shell Taskbar when the SDK registry never holds its HWND. */
    interface ShellClicker {
        void clickAt(int physicalX, int physicalY);
    }

    private volatile ShellClicker shellClicker = (x, y) -> new WindowInputController.Win32InputSender().clickAt(x, y);

    void useShellClickerForTest(ShellClicker clicker) { this.shellClicker = clicker; }

    interface WindowActivator { boolean activate(WindowsUiaInspector.WindowCandidate live, BooleanSupplier permitted) throws Exception; }
    private volatile WindowActivator activator = (live, permitted) -> BrowserWindowActivator.INSTANCE.activateBoundWindow(
            new WindowInfo(live.hwnd(), live.pid(), live.visible(), live.toolWindow(), live.owned(), live.iconic(), live.exePath(), live.title()),
            permitted);
    void useActivatorForTest(WindowActivator testActivator) { this.activator = testActivator; }

    /**
     * Protected native path for one case only: a UIA-ref left click on the Windows Taskbar (verified
     * Shell_TrayWnd/Shell_SecondaryTrayWnd of the system explorer.exe, ShellRole TASKBAR) that the SDK refused
     * with SDK_WINDOW_NOT_ENUMERATED, which proves no SDK input was sent. Binding, permit (already single-use),
     * identity, visibility and hit-test are re-checked right before one tagged SendInput click. The receipt is
     * SENT_UNVERIFIED: the next observation must show SearchHost before anything is typed.
     */
    private ObjectNode nativeShellClick(WindowRecord rec, ClickFrame refused, Map<String, String> args,
            BooleanSupplier permitted, BooleanSupplier sessionActive) {
        String bindingId = args.getOrDefault("binding_id", ""), snapshotId = args.getOrDefault("snapshot_id", "");
        String ref = args.getOrDefault("ref", ""), action = args.getOrDefault("action", ""), effectClass = args.getOrDefault("effect_class", "");
        int[] p = refused.desktopPoint();
        var live = liveWindows == null ? null : liveWindows.findWindow(rec.hwnd()).orElse(null);
        String cls = safeWindowClass(rec.hwnd());
        boolean taskbar = live != null && Set.of("Shell_TrayWnd", "Shell_SecondaryTrayWnd").contains(cls)
                && liveWindows.desktopShellRole(live) == WindowsUiaInspector.ShellRole.TASKBAR
                && liveWindows.desktopShellIdentity(live) == WindowsUiaInspector.ShellRole.TASKBAR;
        if (p == null || !taskbar || live.pid() != rec.pid() || live.processStartEpochMs() != rec.processStartEpochMs()
                || !live.visible() || live.iconic() || live.elevated() || !processAllow.test(live)
                || liveWindows.windowAtPoint(p[0], p[1]) != rec.hwnd()) {
            System.out.println("NEXA Cua click frame fallback=NONE reason=" + refused.reason() + " class=" + cls + " taskbar=" + taskbar);
            return refusedFrame(refused, bindingId, snapshotId, ref, action, effectClass);
        }
        if (!permitted.getAsBoolean() || (sessionActive != null && !sessionActive.getAsBoolean())) {
            return wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
        }
        String control = controlTargets.getOrDefault(rec, Map.of()).get(ref);
        observations.remove(obsKey(bindingId, snapshotId));
        editableTargets.remove(rec);
        controlTargets.remove(rec);
        BooleanSupplier active=() -> permitted.getAsBoolean() && (sessionActive==null || sessionActive.getAsBoolean());
        boolean shown=false;
        try {
            var covered=guardRefClick(rec,control,refused,args,active,null);
            if (covered!=null) return covered;
            showPointer(p, true);
            shown=true;
            if (!active.getAsBoolean()) return wireResult("CANCELLED",bindingId,snapshotId,ref,action,effectClass,"false","NONE","CANCELLED");
            // Start, Search and Task View toggle through UI Automation; app buttons offer no pattern and need the click below.
            if (control != null && uiaAction.send(live, control, "toggle", null, null, active, null)) {
                System.out.println("NEXA pointer=VIRTUAL route=UIA_TOGGLE action=click hwnd=" + rec.hwnd());
                return wireResult("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED",
                        "NATIVE_SHELL_CLICK_NEEDS_OBSERVATION");
            }
            if (!permitted.getAsBoolean() || (sessionActive != null && !sessionActive.getAsBoolean())) {
                return wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
            }
            if (control!=null) {
                covered=guardRefClick(rec,control,refused,args,active,null);
                if (covered!=null) return covered;
            }
            if (!active.getAsBoolean()) return wireResult("CANCELLED",bindingId,snapshotId,ref,action,effectClass,"false","NONE","CANCELLED");
            System.out.println("NEXA pointer=REAL reason=NO_UIA_PATTERN action=click hwnd=" + rec.hwnd());
            System.out.println("NEXA Cua click frame fallback=NATIVE_SHELL_CLICK sdkReason=" + refused.reason()
                    + " hwnd=" + rec.hwnd() + " pid=" + rec.pid() + " class=" + cls + " point=" + p[0] + "," + p[1]);
            try {
                shellClicker.clickAt(p[0], p[1]);
            } catch (RuntimeException failed) {
                System.out.println("NEXA Cua click frame fallback=NATIVE_SHELL_CLICK receipt=UNKNOWN error=" + failed.getClass().getSimpleName());
                return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "NATIVE_SHELL_CLICK_FAILED");
            }
            return wireResult("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED",
                    "NATIVE_SHELL_CLICK_NEEDS_OBSERVATION");
        } catch (Exception unknown) {
            return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "NATIVE_SHELL_CLICK_FAILED");
        } finally {
            if (shown) showPointer(p, false);
        }
    }

    /**
     * Makes the SDK read the bound window in this Cua session before a UIA-ref click and maps the verified
     * desktop point into that frame. Every refusal keeps its own reason and the sanitized SDK payload,
     * so a live run can tell "SDK refused the call" from "SDK never enumerates this HWND" (for example a
     * Taskbar excluded by design) from "the target moved". Nothing here sends input.
     */
    ClickFrame prepareCuaClickFrame(WindowRecord target, int[] screen, BooleanSupplier permitted) throws Exception {
        WindowsTools.check(permitted);
        String cls = safeWindowClass(target.hwnd());
        String who = "hwnd=" + target.hwnd() + " pid=" + target.pid() + " class=" + cls;
        var listed = transport.invoke("list_windows", withSession(Map.of(
                "pid", target.pid(), "on_screen_only", false)), 8_000L, false);
        if (!listed.ok() || listed.resultJson().path("isError").asBoolean(false)) {
            return logged(ClickFrame.failed("SDK_LIST_WINDOWS_REFUSED",
                    prepend(cuaFailure(listed, ""), "step=list_windows(pid) " + who)));
        }
        var filtered = windowRows(structuredContent(listed.resultJson()));
        boolean enumerated = containsWindow(filtered, target);
        String evidence = who + " pidFilteredRows=" + filtered.size() + " pidFilterHonored="
                + filtered.stream().allMatch(w -> w.path("pid").asLong() == target.pid())
                + " samePid=" + summarizeRows(filtered, target.pid());
        if (!enumerated && windowOnly)
            return logged(ClickFrame.failed("SDK_WINDOW_NOT_ENUMERATED",
                    diagnostic(listed.abiStatus(), "step=list_windows(pid) bound window missing")));
        if (!enumerated) {
            // Discriminate an ignored pid filter from a window the SDK registry never holds.
            WindowsTools.check(permitted);
            var all = transport.invoke("list_windows", withSession(Map.of("on_screen_only", false)), 8_000L, false);
            var unfiltered = all.ok() && !all.resultJson().path("isError").asBoolean(false)
                    ? windowRows(structuredContent(all.resultJson())) : List.<JsonNode>of();
            enumerated = containsWindow(unfiltered, target);
            evidence += " unfilteredRows=" + unfiltered.size() + " unfilteredContainsHwnd=" + enumerated
                    + " unfilteredSamePid=" + summarizeRows(unfiltered, target.pid());
            if (!enumerated) {
                return logged(ClickFrame.failed("SDK_WINDOW_NOT_ENUMERATED",
                        diagnostic(all.abiStatus(), "step=list_windows " + evidence)));
            }
        }
        WindowsTools.check(permitted);
        if (windowOnly && liveTarget(target) == null)
            return logged(ClickFrame.failed("TARGET_IDENTITY_CHANGED", diagnostic(0, "window changed before frame")));
        var result = transport.invoke("get_window_state", withSession(Map.of(
                "pid", target.pid(), "window_id", target.hwnd(), "include_screenshot", true,
                "include_accessibility_tree", false)), 8_000L, false);
        if (!result.ok() || result.resultJson().path("isError").asBoolean(false)) {
            return logged(ClickFrame.failed("SDK_FRAME_REFUSED",
                    prepend(cuaFailure(result, ""), "step=get_window_state(screenshot) " + evidence)));
        }
        var state = structuredContent(result.resultJson());
        var encoded = extractImageBase64(result.resultJson());
        if (state == null || encoded == null) {
            return logged(ClickFrame.failed("SDK_FRAME_MISSING", diagnostic(result.abiStatus(),
                    "step=get_window_state(screenshot) noImage=" + (encoded == null) + " " + evidence)));
        }
        var actual = liveWindows.findWindow(target.hwnd()).orElse(null);
        if (actual == null || actual.pid() != target.pid() || actual.processStartEpochMs() != target.processStartEpochMs()
                || liveWindows.windowAtPoint(screen[0], screen[1]) != target.hwnd()) {
            return logged(ClickFrame.failed("TARGET_OR_HIT_CHANGED", diagnostic(result.abiStatus(),
                    "step=hit_test " + who + " point=" + screen[0] + "," + screen[1]
                            + " hit=" + liveWindows.windowAtPoint(screen[0], screen[1]))));
        }
        int w = state.path("screenshot_width").asInt(0);
        int h = state.path("screenshot_height").asInt(0);
        if (w <= 0 || h <= 0) {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            try {
                var image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null) {
                    return logged(ClickFrame.failed("SDK_FRAME_MISSING", diagnostic(result.abiStatus(),
                            "step=decode_frame undecodable " + who)));
                }
                w = image.getWidth();
                h = image.getHeight();
                WindowsVisionCapture.clearImage(image);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
        Bounds bounds = readBounds(state, null);
        if (bounds.width() <= 0 || bounds.height() <= 0 || state.path("bounds").isMissingNode()) {
            bounds = target.windowBounds();
        }
        String geometry = who + " bounds=" + bounds.left() + "," + bounds.top() + "," + bounds.width() + "x" + bounds.height()
                + " frame=" + w + "x" + h + " point=" + screen[0] + "," + screen[1];
        int dx = screen[0] - bounds.left(), dy = screen[1] - bounds.top();
        if (bounds.width() <= 0 || bounds.height() <= 0 || dx < 0 || dy < 0 || dx >= bounds.width() || dy >= bounds.height()) {
            return logged(ClickFrame.failed("POINT_OUTSIDE_FRAME", diagnostic(result.abiStatus(), "step=map " + geometry)));
        }
        int[] mapped = {(int) ((long) dx * w / bounds.width()), (int) ((long) dy * h / bounds.height())};
        System.out.println("NEXA Cua click frame ok " + geometry + " mapped=" + mapped[0] + "," + mapped[1]
                + " pidFilteredRows=" + filtered.size());
        return new ClickFrame(mapped,null,null,screen,bounds,w,h,liveWindows.windowBounds(actual).orElse(null));
    }

    private static ClickFrame logged(ClickFrame frame) {
        System.out.println("NEXA Cua click frame reason=" + frame.reason() + " detail=" + frame.detail());
        return frame;
    }

    /** Puts the step context first while keeping the receipt within ToolCatalog's 24-message limit. */
    private static ObjectNode prepend(ObjectNode detail, String message) {
        var messages = (ArrayNode) detail.get("messages");
        var redacted = new java.util.LinkedHashSet<String>();
        addCuaMessage(redacted, message, "");
        if (redacted.isEmpty()) return detail;
        if (messages.size() >= 24) {
            messages.remove(messages.size() - 1);
            detail.put("truncated", true);
        }
        messages.insert(0, redacted.iterator().next());
        return detail;
    }

    private static ObjectNode diagnostic(int abiStatus, String message) {
        var detail = WindowsTools.JSON.objectNode().put("abiStatus", abiStatus);
        var redacted = new java.util.LinkedHashSet<String>();
        addCuaMessage(redacted, message, "");
        var messages = detail.putArray("messages");
        redacted.forEach(messages::add);
        return detail;
    }

    private static List<JsonNode> windowRows(JsonNode listing) {
        var windows = listing == null ? null : listing.has("windows") ? listing.get("windows") : listing.get("items");
        if (windows == null || !windows.isArray()) return List.of();
        var rows = new ArrayList<JsonNode>();
        windows.forEach(rows::add);
        return rows;
    }

    private static boolean containsWindow(List<JsonNode> rows, WindowRecord target) {
        return rows.stream().anyMatch(w -> w.path("window_id").asLong() == target.hwnd() && w.path("pid").asLong() == target.pid());
    }

    /** HWND/class/on-screen of up to 8 rows of one PID; titles are left out on purpose. */
    private static String summarizeRows(List<JsonNode> rows, long pid) {
        var out = new StringBuilder("[");
        int n = 0;
        for (var w : rows) {
            if (w.path("pid").asLong() != pid) continue;
            if (n++ == 8) { out.append("..."); break; }
            if (n > 1) out.append(';');
            out.append(w.path("window_id").asLong()).append(':')
                    .append(w.path("class_name").asText("?").replaceAll("[^A-Za-z0-9_.-]", "")).append(':')
                    .append(w.path("is_on_screen").asText(w.path("on_screen").asText("?")));
        }
        return out.append(']').toString();
    }

    private volatile java.util.function.LongFunction<String> windowClass = CuaDesktopBackend::shellWindowClass;

    private String safeWindowClass(long hwnd) {
        try {
            return windowClass.apply(hwnd).replaceAll("[^A-Za-z0-9_.-]", "");
        } catch (Throwable unavailable) {
            return "?";
        }
    }

    /**
     * The SDK listing omits shell surfaces (1135: the Taskbar HWND was in neither listing), so a window that just
     * opened from the Taskbar or Search was reported WINDOW_NOT_FOUND. Resolve names the same way the native inspector
     * does (exact executable, then title, then a hosted app's executable) over the live window list.
     */
    private static final java.util.regex.Pattern WINDOW_CHOICE = java.util.regex.Pattern.compile("(.+) #(\\d{1,19})");

    /** Names one window among several that match, even when their titles are identical (1135 bf33422a). */
    private static String windowChoice(JsonNode match) {
        String app = WindowsUiaInspector.safeApp(match.path("app_name").asText(""));
        return app.isBlank() ? "" : app.substring(0, Math.min(38, app.length())) + " #" + match.path("window_id").asText();
    }

    private List<JsonNode> nativeMatches(String appSelector) {
        if (liveWindows == null || appSelector == null || appSelector.isBlank()
                || "DESKTOP_SHELL".equalsIgnoreCase(appSelector.strip())) return List.of();
        var exact = WINDOW_CHOICE.matcher(appSelector.strip());
        if (exact.matches()) {
            // The number only narrows a name that already matches; every eligibility check below still applies.
            var chosen = nativeMatches(exact.group(1)).stream()
                    .filter(m -> exact.group(2).equals(m.path("window_id").asText())).toList();
            if (!chosen.isEmpty()) return chosen;
        }
        var eligible = liveWindows.listTopLevelWindows().stream()
                .filter(w -> w.visible() && !w.iconic() && processAllow.test(w) && !nexaOwned(w)
                        && !WindowsUiaInspector.appStem(w.exePath()).isEmpty()).toList();
        String needle = appSelector.strip().toLowerCase(Locale.ROOT);
        var found = WindowsUiaInspector.matchByExecutable(eligible, needle);
        if (found.isEmpty()) found = WindowsUiaInspector.matchByTitle(eligible, needle);
        if (found.isEmpty()) found = WindowsUiaInspector.matchByHostedExecutable(liveWindows, eligible, needle);
        if (windowOnly) found = processAllow.includeRoot(needle, eligible, found);
        return found.stream().map(this::nativeRow).toList();
    }

    /** NEXA's own Orb and services are never a target, as in the native inspector. */
    private static boolean nexaOwned(WindowsUiaInspector.WindowCandidate window) {
        return NexaProcessIdentity.protectedProcess(window, ProcessHandle.current().pid());
    }

    private volatile long windowSettleMs = 2_000;
    void useWindowSettleForTest(long ms) { this.windowSettleMs = ms; }

    /**
     * A window that a click or Enter just launched can take a moment to appear (1135 790d6f8: Edge and Notepad runs
     * spent their model turns on WINDOW_NOT_FOUND). Before answering "not found", watch the live window list briefly
     * for the same name; this reads only and spends no model turn.
     */
    List<JsonNode> resolveWindows(String app, BooleanSupplier permitted) throws Exception {
        var found = findMatchingWindows(app);
        if (!found.isEmpty() || liveWindows == null || app == null || "DESKTOP_SHELL".equalsIgnoreCase(app.strip())) return found;
        long started = System.nanoTime(), deadline = started + windowSettleMs * 1_000_000L;
        while (System.nanoTime() < deadline) {
            Thread.sleep(Math.min(250, Math.max(1, windowSettleMs)));
            WindowsTools.check(permitted);
            var later = nativeMatches(app);
            if (!later.isEmpty()) {
                System.out.println("NEXA Cua window appeared after settle waitedMs=" + (System.nanoTime() - started) / 1_000_000L
                        + " count=" + later.size());
                return later;
            }
        }
        return found;
    }

    /** What is in front now, so a NOT_FOUND tells the planner which window it can observe instead. */
    private ObjectNode withForeground(ObjectNode out) {
        if (liveWindows == null || windowOnly) return out;
        var front = liveWindows.findWindow(liveWindows.foregroundHwnd()).orElse(null);
        if (front == null || !front.visible() || front.elevated() || !processAllow.test(front) || nexaOwned(front)
                || PrivateSurfacePolicy.isPrivate(front.exePath(), front.title())) return out;
        var role = liveWindows.desktopShellRole(front);
        var hint = out.putObject("foreground");
        if (role != WindowsUiaInspector.ShellRole.NONE) {
            hint.put("app", "DESKTOP_SHELL").put("title", "").put("surfaceRole", role.name());
        } else {
            hint.put("app", WindowsUiaInspector.safeApp(front.exePath())).put("title", WindowsUiaInspector.safeTitle(front.title()));
        }
        return out;
    }

    private JsonNode nativeRow(WindowsUiaInspector.WindowCandidate target) {
        var selected = WindowsTools.JSON.objectNode().put("window_id", target.hwnd()).put("pid", target.pid())
                .put("title", target.title()).put("app_name", WindowTools.appName(target.exePath()) + ".exe");
        liveWindows.windowBounds(target).ifPresent(b -> selected.putObject("bounds")
                .put("x", b.left()).put("y", b.top()).put("width", b.width()).put("height", b.height()));
        return selected;
    }

    /** Visible static text, redacted and bounded like every other label. Evidence only: it is never a target. */
    static void withTexts(ObjectNode out, List<String> texts) {
        var row = WindowsTools.JSON.arrayNode();
        for (String text : texts) {
            String label = ToolCatalog.privateText(text, ToolCatalog.MAX_UIA_TEXT_CHARS);
            if (!label.isBlank() && row.size() < ToolCatalog.MAX_UIA_TEXTS) row.add(label);
        }
        if (row.isEmpty() || out.toString().length() + row.toString().length() + 32 > ToolCatalog.MAX_UIA_SNAPSHOT_BYTES / 2) return;
        out.set("texts", row);
    }

    /** Lets the Server tell the planner why no ref shows f=true (e.g. keyboard focus is in another process). */
    static void withFocusEvidence(ObjectNode out, String evidence) {
        if (evidence == null || !Set.of("MATCHED", "CONTAINED", "OTHER_PROCESS", "UNAVAILABLE", "NONE").contains(evidence)) return;
        if (out.toString().length() + 32 > ToolCatalog.MAX_UIA_SNAPSHOT_BYTES) return;
        out.put("focus", evidence);
    }

    /** Several windows match: say which, so the model can observe again with a narrower name. Nothing is chosen. */
    private static ObjectNode ambiguousUiaResult(List<JsonNode> matches) {
        ObjectNode out = emptyUiaResult("AMBIGUOUS", "MULTIPLE_WINDOWS_MATCH");
        ArrayNode cands = (ArrayNode) out.get("candidates");
        for (JsonNode m : matches) {
            if (cands.size() >= 6) break;
            String app = windowChoice(m);
            if (app.isBlank()) continue;
            cands.addObject().put("app", app).put("title", WindowsUiaInspector.safeTitle(m.path("title").asText("")));
        }
        return out;
    }

    void useWindowSourceForTest(WindowsUiaInspector.WindowSource source, java.util.function.LongFunction<String> classes) {
        this.liveWindows = source;
        if (classes != null) this.windowClass = classes;
    }

    private static boolean editableKind(String kind) {
        return Set.of("edit", "combo", "document").contains(kind);
    }

    interface EntryReader {
        java.util.Optional<WindowInputController.ControlProbe> read(WindowsUiaInspector.WindowCandidate window,
                String runtimeId, BooleanSupplier active) throws Exception;
    }

    private EntryReader entryReader = WindowInputController::readControl;
    private EntryReader editorReader = WindowInputController::readEditor;

    void useEntryReaderForTest(WindowRecord record, String ref, String runtimeId, boolean focused, EntryReader reader) {
        editableTargets.put(record, Map.of(ref, new ObservedEdit(runtimeId, focused, "edit")));
        entryReader = reader;
        editorReader = reader;
    }

    // Probe the original editor identity on every read. Never use the new focused field as a substitute.
    private EntryVerification.Check entryCheck(WindowRecord rec, String id, BooleanSupplier active, String text, boolean beforeEnter,
                                  String verifiedKind, boolean document) {
        if (id == null || liveWindows == null) return new EntryVerification.Check("ENTRY_UIA_REQUIRED", null);
        if (!active.getAsBoolean()) return new EntryVerification.Check("ENTRY_CANCELLED", null);
        if (!unlockedProbe.getAsBoolean()) return new EntryVerification.Check("DESKTOP_LOCKED_OR_UAC", null);
        var window = liveTarget(rec);
        if (window == null) return new EntryVerification.Check("ENTRY_TARGET_CHANGED", null);
        if (liveWindows.foregroundHwnd() != rec.hwnd())
            return new EntryVerification.Check(beforeEnter ? "FOCUS_LOST_BEFORE_SUBMIT" : "ENTRY_TARGET_CHANGED",null);
        WindowInputController.ControlProbe state;
        try {
            state = (verifiedKind==null ? entryReader : editorReader).read(window,id,active).orElse(null);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return new EntryVerification.Check("ENTRY_READ_FAILED", null);
        }
        if (state == null) return new EntryVerification.Check("ENTRY_READ_FAILED", null);
        if (state.passwordSurface()) return new EntryVerification.Check("PASSWORD_FIELD_VISIBLE", state);
        if (!state.enabled() || !state.focused()) return new EntryVerification.Check("EDITABLE_FOCUS_NOT_VERIFIED", state);
        if (!unlockedProbe.getAsBoolean()) return new EntryVerification.Check("DESKTOP_LOCKED_OR_UAC", state);
        if (liveTarget(rec) == null) return new EntryVerification.Check("ENTRY_TARGET_CHANGED",state);
        if (liveWindows.foregroundHwnd() != rec.hwnd())
            return new EntryVerification.Check(beforeEnter ? "FOCUS_LOST_BEFORE_SUBMIT" : "ENTRY_TARGET_CHANGED",state);
        if (!active.getAsBoolean()) return new EntryVerification.Check("ENTRY_CANCELLED", state);
        if (verifiedKind!=null) {
            String refusal=state.editorRefusal(verifiedKind,true,document);
            if (refusal!=null) return new EntryVerification.Check(refusal, state);
        }
        if (text == null) return new EntryVerification.Check(null, state); // separately permitted Ctrl+A on the observed focused edit
        return new EntryVerification.Check(beforeEnter ? state.submitRefusal(text) : state.entryRefusal(text), state);
    }

    /** Places the virtual cursor strictly inside clientBox beside an observed editor; never guesses missing bounds. */
    static int[] besideEditorPoint(WindowInputController.ControlProbe probe) {
        if (probe == null || probe.physicalBox() == null || probe.clientBox() == null) return null;
        Bounds field = probe.physicalBox();
        Bounds client = probe.clientBox();
        if (field.width() <= 0 || field.height() <= 0 || client.width() <= 0 || client.height() <= 0) return null;
        int visLeft = Math.max(field.left(), client.left());
        int visTop = Math.max(field.top(), client.top());
        int visRight = Math.min(field.left() + field.width(), client.left() + client.width());
        int visBottom = Math.min(field.top() + field.height(), client.top() + client.height());
        if (visRight <= visLeft || visBottom <= visTop) return null;
        int clientLeft = client.left();
        int clientRight = client.left() + client.width() - 1;
        int gap = 8;
        int cx;
        if (visRight + gap <= clientRight) cx = visRight + gap;
        else if (visLeft - gap >= clientLeft) cx = visLeft - gap;
        else cx = Math.max(visLeft, visRight - gap);
        int cy = Math.min(visBottom - 1, visTop + Math.min(Math.max(0, (visBottom - visTop) / 2), 36));
        if (cx < clientLeft || cx > clientRight || cy < client.top() || cy >= client.top() + client.height()) return null;
        return new int[]{cx, cy};
    }

    private String editorWindowGap(WindowRecord rec) {
        if (!unlockedProbe.getAsBoolean()) return "DESKTOP_LOCKED_OR_UAC";
        if (liveTarget(rec)==null || liveWindows.foregroundHwnd()!=rec.hwnd()) return "EDITOR_WINDOW_CHANGED";
        return null;
    }

    private String focusOnce(WindowRecord rec, ObservedEdit editor,
                             WindowInputController.ControlProbe before, BooleanSupplier active) throws Exception {
        var picked=hitProbe.read(liveTarget(rec),editor.id(),before,List.of(),active);
        if (picked.reason()!=null) return picked.reason();
        var point=picked.point();
        if (point==null || liveWindows.windowAtPoint(point.x,point.y)!=rec.hwnd()) return "TARGET_OBSCURED";
        ElementClick.log("EDITOR",picked.alternate() ? "EXPOSED" : "CENTER");
        var frame=prepareCuaClickFrame(rec,new int[]{point.x,point.y},active);
        if (frame.point()==null) return frame.reason();
        // The SDK frame lookup can outlast the UIA read. Never aim at a moved field.
        String gap=editorWindowGap(rec);
        if (gap!=null || !active.getAsBoolean()) return gap!=null ? gap : "ENTRY_CANCELLED";
        var live=editorReader.read(liveTarget(rec),editor.id(),active).orElse(null);
        if (live==null) return "ENTRY_READ_FAILED";
        gap=live.editorRefusal(editor.kind(),false,false);
        if (gap!=null) return gap;
        if (!before.physicalBox().equals(live.physicalBox()) || !before.clientBox().equals(live.clientBox())
                || liveWindows.windowAtPoint(point.x,point.y)!=rec.hwnd()) return "EDITOR_WINDOW_CHANGED";
        if (live.focused()) return null;
        gap=editorWindowGap(rec);
        if (gap!=null || !active.getAsBoolean()) return gap!=null ? gap : "ENTRY_CANCELLED";
        var input=withSession(Map.of("pid",rec.pid(),"window_id",rec.hwnd(),"delivery_mode","background",
                "x",frame.point()[0],"y",frame.point()[1]));
        int[] desktop={point.x,point.y};
        gap=confirmClick(rec,null,editor.id(),frame,before,active,null);
        if (gap!=null) return "CANCELLED".equals(gap) ? "ENTRY_CANCELLED" : gap;
        showPointer(desktop,true);
        try {
            if (!active.getAsBoolean() || editorWindowGap(rec)!=null) return "ENTRY_CANCELLED";
            var result=transport.invokeInput("click",input,10_000L,active);
            if (!result.ok() || result.resultJson().path("isError").asBoolean(false))
                return "EDITOR_CLICK_UNCERTAIN";
            return null;
        } finally {
            showPointer(desktop,false);
        }
    }

    private boolean focusedEditMatches(WindowRecord bound, String runtimeId, BooleanSupplier permitted) throws Exception {
        String why = focusGap(bound, runtimeId, permitted);
        if (why != null) {
            // Missing focus evidence, not a key failure: nothing is typed and the loop observes again.
            System.out.println("NEXA focus evidence verified=false reason=" + why + " hwnd=" + bound.hwnd()
                    + " uiaFocus=" + liveUia.lastFocusEvidence);
        }
        return why == null;
    }

    /** Null when the bound editable ref holds keyboard focus now; otherwise which check failed. */
    String focusGap(WindowRecord bound, String runtimeId, BooleanSupplier permitted) throws Exception {
        if (runtimeId == null) return "REF_NOT_FOCUSED_WHEN_OBSERVED";
        if (liveWindows.foregroundHwnd() != bound.hwnd()) return "FOREGROUND_NOT_BOUND_WINDOW";
        var window = liveWindows.findWindow(bound.hwnd()).orElse(null);
        if (window == null || window.pid() != bound.pid() || window.processStartEpochMs() != bound.processStartEpochMs()
                || !window.visible() || window.iconic() || window.elevated() || !processAllow.test(window)) return "WINDOW_IDENTITY_CHANGED";
        var state = readScopedUia(window, 0, 4096, permitted);
        if (state.state() != WindowsUiaInspector.SnapshotState.OK) return "UIA_" + state.state().name();
        if (liveWindows.foregroundHwnd() != bound.hwnd()) return "FOREGROUND_CHANGED_DURING_READ";
        boolean focusedEditable = false;
        for (var r : state.refs()) {
            if (!r.focused() || !editableKind(r.kind())) continue;
            if (runtimeId.equals(r.runtimeId())) return null;
            focusedEditable = true;
        }
        return focusedEditable ? "FOCUS_ON_OTHER_EDITABLE" : "NO_FOCUSED_EDITABLE";
    }

    private WindowsUiaInspector.WindowCandidate captureTarget(long hwnd, int pid) {
        if (liveWindows == null || !unlockedProbe.getAsBoolean()) return null;
        var live = liveWindows.findWindow(hwnd).orElse(null);
        if (live == null || live.hwnd() != hwnd || live.pid() != pid || !live.visible() || live.iconic()
                || live.elevated() || !processAllow.test(live) || PrivateSurfacePolicy.isPrivate(live.exePath(), live.title()))
            return null;
        return live;
    }

    @Override
    public JsonNode windowVisionRead(String app, String payloadRef, int observeMs, boolean allowForegroundRecovery, BooleanSupplier permitted) throws Exception {
        WindowsTools.check(permitted);
        if (!unlockedProbe.getAsBoolean()) {
            return visionFailure("UAC_SECURE_DESKTOP", app, "", "DESKTOP_LOCKED_OR_UAC", List.of());
        }
        List<JsonNode> matches = resolveWindows(app, permitted);
        if (matches.isEmpty()) return visionFailure("NOT_FOUND", app, "", "WINDOW_NOT_FOUND", List.of());
        if (matches.size() > 1) return visionFailure("AMBIGUOUS", app, "", "MULTIPLE_WINDOWS_MATCH", matches);

        JsonNode w = matches.get(0);
        long hwnd = w.path("window_id").asLong(0);
        int pid = w.path("pid").asInt(0);
        String appName = w.path("app_name").asText("");
        String title = w.path("title").asText("");
        if (PrivateSurfacePolicy.isPrivate(appName, title)) {
            return visionFailure("PRIVATE", appName, title, "PRIVATE_SURFACE", List.of());
        }

        // The screenshot may exclude the invisible resize border. Compare live Win32
        // geometry with the Win32 geometry at capture, never with the SDK crop.
        var nativeBounds = nativeBounds(hwnd,pid);
        var capture = windowOnly ? captureTarget(hwnd, pid) : null;
        if (windowOnly && capture == null) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        CuaSdkTransport.InvokeResult res = transport.invoke("get_window_state", withSession(Map.of(
                "pid", pid,
                "window_id", hwnd,
                "include_screenshot", true,
                "include_accessibility_tree", false
        )), 25_000L, false);
        if (res.cancelled()) throw new ToolFailure(ToolProtocol.Error.CANCELLED);
        JsonNode sc = res.ok() ? structuredContent(res.resultJson()) : null;
        String imgB64 = res.ok() ? extractImageBase64(res.resultJson()) : null;
        if (!res.ok() || imgB64 == null || imgB64.isBlank()) {
            // The window was found (often through the native list) but the SDK cannot capture it, e.g. a shell
            // surface it never enumerates. That is a read that took no pixels, not an Agent fault (1135 c950e2c
            // Calculator run d3165d3b stopped on NATIVE_ERROR here). Say so; the loop observes again through UIA.
            System.out.println("NEXA Cua vision capture unavailable sdkOk=" + res.ok() + " code=" + Objects.toString(res.errorCode(), "-")
                    + " hwnd=" + hwnd);
            return visionFailure("OCCLUDED", appName, title, "SDK_CAPTURE_UNAVAILABLE", List.of());
        }
        byte[] rawBytes = Base64.getDecoder().decode(imgB64);
        byte[] jpeg;
        int imgW;
        int imgH;
        int sdkW;
        int sdkH;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(rawBytes));
            if (img == null) {
                throw new ToolFailure(ToolProtocol.Error.NATIVE_ERROR);
            }
            sdkW = img.getWidth();
            sdkH = img.getHeight();
            BufferedImage scaled = scaleDownIfNeeded(img);
            imgW = scaled.getWidth();
            imgH = scaled.getHeight();
            jpeg = encodeJpeg(scaled);
            WindowsVisionCapture.clearImage(img);
            if (scaled != img) WindowsVisionCapture.clearImage(scaled);
        } finally {
            Arrays.fill(rawBytes, (byte) 0);
        }
        if (jpeg.length > MAX_JPEG_BYTES) {
            Arrays.fill(jpeg, (byte) 0);
            throw new ToolFailure(ToolProtocol.Error.RESPONSE_TOO_LARGE);
        }

        LargePayloadProtocol.Descriptor desc;
        try {
            if (capture != null) {
                var after = captureTarget(hwnd, pid);
                if (after == null || after.processStartEpochMs() != capture.processStartEpochMs())
                    throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
            }
            desc = uploader.upload(payloadRef, jpeg, permitted);
        } catch (LargePayloadClient.UploadException ue) {
            throw new ToolFailure(mapUploadError(ue.code()));
        } finally {
            Arrays.fill(jpeg, (byte) 0);
        }

        String bid = newBindingId();
        String sid = newSnapshotId();
        Bounds bounds = readBounds(sc, w);
        long startMs = capture != null ? capture.processStartEpochMs() : processStartMs(pid);
        observations.put(obsKey(bid, sid), new WindowRecord(
                hwnd, pid, startMs, appName, title, bounds,
                sc == null ? 1.0 : sc.path("frame_scale").asDouble(1.0),
                imgW, imgH, sdkW, sdkH, bid, sid, "IMAGE_PIXELS",
                sc == null ? "" : sc.path("snapshot_id").asText(""), Instant.now(), List.of("u1"),
                nativeBounds != null && nativeBounds.equals(nativeBounds(hwnd,pid))
                        && (hasOrigin(sc) || (sc==null || !sc.has("bounds")) && hasOrigin(w)) ? nativeBounds : null));

        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", "CAPTURED");
        out.put("app", WindowsUiaInspector.safeApp(appName));
        out.put("title", WindowsUiaInspector.safeTitle(title));
        out.put("payloadRef", desc.ref());
        out.put("sha256", desc.sha256());
        out.put("sizeBytes", desc.sizeBytes());
        out.put("width", imgW);
        out.put("height", imgH);
        out.set("candidates", WindowsTools.JSON.arrayNode());
        out.put("bindingId", bid);
        out.put("snapshotId", sid);
        out.put("ref", "u1");
        out.put("coordinateSpace", "IMAGE_PIXELS");
        return out;
    }

    final SdkEmission.Signals emissionSignals = new SdkEmission.Signals();

    @Override
    public JsonNode windowInputAction(Map<String, String> args, BooleanSupplier permitted, BooleanSupplier sessionActive) throws Exception {
        return windowInputAction(args,permitted,sessionActive,null);
    }

    JsonNode windowInputAction(Map<String,String> args,BooleanSupplier permitted,BooleanSupplier sessionActive,
                               ScrollReadback scroll) throws Exception {
        var emission=new SdkEmission(emissionSignals);
        JsonNode result;
        try {
            result=dispatch(args,permitted,sessionActive,emission,scroll);
        } catch (Exception failure) {
            if (!emission.started()) throw failure;
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            result=wireResult("UNKNOWN",args.get("binding_id"),args.get("snapshot_id"),args.get("ref"),
                    args.get("action"),args.get("effect_class"),"unknown","NONE","DISPATCH_INTERRUPTED");
            if ("type_and_submit".equals(args.get("action")) && emission.fullyTyped(args.getOrDefault("text","")))
                ((ObjectNode)result).put("submitStatus","UNKNOWN");
        }
        return emission.finish(result,args.getOrDefault("text",""),
                permitted.getAsBoolean() && (sessionActive==null || sessionActive.getAsBoolean()));
    }

    private JsonNode dispatch(Map<String,String> args,BooleanSupplier permitted,
                              BooleanSupplier sessionActive,SdkEmission emission,ScrollReadback scroll) throws Exception {
        String bindingId = args.getOrDefault("binding_id", "");
        String snapshotId = args.getOrDefault("snapshot_id", "");
        String ref = args.getOrDefault("ref", "");
        String action = args.getOrDefault("action", "");
        String effectClass = args.getOrDefault("effect_class", "");
        String text = args.getOrDefault("text", "");
        String permitId = args.getOrDefault("permit_id", "");
        String mode = args.getOrDefault("execution_mode", "DRIVE").strip().toUpperCase(Locale.ROOT);

        if ("GUIDE".equals(mode)) {
            if (annotator == null) {
                return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OVERLAY_UNAVAILABLE");
            }
            JsonNode guided = annotator.execute(Map.of(
                    "action", "show", "binding_id", bindingId, "snapshot_id", snapshotId, "ref", ref,
                    "style", "arrow", "color", "cyan", "label", "Hướng dẫn thao tác", "step", "1", "duration_seconds", "8"
            ), permitted, null, sessionActive);
            String st = "SHOWN".equals(guided.path("status").asText()) ? "GUIDE_SHOWN" : "STALE_TARGET";
            return wireResult(st, bindingId, snapshotId, ref, action, effectClass, "false", "NONE",
                    "GUIDE_SHOWN".equals(st) ? null : guided.path("reason").asText("OVERLAY_UNAVAILABLE"));
        }
        if ("BACKGROUND".equals(mode)) {
            return wireResult("BACKGROUND_UNSUPPORTED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "REQUIRES_DRIVE_MODE");
        }
        if (permitId.isBlank() || !permitId.matches("^inp_[0-9a-f]{32}$")) {
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REQUIRED");
        }
        synchronized (seenPermits) {
            if (!seenPermits.add(permitId)) {
                return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REPLAYED");
            }
        }
        if (!permitted.getAsBoolean() || (sessionActive != null && !sessionActive.getAsBoolean())) {
            return wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
        }
        if (!unlockedProbe.getAsBoolean()) {
            return wireResult("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "DESKTOP_LOCKED_OR_UAC");
        }
        if ("ROUTINE".equals(args.get("input_policy"))
                && (WindowInputSafety.requiresReview(args.getOrDefault("consequence", ""))
                || WindowInputSafety.mechanicalConsequence(action, text) != WindowInputSafety.Consequence.NONE)) {
            return wireResult("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONSEQUENCE_REQUIRES_REVIEW");
        }

        WindowRecord rec = observations.get(obsKey(bindingId, snapshotId));
        if (rec == null) {
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "BINDING_EXPIRED_OR_STALE");
        }
        if (windowOnly && liveTarget(rec) == null) {
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "TARGET_IDENTITY_CHANGED");
        }
        if (PrivateSurfacePolicy.isPrivate(rec.app(), rec.title())) {
            return wireResult("PRIVATE", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PRIVATE_SURFACE");
        }
        long currentStart = processStartMs(rec.pid());
        if (rec.processStartEpochMs() > 0 && currentStart > 0 && currentStart != rec.processStartEpochMs()) {
            observations.remove(obsKey(bindingId, snapshotId));
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "TARGET_IDENTITY_CHANGED");
        }

        String controlId=controlTargets.getOrDefault(rec,Map.of()).get(ref);
        var trackGoal=SliderTarget.parse(args.get(SliderTarget.FIELD));
        Slider track=trackGoal==null || trackGoal.index()>rec.sliders().size() ? null : rec.sliders().get(trackGoal.index()-1);
        boolean onTrack=rec.sliders().stream().anyMatch(s -> s.track() && s.runtimeId().equals(controlId));
        boolean keyAction="hotkey".equals(action);
        if (args.containsKey(SliderTarget.FIELD)) {
            if (!("click".equals(action) || keyAction) || !"UIA_REF".equals(rec.coordinateSpace())
                    || track==null || !track.track() || (!keyAction || onTrack) && !track.runtimeId().equals(controlId)
                    || controlId==null || !controlTargets.getOrDefault(rec,Map.of()).containsValue(track.runtimeId())
                    || !rec.validRefs().contains(ref) || args.containsKey("x") || args.containsKey("y")
                    || args.containsKey("link_kind") || args.containsKey("chain_from")
                    || SliderAction.point(track,trackGoal)==null)
                return wireResult("STALE_TARGET",bindingId,snapshotId,ref,action,effectClass,"false","NONE",
                        track!=null && track.adPlaying() ? "AD_PLAYING" : "SLIDER_REF_OR_TARGET_INVALID");
        } else if (onTrack && !"hotkey".equals(action) && !"hover".equals(action)) {
            return wireResult("STALE_TARGET",bindingId,snapshotId,ref,action,effectClass,"false","NONE","SLIDER_TARGET_REQUIRED");
        }
        // A person's click activates the window it lands on. The SDK click did not move keyboard focus in 1135
        // (Stop run e75d5531: two snapshots after a click on the editor showed no focused control), so a click on an
        // ordinary app window activates the bound window first, exactly as a hotkey already does. Shell surfaces
        // (Taskbar, Start/Search, desktop) are never activated this way. Typing follows the same rule: refusing it cost
        // two rejected attempts, a picture and a click (1135 09c29674). The focused editable is still verified below.
        boolean pointerClick = Set.of("click", "double_click", "right_click").contains(action);
        boolean typing = "type".equals(action) || "type_and_submit".equals(action);
        if (liveWindows != null && ("hotkey".equals(action) || pointerClick && track==null || typing) && liveWindows.foregroundHwnd() != rec.hwnd()) {
            var live = liveWindows.findWindow(rec.hwnd()).orElse(null);
            boolean shell = live != null && (liveWindows.desktopShellRole(live) != WindowsUiaInspector.ShellRole.NONE
                    || liveWindows.desktopShellIdentity(live) != WindowsUiaInspector.ShellRole.NONE);
            if (!((pointerClick || typing) && shell)) {
                if (live == null || live.pid() != rec.pid() || live.processStartEpochMs() != rec.processStartEpochMs()
                        || !live.visible() || live.iconic() || live.elevated() || !processAllow.test(live)
                        || !activator.activate(live, () -> permitted.getAsBoolean() && (sessionActive == null || sessionActive.getAsBoolean()))
                        || liveWindows.foregroundHwnd() != rec.hwnd()) {
                    System.out.println("NEXA Cua activate before " + action + " ok=false hwnd=" + rec.hwnd());
                    return wireResult("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass,
                            "false", "NONE", "FOREGROUND_ACTIVATION_FAILED");
                }
                System.out.println("NEXA Cua activate before " + action + " ok=true hwnd=" + rec.hwnd());
            }
        }
        if (args.containsKey("expected_host_hash")) {
            var target = liveTarget(rec);
            BooleanSupplier active = () -> permitted.getAsBoolean() && (sessionActive == null || sessionActive.getAsBoolean());
            var page = target == null || !active.getAsBoolean() ? null : readScopedUia(target, 0, 1, active);
            if (!active.getAsBoolean())
                return wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
            var refused = WindowsUiaInspector.domainRefusal(args, liveTarget(rec) == null ? null : page);
            if (refused != null) return refused;
        }
        var edit = editableTargets.getOrDefault(rec, Map.of()).get(ref);
        String runtimeId = edit != null && edit.focused() ? edit.id() : null;
        boolean entry = "type_and_submit".equals(action);
        boolean selectInEditor = edit != null && "hotkey".equals(action)
                && dev.jarvis.shared.protocol.KeyboardChord.isSelectAll(text);
        BooleanSupplier entryActive = () -> permitted.getAsBoolean() && (sessionActive == null || sessionActive.getAsBoolean());
        boolean needsEditor=args.containsKey("editor_guard");
        boolean inDocument=args.getOrDefault("editor_guard","").endsWith("DOCUMENT");
        WindowInputController.ControlProbe editorProbe = null;
        if (needsEditor) {
            if (edit==null || liveWindows==null || edit.id()==null || edit.id().isBlank()
                    || edit.focused()==args.get("editor_guard").startsWith("FOCUS"))
                return new EditorFocus.Result(null,"EDITOR_IDENTITY_UNVERIFIED",false).receipt(args);
            runtimeId=edit.id();
            var focus=EditorFocus.prepare(args,edit.kind(),entryActive,() -> editorWindowGap(rec),
                    () -> editorReader.read(liveTarget(rec),edit.id(),entryActive).orElse(null),
                    pre -> focusOnce(rec,edit,pre,entryActive));
            if (focus.refusal()!=null) {
                observations.remove(obsKey(bindingId,snapshotId));
                editableTargets.remove(rec);
                controlTargets.remove(rec);
                return focus.receipt(args);
            }
            editorProbe = focus.control();
        } else if (entry || selectInEditor) {
            var check = entryCheck(rec, runtimeId, entryActive, entry ? text : null, false, null, false);
            String reason = check.refusal();
            if (reason != null) {
                String status = switch (reason) {
                    case "ENTRY_CANCELLED" -> "CANCELLED";
                    case "PASSWORD_FIELD_VISIBLE" -> "PRIVATE";
                    case "DESKTOP_LOCKED_OR_UAC" -> "UAC_SECURE_DESKTOP";
                    case "EDITABLE_FOCUS_NOT_VERIFIED", "ENTRY_TARGET_CHANGED" -> "FOCUS_CHANGED";
                    default -> "TARGET_MISMATCH";
                };
                System.out.println("NEXA entry preflight refused reason=" + reason);
                var refusal = wireResult(status, bindingId, snapshotId, ref, action, effectClass, "false", "NONE", reason);
                if (entry) refusal.put("typedStatus", "NOT_SENT").put("submitStatus", "NOT_SENT");
                return refusal;
            }
            editorProbe = check.control();
        } else if (liveWindows != null && typing) {
            if (!focusedEditMatches(rec, runtimeId, permitted)) {
                return wireResult("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass,
                        "false", "NONE", "EDITABLE_FOCUS_NOT_VERIFIED");
            }
            if (runtimeId != null && entryActive.getAsBoolean()) {
                try {
                    var target = liveTarget(rec);
                    if (target != null) editorProbe = entryReader.read(target, runtimeId, entryActive).orElse(null);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception | LinkageError ignored) {
                    // Fail-soft: keep last observed virtual cursor position rather than blocking typing.
                }
            }
        }

        // Map action + coordinates strictly from IMAGE_PIXELS -> window/desktop coordinates.
        String cuaTool;
        Map<String, Object> cuaArgs = new LinkedHashMap<>();
        cuaArgs.put("pid", rec.pid());
        cuaArgs.put("window_id", rec.hwnd());
        // Clicks go to the window itself, so the Owner's pointer stays where it is; the real pointer is only the
        // fallback when the SDK says this window cannot take them and nothing was sent.
        cuaArgs.put("delivery_mode", pointerClick ? "background" : "foreground");
        int[] shownPoint = null;
        int[] dragEnd = null;
        ClickFrame selected=null;
        Slider rangeBefore=null;
        Slider keyTrack=keyAction ? rangeKeys.watch(rec,track,controlId,text) : null;
        switch (action) {
            case "click", "double_click", "right_click", "hover" -> {
                int[] mapped;
                if (args.containsKey("x") && args.containsKey("y")) {
                    if (pointerClick) System.out.println("NEXA click source=IMAGE_PIXELS hit=UNCHANGED");
                    mapped = mapToSdkPixels(rec, Integer.parseInt(args.get("x")), Integer.parseInt(args.get("y")));
                    shownPoint = mapImagePointToDesktop(rec, Integer.parseInt(args.get("x")), Integer.parseInt(args.get("y")));
                } else if (track!=null) {
                    int[] desktop=SliderAction.point(track,trackGoal);
                    var frame=prepareCuaClickFrame(rec,desktop,entryActive).at(desktop);
                    if (frame.point()==null) return refusedFrame(frame,bindingId,snapshotId,ref,action,effectClass);
                    selected=frame;
                    mapped=frame.point();
                    shownPoint=desktop;
                } else {
                    // Only the public-link path has already re-read the link under its signed policy.
                    boolean publicLink="click".equals(action) && "PUBLIC_READING".equals(args.get("link_kind"))
                            && "ROUTINE".equals(args.get("input_policy")) && "DRIVE".equals(args.get("execution_mode"))
                            && java.util.Set.of("PUBLIC_READING","SEARCH_RESULT","HOST_ONLY").contains(args.getOrDefault("link_policy",""));
                    var frame = refFrame(rec, ref, entryActive, publicLink, true);
                    selected=frame;
                    if (frame.point() == null && "click".equals(action) && "SDK_WINDOW_NOT_ENUMERATED".equals(frame.reason())) {
                        return nativeShellClick(rec, frame, args, permitted, sessionActive);
                    }
                    if (frame.point() == null) {
                        if (pointerClick) {
                            observations.remove(obsKey(bindingId,snapshotId),rec);
                            editableTargets.remove(rec);
                            controlTargets.remove(rec);
                        }
                        if ("hover".equals(action) && ElementClick.COVERED.equals(frame.reason()))
                            return HoverPointer.refused(args,"HOVER_FOREGROUND_OR_POINT_CHANGED");
                        return refusedFrame(frame,bindingId,snapshotId,ref,action,effectClass);
                    }
                    mapped = frame.point();
                    shownPoint = frame.desktopPoint();
                }
                if (mapped == null) {
                    return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "BOUNDS_OUT_OF_IMAGE");
                }
                if ("hover".equals(action)) {
                    if (!observations.remove(obsKey(bindingId,snapshotId),rec))
                        return HoverPointer.refused(args,"BINDING_EXPIRED_OR_STALE");
                    editableTargets.remove(rec);
                    controlTargets.remove(rec);
                    var bound = liveTarget(rec);
                    if (hoverPointer == null || bound == null || shownPoint == null)
                        return HoverPointer.refused(args,"HOVER_BOUND_WINDOW_REQUIRED");
                    var destination = new Point(shownPoint[0],shownPoint[1]);
                    var frame = selected;
                    BooleanSupplier stillBound = () -> entryActive.getAsBoolean() && unlockedProbe.getAsBoolean()
                            && liveTarget(rec) != null && liveWindows.foregroundHwnd() == rec.hwnd()
                            && rec.nativeBounds()!=null && liveWindows.windowBounds(bound).filter(rec.nativeBounds()::equals).isPresent()
                            && liveWindows.windowAtPoint(destination.x,destination.y)==rec.hwnd();
                    return hoverPointer.reveal(args,bound,destination,entryActive,stillBound,() -> frame == null
                            || confirmClick(rec,ref,controlId,frame,null,entryActive,null)==null);
                }
                cuaTool = action;
                cuaArgs.put("x", mapped[0]);
                cuaArgs.put("y", mapped[1]);
            }
            case "drag" -> {
                int[] p1 = mapToSdkPixels(rec, Integer.parseInt(args.get("x")), Integer.parseInt(args.get("y")));
                int[] p2 = mapToSdkPixels(rec, Integer.parseInt(args.get("x2")), Integer.parseInt(args.get("y2")));
                if (p1 == null || p2 == null) {
                    return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "BOUNDS_OUT_OF_IMAGE");
                }
                shownPoint = mapImagePointToDesktop(rec, Integer.parseInt(args.get("x")), Integer.parseInt(args.get("y")));
                dragEnd = mapImagePointToDesktop(rec, Integer.parseInt(args.get("x2")), Integer.parseInt(args.get("y2")));
                cuaTool = "drag";
                cuaArgs.put("from_x", p1[0]);
                cuaArgs.put("from_y", p1[1]);
                cuaArgs.put("to_x", p2[0]);
                cuaArgs.put("to_y", p2[1]);
                cuaArgs.put("duration_ms", Math.max(150, Math.min(4000, Integer.parseInt(args.getOrDefault("steps", "24")) * 25)));
            }
            case "scroll" -> {
                // Same contract as the native controller: an explicit direction and `steps` notches.
                // Previously an unknown direction scrolled "down" and steps were ignored (always 3).
                if (!Set.of("up", "down", "left", "right").contains(text)) {
                    return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "INVALID_SCROLL_DIRECTION");
                }
                // The model may name a ref or, on a screenshot, a point; the script finds the scrollable control there.
                var scrolled = controlTargets.getOrDefault(rec, Map.of()).get(ref);
                if (args.containsKey("x") || "IMAGE_PIXELS".equals(rec.coordinateSpace())) {
                    int[] at = mapImagePointToDesktop(rec,
                            Integer.parseInt(args.getOrDefault("x", String.valueOf(rec.imageWidth() / 2))),
                            Integer.parseInt(args.getOrDefault("y", String.valueOf(rec.imageHeight() / 2))));
                    shownPoint = at;
                    scrolled = at == null ? null : "@" + at[0] + "," + at[1];
                }
                var scrollTarget = liveTarget(rec);
                if (scrolled != null && scrollTarget != null && Set.of("up", "down").contains(text)) {
                    boolean sent;
                    try {
                        // Emit the route before calling the transport. On interruption there may be no return.
                        System.out.println("NEXA scroll phase=BEGIN route=UIA_SCROLL utc=" + Instant.now());
                        sent = uiaAction.send(scrollTarget, scrolled, "scroll", args.getOrDefault("steps", "1"), text, permitted, scroll);
                        System.out.println("NEXA scroll phase=RETURN route=UIA_SCROLL handled=" + sent
                                + " utc=" + Instant.now() + " dispatchBaseline=" + (scroll!=null && scroll.measured()));
                    } catch (ToolFailure slow) {
                        if (slow.code != ToolProtocol.Error.DEADLINE_EXCEEDED) throw slow;
                        return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "DEADLINE_EXCEEDED");
                    }
                    if (sent) {
                        observations.remove(obsKey(bindingId, snapshotId));
                        editableTargets.remove(rec);
                        controlTargets.remove(rec);
                        // ScrollPattern does not itself move a pointer. Only display an actual observed point.
                        showPointer(shownPoint, false);
                        System.out.println("NEXA pointer=VIRTUAL route=UIA_SCROLL action=scroll hwnd=" + rec.hwnd());
                        return wireResult("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass,
                                "unknown", "UNVERIFIED", "CUA_ACCEPTED_NEEDS_OBSERVATION");
                    }
                }
                int[] pt;
                if (!"IMAGE_PIXELS".equals(rec.coordinateSpace()) && !(args.containsKey("x") && args.containsKey("y"))) {
                    // A UIA observation (e.g. a browser document) scrolls at its verified ref, as a click does.
                    var frame = refFrame(rec, ref, permitted, false, false);
                    if (frame.point() == null) return refusedFrame(frame, bindingId, snapshotId, ref, action, effectClass);
                    pt = frame.point();
                    shownPoint = frame.desktopPoint();
                } else {
                    pt = mapToSdkPixels(rec,
                            Integer.parseInt(args.getOrDefault("x", String.valueOf(rec.imageWidth() / 2))),
                            Integer.parseInt(args.getOrDefault("y", String.valueOf(rec.imageHeight() / 2))));
                }
                if (pt == null) {
                    return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "BOUNDS_OUT_OF_IMAGE");
                }
                cuaTool = "scroll";
                cuaArgs.put("x", pt[0]);
                cuaArgs.put("y", pt[1]);
                cuaArgs.put("direction", text);
                cuaArgs.put("amount", Math.min(5, Integer.parseInt(args.getOrDefault("steps", "1"))));
            }
            case "type", "type_and_submit" -> {
                shownPoint = besideEditorPoint(editorProbe);
                cuaTool = "type_text";
                cuaArgs.put("text", text);
                // At full speed the SDK writes a paragraph at once, so a Stop could only arrive after the last key
                // (1135 097410b). Pacing sends one key at a time (~9 ms each), which a Stop interrupts mid-text.
                // An empty document is still filled in one write whatever the pace (1135 ab3735e), so the first
                // character goes alone below.
                // shortcut: texts over 700 characters stay unpaced to fit the tool's 15 s limit; split them when that matters.
                // Short texts need it too: Notepad showed "256 x 3 = 768 NX218736" as "256 XXXXXXXXXX218736" (1135 a96fae8).
                if (InputEmission.characters(text) > 1 && text.length() <= 700) cuaArgs.put("delay_ms", 5);
            }
            case "hotkey" -> {
                if (selectInEditor && editorProbe != null) shownPoint = besideEditorPoint(editorProbe);
                String[] parts = text.split("\\+");
                if (parts.length == 1) {
                    cuaTool = "press_key";
                    cuaArgs.put("key", parts[0].strip());
                } else {
                    cuaTool = "hotkey";
                    cuaArgs.put("keys", Arrays.stream(parts).map(String::strip).filter(s -> !s.isEmpty()).toList());
                }
            }
            default -> {
                return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "UNSUPPORTED_ACTION");
            }
        }

        if (!permitted.getAsBoolean() || (sessionActive != null && !sessionActive.getAsBoolean())) {
            return wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
        }
        if (windowOnly && liveTarget(rec) == null) {
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "TARGET_IDENTITY_CHANGED");
        }
        // Single-use observation invalidation before mutating input.
        observations.remove(obsKey(bindingId, snapshotId));
        editableTargets.remove(rec);
        controlTargets.remove(rec);
        if (needsEditor && editorWindowGap(rec)!=null)
            return new EditorFocus.Result(null,"EDITOR_WINDOW_CHANGED",true).receipt(args);
        boolean firstCharacterSent = false;
        CuaSdkTransport.InvokeResult res;
        if (cuaArgs.containsKey("delay_ms")) {
            showPointer(shownPoint, false);
            // Clicking Stop would bring the Orb to the front, and the SDK then ends the typing itself before the
            // Stop can reach it (1135 5968430).
            Runnable releaseOrb = orbHold.get();
            try {
                int first = text.startsWith("\r\n") ? 2 : text.offsetByCodePoints(0, 1);
                cuaArgs.put("text", text.substring(0, first));
                res = emission.invoke(transport,cuaTool,withSession(cuaArgs),entryActive);
                firstCharacterSent = res.ok() && !res.resultJson().path("isError").asBoolean(false);
                if (firstCharacterSent) {
                    if (!permitted.getAsBoolean() || (sessionActive != null && !sessionActive.getAsBoolean())) {
                        return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "OPERATION_CANCELLED");
                    }
                    if (windowOnly && liveTarget(rec) == null || needsEditor && editorWindowGap(rec)!=null)
                        return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "TARGET_IDENTITY_CHANGED");
                    cuaArgs.put("text", text.substring(first));
                    res = emission.invoke(transport,cuaTool,withSession(cuaArgs),entryActive);
                }
            } finally {
                releaseOrb.run();
            }
        } else {
            // A hit test can refuse without any click. Do not paint a press over a blocked target.
            ObjectNode covered=null;
            if (keyTrack!=null) {
                var check=readRange(rec,keyTrack,null,entryActive,true);
                if (check.refusal()!=null) return refusedFrame(ClickFrame.failed(check.refusal(),null),
                        bindingId,snapshotId,ref,action,effectClass);
                rangeBefore=check.value();
                String gap=null;
                if (!SliderAction.same(keyTrack,rangeBefore)) gap="SLIDER_HIDDEN_OR_CHANGED";
                else if (rangeBefore.adPlaying() || keyTrack.adPlaying()) gap="AD_PLAYING";
                else if (rangeKeys.repeated(rec,rangeBefore,text)) gap="NO_EFFECT";
                else if (trackGoal!=null && trackGoal.seconds()
                        && trackGoal.value().subtract(java.math.BigDecimal.valueOf(rangeBefore.value())).abs()
                        .compareTo(java.math.BigDecimal.valueOf(30))>0) gap="LONG_SEEK_REQUIRES_TRACK";
                else if (trackGoal!=null && trackGoal.reached(rangeBefore.value())) gap="SLIDER_ALREADY_IN_TOLERANCE";
                if (gap!=null) return refusedFrame(ClickFrame.failed(gap,null),bindingId,snapshotId,ref,action,effectClass);
            } else if (track!=null) {
                var check=readRange(rec,track,selected,entryActive,false);
                rangeBefore=check.value();
                var gap=check.refusal()!=null ? check.refusal() : SliderAction.check(track,trackGoal,rangeBefore);
                if (gap!=null) return refusedFrame(ClickFrame.failed(gap,null),bindingId,snapshotId,ref,action,effectClass);
            } else {
                covered=guardRefClick(rec,controlId,selected,args,entryActive,emission);
                if (covered!=null) return covered;
            }
            showPointer(shownPoint, pointerClick || "drag".equals(action));
            if ("scroll".equals(action))
                System.out.println("NEXA scroll phase=BEGIN route=SDK_WHEEL utc=" + Instant.now());
            res = emission.invoke(transport,cuaTool,withSession(cuaArgs),entryActive);
            if (pointerClick && track==null && backgroundUnavailable(res) && permitted.getAsBoolean()
                    && (sessionActive == null || sessionActive.getAsBoolean())) {
                if (windowOnly && liveTarget(rec) == null) {
                    showPointer(shownPoint, false);
                    return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "TARGET_IDENTITY_CHANGED");
                }
                cuaArgs.put("delivery_mode", "foreground");
                covered=guardRefClick(rec,controlId,selected,args,entryActive,emission);
                if (covered!=null) {
                    showPointer(shownPoint,false);
                    return covered;
                }
                System.out.println("NEXA pointer=REAL reason=BACKGROUND_UNAVAILABLE action=" + action + " hwnd=" + rec.hwnd());
                res = emission.invoke(transport,cuaTool,withSession(cuaArgs),entryActive);
            } else if ("scroll".equals(action)) {
                System.out.println("NEXA pointer=REAL reason=NO_UIA_SCROLL action=scroll hwnd=" + rec.hwnd());
                // The SDK turns the wheel at most 5 notches per call and does not say so (1135 Edge run dedab26d).
                // shortcut: 100 notches at most, use UI Automation for longer distances.
                for (int left = Math.min(100, Integer.parseInt(args.getOrDefault("steps", "1"))) - 5; left > 0 && res.ok()
                        && !res.resultJson().path("isError").asBoolean(false) && permitted.getAsBoolean()
                        && (sessionActive == null || sessionActive.getAsBoolean()); left -= 5) {
                    if (windowOnly && liveTarget(rec) == null) {
                        showPointer(shownPoint, false);
                        return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "TARGET_IDENTITY_CHANGED");
                    }
                    cuaArgs.put("amount", Math.min(5, left));
                    System.out.println("NEXA scroll phase=CONTINUE route=SDK_WHEEL utc=" + Instant.now());
                    var more = transport.invokeInput(cuaTool, withSession(cuaArgs), 45_000L, entryActive);
                    if (!more.ok() || more.resultJson().path("isError").asBoolean(false)) break;
                    res = more;
                }
                System.out.println("NEXA scroll phase=RETURN route=SDK_WHEEL utc=" + Instant.now());
            } else if (pointerClick) {
                System.out.println("NEXA pointer=VIRTUAL route=SDK_BACKGROUND action=" + action + " hwnd=" + rec.hwnd());
            }
            boolean acceptedDrag = dragEnd != null && res.ok() && !res.refusedOverlap()
                    && !res.resultJson().path("isError").asBoolean(false);
            showPointer(acceptedDrag ? dragEnd : shownPoint, false);
        }
        if (res.refusedOverlap() && firstCharacterSent) {
            return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", res.errorCode());
        }
        if (res.refusedOverlap()) {
            System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action + " receipt=REFUSED code=" + res.errorCode() + " goalVerification=NOT_CHECKED");
            return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", res.errorCode());
        }
        if (res.cancelled()) {
            System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action + " receipt=CANCELLED goalVerification=NOT_CHECKED");
            // A Stop in the middle of typing leaves part of the text behind.
            return typing ? wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "OPERATION_CANCELLED")
                    : wireResult("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OPERATION_CANCELLED");
        }
        if (res.timedOut() || res.operationStillAlive()) {
            System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action + " receipt=UNKNOWN code=" + res.errorCode() + " goalVerification=NOT_CHECKED");
            return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", res.errorCode());
        }
        if (!res.ok() || res.resultJson().path("isError").asBoolean(false)) {
            var failure = cuaFailure(res, text);
            if (clickMovedForeground(action, failure)) {
                System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action
                        + " receipt=SENT_UNVERIFIED reason=CLICK_CHANGED_FOREGROUND rawCuaError=" + failure);
                return wireResult("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass,
                        "unknown", "UNVERIFIED", "CLICK_CHANGED_FOREGROUND").set("errorDetail", failure);
            }
            // The SDK states that the click never went out, e.g. the Owner's mouse was moving (1135 c6a4bc7): observe again.
            if (Set.of("click", "double_click", "right_click").contains(action)
                    && failure.toString().contains("no mouse buttons or modifiers were sent")) {
                System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action
                        + " receipt=STALE_TARGET reason=CURSOR_NOT_PLACED rawCuaError=" + failure);
                return wireResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass,
                        "false", "NONE", "CURSOR_NOT_PLACED").set("errorDetail", failure);
            }
            // A native error may echo a prefix of the draft. Only keep diagnostics for non-text tools.
            System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action
                    + " receipt=UNKNOWN" + (typing ? "" : " rawCuaError=" + failure));
            return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                    "unknown", "NONE", "CUA_ACTION_FAILED").set("errorDetail", failure);
        }

        // Typing is complete. Only a new, local read is allowed here, never a second write.
        if (entry) {
            String fieldId=runtimeId;
            var checked=EntryVerification.verify(text,EntryVerification.routine(args),entryActive,
                    () -> entryCheck(rec,fieldId,entryActive,text,true,needsEditor ? edit.kind() : null,inDocument),
                    Thread::sleep);
            String refusal=checked.refusal();
            if (!entryActive.getAsBoolean()) refusal="ENTRY_CANCELLED";
            if (refusal!=null) {
                System.out.println("NEXA entry submit=NOT_SENT reason=" + refusal);
                var withheld=wireResult("UNKNOWN",bindingId,snapshotId,ref,action,effectClass,"unknown","NONE",refusal)
                        .put("typedStatus","COMPLETE").put("submitStatus","NOT_SENT");
                return "ENTRY_CANCELLED".equals(refusal) ? withheld : checked.describe(withheld);
            }
            CuaSdkTransport.InvokeResult enterRes = transport.invokeInput("press_key", withSession(Map.of(
                    "pid", rec.pid(), "window_id", rec.hwnd(), "delivery_mode", "foreground", "key", "enter"
            )), 10_000L, entryActive);
            if (!enterRes.ok() || enterRes.resultJson().path("isError").asBoolean(false)) {
                var failure = cuaFailure(enterRes, text);
                System.out.println("NEXA backend=cua_sdk action=submit receipt=UNKNOWN");
                return wireResult("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                        "unknown", "NONE", "ENTER_UNVERIFIED").put("typedStatus", "COMPLETE")
                        .put("submitStatus", "UNKNOWN").set("errorDetail", failure);
            }
        }

        // Honest receipt: SDK accepted input, NEVER claims goal VERIFIED without independent observation!
        System.out.println("NEXA backend=cua_sdk transport=" + transportName() + " action=" + action + " receipt=SENT_UNVERIFIED goalVerification=NOT_CHECKED");
        var receipt = wireResult("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass,
                "unknown", "UNVERIFIED", "CUA_ACCEPTED_NEEDS_OBSERVATION");
        if (entry) receipt.put("typedStatus", "COMPLETE").put("submitStatus", "SENT");
        if (keyTrack!=null) rangeKeys.record(receipt,rec,text,rangeBefore,readRange(rec,keyTrack,null,entryActive,true).value());
        else if (track!=null) SliderAction.describe(receipt,rangeBefore,trackGoal,readRange(rec,track,null,entryActive,false).value());
        return receipt;
    }

    private SliderAction.Reading readRange(WindowRecord rec, Slider expected, ClickFrame landing,
                                           BooleanSupplier active, boolean key)
            throws InterruptedException {
        if (!active.getAsBoolean() || !unlockedProbe.getAsBoolean()) return Gap.ACCESS.missing();
        var window=liveTarget(rec);
        if (window==null || !Objects.equals(window.exePath(),rec.app())
                || !Objects.equals(window.title(),rec.title()) || PrivateSurfacePolicy.isPrivate(window.exePath(),window.title()))
            return Gap.IDENTITY.missing();
        var points=landing==null ? List.<Point>of() : landing.landing();
        try {
            if (key && liveWindows.foregroundHwnd()!=rec.hwnd()) return Gap.FOREGROUND.missing();
            var sample=(key?keyProbe:rangeProbe).read(window,expected.runtimeId(),points,active);
            if (key && liveWindows.foregroundHwnd()!=rec.hwnd()) return Gap.FOREGROUND.missing();
            if (!active.getAsBoolean() || !unlockedProbe.getAsBoolean()) return Gap.ACCESS.missing();
            if (!window.equals(liveTarget(rec))) return Gap.WINDOW_CHANGED.missing();
            if (liveWindows.windowBounds(window).filter(rec.nativeBounds()::equals).isEmpty())
                return Gap.WINDOW_BOUNDS.missing();
            if (landing!=null && landing.liveBounds()!=null && !landing.liveBounds().equals(rec.nativeBounds()))
                return Gap.FRAME_BOUNDS.missing();
            for (var p:points) if (liveWindows.windowAtPoint(p.x,p.y)!=rec.hwnd())
                return Gap.POINT_WINDOW.missing();
            if (sample==null) return Gap.EMPTY_SAMPLE.missing();
            if (sample.value()!=null) {
                var gap=SliderAction.difference(expected,sample.value());
                if (gap!=null) gap.report();
            }
            return sample;
        } catch (InterruptedException stop) {
            throw stop;
        } catch (Exception unreadable) {
            return Gap.READ_ERROR.missing(); // Never substitute the cached value, even if the SDK accepted the input.
        }
    }

    /**
     * The SDK reports foreground_unavailable "after the click" when the click was delivered and another window then came
     * to the front, e.g. a Search result that launched its app (1135 ef82d8d). That is a sent click whose outcome must
     * be observed, not a fault; the same code for a click that never went out keeps failing.
     */
    private static boolean clickMovedForeground(String action, JsonNode failure) {
        String evidence = failure == null ? "" : failure.toString();
        return Set.of("click", "double_click", "right_click").contains(action)
                && evidence.contains("foreground_unavailable") && evidence.contains("after the click");
    }

    /** The SDK refused before sending because this window or event kind takes no background input. */
    private static boolean backgroundUnavailable(CuaSdkTransport.InvokeResult res) {
        if (res.cancelled() || res.timedOut() || res.resultJson() == null || !res.resultJson().path("isError").asBoolean(false)) return false;
        String evidence = res.resultJson().toString();
        return evidence.contains("background_unavailable") || evidence.contains("Background delivery is not available");
    }

    private void showPointer(int[] desktopPoint, boolean pressed) {
        var observer = pointerObserver;
        if (observer != null && desktopPoint != null) observer.accept(new NativePointerOverlay.Event(desktopPoint[0], desktopPoint[1], pressed));
    }

    // The frame read, pointer paint or a refused background route can outlive the original hit.
    // The snapshot has been spent. Keep only this permit's runtime id and recheck the exact landing pixels.
    private String confirmClick(WindowRecord rec, String ref, String id, ClickFrame frame,
                                WindowInputController.ControlProbe editor, BooleanSupplier active,
                                SdkEmission emission) throws Exception {
        if (!active.getAsBoolean()) return "CANCELLED";
        if (!unlockedProbe.getAsBoolean()) return "DESKTOP_LOCKED_OR_UAC";
        var target=liveTarget(rec);
        if (target==null) return "TARGET_IDENTITY_CHANGED";
        List<Point> required=frame.landing();
        Point wanted=required.getFirst();
        String gap=null;
        try {
            if (editor!=null) {
                var proof=hitProbe.read(target,id,editor,required,active);
                if (!wanted.equals(proof.point())) gap=proof.reason()==null ? ElementClick.UNVERIFIED : proof.reason();
            } else {
                var proof=resolvedRefPoint.resolve(rec,ref,id,true,required,active);
                if (proof==null || proof.gap()!=null || !Arrays.equals(frame.desktopPoint(),proof.desktop()))
                    gap=proof!=null && proof.refusal()!=null ? proof.refusal() : ElementClick.UNVERIFIED;
                else if (emission!=null) emission.buttonScope(proof.buttonScope());
            }
        } catch (ToolFailure read) {
            if (read.code!=ToolProtocol.Error.DEADLINE_EXCEEDED) throw read;
            gap=ElementClick.UNVERIFIED;
        }
        if (!active.getAsBoolean() || Thread.currentThread().isInterrupted()) return "CANCELLED";
        if (!unlockedProbe.getAsBoolean()) return "DESKTOP_LOCKED_OR_UAC";
        var live=liveTarget(rec);
        if (live==null || frame.liveBounds()!=null && !liveWindows.windowBounds(live).filter(frame.liveBounds()::equals).isPresent())
            return "TARGET_IDENTITY_CHANGED";
        if (gap==null) for (var p:required) {
            if (liveWindows.windowAtPoint(p.x,p.y)!=rec.hwnd()) { gap=ElementClick.COVERED; break; }
        }
        ElementClick.log("RECHECK",gap==null ? "CONFIRMED" : gap);
        return gap;
    }

    private ObjectNode guardRefClick(WindowRecord rec,String control, ClickFrame selected,
                                     Map<String,String> args, BooleanSupplier active,SdkEmission emission) throws Exception {
        if (selected==null) return null; // Image coordinates, hover and non-click actions do not use UIA targeting.
        String gap=confirmClick(rec,args.get("ref"),control,selected,null,active,emission);
        if (gap==null) return null;
        return refusedFrame(ClickFrame.failed(gap,null),args.get("binding_id"),args.get("snapshot_id"),
                args.get("ref"),args.get("action"),args.get("effect_class"));
    }

    /** Verified desktop point of a UIA ref, mapped into a frame the SDK read in this session. */
    private ClickFrame refFrame(WindowRecord rec, String ref, BooleanSupplier permitted,
                                boolean publicLink, boolean click) throws Exception {
        RefPoint probe;
        try {
            var id=controlTargets.getOrDefault(rec,Map.of()).get(ref);
            probe = resolvedRefPoint.resolve(rec,ref,id,click,List.of(),permitted);
        } catch (ToolFailure slow) {
            // Only a read ran out of time and nothing was sent, so the model may observe again (1135 ab3735e).
            if (slow.code != ToolProtocol.Error.DEADLINE_EXCEEDED) throw slow;
            WindowsTools.check(permitted);
            probe = pointUnavailable(RefGap.TIMEOUT);
        }
        if (probe!=null && probe.refusal()!=null) {
            ElementClick.log("PICK",probe.refusal());
            return ClickFrame.failed(probe.refusal(),null);
        }
        if (probe!=null && probe.gap()==RefGap.NO_BOUNDS)
            return ClickFrame.failed("UIA_REF_NO_BOUNDS",null);
        if (publicLink && probe!=null && probe.gap()==RefGap.POINT_WINDOW_MISMATCH)
            return ClickFrame.failed("UIA_REF_WINDOW_MISMATCH",null);
        int[] desktopPoint=probe==null || probe.gap()!=null ? null : probe.desktop();
        if (desktopPoint == null) {
            System.out.println("NEXA Cua click frame reason=UIA_REF_POINT_UNVERIFIED hwnd=" + rec.hwnd());
            return ClickFrame.failed("UIA_REF_POINT_UNVERIFIED", null);
        }
        if (click) ElementClick.log("PICK",probe.alternate() ? "EXPOSED" : "CENTER");
        return prepareCuaClickFrame(rec, desktopPoint, permitted).at(desktopPoint);
    }

    /** Nothing was sent: the receipt keeps the exact SDK reason and payload, never a replay. */
    private static ObjectNode refusedFrame(ClickFrame frame, String bindingId, String snapshotId, String ref,
            String action, String effectClass) {
        String status=switch(frame.reason()) {
            case "PASSWORD_FIELD_VISIBLE" -> "PRIVATE";
            case "DESKTOP_LOCKED_OR_UAC" -> "UAC_SECURE_DESKTOP";
            case "CANCELLED" -> "CANCELLED";
            default -> "STALE_TARGET";
        };
        var refused = wireResult(status, bindingId, snapshotId, ref, action, effectClass, "false", "NONE", frame.reason());
        if (frame.detail() != null) refused.set("errorDetail", frame.detail());
        return refused;
    }

    interface RefPointResolver {
        RefPoint resolve(WindowRecord rec, String ref, BooleanSupplier permitted) throws Exception;
    }

    interface PointProbe {
        RefPoint resolve(WindowRecord rec,String ref,String runtimeId,boolean click,List<Point> required,
                         BooleanSupplier active) throws Exception;
    }
    private volatile PointProbe resolvedRefPoint = this::resolveObservedPoint;

    private java.util.function.Supplier<Runnable> orbHold = () -> liveWindows == null ? () -> {} : liveWindows.keepOrbInactive();
    void useOrbHoldForTest(java.util.function.Supplier<Runnable> hold) { this.orbHold = hold; }
    void useRefPointResolverForTest(RefPointResolver resolver) {
        this.resolvedRefPoint = (rec,ref,id,click,required,active) -> resolver.resolve(rec,ref,active);
    }
    void useHitProbeForTest(ElementClick.Probe probe) { hitProbe=probe; }

    void rememberControlForTest(WindowRecord record, String ref, String runtimeId) { controlTargets.put(record, Map.of(ref, runtimeId)); }
    void rememberObservationForTest(WindowRecord record) { observations.put(obsKey(record.bindingId(), record.snapshotId()), record); }

    private static int[] mapToSdkPixels(WindowRecord rec, int x, int y) {
        if (!"IMAGE_PIXELS".equals(rec.coordinateSpace()) || x < 0 || y < 0
                || x >= rec.imageWidth() || y >= rec.imageHeight() || rec.sdkWidth() <= 0 || rec.sdkHeight() <= 0) return null;
        return new int[]{(int) ((long) x * rec.sdkWidth() / rec.imageWidth()),
                (int) ((long) y * rec.sdkHeight() / rec.imageHeight())};
    }

    /**
     * Maps IMAGE_PIXELS (0..imageWidth-1, 0..imageHeight-1) into desktop screen coordinates
     * respecting windowBounds origin (supports negative multi-monitor coordinates) and DPI scale.
     * Returns null when coordinates fall outside the captured image bounds.
     */
    static int[] mapImagePointToDesktop(WindowRecord rec, int ix, int iy) {
        if (rec == null || rec.imageWidth() <= 0 || rec.imageHeight() <= 0 || rec.windowBounds() == null) {
            return null;
        }
        if (ix < 0 || iy < 0 || ix >= rec.imageWidth() || iy >= rec.imageHeight()) {
            return null;
        }
        Bounds b = rec.windowBounds();
        if (b.width() <= 0 || b.height() <= 0) {
            return null;
        }
        int dx = b.left() + (int) Math.round(ix * ((double) b.width() / rec.imageWidth()));
        int dy = b.top() + (int) Math.round(iy * ((double) b.height() / rec.imageHeight()));
        return new int[]{dx, dy};
    }

    void observeInputDrain(java.util.function.LongSupplier activity, BooleanSupplier available) {
        transport.observeInputDrain(activity, available);
    }

    void observeInputDrain(java.util.function.LongSupplier activity, BooleanSupplier available,
            java.util.function.LongSupplier count, java.util.function.LongUnaryOperator cadence) {
        transport.observeInputDrain(activity, available, count, cadence);
    }

    List<String> heldInputsNow() { return transport.heldInputsNow(); }

    @Override
    public StopOutcome cancelActive(UUID requestId, String reason) {
        if (hoverPointer != null) hoverPointer.interrupt();
        CuaSdkTransport.CancelResult cr = transport.cancelActive(5_000L);
        observations.clear();
        editableTargets.clear();
        controlTargets.clear();
        Long countAtAck = cr.ackValid() || cr.quiescentNanos() != null ? transport.lastQuiescentInjectedCount() : null;
        if (cr.quiescent() && !cr.operationStillAlive()) {
            long rotationStart=System.nanoTime();
            rotateSessionIfClean();
            System.out.println("NEXA STOP_ROTATION request=" + requestId + " elapsedUs="
                    + (System.nanoTime()-rotationStart)/1_000L);
            // refusalCode stays visible (e.g. NO_ACTIVE_OPERATION means the Stop never overlapped input).
            return StopOutcome.clean(ID, transportName(), cr.ackValid(), cr.cancelAckNanos(), cr.quiescentNanos())
                    .withAckEvidence(cr.refusalCode(), countAtAck);
        }
        return StopOutcome.failed(ID, transportName(), cr.ackValid(), cr.operationStillAlive(),
                cr.heldInputsAfter(), cr.cancelAckNanos(), cr.refusalCode()).withAckEvidence(null, countAtAck);
    }

    @Override
    public StopOutcome emergencyStop(String reason) {
        return cancelActive(null, reason == null ? "EMERGENCY_STOP" : reason);
    }

    private void rotateSessionIfClean() {
        if (transport.hasLiveOperations() || transport.isClosingOrUnclean()) {
            return;
        }
        try {
            String old = sessionLabel;
            transport.invoke("end_session", Map.of("session", old), 2_000L, false);
            sessionLabel = defaultSessionPrefix.get() + "-s" + sessionSeq.incrementAndGet();
            transport.clearStoppedStateIfIdle();
            transport.invoke("start_session", Map.of("session", sessionLabel), 3_000L, false);
        } catch (Exception ignored) {
            // Leave session state intact; next call reports error explicitly.
        }
    }

    @Override
    public String observedEditorId(String binding, String snapshot, String ref) {
        if (ref==null) return null;
        var record = observations.get(obsKey(binding, snapshot));
        if (record==null || liveTarget(record)==null || !"UIA_REF".equals(record.coordinateSpace())) return null;
        var editor = editableTargets.getOrDefault(record,Map.of()).get(ref);
        return editor==null || !Set.of("edit","combo").contains(editor.kind()) ? null : editor.id();
    }

    @Override
    public String observedRuntimeId(String binding, String snapshot, String ref) {
        var record = observations.get(obsKey(binding, snapshot));
        if (record == null || liveTarget(record) == null || !"UIA_REF".equals(record.coordinateSpace())) return null;
        return controlTargets.getOrDefault(record, Map.of()).get(ref);
    }

    @Override
    public WindowsUiaInspector.WindowCandidate observedWindow(String bindingId, String snapshotId) {
        var record = observations.get(obsKey(bindingId, snapshotId));
        return record == null ? null : liveTarget(record);
    }

    @Override
    public void prepareForApprovedRequest(ToolProtocol.ExecutionTask task) {
        windowOnly = task != null && task.windowAnchor() != null;
        transport.clearStoppedStateIfIdle();
    }

    @Override
    public void configureVisionUpload(HttpClient http, int serverPort, Supplier<String> credentialSupplier) {
        this.uploader = (ref, jpeg, permit) -> {
            if (http == null || serverPort <= 0 || credentialSupplier == null) {
                throw new LargePayloadClient.UploadException(0, "UPLOAD_UNCONFIGURED", "Vision payload uploader is not configured");
            }
            String cred = credentialSupplier.get();
            if (cred == null || cred.isBlank()) {
                throw new LargePayloadClient.UploadException(0, "UPLOAD_UNAUTHORIZED", "Agent credential unavailable");
            }
            WindowsTools.check(permit);
            return new LargePayloadClient(http, serverPort).upload(cred, ref, LargePayloadProtocol.Kind.IMAGE, "image/jpeg", jpeg, permit);
        };
    }

    @Override
    public void clearVisionUpload() {
        this.uploader = (ref, jpeg, permit) -> {
            throw new LargePayloadClient.UploadException(0, "UPLOAD_UNCONFIGURED", "Vision payload uploader is not configured");
        };
    }

    @Override
    public void restrictNativeProcesses(ExistingWindowScope.Filter allow) {
        if (allow != null) this.processAllow = allow;
    }

    @Override
    public void markActionOccurred() {}

    @Override
    public void resetObservationState() {
        rangeKeys.clear();
        observations.clear();
        editableTargets.clear();
        controlTargets.clear();
    }

    @Override
    public void pointerObserver(java.util.function.Consumer<NativePointerOverlay.Event> observer) {
        this.pointerObserver = observer;
        if (hoverPointer != null) hoverPointer.observe(observer);
    }

    @Override
    public void close() {
        observations.clear();
        editableTargets.clear();
        controlTargets.clear();
        rangeKeys.clear();
        clearVisionUpload();
        transport.close();
    }

    private static String shellWindowClass(long hwnd) {
        char[] name = new char[128];
        int size = com.sun.jna.platform.win32.User32.INSTANCE.GetClassName(
                new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(hwnd)), name, name.length);
        return size > 0 ? new String(name, 0, size) : "";
    }

    private WindowsUiaInspector.WindowCandidate selectDesktopShell() {
        var visible = liveWindows.listTopLevelWindows().stream()
                .filter(w -> w.visible() && !w.iconic() && !w.elevated() && processAllow.test(w)).toList();
        long foreground = liveWindows.foregroundHwnd();
        var search = visible.stream().filter(w -> w.hwnd() == foreground
                && liveWindows.desktopShellRole(w) == WindowsUiaInspector.ShellRole.START_OR_SEARCH).findFirst();
        return search.orElseGet(() -> visible.stream().filter(w ->
                Set.of("Shell_TrayWnd", "Shell_SecondaryTrayWnd").contains(safeWindowClass(w.hwnd()))
                && Path.of(w.exePath()).normalize().toString().equalsIgnoreCase(
                        Path.of(System.getenv("SystemRoot"), "explorer.exe").toString()))
                .min(java.util.Comparator.comparingInt(w -> liveWindows.desktopShellRole(w) == WindowsUiaInspector.ShellRole.TASKBAR ? 0 : 1))
                .orElse(null));
    }

    List<JsonNode> findMatchingWindows(String appSelector) throws Exception {
        if ("DESKTOP_SHELL".equalsIgnoreCase(appSelector) && liveWindows != null) {
            var target = selectDesktopShell();
            if (target == null) return List.of();
            return List.of(nativeRow(target));
        }
        var nativeFound = nativeMatches(appSelector);
        if (!nativeFound.isEmpty()) {
            System.out.println("NEXA Cua window match source=NATIVE count=" + nativeFound.size());
            return nativeFound;
        }
        // An SDK list cannot prove process start time. In particular a second window can share PID and title.
        if (windowOnly) return List.of();
        CuaSdkTransport.InvokeResult res = transport.invoke("list_windows", withSession(Map.of("on_screen_only", false)), 15_000L, false);
        if (!res.ok()) return List.of();
        JsonNode sc = structuredContent(res.resultJson());
        JsonNode arr = sc == null ? null : (sc.has("windows") ? sc.get("windows") : sc.get("items"));
        if (arr == null || !arr.isArray()) return List.of();
        String needle = appSelector == null ? "" : appSelector.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return List.of();
        if ("desktop_shell".equals(needle)) {
            for (var w : arr) {
                if ("SearchHost.exe".equalsIgnoreCase(w.path("app_name").asText())
                        && w.path("is_focused").asBoolean(false)) return List.of(w);
            }
            for (var w : arr) {
                if ("explorer.exe".equalsIgnoreCase(w.path("app_name").asText())
                        && Set.of("Shell_TrayWnd", "Shell_SecondaryTrayWnd").contains(w.path("class_name").asText())) {
                    return List.of(w);
                }
            }
            return List.of();
        }
        List<JsonNode> exact = new ArrayList<>();
        List<JsonNode> partial = new ArrayList<>();
        for (JsonNode w : arr) {
            if (liveWindows != null && liveWindows.findWindow(w.path("window_id").asLong())
                    .filter(CuaDesktopBackend::nexaOwned).isPresent()) continue;
            String title = w.path("title").asText("");
            String appName = w.path("app_name").asText("");
            if (title.equalsIgnoreCase(appSelector) || appName.equalsIgnoreCase(appSelector)) {
                exact.add(w);
            } else if (title.toLowerCase(Locale.ROOT).contains(needle) || appName.toLowerCase(Locale.ROOT).contains(needle)) {
                partial.add(w);
            }
        }
        return !exact.isEmpty() ? exact : partial;
    }

    private Bounds nativeBounds(long hwnd, int pid) {
        if (liveWindows==null) return null;
        try {
            return liveWindows.findWindow(hwnd).filter(w -> w.pid()==pid && w.visible() && !w.iconic() && !w.elevated())
                    .flatMap(liveWindows::windowBounds).orElse(null);
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static boolean hasOrigin(JsonNode data) {
        if (data==null) return false;
        var rect=data.path("bounds");
        return (rect.path("x").isIntegralNumber() || rect.path("left").isIntegralNumber())
                && (rect.path("y").isIntegralNumber() || rect.path("top").isIntegralNumber());
    }

    private static Bounds readBounds(JsonNode sc, JsonNode w) {
        JsonNode b = (sc != null && sc.has("bounds")) ? sc.get("bounds") : (w != null && w.has("bounds") ? w.get("bounds") : null);
        if (b != null && b.isObject()) {
            int l = b.path("x").asInt(b.path("left").asInt(0));
            int t = b.path("y").asInt(b.path("top").asInt(0));
            int width = b.path("width").asInt(0);
            int height = b.path("height").asInt(0);
            return new Bounds(l, t, Math.max(0, width), Math.max(0, height));
        }
        int sw = sc == null ? 0 : sc.path("screenshot_width").asInt(0);
        int sh = sc == null ? 0 : sc.path("screenshot_height").asInt(0);
        return new Bounds(0, 0, Math.max(0, sw), Math.max(0, sh));
    }

    private static long processStartMs(long pid) {
        try {
            return ProcessHandle.of(pid).flatMap(p -> p.info().startInstant()).map(Instant::toEpochMilli).orElse(0L);
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    private static BufferedImage scaleDownIfNeeded(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w <= MAX_IMAGE_DIM && h <= MAX_IMAGE_DIM) return src;
        double scale = Math.min((double) MAX_IMAGE_DIM / w, (double) MAX_IMAGE_DIM / h);
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    private static byte[] encodeJpeg(BufferedImage img) throws Exception {
        BufferedImage rgb = img;
        if (img.getType() != BufferedImage.TYPE_INT_RGB) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(rgb, "jpg", out);
        if (rgb != img) WindowsVisionCapture.clearImage(rgb);
        return out.toByteArray();
    }

    private static String normalizeControlKind(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (s.contains("edit") || s.contains("text")) return "edit";
        if (s.contains("button")) return "button";
        if (s.contains("combo")) return "combo";
        if (s.contains("document")) return "document";
        if (s.contains("menu")) return "menuitem";
        if (s.contains("tab")) return "tab";
        if (s.contains("check")) return "checkbox";
        if (s.contains("radio")) return "radio";
        if (s.contains("list")) return "listitem";
        return "other";
    }

    private String newBindingId() {
        return String.format("win_%016x", (seq.incrementAndGet() ^ UUID.randomUUID().getMostSignificantBits()) & 0x7fffffffffffffffL);
    }

    private String newSnapshotId() {
        return String.format("uia_%016x", (seq.incrementAndGet() ^ UUID.randomUUID().getLeastSignificantBits()) & 0x7fffffffffffffffL);
    }

    private static String obsKey(String bid, String sid) {
        return bid + "|" + sid;
    }

    private static ObjectNode emptyUiaResult(String status, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", "");
        out.put("snapshotId", "");
        out.put("app", "");
        out.put("title", "");
        out.set("refs", WindowsTools.JSON.arrayNode());
        out.set("candidates", WindowsTools.JSON.arrayNode());
        out.put("truncated", false);
        if (reason != null && !reason.isBlank()) out.put("reason", reason);
        return out;
    }

    private static ToolProtocol.Error mapUploadError(String code) {
        if ("UPLOAD_UNCONFIGURED".equals(code)) return ToolProtocol.Error.UPLOAD_UNCONFIGURED;
        if ("UPLOAD_UNAUTHORIZED".equals(code)) return ToolProtocol.Error.UPLOAD_UNAUTHORIZED;
        if ("UPLOAD_FORBIDDEN".equals(code)) return ToolProtocol.Error.UPLOAD_FORBIDDEN;
        return ToolProtocol.Error.UPLOAD_FAILED;
    }

    private static ObjectNode visionFailure(String status, String app, String title, String reason, List<JsonNode> matches) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("app", WindowsUiaInspector.safeApp(app));
        out.put("title", WindowsUiaInspector.safeTitle(title));
        out.put("payloadRef", "");
        out.put("sha256", "");
        out.put("sizeBytes", 0);
        out.put("width", 0);
        out.put("height", 0);
        ArrayNode cands = out.putArray("candidates");
        if ("AMBIGUOUS".equals(status) && matches != null) {
            for (JsonNode m : matches) {
                if (cands.size() >= 6) break;
                String ca = windowChoice(m);
                String ct = WindowsUiaInspector.safeTitle(m.path("title").asText(""));
                if (ca.isBlank()) ca = "window";
                cands.addObject().put("app", ca).put("title", ct);
            }
        }
        if (reason != null && !reason.isBlank()) out.put("reason", reason);
        return out;
    }

    private static ObjectNode cuaFailure(CuaSdkTransport.InvokeResult result, String typedText) {
        var detail = WindowsTools.JSON.objectNode().put("abiStatus", result.abiStatus());
        var messages = new java.util.LinkedHashSet<String>();
        addCuaMessage(messages, result.errorCode(), typedText);
        addCuaMessage(messages, result.errorMessage(), typedText);
        var response = result.resultJson();
        if (response != null) {
            collectCuaMessages(response.path("error"), messages, typedText);
            collectCuaMessages(response.path("structuredContent"), messages, typedText);
            for (var content : response.path("content")) {
                if ("text".equals(content.path("type").asText())) {
                    addCuaMessage(messages, content.path("text").asText(null), typedText);
                }
            }
        }
        var entries = detail.putArray("messages");
        for (var message : messages) {
            if (entries.size() == 24 || detail.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 5200) {
                detail.put("truncated", true);
                break;
            }
            entries.add(message);
        }
        return detail;
    }

    private static void collectCuaMessages(JsonNode node, Set<String> messages, String typedText) {
        if (node.isTextual()) {
            addCuaMessage(messages, node.asText(), typedText);
        } else if (node.isObject()) {
            for (String key : List.of("code", "error_code", "message", "detail", "reason", "suggestion", "error")) {
                JsonNode value = node.path(key);
                if (value.isNumber()) addCuaMessage(messages, value.asText(), typedText);
                else collectCuaMessages(value, messages, typedText);
            }
        }
    }

    private static void addCuaMessage(Set<String> messages, String value, String typedText) {
        if (value == null || value.isBlank()) return;
        if (typedText != null && typedText.length() >= 4) value = value.replace(typedText, "<INPUT>");
        if (ToolCatalog.sensitive(value) || ToolCatalog.containsTypeCredential(value)) value = "<REDACTED>";
        if (value.length() > 1850) value = value.substring(0, 1850) + " [truncated]";
        messages.add(value);
    }

    private static ObjectNode wireResult(
            String status, String bid, String sid, String ref, String action,
            String effectClass, String effectOccurred, String verification, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", bid);
        out.put("snapshotId", sid);
        out.put("ref", ref);
        out.put("action", action);
        out.put("effectClass", effectClass);
        out.put("effectOccurred", effectOccurred);
        out.put("verification", verification);
        if (reason != null && !reason.isBlank()) out.put("reason", reason);
        return out;
    }
}
