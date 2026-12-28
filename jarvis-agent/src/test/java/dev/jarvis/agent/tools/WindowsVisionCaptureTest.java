package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowSource;
import dev.jarvis.agent.tools.WindowsVisionCapture.CapturedFrame;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class WindowsVisionCaptureTest {
    private static final BooleanSupplier PERMIT = () -> true;
    private static final String VALID_REF = "pl_0123456789abcdef0123456789abcdef";

    private static final class FakeSource implements WindowSource {
        final List<WindowCandidate> list = new ArrayList<>();
        @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(list); }
        @Override public Optional<WindowCandidate> findWindow(long hwnd) {
            return list.stream().filter(w -> w.hwnd() == hwnd).findFirst();
        }
        @Override public long foregroundHwnd() { return list.isEmpty() ? 0L : list.getFirst().hwnd(); }
    }

    private static WindowCandidate win(long hwnd, int pid, String exe, String title, boolean elevated) {
        return new WindowCandidate(hwnd, pid, 1000L, exe, title, true, false, false, false, elevated);
    }

    @Test
    void blocksLockedElevatedAndKnownPasswordButNotNamesOrPairedBrowsers() throws Exception {
        var source = new FakeSource();
        var captureCount = new AtomicInteger();
        var unlocked = new AtomicBoolean(false);
        var vision = new WindowsVisionCapture(
                source,
                (target, permit) -> { captureCount.incrementAndGet(); throw new ToolFailure(Error.WINDOW_NOT_FOUND); },
                (ref, jpeg, permit) -> { throw new AssertionError("Must not upload"); },
                (target, permit) -> target.hwnd()==15L,
                unlocked::get,
                () -> List.of("brave"),
                9999L);

        // 1. Locked desktop
        JsonNode locked = vision.capture("Blender", VALID_REF, PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", locked.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", locked));
        assertEquals(0, captureCount.get());

        // 2. Not found
        unlocked.set(true);
        JsonNode notFound = vision.capture("Blender", VALID_REF, PERMIT);
        assertEquals("NOT_FOUND", notFound.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", notFound));

        // 3. Elevated window
        source.list.add(win(10L, 100, "C:\\Apps\\admin.exe", "Admin Panel", true));
        JsonNode elev = vision.capture("admin", VALID_REF, PERMIT);
        assertEquals("UAC_SECURE_DESKTOP", elev.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", elev));
        assertEquals(0, captureCount.get());

        // 4. Paired browser
        source.list.set(0, win(11L, 101, "C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe", "Docs", false));
        JsonNode browser = vision.capture("Brave", VALID_REF, PERMIT);
        assertEquals("OCCLUDED", browser.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", browser));
        assertEquals(1, captureCount.get());

        // 5. Password manager & sensitive login title
        source.list.set(0, win(12L, 102, "C:\\Apps\\keepassxc.exe", "My Database", false));
        JsonNode kp = vision.capture("keepassxc", VALID_REF, PERMIT);
        assertEquals("OCCLUDED", kp.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", kp));
        assertEquals(2, captureCount.get());

        source.list.set(0, win(13L, 103, "C:\\Apps\\custom.exe", "Sign in - Banking OTP", false));
        JsonNode login = vision.capture("custom", VALID_REF, PERMIT);
        assertEquals("OCCLUDED", login.path("status").asText());
        assertEquals(3, captureCount.get());

        // 6. Occluded window
        source.list.set(0, win(14L, 104, "C:\\Apps\\blender.exe", "scene.blend", false));
        JsonNode occluded = vision.capture("blender", VALID_REF, PERMIT);
        assertEquals("OCCLUDED", occluded.path("status").asText());
        assertTrue(ToolCatalog.validOutput("window_vision_read", occluded));
        assertEquals(4, captureCount.get());
        source.list.set(0,win(15L,105,"C:/Apps/login.exe","Credential",false));assertEquals("PRIVATE",vision.capture("login",VALID_REF,PERMIT).path("status").asText());assertEquals(4,captureCount.get());
    }

    @Test
    void capturesUnambiguousWindowUploadsToLargePayloadChannelAndZeroizesBuffer() throws Exception {
        var source = new FakeSource();
        source.list.add(win(20L, 200, "C:\\Apps\\blender.exe", "scene.blend", false));
        byte[] rawJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};
        String expectedSha = LargePayloadProtocol.sha256Hex(rawJpeg);
        var uploadedBytes = new java.util.concurrent.atomic.AtomicReference<byte[]>();

        var vision = new WindowsVisionCapture(
                source,
                (target, permit) -> new CapturedFrame(rawJpeg, 800, 600),
                (ref, jpeg, permit) -> {
                    uploadedBytes.set(jpeg);
                    return new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                            LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
                },
                (target, permit) -> false,
                () -> true,
                List::of,
                9999L);

        JsonNode out = vision.capture("blender", VALID_REF, PERMIT);
        assertEquals("CAPTURED", out.path("status").asText());
        assertEquals(VALID_REF, out.path("payloadRef").asText());
        assertEquals(expectedSha, out.path("sha256").asText());
        assertEquals(8, out.path("sizeBytes").asInt());
        assertEquals(800, out.path("width").asInt());
        assertEquals(600, out.path("height").asInt());
        assertTrue(ToolCatalog.validOutput("window_vision_read", out));

        assertEquals(0, vision.eventBuffer().size(), "Production capture must drain its bounded queue");
        assertNotSame(rawJpeg, uploadedBytes.get(), "Uploader consumes the buffered copy");
        assertArrayEquals(new byte[8], uploadedBytes.get(), "Upload copy must also be cleared");
        assertTrue(vision.latestSession().isPresent());
        vision.resetObservationState(ObservationEventBuffer.Health.TARGET_GONE);
        assertTrue(vision.latestSession().isEmpty(), "Invalidation cannot retain a stale observation session");
        // Buffer must be zeroized after upload
        for (byte b : rawJpeg) {
            assertEquals(0, b, "Raw JPEG pixel buffer must be zeroized after upload");
        }
    }

    @Test
    void desktopShellSelectsStartSearchThenTaskbarThenDesktopAndNeverFallsBackFromWindow() throws Exception {
        var search = win(101L, 4001, "C:\\Windows\\SystemApps\\Microsoft.Windows.Search_cw5n1h2txyewy\\SearchHost.exe", "Search", false);
        var taskbar = win(102L, 4002, "C:\\Windows\\explorer.exe", "Taskbar", false);
        var desktop = win(103L, 4002, "C:\\Windows\\explorer.exe", "Program Manager", false);
        var list = new ArrayList<>(List.of(taskbar, desktop, search));
        var roles = new java.util.HashMap<Long, WindowsUiaInspector.ShellRole>();
        roles.put(101L, WindowsUiaInspector.ShellRole.START_OR_SEARCH);
        roles.put(102L, WindowsUiaInspector.ShellRole.TASKBAR);
        roles.put(103L, WindowsUiaInspector.ShellRole.DESKTOP);
        var capturedHwnd = new java.util.concurrent.atomic.AtomicLong();
        byte[] rawJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};
        WindowSource source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(list); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return list.stream().filter(w -> w.hwnd() == hwnd).findFirst(); }
            @Override public long foregroundHwnd() { return list.stream().anyMatch(w -> w.hwnd() == 101L) ? 101L : 102L; }
            @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) { return roles.getOrDefault(c.hwnd(), WindowsUiaInspector.ShellRole.NONE); }
            @Override public WindowsUiaInspector.ShellRole desktopShellIdentity(WindowCandidate c) { return desktopShellRole(c); }
            @Override public Optional<WindowCandidate> desktopWindow() { return list.stream().filter(w -> w.hwnd() == 103L).findFirst(); }
        };
        var vision = new WindowsVisionCapture(
                source,
                (target, permit) -> { capturedHwnd.set(target.hwnd()); return new CapturedFrame(rawJpeg.clone(), 400, 600); },
                (ref, jpeg, permit) -> new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                        LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString()),
                (target, permit) -> false,
                () -> true,
                List::of,
                9999L);

        // 1. DESKTOP_SHELL prefers START_OR_SEARCH (SearchHost) strictly as a window, not DESKTOP
        JsonNode s1 = vision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("CAPTURED", s1.path("status").asText());
        assertEquals(101L, capturedHwnd.get());
        assertEquals("SearchHost", s1.path("app").asText());

        // 2. When SearchHost closes, DESKTOP_SHELL selects TASKBAR
        list.remove(search);
        JsonNode s2 = vision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("CAPTURED", s2.path("status").asText());
        assertEquals(102L, capturedHwnd.get());
        assertEquals("explorer", s2.path("app").asText());

        // 3. When only DESKTOP remains and fullDesktopGrant is FALSE (default), refuse full desktop capture
        list.remove(taskbar);
        capturedHwnd.set(0L);
        var uploads = new AtomicInteger();
        var gatedVision = new WindowsVisionCapture(
                source,
                (target, permit) -> { capturedHwnd.set(target.hwnd()); return new CapturedFrame(rawJpeg.clone(), 400, 600); },
                (ref, jpeg, permit) -> {
                    uploads.incrementAndGet();
                    return new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                            LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
                },
                (target, permit) -> false,
                () -> true,
                List::of,
                9999L);
        JsonNode s3Denied = gatedVision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("NOT_FOUND", s3Denied.path("status").asText());
        assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", s3Denied.path("reason").asText());
        assertEquals(0L, capturedHwnd.get());
        assertEquals(0, uploads.get());

        // 4. With explicit fullDesktopGrant=true, DESKTOP is selected; revoking blocks again
        var desktopGrant = new AtomicBoolean(true);
        gatedVision.grantFullDesktopScope(desktopGrant::get);
        JsonNode s3Allowed = gatedVision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("CAPTURED", s3Allowed.path("status").asText());
        assertEquals(103L, capturedHwnd.get());
        assertEquals("DESKTOP", s3Allowed.path("app").asText());
        assertEquals(1, uploads.get());

        desktopGrant.set(false);
        capturedHwnd.set(0L);
        JsonNode s3Revoked = gatedVision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("NOT_FOUND", s3Revoked.path("status").asText());
        assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", s3Revoked.path("reason").asText());
        assertEquals(0L, capturedHwnd.get());
        assertEquals(1, uploads.get());

        // 5. WINDOW query for missing app must NEVER fall back to DESKTOP even when fullDesktopGrant=true
        desktopGrant.set(true);
        capturedHwnd.set(0L);
        JsonNode missing = gatedVision.capture("MissingApp", VALID_REF, PERMIT);
        assertEquals("NOT_FOUND", missing.path("status").asText());
        assertEquals("WINDOW_NOT_FOUND", missing.path("reason").asText());
        assertEquals(0L, capturedHwnd.get());

        // 6. Out-of-scope restriction blocks DESKTOP_SHELL
        gatedVision.restrictWindows(w -> false);
        JsonNode blocked = gatedVision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("NOT_FOUND", blocked.path("status").asText());
        assertEquals("DESKTOP_SHELL_NOT_FOUND", blocked.path("reason").asText());
        assertEquals(0L, capturedHwnd.get());
    }

    @Test
    void driveExecutionModeNeverAutoGrantsFullDesktopAndExplicitGrantStaysGuarded() throws Exception {
        var desktop = win(303L, 6002, "C:\\Windows\\explorer.exe", "Program Manager", false);
        var list = new ArrayList<>(List.of(desktop));
        var unlocked = new AtomicBoolean(true);
        var isPrivate = new AtomicBoolean(false);
        var capturedHwnd = new java.util.concurrent.atomic.AtomicLong();
        byte[] rawJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};
        WindowSource source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(list); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return list.stream().filter(w -> w.hwnd() == hwnd).findFirst(); }
            @Override public long foregroundHwnd() { return 303L; }
            @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) {
                return c.hwnd() == 303L ? WindowsUiaInspector.ShellRole.DESKTOP : WindowsUiaInspector.ShellRole.NONE;
            }
            @Override public WindowsUiaInspector.ShellRole desktopShellIdentity(WindowCandidate c) { return desktopShellRole(c); }
            @Override public Optional<WindowCandidate> desktopWindow() { return Optional.of(desktop); }
        };
        var vision = new WindowsVisionCapture(
                source,
                (target, permit) -> { capturedHwnd.set(target.hwnd()); return new CapturedFrame(rawJpeg.clone(), 400, 300); },
                (ref, jpeg, permit) -> new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                        LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString()),
                (target, permit) -> isPrivate.get(),
                unlocked::get,
                List::of,
                9999L);

        // Without explicit fullDesktopGrant, DESKTOP and DESKTOP_SHELL fallback are denied
        assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", vision.capture("DESKTOP", VALID_REF, PERMIT, 0).path("reason").asText());
        assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", vision.capture("DESKTOP_SHELL", VALID_REF, PERMIT, 0).path("reason").asText());
        assertEquals(0L, capturedHwnd.get());

        // WindowsTools with execution_mode=DRIVE must NOT auto-grant full desktop
        try (var tools = new WindowsTools()) {
            var uploads = new AtomicInteger();
            tools.visionCapture().configureLocalSink((ref, jpeg, permit) -> {
                uploads.incrementAndGet();
                return new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                        LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
            });
            var req = new dev.jarvis.shared.protocol.ToolProtocol.Execute(
                    java.util.UUID.randomUUID(),
                    "window_vision_read",
                    java.util.Map.of(
                            "app", "DESKTOP",
                            "question", "Read desktop",
                            "observe_ms", "0",
                            "payload_ref", VALID_REF,
                            "execution_mode", "DRIVE"),
                    java.time.Instant.now().plusSeconds(30).toString());
            var res = tools.run(req, () -> true, () -> true);
            if ("Windows".equals(dev.jarvis.agent.system.Platform.current())) {
                assertNull(res.errorCode());
                assertEquals("NOT_FOUND", res.output().data().path("status").asText());
                assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", res.output().data().path("reason").asText());
                assertEquals(0, uploads.get());
            }
        }

        // Explicit grant enables DESKTOP; revoking blocks again
        var grant = new AtomicBoolean(true);
        vision.grantFullDesktopScope(grant::get);
        JsonNode okDirect = vision.capture("DESKTOP", VALID_REF, PERMIT, 0);
        assertEquals("CAPTURED", okDirect.path("status").asText());
        assertEquals(303L, capturedHwnd.get());
        assertEquals("DESKTOP", okDirect.path("app").asText());

        // UAC/locked and PRIVATE still block even when explicitly granted
        unlocked.set(false);
        assertEquals("UAC_SECURE_DESKTOP", vision.capture("DESKTOP", VALID_REF, PERMIT, 0).path("status").asText());
        unlocked.set(true);
        isPrivate.set(true);
        assertEquals("PRIVATE", vision.capture("DESKTOP", VALID_REF, PERMIT, 0).path("status").asText());
        isPrivate.set(false);

        // Missing WINDOW still never falls back to DESKTOP even when explicitly granted
        capturedHwnd.set(0L);
        assertEquals("WINDOW_NOT_FOUND", vision.capture("MissingApp", VALID_REF, PERMIT, 0).path("reason").asText());
        assertEquals(0L, capturedHwnd.get());

        grant.set(false);
        capturedHwnd.set(0L);
        assertEquals("FULL_DESKTOP_SCOPE_NOT_GRANTED", vision.capture("DESKTOP", VALID_REF, PERMIT, 0).path("reason").asText());
        assertEquals(0L, capturedHwnd.get());
    }

    @Test
    void driveForegroundRecoveryRestoresOrActivatesOccludedWindowAndNeverGrantsFullDesktop() throws Exception {
        var target = new WindowCandidate(404L, 7001, 1000L, "C:\\Apps\\Sample.exe", "Sample", true, false, false, false, false);
        var minTarget = new WindowCandidate(404L, 7001, 1000L, "C:\\Apps\\Sample.exe", "Sample", true, true, false, false, false);
        var list = new ArrayList<>(List.of(target));
        var fg = new java.util.concurrent.atomic.AtomicLong(999L);
        var activationCalls = new AtomicInteger();
        var uploads = new AtomicInteger();
        var nextOutcome = new java.util.concurrent.atomic.AtomicReference<>(WindowInputController.ActivationOutcome.ACTIVATED);
        byte[] rawJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4, (byte) 0xFF, (byte) 0xD9};
        WindowSource source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(list); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return list.stream().filter(w -> w.hwnd() == hwnd).findFirst(); }
            @Override public long foregroundHwnd() { return fg.get(); }
        };
        var vision = new WindowsVisionCapture(
                source,
                (t, permit) -> {
                    if (fg.get() != 404L) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
                    return new CapturedFrame(rawJpeg.clone(), 400, 300);
                },
                (ref, jpeg, permit) -> {
                    uploads.incrementAndGet();
                    return new Descriptor(ref, Kind.IMAGE, "image/jpeg", jpeg.length,
                            LargePayloadProtocol.sha256Hex(jpeg), Instant.now().plusSeconds(60).toString());
                },
                (t, permit) -> false,
                () -> true,
                List::of,
                9999L);
        vision.setWindowActivator((t, permit) -> {
            activationCalls.incrementAndGet();
            var outcome = nextOutcome.get();
            if (outcome == WindowInputController.ActivationOutcome.ACTIVATED) {
                fg.set(404L);
                list.set(0, target);
            }
            return outcome;
        });

        // 1. BACKGROUND/GUIDE (allowForegroundRecovery=false) must NOT activate window
        JsonNode bg = vision.capture("Sample", VALID_REF, PERMIT, 0, false);
        assertEquals("OCCLUDED", bg.path("status").asText());
        assertEquals("WINDOW_OCCLUDED_OR_MINIMIZED", bg.path("reason").asText());
        assertEquals(0, activationCalls.get());
        assertEquals(0, uploads.get());

        // 2. Occluded in DRIVE (allowForegroundRecovery=true) -> activates -> captures -> uploads
        JsonNode ok = vision.capture("Sample", VALID_REF, PERMIT, 0, true);
        assertEquals("CAPTURED", ok.path("status").asText());
        assertEquals(1, activationCalls.get());
        assertEquals(1, uploads.get());

        // 3. Minimized in DRIVE -> restores + activates -> captures
        fg.set(999L);
        list.set(0, minTarget);
        JsonNode restored = vision.capture("Sample", VALID_REF, PERMIT, 0, true);
        assertEquals("CAPTURED", restored.path("status").asText());
        assertEquals(2, activationCalls.get());
        assertEquals(2, uploads.get());

        // 4. OS_REFUSED -> OCCLUDED / FOREGROUND_ACTIVATION_FAILED, 0 new uploads
        fg.set(999L);
        nextOutcome.set(WindowInputController.ActivationOutcome.OS_REFUSED);
        JsonNode refused = vision.capture("Sample", VALID_REF, PERMIT, 0, true);
        assertEquals("OCCLUDED", refused.path("status").asText());
        assertEquals("FOREGROUND_ACTIVATION_FAILED", refused.path("reason").asText());
        assertEquals(2, uploads.get());
    }

    @Test
    void searchDisappearingOrChangingPidBeforeCaptureDoesNotWidenScope() throws Exception {
        var search = win(201L, 5001, "C:\\Windows\\SystemApps\\SearchHost.exe", "Search", false);
        var taskbar = win(202L, 5002, "C:\\Windows\\explorer.exe", "Taskbar", false);
        var list = new ArrayList<>(List.of(search, taskbar));
        var findCalls = new AtomicInteger();
        var captureCalls = new AtomicInteger();
        WindowSource source = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return List.copyOf(list); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) {
                if (hwnd == 201L) {
                    int c = findCalls.incrementAndGet();
                    // discoveryWindows() runs for eligibleWindows() and eligibleDesktopShellWindows();
                    // simulate Search changing PID right before capture on the post-selection re-check.
                    if (c >= 3) return Optional.of(win(201L, 9999, "C:\\Windows\\SystemApps\\SearchHost.exe", "Search", false));
                }
                return list.stream().filter(w -> w.hwnd() == hwnd).findFirst();
            }
            @Override public long foregroundHwnd() { return 201L; }
            @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) {
                return c.hwnd() == 201L ? WindowsUiaInspector.ShellRole.START_OR_SEARCH : WindowsUiaInspector.ShellRole.TASKBAR;
            }
            @Override public WindowsUiaInspector.ShellRole desktopShellIdentity(WindowCandidate c) { return desktopShellRole(c); }
        };
        var vision = new WindowsVisionCapture(
                source,
                (target, permit) -> { captureCalls.incrementAndGet(); throw new AssertionError("Must not capture or widen scope"); },
                (ref, jpeg, permit) -> { throw new AssertionError("Must not upload"); },
                (target, permit) -> false,
                () -> true,
                List::of,
                9999L);
        JsonNode out = vision.capture("DESKTOP_SHELL", VALID_REF, PERMIT);
        assertEquals("OCCLUDED", out.path("status").asText());
        assertEquals("TARGET_CHANGED_BEFORE_CAPTURE", out.path("reason").asText());
        assertEquals(0, captureCalls.get());
    }

    @Test
    void win32ClientCaptureFallbackRequiresUnprotectedAndUnoccludedBeforeAndAfterCrop() {
        var bounds = new WindowLayout.Bounds(10, 20, 64, 48);
        var obs = new WindowObservation(77L, 1234, Instant.ofEpochMilli(1000), bounds,
                new VisionMapping.Display("m1", new WindowLayout.Bounds(0, 0, 1280, 720), 96));

        var nonBlack = new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB);
        nonBlack.setRGB(4, 4, 0x00112233);
        var croppedCalled = new AtomicBoolean(false);
        var out1 = Win32ClientCapture.captureWithFallback(
                obs, () -> nonBlack,
                b -> { croppedCalled.set(true); return nonBlack; },
                () -> true, () -> false);
        assertSame(nonBlack, out1);
        assertFalse(croppedCalled.get(), "Non-black client capture must skip screen crop fallback");

        // Uniform black + WDA_NONE + unoccluded before & after -> crops exact observation.client()
        var receivedBounds = new java.util.concurrent.atomic.AtomicReference<WindowLayout.Bounds>();
        var cropped = new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB);
        cropped.setRGB(2, 2, 0x00445566);
        var out2 = Win32ClientCapture.captureWithFallback(
                obs,
                () -> new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB),
                b -> { receivedBounds.set(b); return cropped; },
                () -> false, () -> true);
        assertSame(cropped, out2);
        assertEquals(bounds, receivedBounds.get());

        // Uniform black + capture protected -> ACCESS_DENIED, no crop
        croppedCalled.set(false);
        var protectedEx = assertThrows(ToolFailure.class, () -> Win32ClientCapture.captureWithFallback(
                obs,
                () -> new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB),
                b -> { croppedCalled.set(true); return cropped; },
                () -> true, () -> true));
        assertEquals(Error.ACCESS_DENIED, protectedEx.code);
        assertFalse(croppedCalled.get());

        // Uniform black + occluded before crop -> WINDOW_NOT_FOUND, no crop
        croppedCalled.set(false);
        var occBefore = assertThrows(ToolFailure.class, () -> Win32ClientCapture.captureWithFallback(
                obs,
                () -> new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB),
                b -> { croppedCalled.set(true); return cropped; },
                () -> false, () -> false));
        assertEquals(Error.WINDOW_NOT_FOUND, occBefore.code);
        assertFalse(croppedCalled.get());

        // Uniform black + target changes/occludes AFTER crop -> WINDOW_NOT_FOUND and zeroized
        var checks = new AtomicInteger();
        var croppedAfter = new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB);
        croppedAfter.setRGB(1, 1, 0x00FFFFFF);
        var occAfter = assertThrows(ToolFailure.class, () -> Win32ClientCapture.captureWithFallback(
                obs,
                () -> new java.awt.image.BufferedImage(64, 48, java.awt.image.BufferedImage.TYPE_INT_RGB),
                b -> croppedAfter,
                () -> false, () -> checks.incrementAndGet() == 1));
        assertEquals(Error.WINDOW_NOT_FOUND, occAfter.code);
        assertEquals(0, croppedAfter.getRGB(1, 1) & 0x00FFFFFF, "Rejected crop must be zeroized");
    }

    @Test
    void visualTargetRejectsStaleBindingRecycledHwndAndMovedWindow() {
        var source = new FakeSource();
        var w = win(55L, 500, "C:\\Apps\\Custom.exe", "Canvas", false);
        source.list.add(w);
        var bounds = new java.util.concurrent.atomic.AtomicReference<>(new WindowLayout.Bounds(0, 0, 800, 600));
        WindowSource boundedSource = new WindowSource() {
            @Override public List<WindowCandidate> listTopLevelWindows() { return source.listTopLevelWindows(); }
            @Override public Optional<WindowCandidate> findWindow(long hwnd) { return source.findWindow(hwnd); }
            @Override public long foregroundHwnd() { return 55L; }
            @Override public long windowAtPoint(int x, int y) { return 55L; }
            @Override public Optional<WindowLayout.Bounds> windowBounds(WindowCandidate window) { return Optional.of(bounds.get()); }
        };
        var uia = new WindowsUiaInspector(boundedSource, new WindowsUiaInspector.UiaBackend() {
            @Override public WindowsUiaInspector.SnapshotResult readSnapshot(WindowCandidate t, BooleanSupplier p) {
                return new WindowsUiaInspector.SnapshotResult(WindowsUiaInspector.SnapshotState.OK, List.of(), false);
            }
            @Override public WindowsUiaInspector.InvokeState invoke(WindowCandidate t, String rid, String pat, BooleanSupplier p) {
                return WindowsUiaInspector.InvokeState.VERIFIED;
            }
        }, () -> true, List::of, java.time.Clock.systemUTC(), 9999L);
        var b = bounds.get();
        var mapping = new VisionMapping(new VisionMapping.Display("m1", b, 96), b, 800, 600, 1.0, b, 800, 600, b);
        var vis = uia.bindVisual(w, mapping, false);
        String bid = vis.path("bindingId").asText();
        String sid = vis.path("snapshotId").asText();
        assertTrue(uia.visualTarget(bid, sid, 100, 100).isPresent());
        // Moved window -> stale
        bounds.set(new WindowLayout.Bounds(10, 0, 800, 600));
        assertTrue(uia.visualTarget(bid, sid, 100, 100).isEmpty());
        // Restored bounds but recycled HWND -> stale
        bounds.set(b);
        source.list.set(0, new WindowCandidate(55L, 999, 2000L, "C:\\Apps\\Other.exe", "Other", true, false, false, false, false));
        assertTrue(uia.visualTarget(bid, sid, 100, 100).isEmpty());
    }

    @Test void captureUsesTheSameTitleSpacingWithoutSkippingScopeOrPrivacy() throws Exception {
        var source = new FakeSource();
        source.list.add(win(51, 300, "C:/Apps/bv.exe", "Draft - Blue\u200B Viewer", false));
        source.list.add(win(52, 300, "C:/Apps/bv.exe", "Draft - Blue Viewer", false));
        var vision = new WindowsVisionCapture(source,
                (window, permit) -> { throw new AssertionError("must not capture"); },
                (ref, jpeg, permit) -> { throw new AssertionError("must not upload"); },
                (window, permit) -> true, () -> true, List::of, 9999L);
        assertEquals("AMBIGUOUS", vision.capture("Blue Viewer", VALID_REF, PERMIT).path("status").asText());
        vision.restrictWindows(w -> w.hwnd() == 51);
        assertEquals("PRIVATE", vision.capture("Blue Viewer", VALID_REF, PERMIT).path("status").asText());
        vision.restrictWindows(w -> false);
        assertEquals("NOT_FOUND", vision.capture("Blue Viewer", VALID_REF, PERMIT).path("status").asText());
    }
}
