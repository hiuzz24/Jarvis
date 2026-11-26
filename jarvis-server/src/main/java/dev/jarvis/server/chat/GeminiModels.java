
package dev.jarvis.server.chat;

import java.util.List;

final class GeminiModels {
    private GeminiModels() {}
    static final List<String> IDS=List.of("gemini-4-hydrogen","gemini-3.8-flash","gemini-3.6-flash",
        "gemini-3.5-flash-lite","gemini-3.1-flash-lite");
    static boolean allowed(String id) { return IDS.contains(id); }
    // Owner-supplied dashboard estimates, never official remaining quota.
    static int rpm(String id) { return id.contains("lite") ? 15 : 5; }
    static int rpd(String id) { return id.contains("lite") ? 500 : 20; }
    static final int TPM=250000;
}
