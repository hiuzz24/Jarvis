package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionMapping.Preview;
import dev.jarvis.agent.tools.VisionObservation.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-use, read-only preflight. The trusted local adapter must re-read the active
 * share and policy, acquire a fresh frame, and independently hit-test the physical
 * point. No action executor, network transport, or implicit approval.
 */
final class VisionPreflight {
    private static final long FRESH_MS = 500;
    private static final long PREVIEW_MS = 30_000;

    record Capture(long sequence, long atMillis, Frame frame) {}
    record Hit(Binding binding, VisionMapping mapping, long foregroundHwnd, String elementId,
               VisionMapping.Pixel point, Bounds safeRegion, String role, String label,
               boolean enabled, boolean unobscured, long atMillis) {}

    interface Adapter {
        long monotonicMillis();
        Live live();
        Capture capture();
        Hit hitTest(VisionMapping.Pixel point);
        // Verify authenticated Owner, device, share, target and one operation. Atomically spend the decision.
        boolean consumeOwnerApproval(Challenge challenge);
    }

    enum Operation { VERIFY_PREVIEW_ONLY }
    record Challenge(UUID nonce, Operation operation, Binding binding, String elementId, String label, Preview preview) {}
    private record Evidence(long sequence, long atMillis, VisionMapping mapping, Preview preview,
                            List<Control> controls, byte[] digest, Hit hit) {}

    private final Adapter adapter;
    private final Binding binding;
    private final String label;
    private final LocalBounds locator;
    private final LocalOcr ocr;
    private final AtomicBoolean spent = new AtomicBoolean();
    private Evidence original;
    private Challenge challenge;

    private VisionPreflight(Adapter adapter, Binding binding, String label, LocalBounds locator, LocalOcr ocr) {
        this.adapter = adapter;
        this.binding = binding;
        this.label = label;
        this.locator = locator;
        this.ocr = ocr;
    }

    static Optional<VisionPreflight> preview(Adapter adapter, Binding binding, String label,
                                               LocalBounds locator, LocalOcr ocr) {
        if (adapter == null || binding == null || !binding.valid() || label == null || label.isBlank()
                || locator == null || ocr == null) return Optional.empty();
        try {
            var pending = new VisionPreflight(adapter, binding, label, locator, ocr);
            pending.original = pending.observe(adapter.monotonicMillis());
            if (pending.original == null) return Optional.empty();
            pending.challenge = new Challenge(UUID.randomUUID(), Operation.VERIFY_PREVIEW_ONLY,
                    binding, pending.original.hit().elementId(),
                    label, pending.original.preview());
            return Optional.of(pending);
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    Challenge challenge() { return challenge; }

    // A timeout, denial or failed recheck also closes the preview. Never retry it.
    boolean verifyOnce() {
        if (!spent.compareAndSet(false, true)) return false;
        try {
            if (!current() || !allowed() || !adapter.consumeOwnerApproval(challenge)) return false;
            long afterApproval = adapter.monotonicMillis();
            if (!current() || afterApproval < original.hit().atMillis()) return false;
            Evidence fresh = observe(afterApproval);
            return fresh != null && fresh.sequence() > original.sequence() && fresh.atMillis() > afterApproval
                    && original.mapping().equals(fresh.mapping()) && original.preview().equals(fresh.preview())
                    && original.controls().equals(fresh.controls())
                    && original.hit().elementId().equals(fresh.hit().elementId())
                    && original.hit().safeRegion().equals(fresh.hit().safeRegion())
                    && MessageDigest.isEqual(original.digest(), fresh.digest()) && allowed() && current()
                    && recent(fresh.atMillis(), adapter.monotonicMillis(), FRESH_MS);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private boolean current() {
        return recent(original.atMillis(), adapter.monotonicMillis(), PREVIEW_MS);
    }

    private boolean allowed() {
        var live = adapter.live();
        return live != null && live.matches(binding);
    }

    private Evidence observe(long earliest) {
        if (!allowed()) return null;
        Capture capture = adapter.capture();
        if (capture == null || capture.sequence() <= 0 || capture.atMillis() < earliest
                || !recent(capture.atMillis(), adapter.monotonicMillis(), FRESH_MS)) return null;
        Frame frame = capture.frame();
        if (frame == null || frame.mapping() == null) return null;
        var finding = VisionObservation.locate(binding, adapter::live, () -> frame, label, locator, ocr);
        if (finding.isEmpty() || finding.get().elementId() == null || finding.get().elementId().isBlank())
            return null;
        var mapped = frame.mapping().project(binding.window().client(), finding.get().imageBox());
        if (mapped.isEmpty()) return null;
        var preview = mapped.get();
        var digest = fingerprint(frame);
        var controls = List.copyOf(frame.controls());
        var point = preview.center();
        long hitStart = adapter.monotonicMillis();
        if (!recent(capture.atMillis(), hitStart, FRESH_MS) || !allowed()) return null;
        Hit hit = adapter.hitTest(point);
        if (hit == null || !binding.equals(hit.binding()) || !frame.mapping().equals(hit.mapping())
                || hit.foregroundHwnd() != binding.window().hwnd() || !point.equals(hit.point())
                || !finding.get().elementId().equals(hit.elementId()) || !"button".equals(hit.role())
                || !label.equals(hit.label()) || !hit.enabled() || !hit.unobscured()
                || !VisionMapping.contains(preview.physicalBox(), hit.safeRegion())
                || !VisionMapping.contains(hit.safeRegion(), new Bounds(point.x()-2, point.y()-2, 5, 5))
                || hit.atMillis() < hitStart || hit.atMillis() < capture.atMillis() || !allowed()) return null;
        long now = adapter.monotonicMillis();
        if (!recent(hit.atMillis(), now, FRESH_MS) || !recent(capture.atMillis(), now, FRESH_MS)) return null;
        return new Evidence(capture.sequence(), capture.atMillis(), frame.mapping(), preview, controls, digest, hit);
    }

    private static boolean recent(long time, long now, long maxAge) {
        return now >= time && Math.subtractExact(now, time) <= maxAge;
    }

    // In-memory only. Retain neither images nor persistent identifiers derived from them.
    private static byte[] fingerprint(Frame frame) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            var pixels = frame.pixels();
            for (int y = 0; y < pixels.getHeight(); y++) {
                for (int x = 0; x < pixels.getWidth(); x++) {
                    int argb = pixels.getRGB(x, y);
                    hash.update((byte) (argb >>> 24));
                    hash.update((byte) (argb >>> 16));
                    hash.update((byte) (argb >>> 8));
                    hash.update((byte) argb);
                }
            }
            return hash.digest();
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
