package dev.jarvis.agent.tools;

import java.util.Map;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_VERIFY_DISPLAY",matches="fixture")
class VisionCounterTest {
    @Test void refusesUnknownAndRevokedSessions() throws Exception {
        var counter=new VisionCounter();
        var increment=Map.of("action","increment","session","b".repeat(32));
        assertThrows(ToolFailure.class,()->counter.execute(increment,()->true));
        assertThrows(ToolFailure.class,()->counter.execute(Map.of("action","open"),()->false));
        try {
            assertEquals(0,counter.execute(Map.of("action","open"),()->true).path("count").asInt(-1));
            assertThrows(ToolFailure.class,()->counter.execute(increment,()->true));
            assertThrows(ToolFailure.class,()->counter.execute(increment,()->true));
        } finally {
            counter.close();
            SwingUtilities.invokeAndWait(()->{});
        }
    }
}
