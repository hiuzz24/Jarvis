package dev.jarvis.server.chat;

import java.util.Map;
import java.util.regex.Pattern;

/** Read-only question families. All optional phrases stay inside a complete utterance match. */
final class SystemQuestion {
    private static final String OWNER = "(?: (?:cua )?(?:toi|minh|ban))?";
    private static final String DEVICE = "(?:may(?: tinh| nay)?|laptop|thiet bi)" + OWNER;
    private static final String LEVEL = "(?:bao nhieu|may)(?: (?:%|phan tram))?";
    private static final String STATE = "(?:(?:hien tai )?(?:dang )?(?:co |con |la )?)";
    private static final String BATTERY = "(?:pin|battery)(?: (?:cua )?" + DEVICE + ")?" + OWNER;
    private static final String READ = "(?:(?:xem|kiem tra|doc|biet) (?:thong tin |tinh trang |phan tram |muc )?)?";
    private static final Pattern BATTERY_LEVEL = Pattern.compile("^(?:" + READ + BATTERY + "(?: " + STATE + LEVEL + ")?"
            + "|" + DEVICE + " " + STATE + LEVEL + " (?:pin|battery)"
            + "|tinh trang " + BATTERY + " (?:hien tai|nhu the nao))$");
    private static final Pattern MEMORY = Pattern.compile(
            "^(?:(?:(?:xem|kiem tra|doc|biet) )?(?:luong )?(?:ram|bo nho(?: may tinh)?)"
            + "(?: hien tai)?(?: dang)? (?:su dung|dung)(?: " + LEVEL + ")?"
            + "|" + DEVICE + "(?: hien tai)? (?:dang )?(?:su dung|dung) (?:bao nhieu|may) (?:gb |gib )?ram"
            + "|(?:con bao nhieu ram|ram con bao nhieu)(?: (?:trong|kha dung))?"
            + "|" + DEVICE + " con bao nhieu ram(?: (?:trong|kha dung))?)$");

    private SystemQuestion() {}

    static AiProvider.Proposal match(String text) {
        if (BATTERY_LEVEL.matcher(text).matches()) return AdvancedIntents.proposal("get_battery_information", Map.of());
        if (MEMORY.matcher(text).matches()) return AdvancedIntents.proposal("get_system_metrics", Map.of());
        return null;
    }
}
