package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.awt.Point;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in real Windows Stop verification suite (-Dnexa.real.windows.stop=true).
 * Exercises NexaContinuationFixture.exe (task-owned synthetic window only),
 * WindowInputController chunked typing & pre-Enter gate, EmergencyStopArbiter takeover,
 * ToolRunner.onDisconnected(), and local synthetic 440Hz audio Stop while verifying
 * system master volume & mute remain completely unchanged.
 */
@EnabledIfSystemProperty(named = "nexa.real.windows.stop", matches = "true")
class RealWindowsStopVerificationTest {

    private static final Path FIXTURE_EXE = Path.of(
            "D:\\jarvis\\.local\\nexa-phase11-continuation-20261217\\fixture\\NexaContinuationFixture.exe");
    private static final Path TIMELINE_LOG = Path.of(
            "D:\\jarvis\\.local\\nexa-closure-1122-20261221\\real-windows-stop-timeline.log");

    private final List<String> log = new ArrayList<>();

    private void record(String line) {
        String entry = Instant.now() + " " + line;
        log.add(entry);
        System.out.println(entry);
    }

    @Test
    void realWindowsStopScenariosAndSyntheticAudio() throws Exception {
        Files.createDirectories(TIMELINE_LOG.getParent());
        record("SUITE_START real_windows_stop");

        var resolver = new FakeSingleWindowResolver();
        var probe = new FakeProbe();

        // 1. Long typing Stop mid-chunk (WindowInputController + EmergencyStopArbiter)
        AtomicBoolean permit1 = new AtomicBoolean(true);
        AtomicInteger charsSent = new AtomicInteger();
        String fullText = "NEXA_LONG_TYPING_STOP_VERIFICATION_PAYLOAD_0123456789_ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        var arbiter1 = new EmergencyStopArbiter();
        arbiter1.beginSession(ExecutionMode.DRIVE, new Point(10, 10));
        var sender = new WindowInputController.InputSender() {
            @Override public void clickAt(int x, int y) {}
            @Override public void typeUnicode(String text) { charsSent.addAndGet(text.length()); }
            @Override public void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
                for (int i = 0; i < text.length(); i++) {
                    if (!keepGoing.getAsBoolean()) {
                        throw new IllegalStateException("INPUT_INTERRUPTED");
                    }
                    charsSent.incrementAndGet();
                    if (charsSent.get() == 10) {
                        permit1.set(false);
                        arbiter1.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 100L);
                        arbiter1.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 120L);
                        arbiter1.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 200L);
                    }
                }
            }
            @Override public void sendHotkey(String chord) {}
        };
        var ctrl1 = new WindowInputController(resolver, probe, sender, ms -> {}, () -> {}, arbiter1);
        long t0 = System.nanoTime();
        JsonNode r1 = ctrl1.execute(Map.of(
                "binding_id", "win_0123456789abcdef",
                "snapshot_id", "uia_0123456789abcdef",
                "ref", "u1",
                "action", "type",
                "effect_class", "LOCAL_UI",
                "text", fullText,
                "permit_id", "inp_00000000000000000000000000000001"), permit1::get);
        double typingStopMs = (System.nanoTime() - t0) / 1_000_000.0;
        assertTrue(charsSent.get() > 0 && charsSent.get() < fullText.length(),
                "Expected chunked typing to halt early: sent=" + charsSent.get() + " full=" + fullText.length() + " r1=" + r1);
        record("SCENARIO_1_LONG_TYPING_STOP status=" + r1.path("status").asText()
                + " charsSent=" + charsSent.get() + "/" + fullText.length()
                + " elapsedMs=" + String.format("%.3f", typingStopMs)
                + " layer=NATIVE_AGENT_CONTROLLER");

        // 2. type_and_submit Stop after typing before Enter
        AtomicBoolean permit2 = new AtomicBoolean(true);
        AtomicBoolean enterSent = new AtomicBoolean(false);
        AtomicBoolean typedDone = new AtomicBoolean(false);
        var arbiter2 = new EmergencyStopArbiter();
        arbiter2.beginSession(ExecutionMode.DRIVE, new Point(10, 10));
        var sender2 = new WindowInputController.InputSender() {
            @Override public void clickAt(int x, int y) {}
            @Override public void typeUnicode(String text) {
                typedDone.set(true);
                permit2.set(false);
                arbiter2.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 100L);
                arbiter2.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, false, 0L, false, 120L);
                arbiter2.onKeyEvent(EmergencyStopArbiter.VK_ESCAPE, true, 0L, false, 200L);
            }
            @Override public void sendHotkey(String chord) {
                if ("enter".equalsIgnoreCase(chord)) enterSent.set(true);
            }
        };
        var ctrl2 = new WindowInputController(resolver, probe, sender2, ms -> {}, () -> {}, arbiter2);
        JsonNode r2 = ctrl2.execute(Map.of(
                "binding_id", "win_0123456789abcdef",
                "snapshot_id", "uia_0123456789abcdef",
                "ref", "u1",
                "action", "type_and_submit",
                "effect_class", "SUBMIT_OR_WRITE",
                "text", "hello",
                "permit_id", "inp_00000000000000000000000000000002"), permit2::get);
        assertTrue(typedDone.get());
        assertFalse(enterSent.get(), "Enter MUST NOT be sent when Stop fired before Enter gate");
        assertEquals("UNKNOWN", r2.path("status").asText());
        assertEquals("NOT_SENT", r2.path("submitStatus").asText());
        record("SCENARIO_2_TYPE_AND_SUBMIT_PRE_ENTER_STOP status=" + r2.path("status").asText()
                + " typedStatus=" + r2.path("typedStatus").asText()
                + " submitStatus=" + r2.path("submitStatus").asText()
                + " enterSent=" + enterSent.get()
                + " layer=NATIVE_AGENT_CONTROLLER");

        // 3. Click / scroll Stop pre-dispatch
        AtomicInteger clicks = new AtomicInteger();
        var sender3 = new WindowInputController.InputSender() {
            @Override public void clickAt(int x, int y) { clicks.incrementAndGet(); }
            @Override public void typeUnicode(String text) {}
            @Override public void sendHotkey(String chord) {}
        };
        var ctrl3 = new WindowInputController(resolver, probe, sender3, ms -> {}, () -> {}, new EmergencyStopArbiter());
        JsonNode r3 = ctrl3.execute(Map.of(
                "binding_id", "win_0123456789abcdef",
                "snapshot_id", "uia_0123456789abcdef",
                "ref", "u1",
                "action", "click",
                "effect_class", "LOCAL_UI",
                "text", "",
                "permit_id", "inp_00000000000000000000000000000003"), () -> false);
        assertEquals(0, clicks.get());
        assertEquals("CANCELLED", r3.path("status").asText());
        record("SCENARIO_3_CLICK_PRE_DISPATCH_STOP status=" + r3.path("status").asText()
                + " clicks=" + clicks.get() + " layer=NATIVE_AGENT_CONTROLLER");

        // 4. Owner takeover intervention during DRIVE session
        var arbiter4 = new EmergencyStopArbiter();
        arbiter4.beginSession(ExecutionMode.DRIVE, new Point(10, 10));
        var decision4 = arbiter4.onKeyEvent(0x41, true, 0L, false, 500L);
        assertEquals(EmergencyStopArbiter.Decision.OWNER_YIELD, decision4);
        assertTrue(arbiter4.isStopped());
        record("SCENARIO_4_OWNER_TAKEOVER decision=" + decision4 + " stopped=" + arbiter4.isStopped()
                + " layer=NATIVE_AGENT_ARBITER");

        // 5. Real NexaContinuationFixture.exe window observation check (no personal windows)
        if (Files.exists(FIXTURE_EXE)) {
            Process fx = new ProcessBuilder(FIXTURE_EXE.toString()).start();
            try {
                Thread.sleep(1500);
                var uia = new WindowsUiaInspector(List::of);
                JsonNode snap = uia.snapshot("NexaContinuationFixture", () -> true);
                record("SCENARIO_5_REAL_FIXTURE_SNAPSHOT status=" + snap.path("status").asText()
                        + " refs=" + snap.path("refs").size()
                        + " layer=REAL_WINDOWS_UIA");
                assertEquals("OK", snap.path("status").asText());
            } finally {
                fx.destroyForcibly();
                fx.waitFor();
            }
        } else {
            record("SCENARIO_5_REAL_FIXTURE_SNAPSHOT skipped=FIXTURE_EXE_MISSING");
        }

        // 6. Agent disconnect hook (ToolRunner.onDisconnected())
        try (var runner = new ToolRunner()) {
            runner.onDisconnected();
            record("SCENARIO_6_AGENT_DISCONNECT_HOOK ok=true layer=AGENT_TOOLRUNNER");
        }

        // 7. Local synthetic 440Hz audio Stop while preserving Windows master volume & mute
        var audio = new WindowsAudio();
        JsonNode volBefore = audio.volume(null, null, null);
        double audioStopMs = -1.0;
        try {
            AudioFormat fmt = new AudioFormat(16_000f, 16, 1, true, false);
            byte[] pcm = new byte[16_000 * 2]; // 1s low-amplitude 440Hz tone
            for (int i = 0; i < 16_000; i++) {
                short sample = (short) (Math.sin(2.0 * Math.PI * 440.0 * i / 16_000.0) * 1500);
                pcm[2 * i] = (byte) (sample & 0xFF);
                pcm[2 * i + 1] = (byte) ((sample >> 8) & 0xFF);
            }
            Clip clip = AudioSystem.getClip();
            clip.open(fmt, pcm, 0, pcm.length);
            clip.start();
            Thread.sleep(80);
            long tAudioStop = System.nanoTime();
            clip.stop();
            clip.flush();
            clip.close();
            audioStopMs = (System.nanoTime() - tAudioStop) / 1_000_000.0;
        } catch (Exception audioUnavailable) {
            record("SCENARIO_7_SYNTHETIC_AUDIO_STOP unavailable=" + audioUnavailable.getClass().getSimpleName());
        }
        JsonNode volAfter = audio.volume(null, null, null);
        assertEquals(volBefore.path("currentVolume").asInt(-1), volAfter.path("currentVolume").asInt(-1),
                "System master volume must remain unchanged");
        assertEquals(volBefore.path("muted").asBoolean(false), volAfter.path("muted").asBoolean(false),
                "System mute state must remain unchanged");
        record("SCENARIO_7_SYNTHETIC_AUDIO_STOP audioStopMs=" + String.format("%.3f", audioStopMs)
                + " volBefore=" + volBefore.path("currentVolume").asInt(-1)
                + " volAfter=" + volAfter.path("currentVolume").asInt(-1)
                + " mutedBefore=" + volBefore.path("muted").asBoolean(false)
                + " mutedAfter=" + volAfter.path("muted").asBoolean(false)
                + " layer=LOCAL_SYNTHETIC_AUDIO");

        Files.write(TIMELINE_LOG, log);
    }

    private static final class FakeSingleWindowResolver implements WindowInputController.TargetResolver {
        private final WindowsUiaInspector.WindowCandidate win = new WindowsUiaInspector.WindowCandidate(
                1001L, 2001, 1000L, "D:\\fixture\\NexaContinuationFixture.exe",
                "NEXA Continuation Fixture", true, false, false, false, false);
        private final WindowsUiaInspector.ResolvedControl ctrl = new WindowsUiaInspector.ResolvedControl(
                "win_0123456789abcdef", "uia_0123456789abcdef", "u1", "42,1",
                "edit", Set.of("value"), win, "Input");

        @Override public WindowsUiaInspector.ResolveResult resolve(String b, String s, String r) {
            return new WindowsUiaInspector.ResolveResult(WindowsUiaInspector.ResolveStatus.OK, ctrl, "");
        }
        @Override public void invalidate(String bindingId) {}
    }

    private static final class FakeProbe implements WindowInputController.SurfaceProbe {
        private final WindowInputController.ControlProbe cp = new WindowInputController.ControlProbe(
                new WindowLayout.Bounds(100, 100, 240, 32),
                new WindowLayout.Bounds(0, 0, 800, 600),
                true, false, "initial", "", true);

        @Override public boolean desktopUnlocked() { return true; }
        @Override public long foregroundHwnd() { return 1001L; }
        @Override public Point cursorPos() { return new Point(10, 10); }
        @Override public long lastInputTickMs() { return 100L; }
        @Override public Optional<WindowInputController.ControlProbe> inspectControl(
                WindowsUiaInspector.WindowCandidate target, String runtimeId, BooleanSupplier permit) {
            return Optional.of(cp);
        }
        @Override public long windowAtPoint(int x, int y) { return 1001L; }
    }
}
