package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.VoiceAudio;
import dev.jarvis.shared.protocol.VoiceProtocol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DesktopControlsTest {
    @Test
    void snapAndMoveRespectTaskbarNegativeCoordinatesAndOddMonitorSizes() {
        var left = new Bounds(-1201, 5, 1201, 777);
        var right = new Bounds(0, 0, 1000, 600);
        assertEquals(new Bounds(-601, 393, 601, 389), WindowLayout.placement(left, "corner_bottom_right"));
        assertEquals(new Bounds(0, 300, 1000, 300),
                WindowLayout.transfer(List.of(right, left), left, new Bounds(-1100, 305, 1080, 300)));
        assertThrows(ToolFailure.class, () -> WindowLayout.transfer(List.of(left), left, left));
    }

    @Test
    void audioEndpointSelectionIsExactOrUsesOneExplicitDeviceClass() {
        assertTrue(WindowsAudio.matchesEndpoint("headphones", "USB", 5));
        assertFalse(WindowsAudio.matchesEndpoint("headphones", "USB", 1));
        assertTrue(WindowsAudio.matchesEndpoint("USB", "usb", 1));
        assertFalse(WindowsAudio.matchesEndpoint("USB", "USB Conference", 1));
        assertEquals(-10, WindowsDisplay.checkedDelta("-10"));
        assertThrows(ToolFailure.class, () -> WindowsDisplay.checkedDelta("0"));
    }

    @Test
    void capabilityAnnouncementAndLargestTextReceiptFitTheExistingFrame() throws Exception {
        var caps = new ArrayList<>(ToolCatalog.capabilities());
        caps.add(VoiceProtocol.CAPABILITY);
        caps.add(VoiceAudio.CAPABILITY);
        assertTrue(caps.containsAll(ToolCatalog.DESKTOP_CONTROLS));
        assertEquals(caps.size(), caps.stream().distinct().count());
        assertTrue(caps.size() <= AgentProtocol.MAX_CAPABILITIES);
        var mapper = AgentProtocol.mapper();
        assertTrue(mapper.writeValueAsBytes(new AgentProtocol.Hello("v1", "Windows", caps)).length
                <= AgentProtocol.MAX_MESSAGE_BYTES);
        var data = DesktopControlResult.receipt("list_devices", true, "界".repeat(640), null);
        assertTrue(ToolCatalog.validOutput("audio_control", data));
        assertTrue(mapper.writeValueAsBytes(new ToolProtocol.Result(UUID.randomUUID(), new ToolProtocol.Output(data), null)).length
                <= AgentProtocol.MAX_MESSAGE_BYTES);
        System.out.println("Desktop control HELLO caps=" + caps.size() + "/" + AgentProtocol.MAX_CAPABILITIES);
    }
}
