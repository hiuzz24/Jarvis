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
        if (dev.jarvis.shared.protocol.ToolCatalog.interactiveOnly(toolCode)) return false;
        if (ALLOWED_TOOLS.contains(toolCode)) {
            return true;
        }
        if ("browser_read_page".equals(toolCode)) {
            return allowedReadUrl(verifiedTabUrl);
        }
        return false;
    }

    // Opening only. This does not grant close, file arguments, input or future permissions.
    static boolean routineLaunch(String code, dev.jarvis.shared.protocol.ApplicationProtocol.Entry app) {
        return "open_application".equals(code) && app != null && app.available()
                // Any packaged app Windows itself registered; the Agent already drops shells, installers and consoles.
                && "AUMID".equals(app.mechanism()) && "PACKAGED_REGISTRATION".equals(app.source())
                && app.target().matches("[A-Za-z0-9._-]+![A-Za-z0-9._-]+")
                && !dev.jarvis.shared.protocol.DesktopInteractionPolicy.runsCommands(app.target())
                && !dev.jarvis.shared.protocol.DesktopInteractionPolicy.runsCommands(app.name());
    }

    static boolean safeBuiltInApplication(com.fasterxml.jackson.databind.JsonNode arguments) {
        return arguments != null && arguments.has("appKey")
                && dev.jarvis.shared.protocol.ToolCatalog.arguments("open_application", arguments) != null;
    }

    /** URL/file effects only. No user-language matching or model-supplied risk labels. */
    static boolean requiresOwnerReview(String code, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (code == null || !Set.of("browser_open_url", "browser_open_tab", "browser_open_in").contains(code)
                || arguments == null || !arguments.has("url")) return false;
        try {
            var uri = URI.create(arguments.path("url").asText());
            String path = java.util.Objects.toString(uri.getPath(), "").toLowerCase(Locale.ROOT);
            String query = java.net.URLDecoder.decode(java.util.Objects.toString(uri.getRawQuery(), ""), java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            String filePattern = ".*\\.(?:exe|msi|msix|msixbundle|appx|appxbundle|dll|ps1|bat|cmd|sh|zip|7z|rar|iso|img|dmg|pkg|apk|crx|xpi|deb|rpm|csv|xlsx?|docx?|pptx?|pdf)(?:$|[&;]).*";
            return path.matches(filePattern) || query.matches(filePattern)
                    || query.matches("(?:.*&)?(?:download|attachment)(?:=|&|$).*");
        } catch (IllegalArgumentException invalid) { return true; }
    }

    // Validate the same wire arguments both before queueing and immediately before dispatch.
    static boolean allows(String code, String verifiedTabUrl, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (requiresOwnerReview(code, arguments)) return false;
        if (allows(code, verifiedTabUrl)) return true;
        if (code == null || arguments == null || !arguments.isObject()) return false;
        var wire = dev.jarvis.shared.protocol.ToolCatalog.arguments(code, arguments);
        if (wire == null) return false;
        String action = wire.getOrDefault("action", "");
        return switch (code) {
            case "window_input_action" -> "ROUTINE".equals(wire.get("input_policy"))
                    && Set.of("DRIVE","BACKGROUND").contains(wire.get("execution_mode"))
                    && !dev.jarvis.shared.protocol.WindowInputSafety.requiresReview(wire.getOrDefault("consequence",""))
                    && dev.jarvis.shared.protocol.WindowInputSafety.mechanicalConsequence(action, wire.getOrDefault("text","")) == dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE
                    && wire.containsKey("permit_id");
            case "window_vision_read" -> wire.containsKey("payload_ref")
                    && dev.jarvis.shared.protocol.LargePayloadProtocol.validRef(wire.get("payload_ref"));
            case "personal_tab" -> Set.of("focus_playing", "focus_playing_youtube", "focus", "pause", "resume",
                "seek_forward", "seek_back", "seek_forward_30", "seek_back_30", "fullscreen", "captions",
                "speed_up", "speed_down", "pip", "next_video", "louder", "quieter", "mute", "unmute",
                "scroll_up", "scroll_down", "result_index", "result_title", "result_channel", "result_random",
                "video_title", "playlist_item", "channel", "new_tab", "pin", "unpin").contains(action);
            case "list_allowed_roots", "list_directory", "find_files", "read_text_file", "file_preview", "open_file" -> true;
            case "media_control", "video_control", "system_info", "list_open_windows", "focus_window",
                 "media_now_playing", "tab_titles", "site_search", "browser_snapshot", "browser_scroll", "browser_media", "web_search", "uia_snapshot", "screen_annotate" -> true;
            case "audio_control" -> Set.of("app_volume", "list_devices", "set_output").contains(action);
            case "display_control" -> !action.equals("display_off");
            case "window_control" -> Set.of("minimize","maximize","restore","minimize_all","snap_left",
                "snap_right","corner_top_left","corner_top_right","corner_bottom_left","corner_bottom_right",
                "move_monitor","previous","scroll_up","scroll_down","tab_previous","tab_next").contains(action);
            default -> false;
        };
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
