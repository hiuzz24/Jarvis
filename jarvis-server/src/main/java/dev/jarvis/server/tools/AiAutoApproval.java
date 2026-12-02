package dev.jarvis.server.tools;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Pure server-side allowlist policy for opt-in "AI auto-approve" mode per device.
 * Follows a strict allowlist (never a denylist) with fail-closed validation on verified tab URLs.
 */
public final class AiAutoApproval {

    /**
     * Deterministic non-v4 sentinel ID recorded on {@code tool_requests.trusted_grant_id}
     * (never stored in {@code tool_permissions}) to distinguish AI auto-queued requests.
     */
    public static final UUID GRANT_ID = UUID.fromString("00000000-0000-0000-0000-00000000a101");

    private static final int MAX_URL_LENGTH = 2048;
    private static final String GOOGLE_SEARCH_HOST = "www.google.com";

    private static final Set<String> ALLOWED_TOOLS = Set.of(
            "get_system_metrics",
            "get_battery_information",
            "get_disk_information",
            "get_process_memory",
            "get_system_volume",
            "set_system_volume",
            "adjust_system_volume",
            "set_system_mute",
            "open_application",
            "close_application",
            "list_open_windows",
            "focus_window",
            "media_control",
            "lock_screen",
            "browser_open_in",
            "browser_open_url",
            "browser_open_tab",
            "browser_close_tab",
            "browser_search_web",
            "browser_list_tabs",
            "youtube_entities",
            "youtube_find",
            "youtube_media"
    );

    private static final Set<String> ALLOWED_READ_HOSTS = Set.of(
            "www.youtube.com",
            "youtube.com",
            "m.youtube.com",
            "github.com",
            "www.facebook.com",
            "facebook.com"
    );

    private static final List<String> BLOCKED_PATH_PREFIXES = List.of(
            "/login",
            "/signin",
            "/account",
            "/settings",
            "/checkout",
            "/payment"
    );

    private AiAutoApproval() {
    }

    /**
     * Returns whether an AI-proposed tool call may bypass the interactive approval modal when
     * the device's AI auto-approve mode is enabled. {@code verifiedTabUrl} must come strictly
     * from server-verified browser state (never from model output).
     */
    public static boolean allows(String toolCode, String verifiedTabUrl) {
        if (toolCode == null || toolCode.isBlank()) {
            return false;
        }
        if (ALLOWED_TOOLS.contains(toolCode)) {
            return true;
        }
        if ("browser_read_page".equals(toolCode)) {
            return allowedReadUrl(verifiedTabUrl);
        }
        return false;
    }

    static boolean isAiAutoGrant(UUID grantId) {
        return GRANT_ID.equals(grantId);
    }

    static boolean allowedReadUrl(String url) {
        if (url == null || url.isBlank() || url.length() > MAX_URL_LENGTH || !url.strip().equals(url)) {
            return false;
        }
        if (url.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (uri.isOpaque() || !"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (uri.getRawUserInfo() != null || uri.getPort() != -1) {
            return false;
        }
        String host = uri.getHost();
        String rawAuthority = uri.getRawAuthority();
        if (host == null || rawAuthority == null || !host.equalsIgnoreCase(rawAuthority)) {
            return false;
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (!ALLOWED_READ_HOSTS.contains(normalizedHost) && !GOOGLE_SEARCH_HOST.equals(normalizedHost)) {
            return false;
        }
        String rawPath = uri.getRawPath();
        String path = uri.getPath();
        if (rawPath == null || path == null || (!rawPath.isEmpty() && !rawPath.startsWith("/"))) {
            return false;
        }
        String lowerRawPath = rawPath.toLowerCase(Locale.ROOT);
        if (lowerRawPath.contains("..") || lowerRawPath.contains("\\")
                || lowerRawPath.contains("%2f") || lowerRawPath.contains("%5c")
                || lowerRawPath.contains("%2e") || lowerRawPath.contains("%00")) {
            return false;
        }
        String lowerPath = path.toLowerCase(Locale.ROOT);
        for (String prefix : BLOCKED_PATH_PREFIXES) {
            if (lowerPath.startsWith(prefix)) {
                return false;
            }
        }
        if (GOOGLE_SEARCH_HOST.equals(normalizedHost)) {
            return "/search".equals(lowerPath);
        }
        return true;
    }
}
