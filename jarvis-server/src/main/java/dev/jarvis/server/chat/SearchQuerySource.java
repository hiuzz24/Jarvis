package dev.jarvis.server.chat;

import java.util.regex.Pattern;

/** Preserves source text only inside a search-results goal already selected by the planner. */
final class SearchQuerySource {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String SEARCH = "(?<![\\p{L}\\p{M}\\p{N}])(?:tìm(?:\\h+kiếm)?|search(?:\\h+for)?)\\h+";
    private static final Pattern QUOTED = Pattern.compile(SEARCH
            + "(?:trực\\h+tiếp\\h+)?(?:(?:từ\\h+khóa|keyword)\\h+)?"
            + "(?:\"([^\"]+)\"|“([^”]+)”)", FLAGS);
    private static final String TAIL = "(?:\\h+(?:(?:trên|ở|tại|on|in)\\h+(?:youtube|google)|(?:ở|trên|bằng|in|with|on)\\h+(?:brave|edge|chrome|firefox)))*"
            + "(?:(?:,\\h*|\\h+(?:và|rồi|sau\\h+đó|để|and|then)\\h+)(?:(?:tự\\h+động|ngay)\\h+)?(?:mở|phát|bật|chọn|xem|open|play|select)(?![\\p{L}\\p{M}\\p{N}]).*)?\\h*[.!?]?\\h*\\z";
    private static final Pattern YOUTUBE_PREFIX = Pattern.compile(SEARCH
            + "((?:trực\\h+tiếp|livestream)\\h+)(.+?)(?:\\h+(?:trên|on)\\h+youtube)?" + TAIL, FLAGS);
    private static final Pattern GOOGLE_PREFIX = Pattern.compile(SEARCH
            + "(trực\\h+tiếp\\h+)(.+?)(?:\\h+(?:trên|on)\\h+google)?" + TAIL, FLAGS);

    private SearchQuerySource() {}

    static String preserve(String input, String site, String target) {
        if (input == null || target.isBlank()) return target;
        var unquoted = switch (site) {
            case "youtube" -> YOUTUBE_PREFIX;
            case "google" -> GOOGLE_PREFIX;
            default -> null;
        };
        if (unquoted == null) return target;

        var quoted = QUOTED.matcher(input);
        if (quoted.find()) {
            String value = quoted.group(1) == null ? quoted.group(2) : quoted.group(1);
            if (!quoted.find() && !value.isBlank() && value.chars().noneMatch(Character::isISOControl)) return value;
            return target;
        }

        var bare = unquoted.matcher(input);
        // The planner must have selected the entire suffix as its target before a prefix can be restored.
        return bare.find() && bare.group(2).equalsIgnoreCase(target) ? bare.group(1) + bare.group(2) : target;
    }
}
