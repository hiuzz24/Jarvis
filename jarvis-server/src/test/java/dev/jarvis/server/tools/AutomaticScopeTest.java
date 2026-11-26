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

    @Test void allowsOnlyExplicitReadOnlyToolsAndAbsoluteVolumeWithinOwnerRange() throws Exception {
        var json=AgentProtocol.mapper();var empty=json.createObjectNode();
        var range=json.readTree("{\"minPercent\":20,\"maxPercent\":60}");
        assertTrue(AutomaticScope.matches("get_system_metrics",empty,empty));
        assertTrue(AutomaticScope.matches("set_system_volume",range,json.readTree("{\"percent\":40}")));
        assertFalse(AutomaticScope.matches("set_system_volume",range,json.readTree("{\"percent\":80}")));
        for(String code:new String[]{"register_allowed_root","open_file","create_directory","adjust_system_volume","set_system_mute","browser_read_page","open_application"})
            assertFalse(AutomaticScope.valid(code,empty));
        for(String invalid:new String[]{"{\"minPercent\":-1,\"maxPercent\":60}","{\"minPercent\":80,\"maxPercent\":60}","{\"minPercent\":0,\"maxPercent\":101}","{\"minPercent\":0,\"maxPercent\":100,\"command\":1}"})
            assertFalse(AutomaticScope.valid("set_system_volume",json.readTree(invalid)));
    }
}
