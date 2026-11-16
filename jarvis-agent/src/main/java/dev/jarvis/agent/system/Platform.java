package dev.jarvis.agent.system;

import java.util.Locale;

public final class Platform {

    private Platform() {
    }

    public static String current() {
        String osName = System.getProperty("os.name", "Unknown");
        return osName.toLowerCase(Locale.ROOT).startsWith("windows") ? "Windows" : osName;
    }
}
