package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowLayout.Bounds;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Binds a visual capture frame and UIA control references to the exact same observation epoch
 * (HWND, PID, processStartEpochMs, clientBounds, DPI) with exact VisionMapping projection.
 * Fails closed whenever window identity, client bounds, or DPI drift.
 */
record ObservationSession(
        String observationId,
        long hwnd,
        int pid,
        long processStartEpochMs,
        Instant capturedAt,
        String uiaBindingId,
        String uiaSnapshotId,
        String imagePayloadRef,
        String imageSha256,
        VisionMapping mapping,
        boolean deduplicated,
        Bounds changedRect) {

    boolean matchesTarget(long liveHwnd, int livePid, long liveStartMs, Bounds liveClient, int liveDpi) {
        if (mapping == null || mapping.display() == null) return false;
        return hwnd == liveHwnd
                && pid == livePid
                && processStartEpochMs == liveStartMs
                && mapping.display().dpi() == liveDpi
                && Objects.equals(mapping.content(), liveClient)
                && mapping.valid(liveClient, mapping.imageWidth(), mapping.imageHeight());
    }

    Optional<VisionMapping.Preview> projectImageBox(
            long liveHwnd, int livePid, long liveStartMs, Bounds liveClient, int liveDpi, Bounds imageBox) {
        if (!matchesTarget(liveHwnd, livePid, liveStartMs, liveClient, liveDpi)) {
            return Optional.empty();
        }
        return mapping.project(liveClient, imageBox);
    }
}
