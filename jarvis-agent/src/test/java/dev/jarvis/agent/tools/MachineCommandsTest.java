package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MachineCommandsTest {
    @Test void privacyFiltersStripPathTokensAndNeverReturnPublicIpv4() {
        assertEquals("sample.exe", ToolCatalog.processLabel("C:\\Users\\Private\\sample.exe"));
        assertFalse(ToolCatalog.wifiLabel("Cafe Bearer abc-secret-sentinel").contains("abc-secret"));
        assertFalse(ToolCatalog.wifiLabel("Lab 00:11:22:33:44:55").contains("11:22"));
        assertEquals(60, ToolCatalog.wifiLabel("á".repeat(64)).length());
        assertTrue(ToolCatalog.privateIpv4("192.168.7.8"));
        assertFalse(ToolCatalog.privateIpv4("172.32.1.2"));
        assertFalse(ToolCatalog.privateIpv4("8.8.8.8"));
        assertFalse(ToolCatalog.privateIpv4("10.2.300.7"));
    }

    @Test void compactPrivateCpuReceiptAndHelloFitTheWireLimits() throws Exception {
        var mapper = dev.jarvis.shared.protocol.AgentProtocol.mapper();
        var codes = new java.util.ArrayList<>(ToolCatalog.capabilities());
        codes.add(dev.jarvis.shared.protocol.VoiceProtocol.CAPABILITY);
        codes.add(dev.jarvis.shared.protocol.VoiceAudio.CAPABILITY);
        assertTrue(codes.contains("window_assist"));
        assertTrue(codes.contains("vision_counter"));
        assertTrue(codes.contains("web_search"));
        assertTrue(codes.contains("uia_snapshot"));
        assertTrue(codes.contains("uia_invoke"));
        assertTrue(codes.contains("window_vision_read"));
        assertTrue(codes.contains("window_input_action"));
        assertTrue(codes.contains("screen_annotate"));
        assertTrue(codes.contains("browser_media"));
        assertEquals(codes.size(), new java.util.HashSet<>(codes).size(), "Capability codes must be unique");
        assertTrue(mapper.writeValueAsBytes(new dev.jarvis.shared.protocol.AgentProtocol.Hello("test","Windows",codes)).length
                <= dev.jarvis.shared.protocol.AgentProtocol.MAX_MESSAGE_BYTES);
        assertTrue(codes.size() <= dev.jarvis.shared.protocol.AgentProtocol.MAX_CAPABILITIES);
        var payload = mapper.createObjectNode().put("action", "top_cpu");
        for (String key : java.util.List.of("uptimeSeconds", "os", "cpuModel", "logicalProcessors", "totalBytes",
                "cpuPercent", "usedPercent", "diskFreeBytes", "diskUsedPercent")) payload.putNull(key);
        var array = payload.putArray("cpuProcesses");
        for (int i = 0; i < 10; i++) array.addObject().put("name", "界".repeat(56) + ".exe").put("percent", 100);
        assertTrue(ToolCatalog.validOutput("system_info", payload));
        var wire = new dev.jarvis.shared.protocol.ToolProtocol.Result(java.util.UUID.randomUUID(),
                new dev.jarvis.shared.protocol.ToolProtocol.Output(payload), null);
        assertTrue(mapper.writeValueAsBytes(wire).length <= dev.jarvis.shared.protocol.AgentProtocol.MAX_MESSAGE_BYTES);
    }

    @Test void fixedSettingsDoNotAcceptAnArbitraryUri() {
        assertEquals("ms-settings:network-wifi", WindowsDisplay.settingsUri("wifi_settings"));
        assertEquals("ms-settings:powersleep", WindowsDisplay.settingsUri("energy_settings"));
        assertThrows(ToolFailure.class, () -> WindowsDisplay.settingsUri("ms-settings:privacy"));
    }

    @Test void documentAndRootAllowlistRejectUnknownValues() {
        assertTrue(ToolCatalog.documentAllowed("test.PDF"));
        assertFalse(ToolCatalog.documentAllowed("test.docm"));
        assertFalse(ToolCatalog.documentAllowed("test.pdf.exe"));
        assertFalse(ToolCatalog.documentAllowed("test.lnk"));
        assertFalse(ToolCatalog.valid("file_control", Map.of("action","open_document","root","SYSTEM","path","test.pdf")));
        assertFalse(ToolCatalog.valid("file_control", Map.of("action","recent_download","root","DOCUMENTS")));
    }

    @Test void acceptsOnlyActionsWithTheirExactArgumentScope() {
        assertTrue(ToolCatalog.valid("system_info", Map.of("action","top_cpu","limit","5")));
        assertFalse(ToolCatalog.valid("system_info", Map.of("action","uptime","limit","5")));
        assertTrue(ToolCatalog.valid("file_control", Map.of("action","open_document","root","DOWNLOADS","path","test.pdf")));
        assertFalse(ToolCatalog.valid("file_control", Map.of("action","open_document","root","DOWNLOADS","path","test.xlsm")));
        assertFalse(ToolCatalog.valid("file_control", Map.of("action","open_document","root","SYSTEM","path","test.pdf")));
        assertFalse(ToolCatalog.valid("file_control", Map.of("action","open_document","root","DOWNLOADS","path","../../test.pdf")));
        assertFalse(ToolCatalog.valid("network_info", Map.of("action","wifi","ssid","untrusted")));
    }
}
