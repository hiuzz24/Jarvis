package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WindowAssistPolicyTest {
    @Test void alwaysManualEvenWithGlobalAutomationEnabled() {
        var json=AgentProtocol.mapper();
        var arguments=json.createObjectNode().put("action","focus_editor").put("query","Word");
        assertFalse(ToolPermissions.defaultAllowed("window_assist",false));
        assertFalse(AiAutoApproval.allows("window_assist",null));
        assertFalse(AutomaticScope.matches("window_assist",json.createObjectNode(),arguments));
        var requests=new ToolRequests(null,null,null);
        for (var source:ToolRequests.TrustSource.values())
            assertEquals("UNKNOWN_TOOL",requests.propose(null,null,null,"window_assist",arguments,source,null).errorCode());
        var view=mock(ToolHistory.View.class);
        when(view.toolCode()).thenReturn("window_assist");
        when(view.arguments()).thenReturn(arguments);
        var result=json.createObjectNode().put("focused",false).put("documents",1);
        assertEquals("FOCUS_NOT_CONFIRMED",ToolResults.resultFailure(view,result));
        assertNull(ToolResults.resultFailure(view,result.put("focused",true)));
        arguments.put("action","inspect");
        assertNull(ToolResults.resultFailure(view,result.put("focused",false)));
    }
}
