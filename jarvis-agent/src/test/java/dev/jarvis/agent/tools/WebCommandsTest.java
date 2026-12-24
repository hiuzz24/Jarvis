package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class WebCommandsTest {
    @Test void fixedDestinationsKeepQueryInsideOneParameter() {
        assertEquals("https://www.youtube.com/results?search_query=a%26v%3Dtest%23",
                BrowserDestination.siteSearch("youtube", "a&v=test#"));
        assertEquals("https://github.com/search?q=A%20%26%20B", BrowserDestination.siteSearch("github", "A & B"));
        assertEquals("https://www.facebook.com/search/top/?q=y", BrowserDestination.siteSearch("facebook", "y"));
        assertEquals("https://shopee.vn/search?keyword=y", BrowserDestination.siteSearch("shopee", "y"));
        assertEquals("https://vi.wikipedia.org/w/index.php?title=Special%3ASearch&search=y", BrowserDestination.siteSearch("wikipedia", "y"));
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=y", BrowserDestination.siteSearch("maps", "y"));
        assertEquals("https://translate.google.com/?sl=auto&tl=vi&op=translate&text=y", BrowserDestination.siteSearch("translate", "y"));
        assertEquals("https://open.spotify.com/search/%2E%2E%2Fx", BrowserDestination.siteSearch("spotify", "../x"));
        assertEquals("https://music.youtube.com/search?q=y", BrowserDestination.siteSearch("youtube_music", "y"));
        assertNull(BrowserDestination.siteSearch("https://example.invalid/", "some text"));
        assertNull(BrowserDestination.siteSearch("youtube", String.valueOf((char) 10)));
    }

    @Test void onlyAllowlistedKeystrokesCanReachManagedPage() {
        assertEquals("l", ManagedBrowser.videoKey("seek_forward"));
        assertEquals("j", ManagedBrowser.videoKey("seek_back"));
        assertEquals("f", ManagedBrowser.videoKey("fullscreen"));
        assertEquals("c", ManagedBrowser.videoKey("captions"));
        assertEquals("Shift+Period", ManagedBrowser.videoKey("speed_up"));
        assertEquals("Shift+Comma", ManagedBrowser.videoKey("speed_down"));
        assertEquals("Shift+KeyN", ManagedBrowser.videoKey("next_video"));
        assertThrows(ToolFailure.class, () -> ManagedBrowser.videoKey("Control+L"));
        assertThrows(ToolFailure.class, () -> ManagedBrowser.videoKey("quality"));
    }

    @Test void privateLabelsAreRedactedAndMaximalFrameFits() throws Exception {
        assertEquals(60, ToolCatalog.shortPrivateLabel("字".repeat(64)).length());
        String title = ToolCatalog.shortPrivateLabel("Page with Bearer fixture-value and https://example.com/?k=fixture");
        assertFalse(title.contains("fixture"));
        var data = AgentProtocol.mapper().createObjectNode();
        var titles = data.putArray("titles");
        for (int i = 0; i < 8; i++) titles.add("字".repeat(60));
        assertTrue(ToolCatalog.validOutput("tab_titles", data));
        assertTrue(AgentProtocol.mapper().writeValueAsBytes(new ToolProtocol.Result(java.util.UUID.randomUUID(),
                new ToolProtocol.Output(data), null)).length <= AgentProtocol.MAX_MESSAGE_BYTES);
        titles.add("https://example.com/?k=fixture");
        assertFalse(ToolCatalog.validOutput("tab_titles", data));
    }

    @Test void acceptsOnlyStructuredSiteAndVideoArguments() {
        assertTrue(ToolCatalog.valid("site_search", Map.of("site","github","query","A & B","browser","brave")));
        assertFalse(ToolCatalog.valid("site_search", Map.of("site","example.com","query","x","browser","brave")));
        assertFalse(ToolCatalog.valid("site_search", Map.of("site","github","query","x","browser","brave","url","https://evil.test")));
        assertTrue(ToolCatalog.valid("video_control", Map.of("action","seek_forward","tabId","00000000-0000-0000-0000-000000000000")));
        assertFalse(ToolCatalog.valid("video_control", Map.of("action","Control+L","tabId","00000000-0000-0000-0000-000000000000")));
        assertFalse(ToolCatalog.valid("video_control", Map.of("action","quality","tabId","00000000-0000-0000-0000-000000000000")));
    }
}
