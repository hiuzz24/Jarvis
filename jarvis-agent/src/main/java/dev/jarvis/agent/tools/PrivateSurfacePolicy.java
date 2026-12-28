package dev.jarvis.agent.tools;

import java.util.Locale;
import java.util.Set;

/** The same local exclusion is required for document rechecks and Cua observations. */
final class PrivateSurfacePolicy {
    private PrivateSurfacePolicy() {}

    private static final Set<String> BLOCKED_HINTS = Set.of(
            "bitwarden", "1password", "keepass", "lastpass", "dashlane", "credential manager");

    static boolean isPrivate(String app, String title) {
        String hay = ((app == null ? "" : app) + " " + (title == null ? "" : title)).toLowerCase(Locale.ROOT);
        for (String h : BLOCKED_HINTS) {
            if (hay.contains(h)) return true;
        }
        return false;
    }
}
