package dev.jarvis.shared.protocol;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** A single UIA hyperlink click. Never an address source for a launch or for keyboard input. */
public final class BrowserLinkPolicy {
    private BrowserLinkPolicy() {}
    public enum Decision { KEEP_HOST, FOLLOW, ASK_OWNER, REFUSE }
    public static final Set<String> SCOPES = Set.of("HOST_ONLY", "PUBLIC_READING", "SENSITIVE", "UNKNOWN");
    private static final Pattern RESTRICTED = Pattern.compile(
            "(?:^|[./_-])(?:bank|banks|banking|onlinebanking|wallet|exchange|trading|broker|gov|gouv|gob|government|mil)(?:[./_-]|$)");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?:^|[./_?&#=-])(?:log[.-]?in|logon|sign[.-]?in|sign[.-]?up|authenticate|account[s]?|myaccount|"
            + "auth|sso|oauth2?|profile|register|password|session|callback|token|checkout|payment[s]?|pay|"
            + "billing|purchase|subscribe|cart|order|transfer|dang-nhap|tai-khoan|thanh-toan)(?:[./_?&#=-]|$)");
    // Positive evidence from the actual target URL is required in addition to the public reading intent.
    private static final Pattern READING = Pattern.compile(
            "(?:^|[./_-])(?:docs?|documentation|articles?|blog|news|help|wiki|manual|guide[s]?|learn|reference|"
            + "tutorials?|research|publications?|resources?|stories|press|education|support|releases?|whatsnew|changelog|library|"
            + "videos?|media|knowledge|courses?|books?|events?|reports?|papers?|science|journals?)(?:[./_-]|$)");

    public static String publicHost(String value) {
        if (value == null || value.length() > 253 || !value.matches("[a-zA-Z0-9.-]+")) return null;
        var host = value.toLowerCase(Locale.ROOT);
        if (host.startsWith("xn--") || host.contains(".xn--") || !BrowserDestination.open("https://" + host + "/")) return null;
        return host;
    }

    /** The effective suffix can itself have multiple labels, a wildcard, an exception or private ownership. */
    public static String registeredDomain(String raw) {
        String host = publicHost(raw);
        if (host == null) return null;
        String suffix = BrowserDestination.suffix(host);
        if (suffix == null || !host.endsWith("." + suffix)) return null;
        int suffixDot = host.length() - suffix.length() - 1;
        return host.substring(host.lastIndexOf('.', suffixDot - 1) + 1);
    }

    public static boolean sameHost(String a, String b) {
        String first = publicHost(a), second = publicHost(b);
        if (first == null || second == null) return false;
        if (first.equals(second)) return true;
        String root = registeredDomain(first);
        return root != null && (first.equals(root) && second.equals("www." + root)
                || second.equals(root) && first.equals("www." + root));
    }

    public static boolean permittedPair(String from, String to) {
        String root = registeredDomain(from);
        return root != null && root.equals(registeredDomain(to)) && !sameHost(from,to)
                && !restricted(from) && !restricted(to);
    }

    public static boolean restricted(String host) {
        return publicHost(host) == null || RESTRICTED.matcher(host.toLowerCase(Locale.ROOT)).find();
    }

    /** Parse the original bytes. In particular, URI#getHost must not be obtained by stripping credentials or a port. */
    public static String targetHost(String address) {
        if (address == null || address.length() > 2048 || !address.matches("[!-~]+") || !ToolCatalog.https(address)) return null;
        var uri = URI.create(address);
        String host = publicHost(uri.getHost());
        if (host == null || uri.getRawUserInfo() != null || uri.getRawAuthority() == null
                || !uri.getRawAuthority().equalsIgnoreCase(host + (uri.getPort() == 443 ? ":443" : ""))) return null;
        return host;
    }

    public static Decision classify(String source, String address, String scope) {
        if (address == null || address.isBlank()) return Decision.KEEP_HOST;
        String target = targetHost(address), origin = publicHost(source);
        if (origin == null || target == null) return Decision.REFUSE;
        if ("SENSITIVE".equals(scope) || SENSITIVE.matcher(address.toLowerCase(Locale.ROOT)).find())
            return Decision.ASK_OWNER;
        if (sameHost(origin, target)) return Decision.KEEP_HOST;
        if ("HOST_ONLY".equals(scope) || !permittedPair(origin, target)) return Decision.REFUSE;
        if (!"PUBLIC_READING".equals(scope)) return Decision.ASK_OWNER;
        URI uri = URI.create(address);
        String path = uri.getRawPath();
        if (uri.getRawQuery() != null || uri.getRawFragment() != null && !uri.getRawFragment().matches("[A-Za-z0-9_.-]{1,80}")
                || !path.matches("[A-Za-z0-9./_~-]*") || !path.equals(uri.normalize().getRawPath())
                || path.matches("(?i).*\\.(?:exe|msi|bat|zip|iso|dmg|pkg|tar|gz|apk)$")) return Decision.ASK_OWNER;
        String labelAndPath = target.substring(0, target.length() - registeredDomain(target).length())
                + "/" + path.toLowerCase(Locale.ROOT);
        return READING.matcher(labelAndPath).find() ? Decision.FOLLOW : Decision.ASK_OWNER;
    }
}
