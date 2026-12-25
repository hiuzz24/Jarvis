package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.connection.LargePayloadClient;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowSource;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;

import java.awt.RenderingHints;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Phase 10: Read-only desktop window visual capture fallback via the Large Payload Channel.
 * DESKTOP_SHELL is a target selector (START_OR_SEARCH → TASKBAR → DESKTOP). Full-desktop capture
 * is a separate capability gated by {@link #fullDesktopGrant} (default fail-closed: false); the
 * model-supplied "DESKTOP_SHELL" string never grants full-desktop scope by itself.
 * Never captures elevated/locked desktops, occluded windows, capture-protected windows,
 * password managers, or sensitive login/payment surfaces. Always zeroizes raw pixel buffers.
 */
final class WindowsVisionCapture {
    static final int MAX_DIMENSION = 1280;
    static final int MAX_JPEG_BYTES = 1_048_576;
    private static final int MAX_CANDIDATES = 6;

    record CapturedFrame(byte[] jpeg, int width, int height, VisionMapping mapping, boolean deduplicated, WindowLayout.Bounds changedRect) {
        CapturedFrame(byte[] jpeg, int width, int height) {
            this(jpeg, width, height, null, false, null);
        }
    }

    record ObservationMetrics(long capturedFrames, long deduplicatedFrames, long uploadedBytes, long totalCaptureMs) {}

    interface ScreenCapturer {
        CapturedFrame captureClient(WindowCandidate target, BooleanSupplier permit) throws Exception;
    }

    interface PayloadUploader {
        Descriptor upload(String ref, byte[] jpeg, BooleanSupplier permit) throws Exception;
    }

    interface PasswordSurfaceCheck {
        boolean isPrivateSurface(WindowCandidate target, BooleanSupplier permit);
    }

    interface WindowActivator {
        WindowInputController.ActivationOutcome activate(WindowCandidate target, BooleanSupplier permit);
    }

    private static final PayloadUploader UNCONFIGURED_UPLOADER = (ref, jpeg, permit) -> {
        throw new dev.jarvis.agent.connection.LargePayloadClient.UploadException(
                0, "UPLOAD_UNCONFIGURED", "Vision payload uploader is not configured");
    };

    private static final WindowActivator DEFAULT_WINDOW_ACTIVATOR = (target, permit) -> {
        if (target == null || target.hwnd() == 0L || !WindowsDesktop.unlocked() || (permit != null && !permit.getAsBoolean())) {
            return WindowInputController.ActivationOutcome.OS_REFUSED;
        }
        try {
            var handle = new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(target.hwnd()));
            if (!com.sun.jna.platform.win32.User32.INSTANCE.IsWindow(handle)) {
                return WindowInputController.ActivationOutcome.OS_REFUSED;
            }
            var pid = new com.sun.jna.ptr.IntByReference();
            com.sun.jna.platform.win32.User32.INSTANCE.GetWindowThreadProcessId(handle, pid);
            if (pid.getValue() != target.pid()) {
                return WindowInputController.ActivationOutcome.OS_REFUSED;
            }
            boolean iconic = WindowLayout.UserLayout.INSTANCE.IsIconic(handle);
            var info = new WindowInfo(target.hwnd(), target.pid(), target.visible(), target.toolWindow(),
                    target.owned(), iconic, target.exePath(), target.title());
            boolean ok = BrowserWindowActivator.INSTANCE.activateBoundWindow(info, permit);
            var fg = com.sun.jna.platform.win32.User32.INSTANCE.GetForegroundWindow();
            long fgHwnd = fg == null ? 0L : com.sun.jna.Pointer.nativeValue(fg.getPointer());
            return (ok && fgHwnd == target.hwnd() && !WindowLayout.UserLayout.INSTANCE.IsIconic(handle))
                    ? WindowInputController.ActivationOutcome.ACTIVATED
                    : WindowInputController.ActivationOutcome.OS_REFUSED;
        } catch (RuntimeException | LinkageError failed) {
            return WindowInputController.ActivationOutcome.OS_REFUSED;
        }
    };

    private final WindowSource windowSource;
    private final ScreenCapturer capturer;
    private volatile PayloadUploader uploader;
    private volatile WindowActivator windowActivator;
    private final PasswordSurfaceCheck privacyCheck;
    private final BooleanSupplier unlocked;
    private final Supplier<List<String>> pairedBrowsers;
    private final long ownPid;
    private final ObservationFrameGate frameGate = new ObservationFrameGate();
    private final ObservationEventBuffer eventBuffer = new ObservationEventBuffer();
    private final ContinuousWindowCapture continuous = new ContinuousWindowCapture();
    private final Object cacheGuard=new Object(),publicationGuard=new Object();
    private final java.util.concurrent.atomic.AtomicLong captureEpoch=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicReference<ObservationSession> latestSession = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicLong capturedFrames = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong deduplicatedFrames = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong uploadedBytes = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong totalCaptureMs = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong observationSeq = new java.util.concurrent.atomic.AtomicLong();
    private volatile WindowsUiaInspector uiaInspector;
    private volatile BooleanSupplier fullDesktopGrant = () -> false;
    private boolean fullDesktopAllowed() {
        return fullDesktopGrant.getAsBoolean();
    }
    private volatile byte[] cachedJpeg;
    private volatile int cachedWidth;
    private volatile int cachedHeight;
    private volatile VisionMapping cachedMapping;
    private volatile ObservationFrameGate.TargetKey cachedTargetKey;

    WindowsVisionCapture(Supplier<List<String>> pairedBrowsers) {
        this(pairedBrowsers, null);
    }

    WindowsVisionCapture(Supplier<List<String>> pairedBrowsers, WindowsUiaInspector uiaInspector) {
        this.windowSource = new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());
        this.capturer = this::win32CaptureClientWithGate;
        this.uploader = UNCONFIGURED_UPLOADER;
        this.windowActivator = DEFAULT_WINDOW_ACTIVATOR;
        this.privacyCheck = WindowsVisionCapture::defaultPrivacyCheck;
        this.unlocked = WindowsDesktop::unlocked;
        this.pairedBrowsers = pairedBrowsers;
        this.ownPid = ProcessHandle.current().pid();
        this.uiaInspector = uiaInspector;
    }

    WindowsVisionCapture(
            WindowSource windowSource,
            ScreenCapturer capturer,
            PayloadUploader uploader,
            PasswordSurfaceCheck privacyCheck,
            BooleanSupplier unlocked,
            Supplier<List<String>> pairedBrowsers,
            long ownPid) {
        this.windowSource = windowSource;
        this.capturer = capturer;
        this.uploader = uploader;
        this.windowActivator = (target, permit) -> WindowInputController.ActivationOutcome.UNSUPPORTED;
        this.privacyCheck = privacyCheck;
        this.unlocked = unlocked;
        this.pairedBrowsers = pairedBrowsers;
        this.ownPid = ownPid;
    }

    void markActionOccurred() {
        continuous.invalidateLatest();
        synchronized(publicationGuard){captureEpoch.incrementAndGet();latestSession.set(null);}
        synchronized(cacheGuard){frameGate.markActionOccurred();clearCachedFrame();}
    }

    void resetObservationState(ObservationEventBuffer.Health reason) {
        continuous.stop();
        synchronized(publicationGuard){captureEpoch.incrementAndGet();latestSession.set(null);}
        eventBuffer.invalidate(reason);
        synchronized(cacheGuard){frameGate.reset();clearCachedFrame();}
    }

    ObservationEventBuffer eventBuffer() {
        return eventBuffer;
    }

    java.util.Optional<ObservationSession> latestSession() {
        return java.util.Optional.ofNullable(latestSession.get());
    }

    ObservationMetrics metrics() {
        return new ObservationMetrics(capturedFrames.get(), deduplicatedFrames.get(), uploadedBytes.get(), totalCaptureMs.get());
    }

    private void clearCachedFrame() {
        synchronized(cacheGuard) {
        if (cachedJpeg != null) {
            Arrays.fill(cachedJpeg, (byte) 0);
            cachedJpeg = null;
        }
        cachedTargetKey = null;
        cachedMapping = null;
        }
    }

    void configureUpload(int serverPort, Supplier<String> credentialSupplier) {
        var client = HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .build();
        configureUpload(client, serverPort, credentialSupplier);
    }

    void configureUpload(HttpClient http, int serverPort, Supplier<String> credentialSupplier) {
        var client = new LargePayloadClient(java.util.Objects.requireNonNull(http), serverPort);
        this.uploader = (ref, jpeg, permit) -> {
            WindowsTools.check(permit);
            String cred = credentialSupplier == null ? null : credentialSupplier.get();
            if (cred == null || cred.isBlank()) {
                throw new LargePayloadClient.UploadException(
                        401, "SESSION_OR_CREDENTIAL_UNAVAILABLE", "No active authenticated agent credential");
            }
            return client.upload(cred, ref, Kind.IMAGE, "image/jpeg", jpeg, permit);
        };
    }

    void clearUpload() {
        this.uploader = UNCONFIGURED_UPLOADER;
    }

    void setWindowActivator(WindowActivator activator) {
        this.windowActivator = java.util.Objects.requireNonNull(activator);
    }

    void grantFullDesktopScope(BooleanSupplier grant) {
        this.fullDesktopGrant = java.util.Objects.requireNonNull(grant);
        resetObservationState(ObservationEventBuffer.Health.READY);
    }

    void configureLocalSink(PayloadUploader sink) {
        this.uploader = java.util.Objects.requireNonNull(sink);
    }

    JsonNode capture(String appQuery, String payloadRef, BooleanSupplier permit) throws Exception {
        return capture(appQuery, payloadRef, permit, 0, false);
    }

    JsonNode capture(String appQuery, String payloadRef, BooleanSupplier permit, int observeMillis) throws Exception {
        return capture(appQuery, payloadRef, permit, observeMillis, false);
    }

    synchronized JsonNode capture(String appQuery, String payloadRef, BooleanSupplier permit, int observeMillis, boolean allowForegroundRecovery) throws Exception {
        return captureInternal(appQuery, payloadRef, permit, observeMillis, allowForegroundRecovery);
    }

    private JsonNode captureInternal(String appQuery, String payloadRef, BooleanSupplier permit, int observeMillis, boolean allowForegroundRecovery) throws Exception {
        long startingEpoch=captureEpoch.get();
        if(observeMillis<0 || observeMillis>5000)throw new IllegalArgumentException("Observation lease out of range");
        WindowsTools.check(permit);
        if (!unlocked.getAsBoolean()) {
            resetObservationState(ObservationEventBuffer.Health.UAC_SECURE_DESKTOP);
            return resultError("UAC_SECURE_DESKTOP", "", "", "DESKTOP_LOCKED_OR_UAC");
        }
        String needle = appQuery == null ? "" : appQuery.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) throw new ToolFailure(Error.INVALID_ARGUMENTS);

        boolean directDesktop = "desktop".equals(needle);
        boolean shellScope = "desktop_shell".equals(needle) || directDesktop;
        List<WindowCandidate> eligible = eligibleWindows();
        List<WindowCandidate> matches;
        if (directDesktop) {
            matches = fullDesktopAllowed() ? eligibleFullDesktopWindows() : List.of();
            if (matches.isEmpty()) {
                if (hasDesktopSurfaceInScope() && !fullDesktopAllowed()) {
                    return resultError("NOT_FOUND", "DESKTOP", "", "FULL_DESKTOP_SCOPE_NOT_GRANTED");
                }
                return resultError("NOT_FOUND", "", "", "DESKTOP_SHELL_NOT_FOUND");
            }
        } else if (shellScope) {
            matches = eligibleDesktopShellWindows();
            if (matches.isEmpty()) {
                if (hasDesktopSurfaceInScope() && !fullDesktopAllowed()) {
                    return resultError("NOT_FOUND", "DESKTOP", "", "FULL_DESKTOP_SCOPE_NOT_GRANTED");
                }
                return resultError("NOT_FOUND", "", "", "DESKTOP_SHELL_NOT_FOUND");
            }
        } else {
            matches = matchByExecutable(eligible, needle);
            if (matches.isEmpty()) {
                matches = matchByTitle(eligible, needle);
            }
            if (matches.isEmpty() && allowForegroundRecovery) {
                var minimized = eligibleMinimizedWindows();
                var minMatches = matchByExecutable(minimized, needle);
                if (minMatches.isEmpty()) minMatches = matchByTitle(minimized, needle);
                if (minMatches.size() == 1) {
                    var minTarget = minMatches.getFirst();
                    String minApp = WindowsUiaInspector.safeApp(minTarget.exePath());
                    String minTitle = WindowsUiaInspector.safeTitle(minTarget.title());
                    if (minTarget.elevated()) {
                        return resultError("UAC_SECURE_DESKTOP", minApp, minTitle, "ELEVATED_WINDOW");
                    }
                    if (privacyCheck.isPrivateSurface(minTarget, permit)) {
                        return resultError("PRIVATE", minApp, minTitle, "SENSITIVE_WINDOW_BLOCKED");
                    }
                    var outcome = windowActivator.activate(minTarget, permit);
                    WindowsTools.check(permit);
                    if (outcome == WindowInputController.ActivationOutcome.ACTIVATED
                            && windowSource.foregroundHwnd() == minTarget.hwnd()) {
                        var fresh = windowSource.findWindow(minTarget.hwnd()).orElse(null);
                        if (fresh != null && !fresh.iconic() && windowScope.test(fresh)
                                && !fresh.elevated() && fresh.pid() == minTarget.pid()
                                && fresh.processStartEpochMs() == minTarget.processStartEpochMs()
                                && java.util.Objects.equals(fresh.exePath(), minTarget.exePath())) {
                            matches = List.of(fresh);
                        } else {
                            return resultError("OCCLUDED", minApp, minTitle, "TARGET_CHANGED_BEFORE_CAPTURE");
                        }
                    } else if (outcome != WindowInputController.ActivationOutcome.UNSUPPORTED) {
                        return resultError("OCCLUDED", minApp, minTitle, "FOREGROUND_ACTIVATION_FAILED");
                    }
                } else if (minMatches.size() > 1) {
                    return ambiguousResult(minMatches);
                }
            }
            if (matches.isEmpty()) {
                return resultError("NOT_FOUND", "", "", "WINDOW_NOT_FOUND");
            }
        }
        if (matches.size() > 1) {
            return ambiguousResult(matches);
        }

        WindowCandidate target = matches.getFirst();
        boolean isFullDesktop = shellScope
                && windowSource.desktopShellIdentity(target) == WindowsUiaInspector.ShellRole.DESKTOP;
        String appLabel = isFullDesktop ? "DESKTOP" : WindowsUiaInspector.safeApp(target.exePath());
        String titleLabel = isFullDesktop ? "Authorized desktop scope" : WindowsUiaInspector.safeTitle(target.title());
        if (target.elevated()) {
            return resultError("UAC_SECURE_DESKTOP", appLabel, titleLabel, "ELEVATED_WINDOW");
        }

        if (privacyCheck.isPrivateSurface(target, permit)) {
            return resultError("PRIVATE", appLabel, titleLabel, "SENSITIVE_WINDOW_BLOCKED");
        }
        if (!LargePayloadProtocol.validRef(payloadRef)) {
            throw new ToolFailure(Error.INVALID_ARGUMENTS);
        }

        var visualScope=uiaInspector==null?null:uiaInspector.observeVisualScope(target, isFullDesktop);
        if (!targetStillMatches(target, isFullDesktop)) {
            return resultError("OCCLUDED", appLabel, titleLabel, "TARGET_CHANGED_BEFORE_CAPTURE");
        }
        long captureStartNanos = System.nanoTime();
        CapturedFrame frame;
        try {
            if(observeMillis>0 || continuous.active()) {
                if(observeMillis<0 || observeMillis>5000)throw new IllegalArgumentException("Observation lease out of range");
                var info=new WindowInfo(target.hwnd(),target.pid(),target.visible(),target.toolWindow(),target.owned(),target.iconic(),target.exePath(),target.title());
                var observation=DxgiFrameSource.observation(info);
                var key=new ObservationFrameGate.TargetKey(target.hwnd(),target.pid(),target.processStartEpochMs(),observation.client(),observation.display().dpi());
                if(observeMillis>0) {
                    if(!DxgiFrameSource.configured())return resultError("OCCLUDED",appLabel,titleLabel,"DXGI_NOT_CONFIGURED");
                    continuous.start(key,observeMillis,permit,()->{
                        try {
                            WindowsTools.check(permit);
                            var fresh=windowSource.findWindow(target.hwnd()).orElse(null);
                            return fresh!=null && fresh.pid()==target.pid() && fresh.processStartEpochMs()==target.processStartEpochMs()
                                && unlocked.getAsBoolean() && !fresh.elevated()
                                && !privacyCheck.isPrivateSurface(fresh,permit)
                                && observation.equals(DxgiFrameSource.observation(info));
                        }catch(Exception e){return false;}
                    },()->new DxgiFrameSource(observation)).get(3,java.util.concurrent.TimeUnit.SECONDS);
                }
                frame=continuous.latest(key);
                if(frame==null)frame=capturer.captureClient(target,permit);
            } else frame = capturer.captureClient(target, permit);
        } catch (CaptureRefused refused) {
            // No pixels were taken. Report the refusing layer as a receipt so the loop can re-observe with UIA
            // (e.g. SearchHost results) instead of stopping on a bare ACCESS_DENIED.
            System.out.println("NEXA vision refused layer=capture reason=" + refused.reason + " app=" + appLabel
                    + " hwnd=" + target.hwnd() + " pid=" + target.pid()
                    + " role=" + windowSource.desktopShellRole(target) + " " + refused.evidence);
            return resultError(CaptureRefused.FULL_DESKTOP_SCOPE_NOT_GRANTED.equals(refused.reason) ? "NOT_FOUND"
                    : CaptureRefused.DESKTOP_CONTAINS_PRIVATE_SURFACE.equals(refused.reason) ? "PRIVATE" : "OCCLUDED",
                    appLabel, titleLabel, refused.reason);
        } catch (ToolFailure tf) {
            if (tf.code == Error.WINDOW_NOT_FOUND) {
                if (!shellScope && allowForegroundRecovery
                        && (windowSource.foregroundHwnd() != target.hwnd() || target.iconic())) {
                    var outcome = windowActivator.activate(target, permit);
                    WindowsTools.check(permit);
                    if (outcome == WindowInputController.ActivationOutcome.ACTIVATED
                            && windowSource.foregroundHwnd() == target.hwnd()
                            && targetStillMatches(target, false)
                            && !privacyCheck.isPrivateSurface(target, permit)) {
                        try {
                            frame = capturer.captureClient(target, permit);
                        } catch (ToolFailure retryFailure) {
                            if (retryFailure.code == Error.WINDOW_NOT_FOUND) {
                                return resultError("OCCLUDED", appLabel, titleLabel, "WINDOW_OCCLUDED_OR_MINIMIZED");
                            }
                            throw retryFailure;
                        }
                    } else if (outcome == WindowInputController.ActivationOutcome.OS_REFUSED
                            || (outcome == WindowInputController.ActivationOutcome.ACTIVATED
                                && windowSource.foregroundHwnd() != target.hwnd())) {
                        return resultError("OCCLUDED", appLabel, titleLabel, "FOREGROUND_ACTIVATION_FAILED");
                    } else {
                        return resultError("OCCLUDED", appLabel, titleLabel, "WINDOW_OCCLUDED_OR_MINIMIZED");
                    }
                } else {
                    return resultError("OCCLUDED", appLabel, titleLabel, "WINDOW_OCCLUDED_OR_MINIMIZED");
                }
            } else {
                throw tf;
            }
        }
        long elapsedMs = Math.max(0L, (System.nanoTime() - captureStartNanos) / 1_000_000L);
        totalCaptureMs.addAndGet(elapsedMs);
        if (frame == null || frame.jpeg() == null || frame.jpeg().length == 0
                || frame.jpeg().length > MAX_JPEG_BYTES
                || frame.width() < 1 || frame.width() > MAX_DIMENSION
                || frame.height() < 1 || frame.height() > MAX_DIMENSION) {
            if(frame!=null && frame.jpeg()!=null)Arrays.fill(frame.jpeg(),(byte)0);
            return resultError("OCCLUDED", appLabel, titleLabel, "CAPTURE_UNAVAILABLE");
        }

        byte[] jpeg = frame.jpeg();
        byte[] uploadBytes = null;
        ObservationEventBuffer.Frame buffered = null;
        try {
            WindowsTools.check(permit);
            var mapping = frame.mapping();
            var content = mapping == null ? new WindowLayout.Bounds(0, 0, frame.width(), frame.height()) : mapping.content();
            int dpi = mapping == null || mapping.display() == null ? 96 : mapping.display().dpi();
            var key = new ObservationFrameGate.TargetKey(target.hwnd(), target.pid(), target.processStartEpochMs(), content, dpi);
            eventBuffer.offer(key, java.time.Instant.now(), jpeg, frame.width(), frame.height());
            buffered = eventBuffer.pollLatest();
            if (buffered == null || !key.equals(buffered.target)) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
            uploadBytes = buffered.copyPixels();
            WindowsTools.check(permit);
            if(captureEpoch.get()!=startingEpoch)throw new ToolFailure(Error.CANCELLED);
            Descriptor uploaded;
            try {
                uploaded = uploader.upload(payloadRef, uploadBytes, permit);
            } catch (LargePayloadClient.UploadException ex) {
                System.out.println("NEXA vision upload failed status=" + ex.status() + " code=" + ex.code());
                if ("CANCELLED".equals(ex.code())) {
                    throw new ToolFailure(Error.CANCELLED);
                }
                if ("UPLOAD_UNCONFIGURED".equals(ex.code())) {
                    throw new ToolFailure(Error.UPLOAD_UNCONFIGURED);
                }
                if (ex.status() == 401
                        || "UNAUTHORIZED".equals(ex.code())
                        || "INVALID_CREDENTIAL".equals(ex.code())
                        || "SESSION_OR_CREDENTIAL_UNAVAILABLE".equals(ex.code())) {
                    throw new ToolFailure(Error.UPLOAD_UNAUTHORIZED);
                }
                if (ex.status() == 403
                        || Set.of("FORBIDDEN_DEVICE", "REVOKED", "SCOPE_MISMATCH", "CLOUD_CONSENT_REQUIRED").contains(ex.code())) {
                    throw new ToolFailure(Error.UPLOAD_FORBIDDEN);
                }
                throw new ToolFailure(Error.UPLOAD_FAILED);
            }
            WindowsTools.check(permit);
            if(captureEpoch.get()!=startingEpoch)throw new ToolFailure(Error.CANCELLED);
            capturedFrames.incrementAndGet();
            if (frame.deduplicated()) deduplicatedFrames.incrementAndGet();
            uploadedBytes.addAndGet(uploaded.sizeBytes());

            String uiaBid = "";
            String uiaSid = "";
            if (uiaInspector != null) {
                var meta = uiaInspector.latestBindingFor(target.hwnd(), target.pid(), target.processStartEpochMs());
                if (meta.isPresent()) {
                    uiaBid = meta.get().bindingId();
                    uiaSid = meta.get().snapshotId();
                }
            }
            synchronized(publicationGuard) {
            if(captureEpoch.get()!=startingEpoch)throw new ToolFailure(Error.CANCELLED);
            latestSession.set(new ObservationSession(
                    "obs_" + observationSeq.incrementAndGet(),
                    target.hwnd(),
                    target.pid(),
                    target.processStartEpochMs(),
                    java.time.Instant.now(),
                    uiaBid,
                    uiaSid,
                    uploaded.ref(),
                    uploaded.sha256(),
                    frame.mapping(),
                    frame.deduplicated(),
                    frame.changedRect()));
            }

            ObjectNode out = WindowsTools.JSON.objectNode();
            out.put("status", "CAPTURED");
            if(uiaInspector!=null&&frame.mapping()!=null){var binding=uiaInspector.bindVisual(target,frame.mapping(),visualScope);binding.fields().forEachRemaining(e->out.set(e.getKey(),e.getValue()));}
            out.put("payloadRef", uploaded.ref());
            out.put("sha256", uploaded.sha256());
            out.put("sizeBytes", (int) uploaded.sizeBytes());
            out.put("width", frame.width());
            out.put("height", frame.height());
            out.put("app", appLabel);
            out.put("title", titleLabel);
            out.set("candidates", WindowsTools.JSON.arrayNode());
            return out;
        } catch(Exception failed) {
            continuous.stop();
            if(captureEpoch.get()!=startingEpoch)clearCachedFrame();
            throw failed;
        } finally {
            Arrays.fill(jpeg, (byte) 0);
            if (uploadBytes != null) Arrays.fill(uploadBytes, (byte) 0);
            if (buffered != null) buffered.close();
        }
    }

    void close(){continuous.close();resetObservationState(ObservationEventBuffer.Health.TARGET_GONE);}
    long localContinuousFrames(){return continuous.localFrames();}
    boolean continuousActive(){return continuous.active();}

    static CapturedFrame encodeScopedFrame(BufferedImage raw,WindowObservation obs) throws IOException {
        var scaled=downscaleIfNeeded(raw);
        try {
            var bytes=new ByteArrayOutputStream();
            try(var sink=new MemoryCacheImageOutputStream(bytes)) {
                if(!ImageIO.write(scaled,"jpg",sink))throw new IOException("JPEG encode failed");
            }
            byte[] jpeg=bytes.toByteArray();
            if(jpeg.length>MAX_JPEG_BYTES){Arrays.fill(jpeg,(byte)0);throw new IOException("JPEG bound exceeded");}
            var b=obs.client();double scale=obs.display().dpi()/96.0;
            int lw=Math.max(1,(int)Math.round(b.width()/scale)),lh=Math.max(1,(int)Math.round(b.height()/scale));
            var map=new VisionMapping(obs.display(),b,lw,lh,1.0,new WindowLayout.Bounds(0,0,lw,lh),scaled.getWidth(),scaled.getHeight(),new WindowLayout.Bounds(0,0,scaled.getWidth(),scaled.getHeight()));
            return new CapturedFrame(jpeg,scaled.getWidth(),scaled.getHeight(),map,false,null);
        }finally{if(scaled!=raw)clearImage(scaled);}
    }

    static boolean defaultPrivacyCheck(WindowCandidate target, BooleanSupplier permit) {
        // Positive password/elevation evidence remains protected. Missing UIA is not privacy evidence.
        WindowsTools.check(permit);
        if(target.elevated())return true;
        try{var state=new WindowsUiaInspector.PowerShellUiaBackend().readSnapshot(target,permit).state();return state==WindowsUiaInspector.SnapshotState.PRIVATE||state==WindowsUiaInspector.SnapshotState.ELEVATED;}
        catch(Exception unavailable){WindowsTools.check(permit);return false;}
    }

    private synchronized CapturedFrame win32CaptureClientWithGate(WindowCandidate target, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if(windowSource.desktopShellIdentity(target)==WindowsUiaInspector.ShellRole.DESKTOP)return captureDesktopFrame(target,permit);
        var info = new WindowInfo(target.hwnd(), target.pid(), target.visible(), target.toolWindow(),
                target.owned(), target.iconic(), target.exePath(), target.title());
        WindowObservation obs = WindowObservation.read(info);
        WindowsTools.check(permit);
        var bounds = obs.client();
        int dpi = obs.display() != null ? obs.display().dpi() : 96;
        var targetKey = new ObservationFrameGate.TargetKey(
                target.hwnd(), target.pid(), target.processStartEpochMs(), bounds, dpi);

        BufferedImage raw = Win32ClientCapture.capture(obs, () -> obs.equals(WindowObservation.read(info)));
        try {
            // Never upload a frame if identity, bounds, DPI or occlusion changed during capture.
            WindowsTools.check(permit);
            if (!obs.equals(WindowObservation.read(info))) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
            ObservationFrameGate.Evaluation eval;
            synchronized(cacheGuard) {
                eval = frameGate.evaluate(raw, targetKey, System.currentTimeMillis());
                if (!eval.shouldEmitFrame() && cachedJpeg != null && targetKey.equals(cachedTargetKey))
                    return new CapturedFrame(cachedJpeg.clone(), cachedWidth, cachedHeight, cachedMapping, true, null);
            }
            BufferedImage scaled = downscaleIfNeeded(raw);
            try {
                var baos = new ByteArrayOutputStream();
                try (var sink = new MemoryCacheImageOutputStream(baos)) {
                    if (!ImageIO.write(scaled, "jpg", sink)) throw new IOException("JPEG encode failed");
                }
                byte[] bytes = baos.toByteArray();
                if (bytes.length > MAX_JPEG_BYTES) throw new ToolFailure(Error.NATIVE_ERROR);
                double scale = dpi / 96.0;
                int logicalW = Math.max(1, (int) Math.round(bounds.width() / scale));
                int logicalH = Math.max(1, (int) Math.round(bounds.height() / scale));
                VisionMapping mapping = obs.display() == null ? null : new VisionMapping(
                        obs.display(), bounds, logicalW, logicalH, 1.0,
                        new WindowLayout.Bounds(0, 0, logicalW, logicalH),
                        scaled.getWidth(), scaled.getHeight(),
                        new WindowLayout.Bounds(0, 0, scaled.getWidth(), scaled.getHeight()));
                synchronized(cacheGuard) {
                if (cachedJpeg != null) Arrays.fill(cachedJpeg, (byte) 0);
                cachedJpeg = bytes.clone();
                cachedWidth = scaled.getWidth();
                cachedHeight = scaled.getHeight();
                cachedMapping = mapping;
                cachedTargetKey = targetKey;
                }
                return new CapturedFrame(bytes, scaled.getWidth(), scaled.getHeight(), mapping, false, eval.changedRect());
            } finally {
                if (scaled != raw) clearImage(scaled);
            }
        } finally {
            clearImage(raw);
        }
    }

    private CapturedFrame captureDesktopFrame(WindowCandidate target,BooleanSupplier permit)throws Exception{
        WindowsTools.check(permit);
        if(!unlocked.getAsBoolean())throw new ToolFailure(Error.ACCESS_DENIED);
        if(!fullDesktopAllowed())throw new CaptureRefused(CaptureRefused.FULL_DESKTOP_SCOPE_NOT_GRANTED,"role=DESKTOP");
        for(var w:eligibleWindows())if(w.elevated()||privacyCheck.isPrivateSurface(w,permit))
            throw new CaptureRefused(CaptureRefused.DESKTOP_CONTAINS_PRIVATE_SURFACE,"elevated="+w.elevated());
        var api=com.sun.jna.platform.win32.User32.INSTANCE;
        var bounds=new WindowLayout.Bounds(api.GetSystemMetrics(76),api.GetSystemMetrics(77),api.GetSystemMetrics(78),api.GetSystemMetrics(79));
        int dpi = 96;
        if (target != null && target.hwnd() != 0) {
            int windowDpi = WindowObservation.Coordinates.INSTANCE.GetDpiForWindow(
                    new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(target.hwnd())));
            if (windowDpi > 0) dpi = windowDpi;
        }
        var raw=Win32ClientCapture.captureDesktop(bounds);
        try{
            WindowsTools.check(permit);if(!unlocked.getAsBoolean()||!fullDesktopAllowed())throw new ToolFailure(Error.ACCESS_DENIED);
            var scaled=downscaleIfNeeded(raw);
            try{
                var bytes=new ByteArrayOutputStream();ImageIO.write(scaled,"jpg",bytes);
                var display=new VisionMapping.Display("physical_desktop",bounds,dpi);
                double scale = dpi / 96.0;
                int logicalW = Math.max(1, (int) Math.round(bounds.width() / scale));
                int logicalH = Math.max(1, (int) Math.round(bounds.height() / scale));
                var mapping=new VisionMapping(display,bounds,logicalW,logicalH,1,new WindowLayout.Bounds(0,0,logicalW,logicalH),scaled.getWidth(),scaled.getHeight(),new WindowLayout.Bounds(0,0,scaled.getWidth(),scaled.getHeight()));
                return new CapturedFrame(bytes.toByteArray(),scaled.getWidth(),scaled.getHeight(),mapping,false,null);
            }finally{if(scaled!=raw)clearImage(scaled);}
        }finally{clearImage(raw);}
    }
    private boolean targetStillMatches(WindowCandidate target, boolean isFullDesktop) {
        if (isFullDesktop && !fullDesktopAllowed()) return false;
        var fresh = windowSource.findWindow(target.hwnd()).orElse(null);
        return fresh != null
                && windowScope.test(fresh)
                && fresh.visible()
                && !fresh.iconic()
                && !fresh.elevated()
                && fresh.pid() == target.pid()
                && fresh.processStartEpochMs() == target.processStartEpochMs()
                && java.util.Objects.equals(fresh.exePath(), target.exePath());
    }
    private boolean hasDesktopSurfaceInScope() {
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            if (windowSource.desktopShellRole(w) == WindowsUiaInspector.ShellRole.DESKTOP) return true;
        }
        var desktop = windowSource.desktopWindow().orElse(null);
        return desktop != null && windowScope.test(desktop) && desktop.visible() && !desktop.iconic() && desktop.pid() != ownPid;
    }
    private static WindowLayout.Bounds boundsAtOrigin(WindowLayout.Bounds b){return new WindowLayout.Bounds(0,0,b.width(),b.height());}
    static void clearImage(BufferedImage image) {
        if (image.getRaster().getDataBuffer() instanceof java.awt.image.DataBufferInt ints) Arrays.fill(ints.getData(), 0);
        image.flush();
    }

    private static BufferedImage downscaleIfNeeded(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= MAX_DIMENSION && h <= MAX_DIMENSION) return src;
        double scale = Math.min((double) MAX_DIMENSION / w, (double) MAX_DIMENSION / h);
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private volatile java.util.function.Predicate<WindowCandidate> windowScope=w->true;
    void restrictWindows(java.util.function.Predicate<WindowCandidate> scope){windowScope=java.util.Objects.requireNonNull(scope);resetObservationState(ObservationEventBuffer.Health.READY);}
    private List<WindowCandidate> discoveryWindows() {
        var result = new java.util.LinkedHashMap<Long, WindowCandidate>();
        long fg = windowSource.foregroundHwnd();
        if (fg != 0) windowSource.findWindow(fg).ifPresent(w -> result.put(w.hwnd(), w));
        for (WindowCandidate w : windowSource.listTopLevelWindows()) {
            if (w != null) result.putIfAbsent(w.hwnd(), w);
        }
        return List.copyOf(result.values());
    }
    private List<WindowCandidate> eligibleFullDesktopWindows() {
        var desktops = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            if (windowSource.desktopShellRole(w) == WindowsUiaInspector.ShellRole.DESKTOP) {
                desktops.add(w);
            }
        }
        if (!desktops.isEmpty()) return desktops;
        var desktop = windowSource.desktopWindow().orElse(null);
        if (desktop != null && windowScope.test(desktop) && desktop.visible() && !desktop.iconic() && desktop.pid() != ownPid) {
            return List.of(desktop);
        }
        return List.of();
    }
    private List<WindowCandidate> eligibleDesktopShellWindows() {
        var surfaces = new java.util.EnumMap<WindowsUiaInspector.ShellRole, List<WindowCandidate>>(WindowsUiaInspector.ShellRole.class);
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            var role = windowSource.desktopShellRole(w);
            if (role != WindowsUiaInspector.ShellRole.NONE) {
                surfaces.computeIfAbsent(role, ignored -> new ArrayList<>()).add(w);
            }
        }
        for (var role : List.of(WindowsUiaInspector.ShellRole.START_OR_SEARCH,
                WindowsUiaInspector.ShellRole.TASKBAR)) {
            if (surfaces.containsKey(role)) return surfaces.get(role);
        }
        if (!fullDesktopAllowed()) {
            return List.of();
        }
        if (surfaces.containsKey(WindowsUiaInspector.ShellRole.DESKTOP)) {
            return surfaces.get(WindowsUiaInspector.ShellRole.DESKTOP);
        }
        var desktop = windowSource.desktopWindow().orElse(null);
        if (desktop != null && windowScope.test(desktop) && desktop.visible() && !desktop.iconic() && desktop.pid() != ownPid) {
            return List.of(desktop);
        }
        return List.of();
    }
    private List<WindowCandidate> eligibleMinimizedWindows() {
        var result = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || !w.iconic() || w.pid() == ownPid) continue;
            String stem = WindowsUiaInspector.appStem(w.exePath());
            if (stem.isEmpty() || NexaProcessIdentity.protectedProcess(w, ownPid)) continue;
            result.add(w);
        }
        return result;
    }

    private List<WindowCandidate> eligibleWindows() {
        var result = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            String stem = WindowsUiaInspector.appStem(w.exePath());
            if (stem.isEmpty() || NexaProcessIdentity.protectedProcess(w,ownPid)) continue;
            result.add(w);
        }
        return result;
    }

    private List<WindowCandidate> matchByExecutable(List<WindowCandidate> windows, String needle) {
        String normalized = WindowsUiaInspector.normalizeExeNeedle(needle);
        if (normalized.isEmpty()) return List.of();
        Set<String> aliases = WindowsUiaInspector.APP_ALIASES.get(normalized);
        var exact = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : windows) {
            String stem = WindowsUiaInspector.appStem(w.exePath());
            if (stem.equals(normalized) || (aliases != null && aliases.contains(stem))) {
                exact.add(w);
            }
        }
        return exact;
    }

    private List<WindowCandidate> matchByTitle(List<WindowCandidate> windows, String needle) {
        var matched = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : windows) {
            String title = WindowsUiaInspector.safeTitle(w.title()).toLowerCase(Locale.ROOT);
            if (!title.isEmpty() && title.contains(needle)) matched.add(w);
        }
        return matched;
    }

    private boolean isPairedBrowser(String exePath) {
        List<String> connected = pairedBrowsers.get();
        if (connected == null || connected.isEmpty()) return false;
        String family = switch (WindowsUiaInspector.appStem(exePath)) {
            case "brave" -> "brave";
            case "chrome" -> "chrome";
            case "msedge" -> "edge";
            default -> "";
        };
        return !family.isEmpty() && connected.stream().anyMatch(b -> family.equalsIgnoreCase(b));
    }

    private ObjectNode resultError(String status, String app, String title, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("payloadRef", "");
        out.put("sha256", "");
        out.put("sizeBytes", 0);
        out.put("width", 0);
        out.put("height", 0);
        out.put("app", app == null ? "" : app);
        out.put("title", title == null ? "" : title);
        out.set("candidates", WindowsTools.JSON.arrayNode());
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private ObjectNode ambiguousResult(List<WindowCandidate> matches) {
        ObjectNode out = resultError("AMBIGUOUS", "", "", "MULTIPLE_WINDOWS");
        ArrayNode candidates = (ArrayNode) out.get("candidates");
        for (WindowCandidate w : matches) {
            if (candidates.size() >= MAX_CANDIDATES) break;
            String app = WindowsUiaInspector.safeApp(w.exePath());
            if (app.isBlank()) continue;
            candidates.addObject().put("app", app).put("title", WindowsUiaInspector.safeTitle(w.title()));
        }
        return out;
    }
}
