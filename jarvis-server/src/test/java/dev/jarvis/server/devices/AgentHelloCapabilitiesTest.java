package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The real Agent hello (all tools + markers) must always be accepted; 1043 failed here with 36 > 32. */
class AgentHelloCapabilitiesTest {
    @Test void strictWindowScopeCannotDowngradeOnAnOlderConnection() throws Exception {
        var json = AgentProtocol.mapper();
        var start = "2026-12-27T01:00:00Z";
        var id = UUID.randomUUID();
        var ordinary = new ToolProtocol.Execute(id, "uia_snapshot", Map.of("app","reader"), start,
                new ToolProtocol.ExecutionTask(id,start));
        assertFalse(json.writeValueAsString(ordinary).contains("windowAnchor"));
        assertNull(AgentConnections.forCapabilities(ordinary,Set.of()).task());
        assertSame(ordinary,AgentConnections.forCapabilities(ordinary,Set.of(ToolProtocol.TASK_SCOPE_CAPABILITY)));
        for (String anchor : List.of(ToolProtocol.ACQUIRE_WINDOW,"win_1234567890abcdef")) {
            var command = new ToolProtocol.Execute(id,"uia_snapshot",ordinary.arguments(),start,
                    new ToolProtocol.ExecutionTask(id,start,anchor));
            assertNull(AgentConnections.forCapabilities(command,Set.of()));
            assertNull(AgentConnections.forCapabilities(command,Set.of(ToolProtocol.TASK_SCOPE_CAPABILITY)));
            assertNull(AgentConnections.forCapabilities(command,Set.of(ToolProtocol.WINDOW_SCOPE_CAPABILITY)));
            var sent = AgentConnections.forCapabilities(command,Set.of(
                    ToolProtocol.TASK_SCOPE_CAPABILITY,ToolProtocol.WINDOW_SCOPE_CAPABILITY));
            assertEquals(command,json.readValue(json.writeValueAsString(sent),AgentProtocol.Message.class));
        }
        assertThrows(IllegalArgumentException.class,()->new ToolProtocol.ExecutionTask(id,start,"arbitrary"));
    }

    @Test
    void stopTargetsOnlyTheAuthenticatedLiveDriveOnThisSocketAndNeverReplaysIt() throws Exception {
        var device=UUID.randomUUID();
        var owner=UUID.randomUUID();
        var task=UUID.randomUUID();
        var identity=new DeviceStore.Identity(device,owner);
        var devices=org.mockito.Mockito.mock(DeviceStore.class);
        org.mockito.Mockito.when(devices.active(device)).thenReturn(true);
        org.mockito.Mockito.when(devices.hello(identity,"0.0.1","Windows")).thenReturn(true);
        var routes=new AgentConnections(devices, org.mockito.Mockito.mock(dev.jarvis.server.audit.AuditEvents.class),
                org.mockito.Mockito.mock(dev.jarvis.server.tools.ToolResults.class), event -> {});
        var sent=new ArrayList<AgentProtocol.Message>();
        var json=AgentProtocol.mapper();
        var wire=org.mockito.Mockito.mock(org.springframework.web.socket.WebSocketSession.class);
        org.mockito.Mockito.when(wire.isOpen()).thenReturn(true);
        org.mockito.Mockito.when(wire.getId()).thenReturn("trusted");
        org.mockito.Mockito.when(wire.getAttributes()).thenReturn(Map.of(AgentConnections.IDENTITY,identity));
        org.mockito.Mockito.doAnswer(call -> {
            org.springframework.web.socket.TextMessage m=call.getArgument(0);
            sent.add(json.readValue(m.asBytes(),AgentProtocol.Message.class));
            return null;
        }).when(wire).sendMessage(org.mockito.ArgumentMatchers.any());
        routes.afterConnectionEstablished(wire);
        var hello=new AgentProtocol.Hello("0.0.1","Windows",List.of(ToolProtocol.TASK_SCOPE_CAPABILITY,ToolCatalog.WINDOW_INPUT_ACTION));
        routes.handleTextMessage(wire,new org.springframework.web.socket.TextMessage(json.writeValueAsString(hello)));
        var channel=routes.toolConnection(device,ToolCatalog.WINDOW_INPUT_ACTION);
        assertNotNull(channel);
        var now=java.time.Instant.now();
        var drive=new ToolProtocol.Execute(UUID.randomUUID(), ToolCatalog.WINDOW_INPUT_ACTION,
                Map.of("execution_mode","DRIVE"),now.plusSeconds(30).toString(),new ToolProtocol.ExecutionTask(task,now.toString()));
        assertFalse(routes.interruptDrive(owner,device,task));
        assertFalse(routes.sendTool(device,UUID.randomUUID(),drive));
        assertFalse(routes.interruptDrive(owner,device,task));
        assertTrue(routes.sendTool(device,channel,drive));
        assertFalse(routes.interruptDrive(UUID.randomUUID(),device,task));
        assertFalse(routes.interruptDrive(owner,UUID.randomUUID(),task));
        assertFalse(routes.interruptDrive(owner,device,UUID.randomUUID()));
        assertTrue(routes.interruptDrive(owner,device,task));
        assertFalse(routes.interruptDrive(owner,device,task));
        assertEquals(List.of(drive,new ToolProtocol.Cancel(drive.requestId())),sent);
        var next=new ToolProtocol.Execute(UUID.randomUUID(),drive.toolCode(),drive.arguments(),drive.expiresAt(),drive.task());
        assertTrue(routes.sendTool(device,channel,next));
        var reply=new ToolProtocol.Result(next.requestId(),null,ToolProtocol.Error.CANCELLED);
        routes.handleTextMessage(wire,new org.springframework.web.socket.TextMessage(json.writeValueAsString(reply)));
        assertFalse(routes.interruptDrive(owner,device,task));
        for (var unsupported:List.of(
                new ToolProtocol.Execute(UUID.randomUUID(),drive.toolCode(),Map.of("execution_mode","BACKGROUND"),drive.expiresAt(),drive.task()),
                new ToolProtocol.Execute(UUID.randomUUID(),drive.toolCode(),drive.arguments(),now.minusSeconds(2).toString(),
                        new ToolProtocol.ExecutionTask(task,now.minusSeconds(5).toString())),
                new ToolProtocol.Execute(UUID.randomUUID(),drive.toolCode(),drive.arguments(),drive.expiresAt()),
                new ToolProtocol.Execute(UUID.randomUUID(),"uia_snapshot",drive.arguments(),drive.expiresAt(),drive.task()))) {
            assertTrue(routes.sendTool(device,channel,unsupported));
            assertFalse(routes.interruptDrive(owner,device,task));
        }
        assertEquals(1,sent.stream().filter(ToolProtocol.Cancel.class::isInstance).count());
        assertFalse(routes.clearPointer(UUID.randomUUID(),device));
        assertFalse(routes.clearPointer(owner,UUID.randomUUID()));
        assertTrue(routes.clearPointer(owner,device));
        assertEquals(new ToolProtocol.Cancel(ToolCatalog.POINTER_CLEAR_REQUEST_ID),sent.getLast());
    }

    @Test
    void theAgentsOwnCapabilityListIsAcceptedWithRoomToGrow() {
        List<String> capabilities = ToolCatalog.capabilities();
        var hello = new AgentProtocol.Hello("0.0.1", "Windows", capabilities);
        assertEquals(capabilities.size(), hello.capabilities().size());
        assertTrue(capabilities.size() >= 36, "tools and markers: " + capabilities.size());
        assertTrue(capabilities.size() + 8 <= AgentProtocol.MAX_CAPABILITIES,
                "add headroom before the limit is reached: " + capabilities.size());
    }

    @Test
    void stillRejectsAbsurdOrMalformedHellos() {
        var tooMany = new ArrayList<String>();
        for (int i = 0; i <= AgentProtocol.MAX_CAPABILITIES; i++) tooMany.add("tool_" + i);
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", tooMany));
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", List.of("Bad Capability")));
        assertThrows(IllegalArgumentException.class, () -> new AgentProtocol.Hello("0.0.1", "Windows", List.of("x".repeat(33))));
    }
}
