package dev.jarvis.server.tools;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.UUID;

@Component
class ToolDispatcher {

    private final ToolRequestStore store;
    private final ToolPolicy policy;
    private final ApprovalService approvals;
    private final ToolResults results;
    private final AgentConnections agents;
    private InputPermitRegistry inputPermits;
    @org.springframework.beans.factory.annotation.Autowired
    void inputPermits(InputPermitRegistry registry) { this.inputPermits=registry; }
    private LargePayloadStore payloadStore;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void payloadStore(LargePayloadStore store) { this.payloadStore = store; }
    private DeviceExecutionFence executionFence;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void executionFence(DeviceExecutionFence executionFence) { this.executionFence = executionFence; }
    private final AiAutoApprovalSettings aiAutoSettings;
    private final TransactionTemplate transactions;
    private volatile boolean ready;
    private java.util.List<ToolExecutionGuard> guards = java.util.List.of();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void executionGuards(java.util.List<ToolExecutionGuard> guards) {
        this.guards = java.util.List.copyOf(guards);
    }

    private boolean allowed(ToolRequestStore.Row row) {
        var view = row.view();
        return guards.stream().allMatch(guard -> guard.allows(view.id(), row.owner(), view.deviceId(),
                view.toolCode(), view.arguments()));
    }

    ToolDispatcher(ToolRequestStore store, ToolPolicy policy, ApprovalService approvals, ToolResults results,
            AgentConnections agents, PlatformTransactionManager transactionManager,
            AiAutoApprovalSettings aiAutoSettings) {
        this.store = store;
        this.policy = policy;
        this.approvals = approvals;
        this.results = results;
        this.agents = agents;
        this.aiAutoSettings = aiAutoSettings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        results.recover();
        ready = true;
    }

    @Scheduled(fixedDelay = 50) // each tool call waits for this
    void tick() {
        if (!ready) {
            return;
        }
        store.pendingExpiry().forEach(approvals::expire);
        for (UUID id : store.executionExpiry()) {
            var expired = transactions.execute(status -> expireExecution(id));
            if (expired != null) {
                cancel(expired);
            }
        }
        for (UUID id : store.queued()) {
            var claimed = transactions.execute(status -> claim(id));
            if (claimed != null) {
                transactions.executeWithoutResult(status -> dispatch(claimed));
            }
        }
    }

    private ToolRequestStore.Row expireExecution(UUID id) {
        var row = store.lock(id).filter(item -> item.view().status() == ToolState.RUNNING).orElse(null);
        if (row == null) {
            return null;
        }
        var now = store.now();
        if (now.isBefore(row.executionExpires())) {
            return null;
        }
        store.finish(row, ToolState.UNCERTAIN, "RESULT_TIMEOUT", null, now);
        return row;
    }

    ToolRequestStore.Row claim(UUID id) {
        // Run cancellation and creation take the same owner fence before any request lock.
        store.owner(id).ifPresent(store::lockOwner);
        var row = store.lock(id).filter(item -> item.view().status() == ToolState.QUEUED).orElse(null);
        if (row == null) {
            return null;
        }
        var now = store.now();
        if (!allowed(row)) {
            store.stopQueued(row, ToolState.CANCELLED, "RUN_FENCE_REJECTED");
            return null;
        }
        if (!now.isBefore(row.queueUntil())) {
            store.stopQueued(row, ToolState.EXPIRED, "QUEUE_EXPIRED");
            return null;
        }
        if ((executionFence != null && executionFence.hasPendingUncertain(row.view().deviceId()))
                || store.hasOtherRunningOnDevice(row.view().deviceId(), row.view().id())) {
            // Keep QUEUED while waiting for Agent halt confirmation on this device; never overlap physical inputs.
            return null;
        }
        if (row.trustedGrant() == null && (row.view().approval() == null
                || row.view().approval().status() != ApprovalDecision.APPROVED)) {
            store.stopQueued(row, ToolState.CANCELLED, "APPROVAL_REQUIRED");
            return null;
        }
        var decision = check(row, false);
        if (decision.outcome() == ToolPolicy.Outcome.DENY) {
            store.stopQueued(row, ToolState.CANCELLED, decision.denial().name());
            return null;
        }
        if (trustRevoked(row, decision)) {
            store.stopQueued(row, ToolState.CANCELLED, "TRUST_REVOKED");
            return null;
        }
        store.claim(row, decision.connection(), now, now.plusSeconds(decision.tool().timeoutSeconds()));
        // Claim transaction commits the durable barrier BEFORE the separate dispatch transaction writes to the socket.
        if (executionFence != null) executionFence.markPendingCancel(row.view().deviceId(), row.view().id(), decision.connection(),
                agents.haltSession(row.view().deviceId(), decision.connection()));
        return store.lock(id).orElseThrow();
    }

    void dispatch(ToolRequestStore.Row claim) {
        // Owner then device then request is shared with cancellation and permission changes.
        store.lockOwner(claim.owner());
        var decision = check(claim, true);
        var row = store.lock(claim.view().id()).filter(item -> item.view().status() == ToolState.RUNNING).orElse(null);
        if (row == null) {
            return;
        }
        // A stale dispatcher claim never replays an execution already written to the socket.
        if (row.view().execution() != null && row.view().execution().dispatchedAt() != null) return;
        var now = store.now();
        if (!allowed(row)) {
            store.finish(row, ToolState.CANCELLED, "RUN_FENCE_REJECTED", null, now);
            return;
        }
        if (decision.outcome() == ToolPolicy.Outcome.DENY) {
            store.finish(row, ToolState.CANCELLED, decision.denial().name(), null, now);
            return;
        }
        if (trustRevoked(row, decision)) {
            store.finish(row, ToolState.CANCELLED, "TRUST_REVOKED", null, now);
            return;
        }
        if (!row.connection().equals(decision.connection()) || !now.isBefore(row.executionExpires())) {
            store.finish(row, ToolState.CANCELLED, "DISPATCH_UNAVAILABLE", null, now);
            return;
        }
        if ((executionFence != null && executionFence.hasPendingOtherThan(row.view().deviceId(), row.view().id()))
                || store.hasOtherRunningOnDevice(row.view().deviceId(), row.view().id())) {
            store.finish(row, ToolState.CANCELLED, "DEVICE_EXECUTION_FENCED", null, now);
            return;
        }
        var scopes=guards.stream().flatMap(guard->guard.executionTask(row.view().id()).stream()).distinct().toList();
        if(scopes.size()>1){store.finish(row,ToolState.CANCELLED,"TASK_SCOPE_CONFLICT",null,now);return;}
        var task=scopes.isEmpty()?new ToolProtocol.ExecutionTask(row.view().id(),row.view().createdAt().toInstant().toString()):scopes.getFirst();
        var command = new ToolProtocol.Execute(row.view().id(), row.view().toolCode(),
                ToolCatalog.arguments(row.view().toolCode(), row.view().arguments()),
                row.executionExpires().toInstant().toString(),task);
        try {
            long started = System.nanoTime();
            if (agents.sendTool(row.view().deviceId(), row.connection(), command)) {
                store.dispatched(row, now);
                if (ToolCatalog.browserTask(row.view().toolCode())) org.slf4j.LoggerFactory.getLogger(ToolDispatcher.class)
                        .info("Browser request {} socketDispatchMs={}", row.view().id(), (System.nanoTime()-started)/1_000_000);
            } else {
                store.finish(row, ToolState.CANCELLED, "DISPATCH_UNAVAILABLE", null, now);
            }
        } catch (IOException transportFailure) {
            store.finish(row, ToolState.UNCERTAIN, "DISPATCH_IO", null, store.now());
        }
    }

    private ToolPolicy.Decision check(ToolRequestStore.Row row, boolean lockDevice) {
        var view = row.view();
        return policy.evaluate(row.owner(), view.deviceId(), view.toolCode(), view.arguments(), lockDevice);
    }

    private void cancel(ToolRequestStore.Row row) {
        try {
            agents.sendTool(row.view().deviceId(), row.connection(), new ToolProtocol.Cancel(row.view().id()));
        } catch (IOException disconnected) {
            // The uncertain outcome is already committed.
        }
    }

    boolean trustRevoked(ToolRequestStore.Row row, ToolPolicy.Decision decision) {
        if (row.trustedGrant() == null) {
            return false;
        }
        if (AiAutoApproval.isAiAutoGrant(row.trustedGrant())) {
            String code = row.view().toolCode();
            if (!aiAutoSettings.isEnabled(row.view().deviceId())) {
                return true;
            }
            if (!"browser_read_page".equals(code) && !AiAutoApproval.allows(code, null, row.view().arguments())) {
                return true;
            }
            if (dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION.equals(code))
                return inputPermits==null||!inputPermits.routineFor(row.owner(),row.view().deviceId(),row.view().arguments());
            if ("window_vision_read".equals(code))
                return payloadStore == null || !payloadStore.visionAuthorizedFor(row.owner(), row.view().deviceId(), row.view().arguments());
            if (!"browser_read_page".equals(code) && decision.tool() != null
                    && "HIGH".equals(decision.tool().riskLevel())) {
                return true;
            }
            if (("open_application".equals(code) || "close_application".equals(code))
                    && !("open_application".equals(code) && AiAutoApproval.safeBuiltInApplication(row.view().arguments()))
                    && !AiAutoApproval.routineLaunch(code, decision.application())
                    && (decision.application() == null || !decision.application().autoEligible())) {
                return true;
            }
            return false;
        }
        return !row.trustedGrant().equals(decision.grant());
    }
}
