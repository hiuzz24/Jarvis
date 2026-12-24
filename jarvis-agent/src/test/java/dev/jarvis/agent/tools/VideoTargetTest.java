package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoTargetTest {
    @Test void navigationOrMissingBindingBlocksEvenAnotherValidVideo() {
        String original="https://www.youtube.com/watch?v=abcdefghijk";
        ManagedBrowser.requireVideoTarget(original,original);
        for (var actual:java.util.List.of("https://www.youtube.com/watch?v=abcdefghijl",
                original+"&list=something", "https://example.org/")) {
            var failure=assertThrows(ToolFailure.class,()->ManagedBrowser.requireVideoTarget(original,actual));
            assertEquals(dev.jarvis.shared.protocol.ToolProtocol.Error.TAB_NOT_FOUND,failure.code);
        }
        assertThrows(ToolFailure.class,()->ManagedBrowser.requireVideoTarget(null,original));
    }
}
