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

    /**
     * Share only a domain comparison token, never a document URL, path or query. A site moving between x.org and
     * www.x.org is the same site; under a shared suffix (www.github.io) www may belong to someone else.
     */
    public static String hostDigest(String host) {
        if (host == null || host.length() > 253 || !host.matches("[a-zA-Z0-9.-]+")
                || !open("https://" + host + "/")) return null;
        String site = host.toLowerCase(java.util.Locale.ROOT);
        if (site.startsWith("www.")) {
            String bare = site.substring(4), suffix = suffix(bare);
            // Only the registered domain can have a "www" alias. A nested www.docs.example.org is a distinct host.
            if (suffix != null && bare.substring(bare.indexOf('.') + 1).equals(suffix)) site = bare;
        }
        return LargePayloadProtocol.sha256Hex(site.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    // Use the installed JDK's Public Suffix List, including private suffixes. Unknown lists/TLDs fail closed.
    public static String suffix(String host) {
        String[] words = host.split("\\.");
        if (words.length < 2) return null;
        String tld = words[words.length-1];
        try {
            var rules=SUFFIX_RULES.computeIfAbsent(tld,BrowserDestination::rules);
            if (rules==null) return null;
            String best = null, tail = "";
            for (int i=words.length-1;i>=0;i--) {
                String domain = words[i] + (tail.isEmpty() ? "" : "." + tail);
                if (rules.contains("!" + domain)) return tail;
                if (rules.contains(domain) || rules.contains("*." + tail)) best=domain;
                tail=domain;
            }
            return best;
        } catch (SecurityException unsupported) { return null; }
    }

    // The JDK suffix list is immutable for the JVM lifetime. Avoid opening a ZIP for every ref on a page.
    private static final java.util.concurrent.ConcurrentMap<String,Set<String>> SUFFIX_RULES =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static Set<String> rules(String tld) {
        if (!tld.matches("[a-z0-9-]{2,63}")) return null;
        try (var list = new java.util.zip.ZipFile(java.nio.file.Path.of(System.getProperty("java.home"),"lib","security","public_suffix_list.dat").toFile())) {
            var entry=list.getEntry(tld);
            if (entry==null) return null;
            var rules=new java.util.HashSet<String>();
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    list.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String line; (line=reader.readLine())!=null; ) if (line.length()>1) rules.add(line.substring(1));
            }
            return Set.copyOf(rules);
        } catch (java.io.IOException | SecurityException unsupported) { return null; }
    }

    /**
     * A conservative display-only subset. Never authorize navigation from this evidence.
     * Validate without rebuilding the URI: case and all bytes of the original address matter.
     */
    public static boolean publicCitation(String value, String observedHostHash) {
        if (observedHostHash == null || !open(value) || !value.startsWith("https://")
                || value.indexOf('%') >= 0 || !value.matches("[!-~]+")) return false;
        URI uri = URI.create(value);
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        if (uri.getPort() != -1 || uri.getRawFragment() != null || host.contains("xn--")
                || !observedHostHash.equals(hostDigest(host))) return false;
        String suffix = suffix(host);
        if (suffix == null || suffix.equals(host)) return false;
        String path = uri.getRawPath();
        if (!path.matches("(?:/[a-zA-Z0-9._~-]{1,96})*/?") || !path.equals(uri.normalize().getRawPath())
                || path.matches(".*[A-Za-z0-9]{25,}.*")) return false;
        // No free-form searches, redirects, signatures, authentication or tracking parameters.
        String query = uri.getRawQuery();
        if (query != null && !query.matches("(?:id|v|page)=[A-Za-z0-9_-]{1,16}")) return false;
        return !value.matches("(?i).*(?:^|[./_?=&-])(?:access|account|admin|auth|authorize|callback|checkout|code|confirm|credentials|dashboard|download|edit|email|invite|key|login|logout|mail|me|messages|oauth|otp|password|pay|payment|private|profile|redirect|reset|secret|session|settings|share|signin|signout|sso|token|verify|wallet)(?:[./_?=&-]|$).*");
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
