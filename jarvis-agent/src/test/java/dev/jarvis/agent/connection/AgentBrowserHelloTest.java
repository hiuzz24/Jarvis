package dev.jarvis.agent.connection;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.VoiceAudio;
import dev.jarvis.shared.protocol.VoiceProtocol;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class AgentBrowserHelloTest {
    @Test void onlyTheDefaultFamilyIsAdvertisedWithinTheFrameBudget() throws Exception {
        var caps = new ArrayList<>(ToolCatalog.capabilities());
        caps.add(VoiceProtocol.CAPABILITY);
        caps.add(VoiceAudio.CAPABILITY);
        var hello = new AgentProtocol.Hello("test","Windows",caps);
        for (var entry : Map.of("BraveHTML","brave","ChromeHTML","chrome","MSEdgeHTM","edge",
                "FirefoxURL-1234567890ABCDEF","firefox").entrySet()) {
            var updated = AgentConnection.browserHello(hello,entry.getKey());
            assertTrue(updated.capabilities().contains(ApplicationProtocol.HTTPS_DEFAULT + entry.getValue()));
            assertEquals(caps.size()+1,updated.capabilities().size());
            assertTrue(AgentProtocol.mapper().writeValueAsBytes(updated).length <= 4096);
        }
        assertSame(hello,AgentConnection.browserHello(hello,"BraveHTML-unknown"));
        assertSame(hello,AgentConnection.browserHello(hello,null));
        while (caps.size()<AgentProtocol.MAX_CAPABILITIES) caps.add("test_"+caps.size());
        var full = new AgentProtocol.Hello("test","Windows",caps);
        assertSame(full,AgentConnection.browserHello(full,"ChromeHTML"));
    }
}