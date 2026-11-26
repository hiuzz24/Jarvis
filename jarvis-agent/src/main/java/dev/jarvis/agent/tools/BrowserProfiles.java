package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Native launches may use an Owner-selected Chromium profile. Managed sessions never read this file. */
final class BrowserProfiles {
    private static final Map<String,String> DATA_ROOTS = Map.of(
            "brave","BraveSoftware/Brave-Browser/User Data",
            "edge","Microsoft/Edge/User Data",
            "chrome","Google/Chrome/User Data");

    private BrowserProfiles() {}

    static List<String> command(Path executable, String browser, String url) throws IOException {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || !DATA_ROOTS.containsKey(browser)) return List.of(executable.toString(), url);
        Path localRoot = Path.of(local);
        Path settings = Path.of(System.getenv().getOrDefault("JARVIS_AGENT_STATE_DIR",
                localRoot.resolve("JARVIS").toString())).resolve("browser-profiles.properties");
        return command(executable,browser,url,localRoot,settings);
    }

    static List<String> command(Path executable, String browser, String url, Path localRoot, Path settings) throws IOException {
        if (!DATA_ROOTS.containsKey(browser) || !Files.exists(settings, LinkOption.NOFOLLOW_LINKS))
            return List.of(executable.toString(),url);
        if (!Files.isRegularFile(settings,LinkOption.NOFOLLOW_LINKS) || Files.size(settings)>8192)
            throw new ToolFailure(ToolProtocol.Error.EXECUTABLE_UNAVAILABLE);
        Properties selected = new Properties();
        try (var in=Files.newBufferedReader(settings)) {selected.load(in);}
        String profile=selected.getProperty(browser);
        if (profile==null) return List.of(executable.toString(),url);
        if (!profile.matches("Default|Profile [0-9]{1,6}") ||
                !Files.isDirectory(localRoot.resolve(DATA_ROOTS.get(browser)).resolve(profile),LinkOption.NOFOLLOW_LINKS))
            throw new ToolFailure(ToolProtocol.Error.EXECUTABLE_UNAVAILABLE);
        return List.of(executable.toString(),"--profile-directory="+profile,url);
    }
}
