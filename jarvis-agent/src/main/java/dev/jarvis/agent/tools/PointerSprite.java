package dev.jarvis.agent.tools;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/** Paints only the local marker. Coordinates outside this class are physical pixels. */
final class PointerSprite {
    private PointerSprite() {}

    static final long MOVE_NS = 170_000_000L;
    static final long PULSE_NS = 185_000_000L;
    static final long LIFETIME_NS = 4_000_000_000L;
    private static final long FADE_NS = 260_000_000L;
    private static final Color INK = new Color(10, 11, 15);
    private static final Color RIM = new Color(250, 250, 252);
    private static final int MARGIN = 6;
    private static final int EXTENT = 28;
    private static final Path2D.Double SHAPE = shape();

    // Draw about the hotspot, in reference pixels at 125% scaling. The inside bend
    // is concave, with smooth joins into both tails and a rounded leading corner.
    private static Path2D.Double shape() {
        var p = new Path2D.Double();
        p.moveTo(0.44, 3.80);
        p.curveTo(-0.16, 0.84, 1.57, -1.03, 4.79, -0.13);
        p.lineTo(16.55, 3.50);
        p.curveTo(19.15, 4.32, 19.49, 7.98, 16.97, 9.10);
        p.lineTo(13.56, 10.82);
        p.curveTo(12.28, 11.46, 11.85, 11.94, 11.38, 13.33);
        p.lineTo(10.07, 17.57);
        p.curveTo(9.18, 20.44, 5.38, 20.45, 4.54, 17.52);
        p.closePath();
        return p;
    }

    record Display(int left, int top, int right, int bottom, int dpi) {
        boolean contains(int x, int y) {
            return left <= x && x < right && top <= y && y < bottom;
        }
    }
    record Layout(int left, int top, int width, int height, int hotX, int hotY,
                  int side, int direction, double scale) {}
    record Artwork(double scale, int hotX, int hotY, int side, int direction, int press) {}

    static Layout place(int x, int y, Display display) {
        if (!display.contains(x, y)) throw new IllegalArgumentException("Outside display");
        double scale = Math.clamp(display.dpi() / 120.0, 0.8, 2.4);
        int margin = (int)Math.ceil(MARGIN * scale);
        int reach = (int)Math.ceil(EXTENT * scale);
        int size = margin + reach;
        int side = x + reach > display.right ? -1 : 1;
        int direction = y + reach > display.bottom ? -1 : 1;
        int left = Math.max(display.left, Math.min(display.right - size, x - (side == 1 ? margin : reach - 1)));
        int top = Math.max(display.top, Math.min(display.bottom - size, y - (direction == 1 ? margin : reach - 1)));
        return new Layout(left, top, size, size, x - left, y - top, side, direction, scale);
    }

    static int interpolate(int start, int end, long elapsed) {
        if (elapsed >= MOVE_NS) return end;
        double t = Math.max(0, elapsed) / (double)MOVE_NS;
        return (int)Math.round(start + ((double)end - start) * t * (2 - t));
    }

    static int opacity(long age) {
        long remaining = LIFETIME_NS - Math.max(0, age);
        return (int)(Math.clamp(remaining, 0L, FADE_NS) * 255 / FADE_NS);
    }

    static Artwork artwork(Layout placement, boolean held, long clickAge) {
        // A down/up within a single paint still gives a short press at the target.
        int press = held ? 8 : clickAge < 0 || clickAge >= PULSE_NS ? 0
                : (int)Math.ceil(8 * Math.pow(1 - clickAge / (double)PULSE_NS, 2));
        return new Artwork(placement.scale, placement.hotX, placement.hotY, placement.side,
                placement.direction, press);
    }

    static BufferedImage render(Layout placement, Artwork art) {
        var image = new BufferedImage(placement.width, placement.height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.translate(art.hotX + 0.5, art.hotY + 0.5);
            double scale = art.scale * (1 - art.press * 0.0125);
            g.scale(art.side * scale, art.direction * scale);
            // Several translucent outlines give a soft, downward shadow without a desktop blur.
            g.translate(0, art.direction * 1.65);
            outline(g, 10f, new Color(0, 0, 0, 8));
            outline(g, 7.5f, new Color(0, 0, 0, 17));
            outline(g, 5.2f, new Color(0, 0, 0, 34));
            outline(g, 3.4f, new Color(0, 0, 0, 38));
            g.translate(0, -art.direction * 1.65);
            outline(g, 3.10f, RIM);
            g.setColor(INK);
            g.fill(SHAPE);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static void outline(Graphics2D g, float width, Color color) {
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(color);
        g.draw(SHAPE);
    }
}
