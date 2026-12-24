package dev.jarvis.server.tools;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PersonalTabPolicyTest {
    @Test void requiresCurrentDeviceConnectionPermissionAndInteractiveApproval() {
        var registry=mock(ToolRegistry.class);
        var permissions=mock(ToolPermissions.class);
        var agents=mock(AgentConnections.class);
        var policy=new ToolPolicy(registry,permissions,agents,null);
        var owner=UUID.randomUUID();
        var device=UUID.randomUUID();
        var json=AgentProtocol.mapper();
        String code="personal_tab";
        var id=UUID.randomUUID();
        var tool=new ToolRegistry.Tool(id,code,"tab","",ToolCatalog.get(code).inputSchema(),"MEDIUM",true,json.createArrayNode(),20);
        when(registry.find(code)).thenReturn(Optional.of(tool));
        var args=json.createObjectNode().put("browser","brave").put("action","pause");
        when(permissions.device(owner,device,true)).thenReturn(ToolPermissions.DeviceAccess.REVOKED,ToolPermissions.DeviceAccess.ACTIVE);
        when(agents.online(device)).thenReturn(true);
        assertEquals(ToolPolicy.Denial.DEVICE_REVOKED,policy.evaluate(owner,device,code,args,true).denial());
        assertEquals(ToolPolicy.Denial.AGENT_UNSUPPORTED,policy.evaluate(owner,device,code,args,true).denial());
        when(agents.toolConnection(device,code)).thenReturn(UUID.randomUUID());
        assertEquals(ToolPolicy.Denial.PERMISSION_REQUIRED,policy.evaluate(owner,device,code,args,true).denial());
        when(permissions.allowed(device,id)).thenReturn(true);
        assertEquals(ToolPolicy.Outcome.REQUIRE_APPROVAL,policy.evaluate(owner,device,code,args,true).outcome());
        assertFalse(AutomaticScope.valid(code,json.createObjectNode()));
    }
}
