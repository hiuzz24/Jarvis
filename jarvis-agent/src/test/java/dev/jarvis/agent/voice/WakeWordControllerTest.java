package dev.jarvis.agent.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static dev.jarvis.agent.voice.WakeWordController.State.*;
import static org.junit.jupiter.api.Assertions.*;

class WakeWordControllerTest {
    private final List<WakeWordController.State> states = new ArrayList<>();
    private final FakeCapture capture = new FakeCapture();
    private boolean enabled;
    private boolean unlocked = true;
    private int opens;
    private final WakeWordController controller = new WakeWordController(() -> enabled, () -> unlocked,
            permission -> {
                assertTrue(permission.getAsBoolean());
                opens++;
                return capture;
            }, states::add);

    @Test
    void opensOnlyAfterOptInAndReleasesOnLockDisableAndExit() {
        controller.poll(0);
        assertEquals(0, opens);
        unlocked = false;
        enabled = true;
        controller.poll(1);
        assertEquals(PAUSED, states.getLast());
        assertEquals(0, opens);

        unlocked = true;
        controller.poll(2);
        assertEquals(LISTENING, states.getLast());
        assertEquals(1, opens);
        assertEquals(1, capture.reads);

        unlocked = false;
        controller.poll(3);
        assertEquals(PAUSED, states.getLast());
        assertEquals(1, capture.closes);
        assertEquals(1, capture.reads);

        unlocked = true;
        controller.poll(4);
        enabled = false;
        controller.poll(5);
        assertEquals(OFF, states.getLast());
        assertEquals(2, capture.closes);
        enabled = true;
        controller.poll(6);
        controller.stop();
        assertEquals(OFF, states.getLast());
        assertEquals(3, capture.closes);
    }

    @Test
    void waitsForDetectionAndSuppressesRepeatDuringActivationAndCooldown() {
        enabled = true;
        controller.poll(0);
        controller.poll(1);
        assertEquals(LISTENING, states.getLast());
        capture.detected = true;
        controller.poll(2);
        assertEquals(ACTIVATED, states.getLast());
        assertEquals(1, capture.closes);
        assertEquals(3, capture.reads);

        controller.poll(3);
        assertEquals(3, capture.reads);
        controller.dismiss(4);
        controller.poll(4 + WakeWordController.COOLDOWN - 1);
        assertEquals(COOLDOWN, states.getLast());
        assertEquals(1, opens);
        capture.detected = false;
        controller.poll(4 + WakeWordController.COOLDOWN);
        assertEquals(LISTENING, states.getLast());
        assertEquals(2, opens);
    }

    @Test
    void dismissesAutomaticallyAndClosesAnActivatedPopupWhenDesktopLocks() {
        enabled = true;
        capture.detected = true;
        controller.poll(0);
        assertEquals(ACTIVATED, states.getLast());
        controller.poll(WakeWordController.POPUP_TIMEOUT);
        assertEquals(COOLDOWN, states.getLast());
        long ready = WakeWordController.POPUP_TIMEOUT + WakeWordController.COOLDOWN;
        controller.poll(ready);
        assertEquals(ACTIVATED, states.getLast());
        unlocked = false;
        controller.poll(ready + 1);
        assertEquals(PAUSED, states.getLast());
    }

    @Test
    void suppressesAnInFlightDetectionAfterTheDesktopLocks() {
        var listener = new WakeWordController(() -> enabled, () -> unlocked, permission ->
                new WakeWordController.Capture() {
                    @Override public boolean detected(BooleanSupplier allowed) {
                        unlocked = false;
                        return true;
                    }
                    @Override public void close() {}
                }, states::add);
        enabled = true;
        listener.poll(0);
        listener.poll(1);
        assertEquals(PAUSED, states.getLast());
        assertFalse(states.contains(ACTIVATED));
    }

    @Test
    void retriesEveryMinuteUpToFiveFailuresThenStaysInError() {
        enabled = true;
        capture.fail = true;
        long t = 0;
        for (int attempt = 1; attempt <= 5; attempt++) {
            controller.poll(t);
            assertEquals(ERROR, states.getLast());
            assertEquals(attempt, opens);
            controller.poll(t + WakeWordController.RETRY - 1);
            assertEquals(attempt, opens, "no retry before 60 s");
            t += WakeWordController.RETRY;
        }
        controller.poll(t + 10 * WakeWordController.RETRY);
        assertEquals(5, opens, "gives up after five consecutive failures");
        assertEquals(ERROR, states.getLast());
    }

    @Test
    void aSuccessfulOpenResetsTheFailureCounter() {
        enabled = true;
        capture.fail = true;
        controller.poll(0);
        capture.fail = false;
        controller.poll(WakeWordController.RETRY);
        assertEquals(LISTENING, states.getLast());
        capture.fail = true;
        for (int i = 2; i < 2 + 5; i++) {
            controller.poll(i * WakeWordController.RETRY);
            assertEquals(ERROR, states.getLast());
        }
        // first failure reuses the open capture, the other four reopen it: 2 earlier opens + 4
        assertEquals(2 + 5 - 1, opens, "counter restarted after the successful open");
        controller.poll(100 * WakeWordController.RETRY);
        assertEquals(2 + 5 - 1, opens, "stops after five new consecutive failures");
    }

    @Test
    void failureLineKeepsClassAndShortMessageButMasksPaths() {
        String line = WakeWordController.failureLine(new IllegalArgumentException(
                "Wake word model files are missing at C:\\Users\\hieup\\secret\\model\nnext"));
        assertEquals("IllegalArgumentException: Wake word model files are missing at <path> next", line);
        assertEquals("IllegalStateException", WakeWordController.failureLine(new IllegalStateException()));
        assertTrue(WakeWordController.failureLine(new RuntimeException("x".repeat(500))).length() <= "RuntimeException: ".length() + 200);
    }

    @Test
    void failsClosedAndWaitsForExplicitRetryAfterAnAudioError() {
        enabled = true;
        capture.fail = true;
        controller.poll(0);
        controller.poll(1);
        assertEquals(ERROR, states.getLast());
        assertEquals(1, opens);
        assertEquals(1, capture.closes);
        enabled = false;
        controller.poll(2);
        enabled = true;
        capture.fail = false;
        controller.poll(3);
        assertEquals(LISTENING, states.getLast());
        assertEquals(2, opens);
    }

    @Test
    void convertsSignedLittleEndianPcmWithoutChangingSampleOrder() {
        byte[] pcm = {0, 0, 1, 0, -1, 127, 0, -128, -1, -1};
        short[] result = new short[5];
        MicrophoneCapture.decode(pcm, result);
        assertArrayEquals(new short[]{0, 1, Short.MAX_VALUE, Short.MIN_VALUE, -1}, result);
    }

    private static final class FakeCapture implements WakeWordController.Capture {
        private int reads;
        private int closes;
        private boolean detected;
        private boolean fail;

        @Override public boolean detected(BooleanSupplier allowed) {
            assertTrue(allowed.getAsBoolean());
            reads++;
            if (fail) {
                throw new IllegalStateException("test device failed");
            }
            return detected;
        }

        @Override public void close() {
            closes++;
        }
    }
}
