package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** The Server names which rule refused an Agent receipt before it closes the socket with 1008. */
class ReceiptRejectionReasonTest {
    private final UUID id = UUID.randomUUID(), device = UUID.randomUUID(), connection = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();
    private final ToolRequestStore store = mock(ToolRequestStore.class);
    private final ToolResults results = new ToolResults(store, AgentProtocol.mapper(), mock(ToolHistory.class));

    private void running(String tool) {
        var view = new ToolHistory.View(id, device, "synthetic", tool, AgentProtocol.mapper().createObjectNode(), "LOW",
                ToolState.RUNNING, null, now, now, null, new ToolHistory.Execution(now, now, null, null), true, null);
        when(store.lock(id)).thenReturn(Optional.of(new ToolRequestStore.Row(UUID.randomUUID(), null, connection, now.plusSeconds(30), null, view)));
        when(store.now()).thenReturn(now);
    }

    @Test
    void oversizedWindowListIsNamedWithItsShapeButNotItsText() {
        running("list_open_windows");
        var out = AgentProtocol.mapper().createObjectNode().put("count", 1);
        out.putArray("windows").addObject().put("app", "msedge").put("title", "Bài viết bí mật " + "x".repeat(70));
        var rejection = results.rejection(device, connection, new ToolProtocol.Result(id, new ToolProtocol.Output(out), null));
        assertEquals("OUTPUT_INVALID", rejection.code());
        assertEquals("list_open_windows", rejection.toolCode());
        assertTrue(rejection.shape().contains("title:str(86)"), rejection.shape());
        assertFalse(rejection.shape().contains("bí mật"));
        verify(store, never()).finish(any(), any(), any(), any(), any());
        assertFalse(results.receive(device, connection, new ToolProtocol.Result(id, new ToolProtocol.Output(out), null)));
    }

    @Test
    void identityFailuresKeepDistinctCodes() {
        when(store.lock(id)).thenReturn(Optional.empty());
        assertEquals("UNKNOWN_REQUEST", results.rejection(device, connection, new ToolProtocol.Accepted(id)).code());
        running("uia_snapshot");
        assertEquals("CONNECTION_MISMATCH", results.rejection(device, UUID.randomUUID(), new ToolProtocol.Accepted(id)).code());
        assertEquals("DEVICE_MISMATCH", results.rejection(UUID.randomUUID(), connection, new ToolProtocol.Accepted(id)).code());
        assertNull(results.rejection(device, connection, new ToolProtocol.Accepted(id)));
    }

    @Test
    void closeReasonFitsTheWebSocketLimit() {
        String reason = dev.jarvis.server.devices.AgentConnections.closeReason("RECEIPT_REJECTED OUTPUT_INVALID " + "window_input_action".repeat(10));
        assertTrue(reason.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 123);
        assertTrue(reason.startsWith("RECEIPT_REJECTED OUTPUT_INVALID"));
    }
}
