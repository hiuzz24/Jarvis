package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.regex.Pattern;

/**
 * Describes the structure of a tool receipt without its text: keys, JSON types, string lengths, array sizes and
 * short machine codes such as {@code STALE_TARGET}. Used by the Agent and Server to log which receipt broke the
 * {@link ToolCatalog#validOutput} contract without writing window titles, typed text or page content to logs.
 */
public final class ReceiptShape {
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9_]{1,48}$");
    /** Only these keys hold protocol codes; every other string is reported by length alone. */
    private static final java.util.Set<String> CODE_KEYS = java.util.Set.of("status", "reason", "action", "effectClass",
            "effectOccurred", "verification", "coordinateSpace", "surfaceRole", "consequence", "k", "state");

    private ReceiptShape() {}

    /** Structure of a receipt with no text content: key:type(length) and short machine codes only. */
    public static String of(JsonNode node) {
        if (node == null || node.isNull()) return "null";
        var out = new StringBuilder();
        describe(null, node, out, 0);
        return out.length() > 1500 ? out.substring(0, 1500) + "..." : out.toString();
    }

    private static void describe(String key, JsonNode node, StringBuilder out, int depth) {
        if (node.isObject()) {
            if (depth > 2) { out.append("{..}"); return; }
            out.append('{');
            var fields = node.fields();
            boolean first = true;
            while (fields.hasNext()) {
                var field = fields.next();
                if (!first) out.append(',');
                first = false;
                out.append(field.getKey()).append(':');
                describe(field.getKey(), field.getValue(), out, depth + 1);
            }
            out.append('}');
        } else if (node.isArray()) {
            out.append("array[").append(node.size()).append(']');
            if (node.size() > 0 && depth <= 2) {
                int longest = 0;
                for (var item : node) {
                    longest = Math.max(longest, item.isTextual() ? item.asText().length() : 0);
                    for (var value : item) if (value.isTextual()) longest = Math.max(longest, value.asText().length());
                }
                out.append("maxText=").append(longest).append(" first=");
                describe(null, node.get(0), out, depth + 1);
            }
        } else if (node.isTextual()) {
            String text = node.asText();
            out.append("str(").append(text.length()).append(')');
            if (key != null && CODE_KEYS.contains(key) && CODE.matcher(text).matches()) out.append('=').append(text);
            if (ToolCatalog.sensitive(text)) out.append("!sensitive");
            if (text.chars().anyMatch(Character::isISOControl)) out.append("!control");
        } else {
            out.append(node.getNodeType().name().toLowerCase(java.util.Locale.ROOT));
        }
    }
}
