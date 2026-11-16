package dev.jarvis.agent.voice;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class WakeWordController {
    enum State { OFF, PAUSED, STARTING, LISTENING, ACTIVATED, COOLDOWN, ERROR }

    static final long COOLDOWN = Duration.ofSeconds(4).toNanos();
    static final long POPUP_TIMEOUT = Duration.ofSeconds(15).toNanos();

    interface Capture extends AutoCloseable {
        boolean detected(BooleanSupplier allowed) throws Exception;

        @Override
        void close();
    }

    @FunctionalInterface
    interface OpenCapture extends AutoCloseable {
        Capture open(BooleanSupplier allowed) throws Exception;

        @Override
        default void close() {
        }
    }

    private final BooleanSupplier enabled;
    private final BooleanSupplier desktop;
    private final OpenCapture openCapture;
    private final Consumer<State> changes;
    private State state = State.OFF;
    private Capture capture;
    private long deadline;

    WakeWordController(BooleanSupplier enabled, BooleanSupplier desktop, OpenCapture openCapture,
                       Consumer<State> changes) {
        this.enabled = enabled;
        this.desktop = desktop;
        this.openCapture = openCapture;
        this.changes = changes;
    }

    void poll(long now) {
        try {
            if (!enabled.getAsBoolean()) {
                stop();
                return;
            }
            if (state == State.ERROR) {
                return;
            }
            if (!desktop.getAsBoolean()) {
                release();
                change(State.PAUSED);
                return;
            }
            if (state == State.ACTIVATED && now - deadline >= 0) {
                dismiss(now);
            }
            if (state == State.ACTIVATED || (state == State.COOLDOWN && now - deadline < 0)) {
                return;
            }
            if (capture == null) {
                change(State.STARTING);
                capture = openCapture.open(this::canListen);
                if (capture == null) {
                    change(State.PAUSED);
                    return;
                }
                change(State.LISTENING);
            }
            if (capture.detected(this::canListen) && canListen()) {
                release();
                deadline = now + POPUP_TIMEOUT;
                change(State.ACTIVATED);
            }
        } catch (Exception | LinkageError unavailable) {
            System.err.println("NEXA Wake Word failed: " + unavailable.getClass().getSimpleName());
            release();
            closeDetector();
            change(State.ERROR);
        }
    }

    private boolean canListen() {
        return enabled.getAsBoolean() && desktop.getAsBoolean();
    }

    void dismiss(long now) {
        if (state == State.ACTIVATED) {
            deadline = now + COOLDOWN;
            change(State.COOLDOWN);
        }
    }

    void stop() {
        release();
        closeDetector();
        change(State.OFF);
    }

    private void closeDetector() {
        try {
            openCapture.close();
        } catch (RuntimeException | LinkageError unavailable) {
            // A native failure must still allow the Agent to stop.
        }
    }

    private void release() {
        if (capture != null) {
            Capture previous = capture;
            capture = null;
            try {
                previous.close();
            } catch (RuntimeException | LinkageError unavailable) {
                // Closing a failed audio device can itself fail. Never leave the status as listening.
            }
        }
    }

    private void change(State next) {
        if (state != next) {
            state = next;
            changes.accept(next);
        }
    }
}
