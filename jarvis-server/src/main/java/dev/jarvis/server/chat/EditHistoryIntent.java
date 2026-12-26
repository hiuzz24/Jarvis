package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.KeyboardChord;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** A receipt for input cannot establish which edit is on top of the application's undo stack. */
final class EditHistoryIntent {
    static final String BLOCKED = "EDIT_HISTORY_UNCONFIRMED";
    private enum Direction { UNDO, REDO }
    private EditHistoryIntent() {}

    static boolean unrequested(String command, JsonNode args, JsonNode observation) {
        Direction requested = operation(args, observation);
        return requested != null && !explicit(command, requested);
    }

    private static Direction operation(JsonNode args, JsonNode observation) {
        String action = args.path("action").asText("");
        if ("hotkey".equals(action)) return chord(args.path("text").asText(""));
        if (!Set.of("click","double_click").contains(action) || observation == null
                || !args.path("binding_id").asText("").equals(observation.path("bindingId").asText())
                || !args.path("snapshot_id").asText("").equals(observation.path("snapshotId").asText())) return null;
        for (JsonNode ref : observation.path("refs")) {
            if (!ref.path("r").asText().equals(args.path("ref").asText())
                    || !Set.of("button","menu","menuitem","menu_item").contains(ref.path("k").asText())) continue;
            String label = fold(ref.path("n").asText());
            if (label.matches("^(undo|hoan tac)\\b.*")) return Direction.UNDO;
            if (label.matches("^(redo|lam lai|thuc hien lai)\\b.*")) return Direction.REDO;
        }
        return null;
    }

    private static Direction chord(String value) {
        int[] keys;
        try { keys = KeyboardChord.parse(value); }
        catch (IllegalArgumentException invalid) { return null; } // syntax is enforced independently
        boolean ctrl=false, alt=false, shift=false;
        for (int i=0;i<keys.length-1;i++) {
            switch (keys[i]) {
                case 0x11, 0xa2, 0xa3 -> ctrl=true;
                case 0x10, 0xa0, 0xa1 -> shift=true;
                case 0x12, 0xa4, 0xa5 -> alt=true;
                default -> { return null; }
            }
        }
        int key=keys[keys.length-1];
        if (ctrl && !alt && key=='Y' && !shift) return Direction.REDO;
        if ((ctrl && !alt && key=='Z') || (alt && !ctrl && key==8))
            return shift ? Direction.REDO : Direction.UNDO;
        return null;
    }

    private static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replace('đ','d').strip().replaceAll("\\s+", " ");
    }

    // Only an instruction in the current Owner command. A quoted key, a question, a negative,
    // a page label or an old request is not authorization to change document history.
    private static final Pattern PREFIX = Pattern.compile(
            "^(?:(?:hey nexa|nexa|hay|vui long|lam on|please|nhan|bam|press|phim|to hop phim)[, ]+)*");
    private static boolean explicit(String command, Direction operation) {
        if (command == null || command.contains("?")) return false;
        String text = PREFIX.matcher(fold(command)).replaceFirst("").replaceFirst("[.!]+$", "");
        if (operation == chord(text)) return true;
        String verb = operation == Direction.UNDO ? "(?:undo|hoan tac)" : "(?:redo|thuc hien lai thao tac vua hoan tac)";
        return text.matches(verb + "(?: (?:thao tac|buoc|hanh dong|lan go|chinh sua|last action|last edit))?"
                + "(?: (?:vua roi|truoc do|cuoi cung|gan nhat|vua go|vua thuc hien|vua nhap))?"
                + "(?: (?:giup toi|cho toi|nhe|please))?");
    }
}
