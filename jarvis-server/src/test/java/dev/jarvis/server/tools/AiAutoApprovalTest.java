package dev.jarvis.server.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiAutoApprovalTest {

    @Test
    void allowsAllSpecifiedSafeAndCommonToolsAndRejectsFilesAndUnknownTools() {
        List<String> allowed = List.of(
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
                "youtube_media",
                "close_application",
                "list_open_windows",
                "focus_window",
                "media_control",
                "lock_screen"
        );
        for (String code : allowed) {
            assertTrue(AiAutoApproval.allows(code, null), () -> "Expected allow for " + code);
        }

        List<String> rejected = List.of(
                "create_directory",
                "register_allowed_root",
                "open_file",
                "find_files",
                "list_directory",
                "list_allowed_roots",
                "read_text_file",
                "write_clipboard",
                "future_unlisted_tool",
                "",
                "   "
        );
        for (String code : rejected) {
            assertFalse(AiAutoApproval.allows(code, null), () -> "Expected reject for " + code);
        }
        assertFalse(AiAutoApproval.allows(null, null));
    }

    @Test
    void allowsBrowserReadPageOnlyOnVerifiedCommonSitesOutsideSensitivePaths() {
        List<String> allowedUrls = List.of(
                "https://www.youtube.com/watch?v=abcdefghijk",
                "https://youtube.com/watch?v=abcdefghijk",
                "https://m.youtube.com/watch?v=abcdefghijk",
                "https://www.google.com/search?q=x",
                "https://github.com/x/y",
                "https://www.facebook.com/x",
                "https://facebook.com/x"
        );
        for (String url : allowedUrls) {
            assertTrue(AiAutoApproval.allows("browser_read_page", url), () -> "Expected allow for " + url);
        }

        List<String> rejectedUrls = List.of(
                "https://www.google.com/",
                "https://www.google.com",
                "http://www.youtube.com/",
                "https://evil-youtube.com/",
                "https://youtube.com.evil.com/",
                "https://user@www.youtube.com/",
                "https://www.youtube.com:8443/",
                "https://www.youtube.com:443/",
                "https://accounts.google.com/",
                "https://www.facebook.com/login",
                "https://github.com/settings",
                "https://github.com/signin",
                "https://www.youtube.com/account",
                "https://github.com/checkout",
                "https://github.com/payment",
                "https://github.com/x/../settings",
                "https://github.com/%2fsettings",
                "https://example.com/",
                "",
                "   ",
                "not a valid url",
                "https://[::1]/"
        );
        for (String url : rejectedUrls) {
            assertFalse(AiAutoApproval.allows("browser_read_page", url), () -> "Expected reject for " + url);
        }
        assertFalse(AiAutoApproval.allows("browser_read_page", null));
    }
}
