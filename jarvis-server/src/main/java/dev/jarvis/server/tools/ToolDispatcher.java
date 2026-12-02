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
    private final AiAutoApprovalSettings aiAutoSettings;
    private final TransactionTemplate transactions;
    private volatile boolean ready;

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

    @Scheduled(fixedDelay = 250)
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
        var row = store.lock(id).filter(item -> item.view().status() == ToolState.QUEUED).orElse(null);
        if (row == null) {
            return null;
        }
        var now = store.now();
        if (!now.isBefore(row.queueUntil())) {
            store.stopQueued(row, ToolState.EXPIRED, "QUEUE_EXPIRED");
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
        return store.lock(id).orElseThrow();
    }

    void dispatch(ToolRequestStore.Row claim) {
        // Hold the device row lock through the socket write so revoke and permission changes serialize with dispatch.
        var decision = check(claim, true);
        var row = store.lock(claim.view().id()).filter(item -> item.view().status() == ToolState.RUNNING).orElse(null);
        if (row == null) {
            return;
        }
        var now = store.now();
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
        var command = new ToolProtocol.Execute(row.view().id(), row.view().toolCode(),
                ToolCatalog.arguments(row.view().toolCode(), row.view().arguments()),
                row.executionExpires().toInstant().toString());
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
            if (!"browser_read_page".equals(code) && !AiAutoApproval.allows(code, null)) {
                return true;
            }
            if (!"browser_read_page".equals(code) && decision.tool() != null
                    && "HIGH".equals(decision.tool().riskLevel())) {
                return true;
            }
            if (("open_application".equals(code) || "close_application".equals(code))
                    && (decision.application() == null || !decision.application().autoEligible())) {
                return true;
            }
            return false;
        }
        return !row.trustedGrant().equals(decision.grant());
    }
}
