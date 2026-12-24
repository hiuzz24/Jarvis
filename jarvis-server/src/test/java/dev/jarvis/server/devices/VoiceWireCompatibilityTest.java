package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.VoiceProtocol;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoiceWireCompatibilityTest {
    @Test void defaultOffControlsRemainReadableWithoutCloudFlag() throws Exception {
        var mapper = AgentProtocol.mapper();
        var control = new VoiceProtocol.Control(false, false);
        var start = new VoiceProtocol.Start(UUID.randomUUID(), false);
        for (var message : java.util.List.<AgentProtocol.Message>of(control, start)) {
            String frame = mapper.writeValueAsString(message);
            assertFalse(frame.contains("cloudAsr"));
            assertEquals(message, mapper.readValue(frame, AgentProtocol.Message.class));
        }
    }

    @Test void explicitlyEnabledCloudIsPreservedAndRequiredFlagsStayStrict() throws Exception {
        var mapper = AgentProtocol.mapper();
        var control = new VoiceProtocol.Control(true, true);
        assertEquals(control, mapper.readValue(mapper.writeValueAsString(control), AgentProtocol.Message.class));
        assertThrows(com.fasterxml.jackson.databind.JsonMappingException.class,
                () -> mapper.readValue("{\"type\":\"voice.control\",\"enabled\":null}", AgentProtocol.Message.class));
    }
}
