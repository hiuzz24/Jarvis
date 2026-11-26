package dev.jarvis.server.chat;

import java.util.Map;
import java.util.regex.Pattern;

/** Full-utterance grammar for audio controls. Slot values never come from fuzzy matches. */
final class AudioIntent {
    private static final String SUBJECT = "(?:am luong|volume|tieng loa|loa)(?: (?:may tinh|may)(?: cua (?:toi|minh))?)?";
    private static final String VALUE = "([0-9]{1,3}|[a-z]+(?: [a-z]+){0,2}?)";
    private static final Pattern ABSOLUTE = Pattern.compile(
            "^(?:(?:set|dat|chinh|dieu chinh|cho|de) " + SUBJECT
            + "(?: (?:thanh|to|ve|o muc|o|muc|xuong(?: muc| con)?|len(?: muc)?))?|(?:tang|giam) "
            + SUBJECT + " (?:xuong|len|ve)(?: (?:con|muc))?) " + VALUE + "(?: *%| phan tram)?$");
    private static final Pattern RELATIVE = Pattern.compile(
            "^(tang|giam) " + SUBJECT + " (?:them |bot )?" + VALUE + " diem phan tram$");
    private static final Pattern DIRECTIVE = Pattern.compile(
            "^(?:set|dat|chinh|dieu chinh|cho|de|tang|giam) " + SUBJECT + "\\b"
            + "|^(?:set|adjust|raise|lower|increase|decrease|change) (?:the )?volume\\b");
    private static final Pattern READ = Pattern.compile(
            "^(?:kiem tra |xem |biet )?" + SUBJECT + "(?: hien tai)?(?: (?:la )?bao nhieu)?$");

    private AudioIntent() {}

    static AiProvider.Proposal match(String plain) {
        var absolute = ABSOLUTE.matcher(plain);
        if (absolute.matches()) {
            int percent = CommandLanguage.number(absolute.group(1));
            return percent >= 0 && percent <= 100
                    ? AdvancedIntents.proposal("set_system_volume", Map.of("percent", percent)) : null;
        }
        var relative = RELATIVE.matcher(plain);
        if (relative.matches()) {
            int points = CommandLanguage.number(relative.group(2));
            return points > 0 && points <= 100
                    ? AdvancedIntents.proposal("adjust_system_volume",
                            Map.of("delta", relative.group(1).equals("tang") ? points : -points)) : null;
        }
        String mute = switch (plain) {
            case "tat tieng", "mute" -> "mute";
            case "bat tieng", "bat lai tieng", "unmute" -> "unmute";
            case "dao tat tieng" -> "toggle";
            default -> null;
        };
        if (mute != null) return AdvancedIntents.proposal("set_system_mute", Map.of("mode", mute));
        return READ.matcher(plain).matches() ? AdvancedIntents.proposal("get_system_volume", Map.of()) : null;
    }

    static boolean unresolved(String plain) {
        return DIRECTIVE.matcher(plain).find();
    }
}
