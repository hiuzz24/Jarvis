package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.List;

public enum TrustedWebsite {
    YOUTUBE("https://www.youtube.com/"),
    GOOGLE("https://www.google.com/"),
    GITHUB("https://github.com/"),
    STACK_OVERFLOW("https://stackoverflow.com/");

    public static final String TOOL = "browser_open_url";
    private static final List<String> URLS = Arrays.stream(values()).map(TrustedWebsite::url).toList();

    private final String url;

    TrustedWebsite(String url) {
        this.url = url;
    }

    public String url() {
        return url;
    }

    static List<String> options(String toolCode) {
        return TOOL.equals(toolCode) ? URLS : List.of();
    }

    static boolean matches(String toolCode, String allowedUrl, JsonNode arguments) {
        return options(toolCode).contains(allowedUrl) && allowedUrl.equals(arguments.path("url").asText());
    }
}
