package dev.jarvis.shared.protocol;

import java.text.Normalizer;
import java.util.Locale;

/** Splits an undelimited query only against an observed and independently verified channel title. */
public final class YouTubeChannelQuery {
    private YouTubeChannelQuery() {}

    public static String topic(String requested, String observedTitle) {
        String request = normalize(requested);
        String title = normalize(observedTitle);
        if (request.equals(title)) return "";
        if (title.isEmpty() || !request.startsWith(title + " ")) return null;
        return request.substring(title.length() + 1);
    }

    public static String searchTopic(String topic) {
        return topic.replaceAll("(?iu)\\bgarry\\s*mod\\b", "Garry's Mod");
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC).strip().toLowerCase(Locale.ROOT);
    }
}
