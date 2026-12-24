package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class NormalTabNavigationTest {
    private static Map<String,String> args() {
        return Map.of("browser","brave","applicationId","a".repeat(64),"fingerprint","b".repeat(64),
                "mode","normal","url","https://www.youtube.com/");
    }
    @Test void defaultOffAndNarrowYouTubeRouteRetainOtherLegacyPaths() {
        assertFalse(NormalTabNavigation.routes(false,"browser_open_in",args()));
        assertTrue(NormalTabNavigation.routes(true,"browser_open_in",args()));
        for (var change : List.of(Map.of("browser","firefox"), Map.of("mode","managed"),
                Map.of("url","https://www.google.com/"),Map.of("url","https://www.youtube.com/results?search_query=x&next=evil"))) {
            var altered=new HashMap<>(args());altered.putAll(change);
            assertFalse(NormalTabNavigation.routes(true,"browser_open_in",altered));
        }
        assertFalse(ToolCatalog.valid("personal_tab",Map.of("browser","brave","action","navigate")),
                "The internal route must not add a model-visible bypass");
    }
    @Test void searchPreservesExactQueryAndOnlyProducesReceipt() throws Exception {
        var args=new HashMap<>(args()); args.put("site","youtube");
        args.put("query","\"Trực Tiếp Game\" C++ & Java");
        var validated=new AtomicBoolean(); var calls=new AtomicInteger();
        var navigation=new NormalTabNavigation((a,p)->validated.set(true),(a,p)->{
            assertTrue(validated.get());calls.incrementAndGet();
            assertEquals(Set.of("browser","action","url","allowCreate"),a.keySet());
            assertEquals("navigate",a.get("action"));assertEquals("true",a.get("allowCreate"));
            assertEquals(args.get("query"),URLDecoder.decode(a.get("url").split("=",2)[1],StandardCharsets.UTF_8));
            return AgentProtocol.mapper().createObjectNode().put("state","sent");
        });
        var receipt=navigation.execute("site_search",args,()->true);
        assertEquals(1,calls.get());assertTrue(ToolCatalog.validOutput("site_search",receipt));
        assertEquals("extension",receipt.path("navigationReceipt").asText());
        assertFalse(receipt.has("launchPid")||receipt.has("tabId")||receipt.has("videos")||receipt.has("state"));
    }
    @Test void denialAmbiguityAndUnknownDispatchNeverLaunchOrRetry() {
        for (var error:List.of(Error.TAB_LIMIT,Error.ACCESS_DENIED,Error.DEADLINE_EXCEEDED,Error.TARGET_CLOSED)) {
            var calls=new AtomicInteger();
            var navigation=new NormalTabNavigation((a,p)->{},(a,p)->{calls.incrementAndGet();throw new ToolFailure(error);});
            assertEquals(error,assertThrows(ToolFailure.class,()->navigation.execute("browser_open_in",args(),()->true)).code);
            assertEquals(1,calls.get());
        }
    }
    @Test void identityAndPermitMustPassBeforeExtensionDispatch() {
        var calls=new AtomicInteger();
        var navigation=new NormalTabNavigation((a,p)->{throw new ToolFailure(Error.BROWSER_IDENTITY_CHANGED);},
                (a,p)->{calls.incrementAndGet();return null;});
        assertEquals(Error.BROWSER_IDENTITY_CHANGED,assertThrows(ToolFailure.class,
                ()->navigation.execute("browser_open_in",args(),()->true)).code);
        assertEquals(Error.CANCELLED,assertThrows(ToolFailure.class,
                ()->navigation.execute("browser_open_in",args(),()->false)).code);
        assertEquals(0,calls.get());
    }
    @Test void localOrVerifiedStateCannotBecomePlaybackOrNavigationEvidence() {
        for(String state:List.of("verified","local","missing")) {
            var navigation=new NormalTabNavigation((a,p)->{},(a,p)->AgentProtocol.mapper().createObjectNode().put("state",state));
            assertEquals(Error.CONTENT_NOT_READY,assertThrows(ToolFailure.class,
                    ()->navigation.execute("browser_open_in",args(),()->true)).code);
        }
    }
}
