package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Local review of a client-sized or explicitly mapped image already bound by a trusted share adapter.
 * No desktop capture, transmission, screen coordinates, or action capability.
 * A browser MediaStream label or model reply cannot establish a binding.
 */
final class VisionObservation {
    private VisionObservation() {}

    // Browser identity must be independently attested. A tab title or URL is not a document ID.
    record Document(long browserWindowId, long tabId, String documentId) {
        boolean valid() {
            return browserWindowId > 0 && tabId > 0 && documentId != null && !documentId.isBlank();
        }
    }

    record Binding(UUID owner, UUID device, UUID session, WindowObservation window, String tab, Document document) {
        Binding(UUID owner, UUID device, UUID session, WindowObservation window, String tab) {
            this(owner, device, session, window, tab, null);
        }
        boolean valid() {
            return owner != null && device != null && session != null && window != null
                    && window.hwnd() != 0 && window.pid() > 0 && window.started() != null
                    && window.client() != null && tab != null && !tab.isBlank()
                    && (document == null || document.valid());
        }
    }

    // For a surface without tabs the trusted adapter must explicitly attest that fact.
    record Live(boolean permitted, boolean unlocked, boolean unobscured, List<Binding> shared) {
        boolean matches(Binding expected) {
            return permitted && unlocked && unobscured && shared != null && shared.size() == 1
                    && expected.equals(shared.getFirst());
        }
    }

    enum Source { API, DOM, UIA }
    record Control(Source source, String role, String label, Bounds box, boolean trustedContent,
                   boolean enabled, String elementId) {
        Control(Source source, String role, String label, Bounds box, boolean trustedContent, boolean enabled) {
            this(source, role, label, box, trustedContent, enabled, null);
        }
    }
    record Frame(Binding binding, BufferedImage pixels, List<Control> controls, VisionMapping mapping) {
        Frame(Binding binding, BufferedImage pixels, List<Control> controls) {
            this(binding, pixels, controls, null);
        }
    }
    record Finding(int cell, Bounds imageBox, String elementId) {}

    @FunctionalInterface
    interface LocalOcr {
        String read(BufferedImage pixels, Bounds region);
    }

    @FunctionalInterface
    interface LocalBounds {
        Bounds locate(BufferedImage pixels);
    }

    private static boolean matches(Binding expected, Supplier<Live> state) {
        Live current = state.get();
        return current != null && current.matches(expected);
    }

    private static boolean intersects(Bounds a, Bounds b) {
        return a.left() < (long)b.left() + b.width() && b.left() < (long)a.left() + a.width()
                && a.top() < (long)b.top() + b.height() && b.top() < (long)a.top() + a.height();
    }

    static Optional<Finding> locate(Binding requested, Supplier<Live> state, Supplier<Frame> localFrame,
                                    String label, LocalBounds locator, LocalOcr ocr) {
        if (requested == null || !requested.valid() || label == null || label.isBlank()
                || state == null || localFrame == null || locator == null || ocr == null) return Optional.empty();
        Live before = state.get();
        if (before == null || !before.matches(requested)) return Optional.empty();
        Frame frame = localFrame.get();
        if (frame == null || !requested.equals(frame.binding()) || frame.controls() == null
                || frame.controls().size() > 999 || frame.pixels() == null) return Optional.empty();
        var pixels = frame.pixels();
        var client = requested.window().client();
        int width = pixels.getWidth(), height = pixels.getHeight();
        if ((long) width * height > 8_000_000 || (frame.mapping() == null
                ? width != client.width() || height != client.height()
                : !frame.mapping().valid(client, width, height)))
            return Optional.empty();

        if (requested.window().display() != null && (frame.mapping() == null
                || !requested.window().display().equals(frame.mapping().display()))) return Optional.empty();
        Control match = null;
        var sources = java.util.EnumSet.noneOf(Source.class);
        for (var control : frame.controls()) {
            if (control == null || control.label() == null) return Optional.empty();
            if (control.source() == Source.DOM && requested.document() == null) return Optional.empty();
            if (!label.equals(control.label())) continue;
            if (control.source() == null || !sources.add(control.source()) || !"button".equals(control.role())
                    || !control.trustedContent() || !control.enabled()) return Optional.empty();
            // Sources may agree only on the same stable local identity, never by text alone.
            if (match != null && (match.elementId() == null || match.elementId().isBlank()
                    || !match.elementId().equals(control.elementId())
                    || !java.util.Objects.equals(match.box(), control.box()))) return Optional.empty();
            if (match == null || control.source().compareTo(match.source()) < 0) match = control;
        }
        if (match == null || match.box() == null) return Optional.empty();
        for (var other : frame.controls()) {
            if (label.equals(other.label())) continue;
            if (other.box() == null || intersects(match.box(), other.box())
                    || match.elementId() != null && match.elementId().equals(other.elementId())) return Optional.empty();
        }
        if (!matches(requested, state)) return Optional.empty();
        var box = locator.locate(pixels);
        Bounds active = frame.mapping() == null ? new Bounds(0, 0, width, height) : frame.mapping().active();
        if (!match.box().equals(box) || !VisionMapping.uncut(active, box)
                || !matches(requested, state) || !label.equals(ocr.read(pixels, box))) return Optional.empty();
        var after = state.get();
        if (after == null || !after.matches(requested)) return Optional.empty();
        int column = (box.left() + box.width()/2) * 3 / width;
        int row = (box.top() + box.height()/2) * 3 / height;
        return Optional.of(new Finding(1 + row * 3 + column, box, match.elementId()));
    }
}
