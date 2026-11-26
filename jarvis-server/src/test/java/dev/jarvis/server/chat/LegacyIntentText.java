package dev.jarvis.server.chat;
import java.util.*;
import java.text.Normalizer;
final class LegacyIntentText {
    private static final Set<String> NOTEPAD_COMMANDS = Set.of(
            "open notepad", "please open notepad", "open notepad please", "jarvis, open notepad", "nexa, open notepad",
            "mở notepad", "mở notepad giúp tôi", "mở notepad cho tôi", "hãy mở notepad",
            "jarvis, mở notepad", "nexa, mở notepad", "jarvis, mở notepad giúp tôi");

    static boolean opensNotepad(String input) {
        String normalized = Normalizer.normalize(input.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replaceAll("[ \t]+", " ").replaceFirst("[.!]$", "");
        return NOTEPAD_COMMANDS.contains(normalized);
    }

}