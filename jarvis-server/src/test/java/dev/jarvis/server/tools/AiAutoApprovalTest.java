package dev.jarvis.server.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiAutoApprovalTest {
    @Test void onlyPackagedAppsThatRunNoCommandsMayLaunchWithoutReview() {
        String id="Microsoft.Paint_8wekyb3d8bbwe!App";
        for (String target : List.of(id, id+" --flag", "Microsoft.Terminal_8wekyb3d8bbwe!App", "CanonicalGroupLimited.Ubuntu_79rhkp1fndgsc!ubuntu", "Microsoft.PowerShell_8wekyb3d8bbwe!App", "FakePaint")) {
            for (boolean available : List.of(true,false)) {
                var app=new dev.jarvis.shared.protocol.ApplicationProtocol.Entry("a".repeat(64),"Paint","",
                        target,"AUMID","PACKAGED_REGISTRATION","b".repeat(64),available,false,"","");
                org.junit.jupiter.api.Assertions.assertEquals(available && target.equals(id),
                        AiAutoApproval.routineLaunch("open_application",app));
                assertFalse(AiAutoApproval.routineLaunch("close_application",app));
            }
        }
    }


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
                "youtube_media"
        );
        for (String code : allowed) {
            assertTrue(AiAutoApproval.allows(code, null), () -> "Expected allow for " + code);
        }

        List<String> rejected = List.of(
                "close_application", "list_open_windows", "focus_window", "media_control", "lock_screen",
                "nexa_control", "create_directory",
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

    @Test void routineReadActionsUseValidatedArgumentsAndNeverGrantRootRegistrationOrWrites() {
        var json=dev.jarvis.shared.protocol.AgentProtocol.mapper();
        var args=json.createObjectNode().put("root","DOCUMENTS").put("path","notes.txt");
        assertTrue(AiAutoApproval.allows("read_text_file",null,args));
        assertTrue(AiAutoApproval.allows("open_file",null,args));
        assertTrue(AiAutoApproval.allows("list_allowed_roots",null,json.createObjectNode()));
        assertFalse(AiAutoApproval.allows("read_text_file",null,args.deepCopy().put("path","../private.txt")));
        assertFalse(AiAutoApproval.allows("register_allowed_root",null,json.createObjectNode()
                .put("root","CUSTOM_TEST").put("absolutePath","D:/example")));
        assertFalse(AiAutoApproval.allows("create_directory",null,json.createObjectNode()
                .put("root","DOCUMENTS").put("folderName","new")));
        assertFalse(AiAutoApproval.allows("run_powershell",null,json.createObjectNode().put("command","synthetic")));
    }

    @Test void downloadsRequireOwnerReviewInsteadOfInheritingRoutineNavigationGrant() {
        var json=dev.jarvis.shared.protocol.AgentProtocol.mapper();
        for(String url:List.of("https://example.com/setup.exe", "https://example.com/pkg%2Emsi",
                "https://example.com/report.xlsx", "https://example.com/get?filename=archive.zip",
                "https://example.com/get?download=1")) {
            var args=json.createObjectNode().put("url",url);
            assertTrue(AiAutoApproval.requiresOwnerReview("browser_open_url",args),url);
            assertFalse(AiAutoApproval.allows("browser_open_url",null,args),url);
        }
        assertTrue(AiAutoApproval.allows("browser_open_url",null,json.createObjectNode().put("url","https://example.com/article")));
        assertFalse(AiAutoApproval.safeBuiltInApplication(json.createObjectNode().put("appKey","powershell")));
        assertTrue(AiAutoApproval.safeBuiltInApplication(json.createObjectNode().put("appKey","calculator")));
    }
}
