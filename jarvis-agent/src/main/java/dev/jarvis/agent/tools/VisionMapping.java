package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.util.Optional;

/**
 * Immutable capture metadata. All rectangles are half-open. The monitor and content
 * use physical desktop pixels. The crop uses logical units relative to the content.
 * The active rectangle excludes padding in the resized image. No DPI guessing.
 */
record VisionMapping(Display display, Bounds content, int logicalWidth, int logicalHeight,
                     double zoom, Bounds crop, int imageWidth, int imageHeight, Bounds active) {
    record Display(String id, Bounds screen, int dpi) {}
    record Pixel(int x, int y) {}
    record Preview(Bounds physicalBox, Pixel center) {}

    boolean valid(Bounds client, int width, int height) {
        if (display == null || display.id() == null || display.id().isBlank()
                || display.dpi() < 48 || display.dpi() > 960 || !Double.isFinite(zoom) || zoom <= 0
                || imageWidth != width || imageHeight != height || (long) width * height > 8_000_000
                || !contains(display.screen(), client) || !contains(client, content)
                || !contains(new Bounds(0, 0, logicalWidth, logicalHeight), crop)
                || !contains(new Bounds(0, 0, width, height), active)) return false;
        double scale = display.dpi() / 96.0 * zoom;
        // The adapter must supply a single display and uniform logical-to-physical scale.
        return Math.abs(logicalWidth * scale - content.width()) <= 0.5
                && Math.abs(logicalHeight * scale - content.height()) <= 0.5
                && Math.abs((long) active.width() * crop.height() - (long) active.height() * crop.width())
                        <= Math.max(crop.width(), crop.height());
    }

    Optional<Preview> project(Bounds client, Bounds imageBox) {
        if (!valid(client, imageWidth, imageHeight) || !uncut(active, imageBox)) return Optional.empty();
        // Use measured extents for the final conversion to avoid accumulating rounded DPI errors.
        double sx = (double) content.width() / logicalWidth;
        double sy = (double) content.height() / logicalHeight;
        double dx = (double) crop.width() / active.width();
        double dy = (double) crop.height() / active.height();
        double x = content.left() + (crop.left() + (imageBox.left() - active.left()) * dx) * sx;
        double y = content.top() + (crop.top() + (imageBox.top() - active.top()) * dy) * sy;
        double right = x + imageBox.width() * dx * sx;
        double bottom = y + imageBox.height() * dy * sy;
        int left = (int) Math.ceil(x), top = (int) Math.ceil(y);
        var physical = new Bounds(left, top, (int) Math.floor(right) - left, (int) Math.floor(bottom) - top);
        if (!contains(content, physical) || physical.width() < 5 || physical.height() < 5)
            return Optional.empty();
        var point = new Pixel(left + physical.width()/2, top + physical.height()/2);
        return Optional.of(new Preview(physical, point));
    }

    // At a crop boundary the visible box may be only part of a larger control.
    // Require at least one pixel of surrounding content, excluding any letterbox.
    static boolean uncut(Bounds active, Bounds target) {
        return contains(active, target) && target.left() > active.left() && target.top() > active.top()
                && target.left() + target.width() < active.left() + active.width()
                && target.top() + target.height() < active.top() + active.height();
    }

    static boolean contains(Bounds outer, Bounds inner) {
        return validRect(outer) && validRect(inner) && inner.left() >= outer.left() && inner.top() >= outer.top()
                && inner.left() + inner.width() <= outer.left() + outer.width()
                && inner.top() + inner.height() <= outer.top() + outer.height();
    }

    private static boolean validRect(Bounds rect) {
        return rect != null && rect.width() > 0 && rect.height() > 0
                && (long) rect.left() + rect.width() <= Integer.MAX_VALUE
                && (long) rect.top() + rect.height() <= Integer.MAX_VALUE;
    }
}
