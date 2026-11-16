package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.ApplicationProtocol.Entry;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

public final class BrowserResolver {
    private BrowserResolver() {}

    public static Selection select(String family, List<Entry> entries) {
        var candidates = new LinkedHashMap<String, Entry>();
        boolean seen = false;
        for (var entry : entries) {
            if (!"EXE".equals(entry.mechanism()) || !ToolCatalog.browserExecutable(family, entry.target())) continue;
            seen = true;
            if (!entry.available() || !entry.autoEligible()
                    || !ToolCatalog.browserIdentity(family, entry.target(), entry.publisher())) continue;
            String key = entry.target().replace('\\', '/').toLowerCase(Locale.ROOT);
            var prior = candidates.putIfAbsent(key, entry);
            if (prior != null && !prior.fingerprint().equals(entry.fingerprint()))
                return new Selection(null, "BROWSER_IDENTITY_CHANGED");
        }
        if (candidates.isEmpty()) return new Selection(null, seen ? "BROWSER_IDENTITY_INVALID" : "BROWSER_NOT_INSTALLED");
        var installations = new LinkedHashMap<String, Entry>();
        for (var entry : candidates.values()) {
            String path = entry.target().replace('\\', '/').toLowerCase(Locale.ROOT);
            String root = path.replaceFirst("/(?:[0-9]+\\.){2,}[0-9]+/([^/]+)$", "/$1");
            String key = root + "|" + entry.fingerprint() + "|" + entry.publisher().toLowerCase(Locale.ROOT);
            installations.merge(key, entry, (left,right) -> right.target().length() < left.target().length() ? right : left);
        }
        var stable = installations.values().stream().filter(entry -> ToolCatalog.browserChannel(entry.target()).equals("stable")).toList();
        var eligible = stable.isEmpty() ? List.copyOf(installations.values()) : stable;
        return eligible.size() == 1 ? new Selection(eligible.getFirst(), null) : new Selection(null, "BROWSER_AMBIGUOUS");
    }

    public record Selection(Entry entry, String error) {}
}
