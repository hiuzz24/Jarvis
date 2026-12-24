package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VisionApprovalTest {
    @Test void neverFromPlannerOrTrustedScope(){
        var code="vision_counter";
        var args=AgentProtocol.mapper().createObjectNode().put("action","increment").put("session","b".repeat(32));
        assertFalse(ToolPermissions.defaultAllowed(code,false));
        assertFalse(AiAutoApproval.allows(code,null));
        assertFalse(AutomaticScope.matches(code,AgentProtocol.mapper().createObjectNode(),args));
        var requests=new ToolRequests(null,null,null);
        for (var source:ToolRequests.TrustSource.values())
            assertEquals("UNKNOWN_TOOL",requests.propose(null,null,null,code,args,source,null).errorCode());
        var view=mock(ToolHistory.View.class);
        when(view.toolCode()).thenReturn(code);
        when(view.arguments()).thenReturn(args);
        var receipt=AgentProtocol.mapper().createObjectNode().put("count",0);
        assertEquals("COUNTER_NOT_VERIFIED",ToolResults.resultFailure(view,receipt));
        assertNull(ToolResults.resultFailure(view,receipt.put("count",1)));
    }

    @Test void decisionIsOwnerScopedAndFinal(){
        for (boolean allow:new boolean[]{false,true}) {
            var owner=UUID.randomUUID();
            var decisionId=UUID.randomUUID();
            var request=UUID.randomUUID();
            var store=mock(ToolRequestStore.class);
            var row=mock(ToolRequestStore.Row.class);
            var view=mock(ToolHistory.View.class);
            var now=OffsetDateTime.now();
            when(store.requestForApproval(owner,decisionId)).thenReturn(Optional.of(request));
            when(store.lock(request)).thenReturn(Optional.of(row));
            when(row.view()).thenReturn(view);
            when(view.toolCode()).thenReturn("vision_counter");
            when(view.status()).thenReturn(ToolState.PENDING_APPROVAL);
            when(view.approval()).thenReturn(new ToolHistory.Approval(decisionId,ApprovalDecision.PENDING,now.plusSeconds(15),null));
            when(store.now()).thenReturn(now);
            var approvals=new ApprovalService(store,null,null);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    ()->approvals.decide(UUID.randomUUID(),decisionId,true));
            approvals.decide(owner,decisionId,allow);
            var decision=allow?ApprovalDecision.APPROVED:ApprovalDecision.DENIED;
            verify(store).decide(row,decision,now);
            when(view.approval()).thenReturn(new ToolHistory.Approval(decisionId,decision,now.plusSeconds(15),now));
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    ()->approvals.decide(owner,decisionId,true));
            verify(store,times(1)).decide(any(),any(),any());
        }
    }
}
