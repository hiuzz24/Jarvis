package dev.jarvis.shared.protocol;

import java.net.URI;
import java.util.Map;
import java.util.Set;

public final class BrowserDestination {
    public static final String MESSAGES = "https://www.facebook.com/messages/";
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

    public static String siteSearch(String site, String query) {
        if (site == null || query == null || query.isBlank() || query.length() > 100
                || query.chars().anyMatch(Character::isISOControl) || ToolCatalog.sensitive(query)) return null;
        String value = java.net.URLEncoder.encode(query, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return switch (site) {
            case "youtube" -> "https://www.youtube.com/results?search_query=" + value;
            case "github" -> "https://github.com/search?q=" + value;
            case "facebook" -> "https://www.facebook.com/search/top/?q=" + value;
            case "shopee" -> "https://shopee.vn/search?keyword=" + value;
            case "wikipedia" -> "https://vi.wikipedia.org/w/index.php?title=Special%3ASearch&search=" + value;
            case "maps" -> "https://www.google.com/maps/dir/?api=1&destination=" + value;
            case "translate" -> "https://translate.google.com/?sl=auto&tl=vi&op=translate&text=" + value;
            case "spotify" -> "https://open.spotify.com/search/" + value.replace(".", "%2E");
            case "youtube_music" -> "https://music.youtube.com/search?q=" + value;
            default -> null;
        };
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

    /** Narrow offline-gated extension route: no channels, other hosts or arbitrary URL effects. */
    public static boolean ownedYouTubeNavigation(String value) {
        return YOUTUBE.equals(value) || ToolCatalog.videoUrl(value)
                || searchResults(value) && "youtube".equals(searchSite(value));
    }

    /** Syntax of a normal browser launch only. The server must also bind it to the current Owner input. */
    public static boolean open(String value) {
        if (value == null || value.length() > 600
                || !(ToolCatalog.https(value) || ToolCatalog.webAddress(value, "http", 80))) return false;
        URI uri = URI.create(value);
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        String suffix = host.substring(host.lastIndexOf('.') + 1);
        // Numeric and hex IPv4 spellings are not public domain names.
        return suffix.matches("[a-z]{2,63}|xn--[a-z0-9-]{2,59}")
                && !uri.getRawAuthority().endsWith(":")
                && !host.endsWith(".home.arpa") && !host.endsWith(".localdomain");
    }

    /** Share only a domain comparison token, never a document URL, path or query. */
    public static String hostDigest(String host) {
        if (host == null || host.length() > 253 || !host.matches("[a-zA-Z0-9.-]+")
                || !open("https://" + host + "/")) return null;
        return LargePayloadProtocol.sha256Hex(host.toLowerCase(java.util.Locale.ROOT)
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    public static boolean navigation(String value) {
        if (value == null) return false;
        if (MESSAGES.equals(value) || HOMES.contains(value) || ToolCatalog.videoUrl(value) || channelUrl(value)) return true;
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
