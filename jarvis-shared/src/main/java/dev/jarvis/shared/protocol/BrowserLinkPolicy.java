package dev.jarvis.shared.protocol;

import java.util.Locale;
import java.util.Set;


/** Binding for a single UIA hyperlink. Keyboard URL authority is separate. */
public final class BrowserLinkPolicy {
    private BrowserLinkPolicy() {}
    public enum Decision { KEEP_HOST, FOLLOW, ASK_OWNER, REFUSE }
    public static final Set<String> SCOPES = Set.of("HOST_ONLY", "PUBLIC_READING", "SEARCH_RESULT", "SENSITIVE", "UNKNOWN");
    public static boolean publicScope(String scope) {
        return "PUBLIC_READING".equals(scope) || "SEARCH_RESULT".equals(scope);
    }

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
        return registeredDomain(from)!=null && registeredDomain(to)!=null
                && !PublicNavigation.lookalike(from,to);
    }

    public static String targetHost(String address) {
        return PublicNavigation.host(address);
    }

    public static Decision classify(String source, String address, String scope) {
        return classify(source,address,scope,"",false);
    }

    public static Decision classify(String source, String address, String scope, String label, boolean search) {
        if (source==null || !SCOPES.contains(scope) || address==null || address.isBlank()) return Decision.REFUSE;
        var result=PublicNavigation.review(source,address,label,search);
        if (result==PublicNavigation.Verdict.ASK) return Decision.ASK_OWNER;
        if (!result.readable() || !permittedPair(source,targetHost(address))) return Decision.REFUSE;
        if ("SENSITIVE".equals(scope) || "UNKNOWN".equals(scope)) return Decision.ASK_OWNER;
        if (sameHost(source,targetHost(address))) return Decision.KEEP_HOST;
        return "HOST_ONLY".equals(scope) ? Decision.REFUSE : Decision.FOLLOW;
    }

    /** A different final host requires an explicit public read from the live, bound document. */
    public static boolean transition(com.fasterxml.jackson.databind.JsonNode proof) {
        String from=proof.path("from").textValue(),to=proof.path("to").textValue(),actual=proof.path("actual").textValue();
        if (!permittedPair(from,to) || !permittedPair(from,actual) || !permittedPair(to,actual))return false;
        if (sameHost(to,actual))return !proof.has("checked");
        return Set.of("HTTPS","HTTP").contains(proof.path("checked").asText());
    }
}
