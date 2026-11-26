package dev.jarvis.server.chat;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class CommandLanguage {
    private static final Pattern PREFIX = Pattern.compile("(?iu)^(?:alo|ê|này|jarvis|nexa|please|hãy|hay|làm ơn|lam on|giúp tôi|giup toi|giúp mình|cho tôi|cho mình)(?:[,!]+ *| +|$)");
    private static final Pattern SUFFIX = Pattern.compile("(?iu) +(?:please|for me|cho tôi(?: với)?|cho mình(?: với)?|giúp tôi(?: với)?|giúp mình(?: với)?|được không|duoc khong|nhé|nhe|với|voi|đi)$");
    private static final Pattern NEGATION = Pattern.compile("^(?:(?:toi|minh) )?(?:dung (?!luong\\b)|khong can |khong muon |khong duoc |chua can |do not |don't )");
    private static final Pattern QUESTION = Pattern.compile("^(?:(?:toi|minh) muon biet cach|tai sao|huong dan|giai thich|chi (?:toi|minh) cach|cach|lam sao|neu|why|how|what if)\\b");
    private static final List<String> DIGITS = List.of("khong", "mot", "hai", "ba", "bon", "nam", "sau", "bay", "tam", "chin");

    private CommandLanguage() {}

    static String command(String input) {
        String text = Normalizer.normalize(input, Normalizer.Form.NFC).strip()
                .replaceAll("[\\p{Zs}\\t]+", " ").replaceFirst("[.!?]+$", "").strip();
        while (true) {
            String next = PREFIX.matcher(text).replaceFirst("").strip();
            if (next.equals(text)) break;
            text = next;
        }
        while (true) {
            String next = SUFFIX.matcher(text).replaceFirst("").strip();
            if (next.equals(text)) return text;
            text = next;
        }
    }

    static String plain(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    static boolean nonExecutable(String input) {
        return declinesAction(input) || QUESTION.matcher(plain(command(input))).find();
    }

    static boolean declinesAction(String input) {
        String text = plain(command(input));
        if (text.equals("dung video dang phat") || text.equals("dung video")) return false;
        return NEGATION.matcher(text).find()
                || text.matches(".*(?:,| roi| va) *(?:dung |khong (?:can|duoc|muon) ).*")
                || input.chars().anyMatch(ch -> Character.isISOControl(ch) && ch != '\t');
    }

    static int number(String text) {
        if (text.matches("[0-9]{1,3}")) return Integer.parseInt(text);
        if (text.equals("mot tram")) return 100;
        int unit = digit(text);
        if (unit >= 0) return unit;
        var words = text.split(" ");
        if (words[0].equals("muoi") && words.length <= 2) {
            int tail = words.length == 1 ? 0 : digit(words[1]);
            return tail < 0 ? -1 : 10 + tail;
        }
        if (words.length < 2 || words.length > 3 || !words[1].equals("muoi")) return -1;
        int tens = digit(words[0]);
        int tail = words.length == 2 ? 0 : digit(words[2]);
        return tens < 2 || tail < 0 ? -1 : tens * 10 + tail;
    }

    private static int digit(String word) {
        return switch (word) {
            case "tu" -> 4;
            case "lam" -> 5;
            default -> DIGITS.indexOf(word);
        };
    }
}
