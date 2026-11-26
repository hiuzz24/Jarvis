package dev.jarvis.shared.protocol;

import java.net.URI;
import java.util.Map;
import java.util.Set;

public final class BrowserDestination {
    public static final String YOUTUBE = "https://www.youtube.com/";
    private static final Map<String, String> SITES = Map.of(
            "youtube", YOUTUBE, "google", "https://www.google.com/", "github", "https://github.com/", "facebook", "https://www.facebook.com/");
    private static final Set<String> HOMES = Set.copyOf(SITES.values());
    private static final URI YOUTUBE_SEARCH = URI.create("https://www.youtube.com/results");
    private static final URI GOOGLE_SEARCH = URI.create("https://www.google.com/search");

    private BrowserDestination() {}

    public static String site(String name) { return SITES.get(name); }

    public static boolean channelUrl(String value) {
        return value != null && value.matches("https://www\\.youtube\\.com/channel/UC[A-Za-z0-9_-]{22}");
    }

    public static String search(String site, String query) {
        if (query == null || query.isBlank() || query.chars().anyMatch(Character::isISOControl)) return null;
        String prefix = switch (site) {
            case "youtube" -> YOUTUBE_SEARCH + "?search_query=";
            case "google" -> GOOGLE_SEARCH + "?q=";
            default -> null;
        };
        if (prefix == null) return null;
        String url = prefix + java.net.URLEncoder.encode(query, java.nio.charset.StandardCharsets.UTF_8);
        return navigation(url) ? url : null;
    }

    public static String searchSite(String url) {
        if (!searchResults(url)) return null;
        return url.startsWith(YOUTUBE_SEARCH + "?search_query=") ? "youtube" : "google";
    }

    public static boolean isHome(String url) {
        return url != null && HOMES.contains(url);
    }

    public static boolean searchResults(String value) {
        return navigation(value) && (value.startsWith(YOUTUBE_SEARCH + "?search_query=")
                || value.startsWith(GOOGLE_SEARCH + "?q="));
    }

    public static boolean navigation(String value) {
        if (value == null) return false;
        if (HOMES.contains(value) || ToolCatalog.videoUrl(value) || channelUrl(value)) return true;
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
