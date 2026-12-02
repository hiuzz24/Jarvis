package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class IntelligenceAnswerTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    @Test
    void formatsFullDiskInformationWithExactTotalAndPercent() throws Exception {
        JsonNode fullDiskD = JSON.readTree("""
                {"drive":"D:","totalBytes":314571747328,"usableBytes":186053283840,"usedBytes":128518463488,"usedPercent":40.9}
                """);
        assertEquals(
                "Ổ D: đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", fullDiskD));

        JsonNode fullDiskC = ((ObjectNode) fullDiskD.deepCopy()).put("drive", "C");
        assertEquals(
                "Ổ C: đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", fullDiskC));
    }

    @Test
    void formatsTruncatedLegacyDiskResultWithApproximateTotal() throws Exception {
        JsonNode legacyDbResult = JSON.readTree("""
                {"drive":"D:","usedBytes":128518463488,"usableBytes":186053283840}
                """);
        String formatted = IntelligenceAnswer.format("get_disk_information", legacyDbResult);
        assertEquals(
                "Ổ D: đã dùng 119,7 GiB trên tổng khoảng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                formatted);
        assertTrue(formatted.contains("khoảng"));
    }

    @Test
    void sanitizesMalformedDriveWithoutThrowingOrLeaking() {
        List<String> weirdDrives = List.of("../x", "", "   ", "DD", "D:\\", "d:", "D:\n", "1:");
        for (String badDrive : weirdDrives) {
            ObjectNode payload = diskNode(badDrive, 314571747328L, 186053283840L, 128518463488L, 40.9);
            String formatted = IntelligenceAnswer.format("get_disk_information", payload);
            assertEquals(
                    "Ổ đĩa đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                    formatted,
                    "drive=" + badDrive);
            assertFalse(formatted.contains("../x"));
            assertFalse(formatted.contains("DD"));
            assertFalse(formatted.contains("\\"));
        }

        ObjectNode nullDrive = diskNode(null, 314571747328L, 186053283840L, 128518463488L, 40.9);
        nullDrive.putNull("drive");
        assertEquals(
                "Ổ đĩa đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", nullDrive));

        ObjectNode missingDrive = diskNode(null, 314571747328L, 186053283840L, 128518463488L, 40.9);
        assertEquals(
                "Ổ đĩa đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", missingDrive));

        ObjectNode numericDrive = diskNode(null, 314571747328L, 186053283840L, 128518463488L, 40.9);
        numericDrive.put("drive", 123);
        assertEquals(
                "Ổ đĩa đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", numericDrive));
    }

    @Test
    void returnsNullForMissingNegativeOrNanDiskMetricsWithoutThrowing() {
        assertNull(IntelligenceAnswer.format("get_disk_information", null));
        assertNull(IntelligenceAnswer.format("get_disk_information", JSON.createObjectNode()));
        assertNull(IntelligenceAnswer.format("get_disk_information", JSON.createArrayNode()));

        ObjectNode missingUsed = JSON.createObjectNode().put("drive", "D:").put("usableBytes", 100L);
        assertNull(IntelligenceAnswer.format("get_disk_information", missingUsed));

        ObjectNode missingUsable = JSON.createObjectNode().put("drive", "D:").put("usedBytes", 100L);
        assertNull(IntelligenceAnswer.format("get_disk_information", missingUsable));

        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", 314571747328L, 186053283840L, -1L, 40.9)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", 314571747328L, -1L, 128518463488L, 40.9)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", -1L, 186053283840L, 128518463488L, 40.9)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", 314571747328L, 186053283840L, 128518463488L, -0.5)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", 314571747328L, 186053283840L, 128518463488L, 101.0)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                diskNode("D:", 0L, 0L, 0L, 0.0)));
        assertNull(IntelligenceAnswer.format("get_disk_information",
                JSON.createObjectNode().put("drive", "D:").put("usedBytes", 0L).put("usableBytes", 0L)));

        ObjectNode nanPercent = diskNode("D:", 314571747328L, 186053283840L, 128518463488L, Double.NaN);
        assertNull(IntelligenceAnswer.format("get_disk_information", nanPercent));

        ObjectNode infUsed = JSON.createObjectNode()
                .put("drive", "D:")
                .put("usedBytes", Double.POSITIVE_INFINITY)
                .put("usableBytes", 186053283840L);
        assertNull(IntelligenceAnswer.format("get_disk_information", infUsed));

        ObjectNode nanUsable = JSON.createObjectNode()
                .put("drive", "D:")
                .put("usedBytes", 128518463488L)
                .put("usableBytes", Double.NaN);
        assertNull(IntelligenceAnswer.format("get_disk_information", nanUsable));

        ObjectNode stringMetric = JSON.createObjectNode()
                .put("drive", "D:")
                .put("usedBytes", "128518463488")
                .put("usableBytes", 186053283840L);
        assertNull(IntelligenceAnswer.format("get_disk_information", stringMetric));
    }

    @Test
    void agentTasksSafeResultPreservesFullDiskPayloadWhileTrimmingOtherTools() {
        OffsetDateTime now = OffsetDateTime.now();
        ObjectNode fullDiskOutput = diskNode("D:", 314571747328L, 186053283840L, 128518463488L, 40.9);
        var diskStep = new AgentTasks.StepView(
                UUID.randomUUID(), 0, "get_disk_information",
                JSON.createObjectNode().put("drive", "D"), null, "SUCCEEDED",
                UUID.randomUUID(), "TRUSTED_SCOPE", null, null, now, now);
        var diskTool = new ToolHistory.View(
                diskStep.requestId(), UUID.randomUUID(), "Windows PC", "get_disk_information",
                JSON.createObjectNode().put("drive", "D"), "LOW", ToolState.SUCCEEDED, null, now, now,
                null, new ToolHistory.Execution(now, now, now, fullDiskOutput), true, null);

        JsonNode savedDisk = AgentTasks.safeResult(diskStep, diskTool);
        assertEquals("D:", savedDisk.path("drive").asText());
        assertEquals(314571747328L, savedDisk.path("totalBytes").asLong());
        assertEquals(186053283840L, savedDisk.path("usableBytes").asLong());
        assertEquals(128518463488L, savedDisk.path("usedBytes").asLong());
        assertEquals(40.9, savedDisk.path("usedPercent").asDouble());
        assertEquals(
                "Ổ D: đã dùng 119,7 GiB trên tổng 293,0 GiB (40,9%). Còn trống 173,3 GiB.",
                IntelligenceAnswer.format("get_disk_information", savedDisk));

        ObjectNode openAppOutput = JSON.createObjectNode()
                .put("appKey", "notepad")
                .put("started", true)
                .put("processId", 4321L)
                .put("name", "Notepad")
                .put("extraSecret", "hidden");
        var appStep = new AgentTasks.StepView(
                UUID.randomUUID(), 0, "open_application",
                JSON.createObjectNode().put("appKey", "notepad"), null, "SUCCEEDED",
                UUID.randomUUID(), "TRUSTED_SCOPE", null, null, now, now);
        var appTool = new ToolHistory.View(
                appStep.requestId(), UUID.randomUUID(), "Windows PC", "open_application",
                JSON.createObjectNode().put("appKey", "notepad"), "MEDIUM", ToolState.SUCCEEDED, null, now, now,
                null, new ToolHistory.Execution(now, now, now, openAppOutput), true, null);

        JsonNode savedApp = AgentTasks.safeResult(appStep, appTool);
        assertEquals(4321L, savedApp.path("processId").asLong());
        assertFalse(savedApp.has("appKey"));
        assertFalse(savedApp.has("started"));
        // the short application name is kept on purpose so a follow-up like "đóng nó đi" can name it
        assertTrue(savedApp.has("name"));
        assertFalse(savedApp.has("extraSecret"));
    }

    private static ObjectNode diskNode(String drive, long totalBytes, long usableBytes, long usedBytes, double usedPercent) {
        ObjectNode node = JSON.createObjectNode();
        if (drive != null) node.put("drive", drive);
        node.put("totalBytes", totalBytes);
        node.put("usableBytes", usableBytes);
        node.put("usedBytes", usedBytes);
        node.put("usedPercent", usedPercent);
        return node;
    }
}
