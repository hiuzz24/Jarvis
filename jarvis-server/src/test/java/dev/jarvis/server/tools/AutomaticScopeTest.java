package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AutomaticScopeTest {
    @Test void browserSearchGrantMatchesOnlyItsServiceFingerprintAndNativeMode() {
        var json = AgentProtocol.mapper();
        var request = json.createObjectNode().put("browser","brave").put("mode","normal")
                .put("applicationId","a".repeat(64)).put("fingerprint","b".repeat(64))
                .put("url","https://www.youtube.com/results?search_query=private+query");
        var scope = AutomaticScope.browserGrant(request);
        assertNotNull(scope);
        assertFalse(scope.toString().contains("private"));
        assertTrue(AutomaticScope.matches("browser_open_in",scope,
                request.deepCopy().put("url","https://www.youtube.com/results?search_query=tr%E1%BB%B1c+ti%E1%BA%BFp")));
        for (var incompatible : java.util.List.of(
                request.deepCopy().put("browser","edge"), request.deepCopy().put("mode","managed"),
                request.deepCopy().put("fingerprint","c".repeat(64)),
                request.deepCopy().put("url","https://www.google.com/search?q=topic"),
                request.deepCopy().put("url","https://www.youtube.com/watch?v=abcdefghijk"),
                request.deepCopy().put("url","https://www.youtube.com/results?search_query=topic&x=1"))) {
            assertFalse(AutomaticScope.matches("browser_open_in",scope,incompatible));
        }
    }

    @Test void trustingASelectedVideoGrantsYouTubeSiteScopeForOneBrowserIdentity() {
        var json = AgentProtocol.mapper();
        var request = json.createObjectNode().put("browser","brave").put("mode","normal")
                .put("applicationId","a".repeat(64)).put("fingerprint","b".repeat(64))
                .put("url","https://www.youtube.com/watch?v=abcdefghijk");
        var scope = AutomaticScope.browserGrant(request);
        assertNotNull(scope);
        assertTrue(AutomaticScope.valid("browser_open_in", scope));
        assertEquals("youtube", scope.path("siteScope").asText());
        assertFalse(scope.toString().contains("abcdefghijk"), "the trusted video ID is not retained");

        for (String url : java.util.List.of("https://www.youtube.com/watch?v=abcdefghijk",
                "https://www.youtube.com/watch?v=ZYXWVU_-123", "https://www.youtube.com/",
                "https://www.youtube.com/results?search_query=tr%E1%BB%B1c+ti%E1%BA%BFp")) {
            assertTrue(AutomaticScope.matches("browser_open_in", scope, request.deepCopy().put("url", url)), url);
        }
        for (var incompatible : java.util.List.of(
                request.deepCopy().put("browser","edge"), request.deepCopy().put("mode","managed"),
                request.deepCopy().put("fingerprint","c".repeat(64)),
                request.deepCopy().put("applicationId","d".repeat(64)),
                request.deepCopy().put("url","https://www.youtube.com/watch?v=abcdefghijk&list=x"),
                request.deepCopy().put("url","https://www.youtube.com/watch?v=short"),
                request.deepCopy().put("url","https://youtube.com/watch?v=abcdefghijk"),
                request.deepCopy().put("url","https://www.youtube.com/channel/UC" + "a".repeat(22)),
                request.deepCopy().put("url","https://www.google.com/search?q=topic"),
                request.deepCopy().put("url","https://github.com/"),
                request.deepCopy().put("extra","x"))) {
            assertFalse(AutomaticScope.matches("browser_open_in", scope, incompatible), incompatible.toString());
        }
    }

    @Test void siteScopeRejectsTamperedStoredScopes() throws Exception {
        var json = AgentProtocol.mapper();
        String base = "\"browser\":\"brave\",\"mode\":\"normal\",\"applicationId\":\"" + "a".repeat(64)
                + "\",\"fingerprint\":\"" + "b".repeat(64) + "\"";
        assertTrue(AutomaticScope.valid("browser_open_in",
                json.readTree("{" + base + ",\"url\":\"https://www.youtube.com/\",\"siteScope\":\"youtube\"}")));
        for (String tampered : java.util.List.of(
                "{" + base + ",\"url\":\"https://www.google.com/\",\"siteScope\":\"youtube\"}",
                "{" + base + ",\"url\":\"https://www.youtube.com/\",\"siteScope\":\"google\"}",
                "{" + base + ",\"url\":\"https://www.youtube.com/watch?v=abcdefghijk\",\"siteScope\":\"youtube\"}",
                "{" + base + ",\"url\":\"https://www.youtube.com/\",\"siteScope\":\"youtube\",\"searchSite\":\"youtube\"}",
                "{" + base.replace("normal", "managed") + ",\"url\":\"https://www.youtube.com/\",\"siteScope\":\"youtube\"}")) {
            assertFalse(AutomaticScope.valid("browser_open_in", json.readTree(tampered)), tampered);
        }
    }

    @Test void youtubeLookupUsesTheEmptyReadOnlyScope() {
        var empty = AgentProtocol.mapper().createObjectNode();
        assertTrue(AutomaticScope.valid("youtube_entities", empty));
        assertTrue(AutomaticScope.matches("youtube_entities", empty, AgentProtocol.mapper().createObjectNode().put("query", "garrymod")));
        assertFalse(AutomaticScope.valid("youtube_entities", empty.deepCopy().put("query", "x")));
    }

    @Test void allowsOnlyExplicitReadOnlyToolsAndAbsoluteVolumeWithinOwnerRange() throws Exception {
        var json=AgentProtocol.mapper();var empty=json.createObjectNode();
        var range=json.readTree("{\"minPercent\":20,\"maxPercent\":60}");
        assertTrue(AutomaticScope.matches("get_system_metrics",empty,empty));
        assertTrue(AutomaticScope.matches("set_system_volume",range,json.readTree("{\"percent\":40}")));
        assertFalse(AutomaticScope.matches("set_system_volume",range,json.readTree("{\"percent\":80}")));
        for(String code:new String[]{"register_allowed_root","open_file","create_directory","adjust_system_volume","set_system_mute","browser_read_page","open_application",
                "close_application","read_text_file","write_clipboard"})
            assertFalse(AutomaticScope.valid(code,empty));
        for(String code:new String[]{"list_open_windows","focus_window","media_control","lock_screen"})
            assertTrue(AutomaticScope.matches(code,empty,empty),code);
        for(String invalid:new String[]{"{\"minPercent\":-1,\"maxPercent\":60}","{\"minPercent\":80,\"maxPercent\":60}","{\"minPercent\":0,\"maxPercent\":101}","{\"minPercent\":0,\"maxPercent\":100,\"command\":1}"})
            assertFalse(AutomaticScope.valid("set_system_volume",json.readTree(invalid)));
    }
}
