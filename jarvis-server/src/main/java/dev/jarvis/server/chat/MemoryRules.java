package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.ToolCatalog;

import java.util.Set;

/** What may be stored as a personal memory: one short, harmless line of the Owner's own words. */
final class MemoryRules {
    static final int MAX_LENGTH = 200;
    static final Set<String> KINDS = Set.of("PROJECT", "HABIT", "ADDRESS", "NOTE", "ALIAS", "PREFERENCE", "APP");

    private MemoryRules() {}

    record Clean(String kind, String content) {}

    /** @throws IllegalArgumentException with a Vietnamese reason that is safe to show to the Owner */
    static Clean clean(String kind, String content) {
        String k = kind == null ? "NOTE" : kind.strip().toUpperCase(java.util.Locale.ROOT);
        if (!KINDS.contains(k)) throw new IllegalArgumentException("Loại ghi nhớ không hợp lệ.");
        if (content == null) throw new IllegalArgumentException("Nội dung ghi nhớ đang trống.");
        if (content.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')) {
            throw new IllegalArgumentException("Nội dung có ký tự không hợp lệ.");
        }
        String text = content.replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) throw new IllegalArgumentException("Nội dung ghi nhớ đang trống.");
        if (text.length() > MAX_LENGTH) throw new IllegalArgumentException("Nội dung quá dài (tối đa " + MAX_LENGTH + " ký tự).");
        if (ChatText.containsCredential(text) || ToolCatalog.sensitive(text)) {
            throw new IllegalArgumentException("Không lưu mật khẩu, khóa API hay token vào bộ nhớ.");
        }
        return new Clean(k, text);
    }
}
