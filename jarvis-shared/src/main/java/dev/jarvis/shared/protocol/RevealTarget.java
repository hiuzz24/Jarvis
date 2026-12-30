package dev.jarvis.shared.protocol;

import java.text.Normalizer;
import java.util.Locale;

/** Describes a hidden control, never a requested transport or arbitrary input. */
public record RevealTarget(boolean slider, String label) {
    public static RevealTarget parse(String text) {
        if (text == null || text.length() > 160 || text.codePoints().anyMatch(Character::isISOControl)) return null;
        // A hover from an older caller requests the generic hidden range control.
        if (text.isEmpty() || text.equals("slider")) return new RevealTarget(true, "");
        if (!text.startsWith("slider:") && !text.startsWith("button:")) return null;
        String label = normalized(text.substring(7));
        return label.isBlank() ? null : new RevealTarget(text.startsWith("slider:"), label);
    }

    public boolean matches(String name) {
        return label.isEmpty() || name != null && label.equals(normalized(name));
    }

    private static String normalized(String text) {
        return Normalizer.normalize(text.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    @Override public String toString() { return slider ? "slider" : "button"; }
}
