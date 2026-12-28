package dev.jarvis.server.tools;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ToolCancellationFenceTest {
    private final ToolRequestStore store = mock(ToolRequestStore.class);
    private final ToolPolicy policy = mock(ToolPolicy.class);
    private final AgentConnections agents = mock(AgentConnections.class);
    private final UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), id = UUID.randomUUID();
    private final UUID connection = UUID.randomUUID(), grant = UUID.randomUUID();
    private final OffsetDateTime now = OffsetDateTime.now();
    private final AiAutoApprovalSettings settings = mock(AiAutoApprovalSettings.class);

    private ToolRequestStore.Row row(ToolState status, boolean dispatched) {
        var execution = status == ToolState.RUNNING || status == ToolState.UNCERTAIN
                ? new ToolHistory.Execution(dispatched ? now : null, null, null, null) : null;
        var view = new ToolHistory.View(id, device, "fixture", "get_system_metrics",
                AgentProtocol.mapper().createObjectNode(), "LOW", status, null, now, now,
                null, execution, true, null);
        return new ToolRequestStore.Row(owner, now.plusSeconds(10), connection, now.plusSeconds(20), grant, view);
    }

    private ToolRequests requests(ToolRequestStore.Row row) {
        when(store.lock(id)).thenReturn(Optional.of(row));
        when(store.now()).thenReturn(now);
        var requests = new ToolRequests(store, policy, settings);
        requests.agentConnections(agents);
        return requests;
    }

    @Test
    void dispatchedCancellationCommitsUnknownBeforeExactConnectionCancelAndNeverRetries() throws Exception {
        var row = row(ToolState.RUNNING, true);
        var requests = requests(row);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertFalse(requests.cancelRunStep(owner, id));
            verify(store).finish(row, ToolState.UNCERTAIN, "TASK_CANCELLED", null, now);
            verifyNoInteractions(agents);
            var callbacks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, callbacks.size());
            callbacks.forEach(callback -> callback.afterCommit());
            verify(agents).sendTool(device, connection, new ToolProtocol.Cancel(id));
            var order = inOrder(store);
            order.verify(store).lockOwner(owner);
            order.verify(store).lock(id);
            when(store.lock(id)).thenReturn(Optional.of(row(ToolState.UNCERTAIN, true)));
            assertFalse(requests.cancelRunStep(owner, id));
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void legacyCancellationKeepsItsExistingDispatchedBehavior() {
        var running = row(ToolState.RUNNING, true);
        assertFalse(requests(running).cancelTaskStep(owner, id));
        verify(store, never()).finish(any(), any(), any(), any(), any());
        verifyNoInteractions(agents);
    }

    @Test
    void rollbackDoesNotSendCancellationAndWrongOwnerCannotCancel() throws Exception {
        var row = row(ToolState.RUNNING, true);
        var requests = requests(row);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertFalse(requests.cancelRunStep(owner, id));
            TransactionSynchronizationManager.getSynchronizations().forEach(callback -> callback.afterCompletion(1));
            verifyNoInteractions(agents);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThrows(java.util.NoSuchElementException.class, () -> requests.cancelRunStep(UUID.randomUUID(), id));
        verifyNoInteractions(agents);
    }

    @Test
    void undispatchedCancellationIsSafeAndDoesNotSendAgentCommand() {
        var row = row(ToolState.RUNNING, false);
        assertTrue(requests(row).cancelRunStep(owner, id));
        verify(store).finish(row, ToolState.CANCELLED, "TASK_CANCELLED", null, now);
        verifyNoInteractions(agents);
    }

    @Test
    void durableRunFenceBlocksBothClaimAndFinalDispatchEvenWhenPolicyAllows() throws Exception {
        var dispatcher = new ToolDispatcher(store, policy, mock(ApprovalService.class), mock(ToolResults.class),
                agents, mock(PlatformTransactionManager.class), settings);
        var guard = mock(ToolExecutionGuard.class);
        dispatcher.executionGuards(List.of(guard));
        when(store.owner(id)).thenReturn(Optional.of(owner));
        var queued = row(ToolState.QUEUED, false);
        when(store.lock(id)).thenReturn(Optional.of(queued));
        when(store.now()).thenReturn(now);
        assertNull(dispatcher.claim(id));
        verify(store).stopQueued(queued, ToolState.CANCELLED, "RUN_FENCE_REJECTED");
        verify(store, never()).claim(any(), any(), any(), any());
        verify(guard).allows(id, owner, device, "get_system_metrics", queued.view().arguments());
        var running = row(ToolState.RUNNING, false);
        when(store.lock(id)).thenReturn(Optional.of(running));
        var tool = new ToolRegistry.Tool(UUID.randomUUID(), "get_system_metrics", "fixture", "fixture",
                AgentProtocol.mapper().createObjectNode(), "LOW", true, AgentProtocol.mapper().createArrayNode(), 15);
        when(policy.evaluate(owner, device, "get_system_metrics", running.view().arguments(), true))
                .thenReturn(new ToolPolicy.Decision(ToolPolicy.Outcome.TRUSTED, tool, connection, null, grant, null));
        dispatcher.dispatch(running);
        verify(store).finish(running, ToolState.CANCELLED, "RUN_FENCE_REJECTED", null, now);
        verify(agents, never()).sendTool(any(), any(), any());
    }

    @Test
    void staleDispatchedClaimCannotReplaySocketWrite() throws Exception {
        var dispatcher = new ToolDispatcher(store, policy, mock(ApprovalService.class), mock(ToolResults.class),
                agents, mock(PlatformTransactionManager.class), settings);
        var dispatched = row(ToolState.RUNNING, true);
        when(store.lock(id)).thenReturn(Optional.of(dispatched));
        dispatcher.dispatch(row(ToolState.RUNNING, false));
        verifyNoInteractions(agents);
        verify(store, never()).dispatched(any(), any());
        verify(store, never()).finish(any(), any(), any(), any(), any());
    }

    @Test
    void lateResultForCancelledDispatchedRequestCannotOverwriteLedger() {
        var row = row(ToolState.UNCERTAIN, true);
        when(store.lock(id)).thenReturn(Optional.of(row));
        var results = new ToolResults(store, AgentProtocol.mapper(), mock(ToolHistory.class));
        assertTrue(results.receive(device, connection, new ToolProtocol.Result(id, null, ToolProtocol.Error.CANCELLED)));
        assertFalse(results.receive(UUID.randomUUID(), connection, new ToolProtocol.Accepted(id)));
        assertFalse(results.receive(device, UUID.randomUUID(), new ToolProtocol.Accepted(id)));
        verify(store, never()).finish(any(), any(), any(), any(), any());
        verify(store, never()).accepted(any(), any());
    }

    @Test
    void staleRunCannotApproveHighActionButOwnerMayStillDenyIt() {
        UUID approvalId = UUID.randomUUID();
        var approval = new ToolHistory.Approval(approvalId, ApprovalDecision.PENDING, now.plusSeconds(60), null);
        var view = new ToolHistory.View(id, device, "fixture", "lock_screen",
                AgentProtocol.mapper().createObjectNode(), "HIGH", ToolState.PENDING_APPROVAL,
                null, now, now, approval, null, false, null);
        var pending = new ToolRequestStore.Row(owner, null, null, null, null, view);
        when(store.requestForApproval(owner, approvalId)).thenReturn(Optional.of(id));
        when(store.lock(id)).thenReturn(Optional.of(pending));
        when(store.now()).thenReturn(now);
        var guard = mock(ToolExecutionGuard.class);
        var approvals = new ApprovalService(store, mock(ToolPermissions.class), policy);
        approvals.executionGuards(List.of(guard));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> approvals.decide(owner, approvalId, true));
        verify(store, never()).decide(any(), eq(ApprovalDecision.APPROVED), any());
        approvals.decide(owner, approvalId, false);
        verify(store).decide(pending, ApprovalDecision.DENIED, now);
        verify(guard, times(1)).allows(id, owner, device, "lock_screen", view.arguments());
    }

    @Test
    void pendingCancellationDeniesApprovalAndQueuedCancellationNeverCreatesExecution() {
        var pending = row(ToolState.PENDING_APPROVAL, false);
        assertTrue(requests(pending).cancelRunStep(owner, id));
        verify(store).decide(pending, ApprovalDecision.DENIED, now);
        var queued = row(ToolState.QUEUED, false);
        assertTrue(requests(queued).cancelRunStep(owner, id));
        verify(store).stopQueued(queued, ToolState.CANCELLED, "TASK_CANCELLED");
        verifyNoInteractions(agents);
        verify(store, never()).claim(any(), any(), any(), any());
    }

    @Test
    void policyRevokeStillBlocksDispatchWhenRunFenceAllows() throws Exception {
        var dispatcher = new ToolDispatcher(store, policy, mock(ApprovalService.class), mock(ToolResults.class),
                agents, mock(PlatformTransactionManager.class), settings);
        dispatcher.executionGuards(List.of((request, currentOwner, currentDevice, code, args) -> true));
        var running = row(ToolState.RUNNING, false);
        when(store.lock(id)).thenReturn(Optional.of(running));
        when(store.now()).thenReturn(now);
        when(policy.evaluate(owner, device, "get_system_metrics", running.view().arguments(), true))
                .thenReturn(ToolPolicy.Decision.deny(ToolPolicy.Denial.DEVICE_REVOKED));
        dispatcher.dispatch(running);
        verify(store).finish(running, ToolState.CANCELLED, "DEVICE_REVOKED", null, now);
        verifyNoInteractions(agents);
    }

    @Test
    void fullBatchValidationChecksPolicyWithoutCreatingAnyRequestOrApproval() {
        var args = AgentProtocol.mapper().createObjectNode();
        when(policy.evaluate(owner, device, "get_system_metrics", args, false))
                .thenReturn(ToolPolicy.Decision.deny(ToolPolicy.Denial.PERMISSION_REQUIRED));
        var requests = new ToolRequests(store, policy, settings);
        assertEquals("PERMISSION_REQUIRED", requests.validateProposal(owner, device, "get_system_metrics", args));
        assertEquals("UNKNOWN_TOOL", requests.validateProposal(owner, device, "window_assist", args));
        verifyNoInteractions(store);
    }

    @Test void onlyTheAcceptedInputOnTheBoundConnectionCanAnnotateAnUncertainRequest() {
        var results=new ToolResults(store,AgentProtocol.mapper(),mock(ToolHistory.class));
        var progress=dev.jarvis.shared.protocol.InputInterruption.text(2,true);
        var frame=new ToolProtocol.Result(id,null,ToolProtocol.Error.CANCELLED,progress);
        var args=AgentProtocol.mapper().createObjectNode().put("action","type").put("text","🦊zx");
        var row=interruptedRow(args,now);
        when(store.lock(id)).thenReturn(Optional.of(row));
        assertFalse(results.receive(UUID.randomUUID(),connection,frame));
        assertFalse(results.receive(device,UUID.randomUUID(),frame));
        assertFalse(results.receive(device,connection,new ToolProtocol.Result(id,null,ToolProtocol.Error.CANCELLED,
                dev.jarvis.shared.protocol.InputInterruption.text(4,true))));
        when(store.lock(id)).thenReturn(Optional.of(interruptedRow(args,null)));
        assertFalse(results.receive(device,connection,frame));
        when(store.lock(id)).thenReturn(Optional.of(interruptedRow(args.deepCopy().put("action","drag"),now)));
        assertFalse(results.receive(device,connection,frame));
        verify(store,never()).recordInterruption(any(),any());
        when(store.lock(id)).thenReturn(Optional.of(row));
        assertTrue(results.receive(device,connection,frame));
        verify(store).recordInterruption(eq(row),argThat(out->out.size()==4 && "UNKNOWN".equals(out.path("status").asText())
                && "NONE".equals(out.path("verification").asText()) && out.path("interruption").equals(progress)
                && !out.toString().contains("🦊")));
        verify(store,never()).finish(any(),any(),any(),any(),any());
    }

    private ToolRequestStore.Row interruptedRow(com.fasterxml.jackson.databind.JsonNode args, OffsetDateTime accepted) {
        var view=new ToolHistory.View(id,device,"fixture","window_input_action",args,"LOW",ToolState.UNCERTAIN,
                "CONNECTION_LOST",now,now,null,new ToolHistory.Execution(now,accepted,now,null),true,null);
        return new ToolRequestStore.Row(owner,now.plusSeconds(10),connection,now.plusSeconds(20),grant,view);
    }

    @Test void onlyReconciledSameSessionHaltsStoreProgressAndNeverReplayOrChangeTheOutcome() {
        var row=interruptedRow(AgentProtocol.mapper().createObjectNode().put("action","drag"),now);
        var fence=mock(DeviceExecutionFence.class);
        var results=new ToolResults(store,AgentProtocol.mapper(),mock(ToolHistory.class));
        results.executionFence(fence);
        var edges=dev.jarvis.shared.protocol.InputInterruption.drag(
                dev.jarvis.shared.protocol.InputInterruption.Edge.YES,dev.jarvis.shared.protocol.InputInterruption.Edge.YES);
        var frame=new ToolProtocol.Halted(List.of(id),java.util.Map.of(id,edges));
        when(store.lock(id)).thenReturn(Optional.of(row));
        when(fence.markReconnectedAgentHalted(device,id,"same")).thenReturn(true);
        results.reconcileHalts(device,"different",frame);
        results.reconcileHalts(UUID.randomUUID(),"same",frame);
        verify(store,never()).recordInterruption(any(),any());
        assertEquals(List.of(id),results.reconcileHalts(device,"same",frame));
        verify(store).recordInterruption(eq(row),argThat(x->x.path("interruption").equals(edges)));
        verify(store,never()).finish(any(),any(),any(),any(),any());
    }
}
