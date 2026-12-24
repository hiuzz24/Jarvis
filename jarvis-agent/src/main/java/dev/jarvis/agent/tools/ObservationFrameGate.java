package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowLayout.Bounds;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Dense luma-grid screen change detector with heartbeat and forced re-capture on action or target drift.
 * Clean-room Java implementation inspired by Freefall's FrameGate (commit 4ddb9ab5, MIT).
 * Keeps the baseline grid until a real change or forced refresh is reported so small incremental
 * UI changes accumulate instead of vanishing between polls.
 */
final class ObservationFrameGate {
    static final int COLS = 64;
    static final int ROWS = 40;
    static final int DEFAULT_THRESHOLD = 6;
    static final long DEFAULT_HEARTBEAT_MS = 5_000L;

    enum Outcome { INITIAL, CHANGED, UNCHANGED, HEARTBEAT, FORCED_ACTION, FORCED_TARGET_CHANGE }

    record TargetKey(long hwnd, int pid, long processStartEpochMs, Bounds clientBounds, int dpi) {}

    record Evaluation(Outcome outcome, boolean shouldEmitFrame, Bounds changedRect) {}

    private final int threshold;
    private final long heartbeatMs;
    private byte[] baselineGrid;
    private TargetKey lastTarget;
    private long lastEmitMs = Long.MIN_VALUE;
    private boolean actionPendingRefresh = false;

    ObservationFrameGate() {
        this(DEFAULT_THRESHOLD, DEFAULT_HEARTBEAT_MS);
    }

    ObservationFrameGate(int threshold, long heartbeatMs) {
        this.threshold = Math.max(1, threshold);
        this.heartbeatMs = Math.max(250L, heartbeatMs);
    }

    synchronized void markActionOccurred() {
        this.actionPendingRefresh = true;
    }

    synchronized void reset() {
        this.baselineGrid = null;
        this.lastTarget = null;
        this.lastEmitMs = Long.MIN_VALUE;
        this.actionPendingRefresh = false;
    }

    static byte[] sampleLumaGrid(BufferedImage image) {
        int w = image.getWidth();
        int h = image.getHeight();
        byte[] grid = new byte[COLS * ROWS];
        int[] xs = new int[COLS];
        for (int c = 0; c < COLS; c++) {
            xs[c] = Math.min(w - 1, (c * w + w / 2) / COLS);
        }
        for (int r = 0; r < ROWS; r++) {
            int y = Math.min(h - 1, (r * h + h / 2) / ROWS);
            int rowOff = r * COLS;
            for (int c = 0; c < COLS; c++) {
                int rgb = image.getRGB(xs[c], y);
                int red = (rgb >> 16) & 0xFF;
                int green = (rgb >> 8) & 0xFF;
                int blue = rgb & 0xFF;
                int luma = (blue * 29 + green * 150 + red * 77) >> 8;
                grid[rowOff + c] = (byte) luma;
            }
        }
        return grid;
    }

    synchronized Evaluation evaluate(BufferedImage image, TargetKey target, long nowMs) {
        Objects.requireNonNull(image);
        byte[] grid = sampleLumaGrid(image);
        return evaluateGrid(grid, image.getWidth(), image.getHeight(), target, nowMs);
    }

    synchronized Evaluation evaluateGrid(byte[] grid, int width, int height, TargetKey target, long nowMs) {
        Bounds full = new Bounds(0, 0, Math.max(1, width), Math.max(1, height));
        if (baselineGrid == null || baselineGrid.length != grid.length) {
            baselineGrid = grid.clone();
            lastTarget = target;
            lastEmitMs = nowMs;
            actionPendingRefresh = false;
            return new Evaluation(Outcome.INITIAL, true, full);
        }
        if (!Objects.equals(lastTarget, target)) {
            baselineGrid = grid.clone();
            lastTarget = target;
            lastEmitMs = nowMs;
            actionPendingRefresh = false;
            return new Evaluation(Outcome.FORCED_TARGET_CHANGE, true, full);
        }
        if (actionPendingRefresh) {
            baselineGrid = grid.clone();
            lastEmitMs = nowMs;
            actionPendingRefresh = false;
            return new Evaluation(Outcome.FORCED_ACTION, true, full);
        }

        int minC = Integer.MAX_VALUE, minR = Integer.MAX_VALUE, maxC = -1, maxR = -1;
        for (int i = 0; i < grid.length; i++) {
            int cur = grid[i] & 0xFF;
            int prev = baselineGrid[i] & 0xFF;
            if (Math.abs(cur - prev) > threshold) {
                int r = i / COLS;
                int c = i % COLS;
                if (c < minC) minC = c;
                if (c > maxC) maxC = c;
                if (r < minR) minR = r;
                if (r > maxR) maxR = r;
            }
        }
        if (maxC >= 0) {
            baselineGrid = grid.clone();
            lastEmitMs = nowMs;
            double cw = (double) width / COLS;
            double rh = (double) height / ROWS;
            int x = (int) Math.floor(minC * cw);
            int y = (int) Math.floor(minR * rh);
            int w = Math.max(1, (int) Math.ceil((maxC + 1) * cw) - x);
            int h = Math.max(1, (int) Math.ceil((maxR + 1) * rh) - y);
            return new Evaluation(Outcome.CHANGED, true, new Bounds(x, y, Math.min(w, width - x), Math.min(h, height - y)));
        }

        if (lastEmitMs != Long.MIN_VALUE && (nowMs - lastEmitMs) >= heartbeatMs) {
            // Keep baseline intact until real pixels move; update emit timestamp for next heartbeat.
            lastEmitMs = nowMs;
            return new Evaluation(Outcome.HEARTBEAT, true, full);
        }
        return new Evaluation(Outcome.UNCHANGED, false, null);
    }
}
