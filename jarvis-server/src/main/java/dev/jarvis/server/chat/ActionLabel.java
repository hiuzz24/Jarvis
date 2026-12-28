package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Server-only display label filter for the compact Orb. Never dispatched to the Agent or permits. */
final class ActionLabel {
    static final String FIELD = "action_label";
    static final int MAX_CHARS = 32;
    static final Set<String> TOOLS = Set.of(
            ToolCatalog.WINDOW_INPUT_ACTION, "surface_pointer", "open_application", "browser_open_in");
    private static final Pattern FOUR_PLUS_DIGITS = Pattern.compile("\\d{4,}");
    private static final Pattern MIXED_ALNUM_TOKEN = Pattern.compile("(?=.*[a-z])(?=.*\\d).{4,}");
    private static final Pattern CODE_OR_REF_TOKEN = Pattern.compile(
            "(?i)^(?:0x[0-9a-f]+|u\\d+|e\\d+|p\\d+|win|uia|inp|pl|http|https|www|localhost)$");
    private static final Set<String> TYPING_ACTIONS = Set.of("type", "type_and_submit");

    private ActionLabel() {}

    static boolean accepts(String tool) {
        return tool != null && TOOLS.contains(tool);
    }

    /** Strips display-only metadata before fingerprinting, permit binding, safety checks and Agent dispatch. */
    static JsonNode deviceArgs(String tool, JsonNode args) {
        if (!accepts(tool) || args == null || !args.isObject() || !args.has(FIELD)) return args;
        return ((ObjectNode) args.deepCopy()).without(FIELD);
    }

    static String filter(String raw, String ownerInput, String toolCode, JsonNode toolArgs) {
        if (!accepts(toolCode) || raw == null || ownerInput == null || ownerInput.isBlank()) return null;
        if (hasDisallowedControl(raw)) return null;
        String cleaned = raw.strip().replaceAll(" +", " ");
        int len = cleaned.codePointCount(0, cleaned.length());
        if (len < 3 || len > MAX_CHARS) return null;
        String[] words = cleaned.split(" ");
        if (words.length < 2 || words.length > 4) return null;
        if (!onlyAllowedChars(cleaned)) return null;
        if (ChatText.containsCredential(cleaned) || ToolCatalog.sensitive(cleaned)) return null;
        if (FOUR_PLUS_DIGITS.matcher(cleaned).find()) return null;

        String normLabel = normalizePlain(cleaned);
        for (String token : normLabel.split("[ -]+")) {
            if (token.isEmpty()) continue;
            if (CODE_OR_REF_TOKEN.matcher(token).matches()) return null;
            if (MIXED_ALNUM_TOKEN.matcher(token).matches()) return null;
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.contains("http") || lower.contains("www") || lower.contains("localhost")) return null;

        if (toolArgs != null && ToolCatalog.WINDOW_INPUT_ACTION.equals(toolCode)
                && TYPING_ACTIONS.contains(toolArgs.path("action").asText(""))) {
            String typed = toolArgs.path("text").asText("").strip();
            if (!typed.isEmpty()) {
                String normTyped = normalizePlain(typed);
                if (normTyped.length() >= 2 && normLabel.contains(normTyped)) return null;
                for (String token : normTyped.split("[^a-z0-9]+")) {
                    if (token.length() >= 3 && normLabel.contains(token)) return null;
                }
            }
        }

        boolean ownerVi = ChatText.vietnamese(ownerInput);
        boolean labelVi = ChatText.vietnamese(cleaned);
        if (ownerVi != labelVi) return null;
        return cleaned;
    }

    private static boolean hasDisallowedControl(String raw) {
        return raw.codePoints().anyMatch(cp ->
                cp == '\r' || cp == '\n' || cp == '\u0085' || cp == '\u2028' || cp == '\u2029'
                        || Character.isISOControl(cp));
    }

    private static boolean onlyAllowedChars(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == ' ' || cp == '-' || cp == '…' || (cp >= '0' && cp <= '9')) continue;
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) continue;
            if (Character.getType(cp) == Character.NON_SPACING_MARK) continue;
            return false;
        }
        return true;
    }

    private static String normalizePlain(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd');
    }
}
