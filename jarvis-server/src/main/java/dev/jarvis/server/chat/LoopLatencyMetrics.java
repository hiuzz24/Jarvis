package dev.jarvis.server.chat;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Non-content per-stage latency telemetry for native agent loop runs.
 * Measures observation, model, validation/approval, dispatch, and verification durations separately.
 * Never stores or logs prompts, tool arguments, user text, images, or credentials.
 */
final class LoopLatencyMetrics {
    record Snapshot(
            long observationMs,
            long modelMs,
            long validationApprovalMs,
            long dispatchMs,
            long verificationMs) {
        long totalTrackedMs() {
            return observationMs + modelMs + validationApprovalMs + dispatchMs + verificationMs;
        }
    }

    private static final class Accumulator {
        final AtomicLong observationMs = new AtomicLong();
        final AtomicLong modelMs = new AtomicLong();
        final AtomicLong validationApprovalMs = new AtomicLong();
        final AtomicLong dispatchMs = new AtomicLong();
        final AtomicLong verificationMs = new AtomicLong();

        Snapshot snapshot() {
            return new Snapshot(
                    observationMs.get(),
                    modelMs.get(),
                    validationApprovalMs.get(),
                    dispatchMs.get(),
                    verificationMs.get());
        }
    }

    private final ConcurrentHashMap<UUID, Accumulator> runs = new ConcurrentHashMap<>();

    void recordObservation(UUID runId, long durationMs) {
        if (runId != null && durationMs >= 0) acc(runId).observationMs.addAndGet(durationMs);
    }

    void recordModel(UUID runId, long durationMs) {
        if (runId != null && durationMs >= 0) acc(runId).modelMs.addAndGet(durationMs);
    }

    void recordValidationApproval(UUID runId, long durationMs) {
        if (runId != null && durationMs >= 0) acc(runId).validationApprovalMs.addAndGet(durationMs);
    }

    void recordDispatch(UUID runId, long durationMs) {
        if (runId != null && durationMs >= 0) acc(runId).dispatchMs.addAndGet(durationMs);
    }

    void recordVerification(UUID runId, long durationMs) {
        if (runId != null && durationMs >= 0) acc(runId).verificationMs.addAndGet(durationMs);
    }

    Snapshot snapshot(UUID runId) {
        Accumulator a = runId == null ? null : runs.get(runId);
        return a == null ? new Snapshot(0, 0, 0, 0, 0) : a.snapshot();
    }

    Snapshot finishAndRemove(UUID runId) {
        Accumulator a = runId == null ? null : runs.remove(runId);
        return a == null ? new Snapshot(0, 0, 0, 0, 0) : a.snapshot();
    }

    private Accumulator acc(UUID runId) {
        return runs.computeIfAbsent(runId, ignored -> new Accumulator());
    }
}
