package dev.jarvis.shared.protocol;

import java.net.URI;
import java.util.Map;
import java.util.Set;

public final class BrowserDestination {
    public static final String YOUTUBE = "https://www.youtube.com/";
    private static final Map<String, String> SITES = Map.of(
            "youtube", YOUTUBE, "github", "https://github.com/", "facebook", "https://www.facebook.com/");
    private static final Set<String> HOMES = Set.copyOf(SITES.values());
    private static final URI YOUTUBE_SEARCH = URI.create("https://www.youtube.com/results");
    private static final URI GOOGLE_SEARCH = URI.create("https://www.google.com/search");

    private BrowserDestination() {}

    public static String site(String name) { return SITES.get(name); }

    public static boolean navigation(String value) {
        if (value == null) return false;
        if (HOMES.contains(value)) return true;
        if (value.length() > 600) return false;
        try {
            URI uri = URI.create(value);
            String query = uri.getRawQuery();
            if (query == null || uri.getRawFragment() != null) return false;
            URI target = URI.create(value.substring(0, value.indexOf('?')));
            String parameter = YOUTUBE_SEARCH.equals(target) ? "search_query=" :
                    GOOGLE_SEARCH.equals(target) ? "q=" : null;
            return parameter != null && query.startsWith(parameter)
                    && query.substring(parameter.length()).matches("(?:[A-Za-z0-9._~+*-]|%[0-9A-Fa-f]{2})+");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
