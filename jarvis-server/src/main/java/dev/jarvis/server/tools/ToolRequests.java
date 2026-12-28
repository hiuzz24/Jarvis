package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class ToolRequests {
    private final ToolRequestStore store;
    private InputPermitRegistry inputPermits;
    @org.springframework.beans.factory.annotation.Autowired
    void inputPermits(InputPermitRegistry registry) { this.inputPermits=registry; }
    private LargePayloadStore payloadStore;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void payloadStore(LargePayloadStore store) { this.payloadStore = store; }
    private final ToolPolicy policy;
    private final AiAutoApprovalSettings aiAutoSettings;
    private dev.jarvis.server.devices.AgentConnections agents;
    private DeviceExecutionFence executionFence;

    @org.springframework.beans.factory.annotation.Autowired
    void agentConnections(dev.jarvis.server.devices.AgentConnections agents) {
        this.agents = agents;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void executionFence(DeviceExecutionFence executionFence) {
        this.executionFence = executionFence;
    }

    public boolean readyToContinue(UUID device) {
        return device != null && agents != null && agents.online(device)
                && executionFence != null && !hasPendingUncertainOnDevice(device);
    }

    public boolean hasPendingUncertainOnDevice(UUID deviceId) {
        if (deviceId == null) return false;
        if (executionFence != null && executionFence.hasPendingUncertain(deviceId)) {
            return true;
        }
        return store.hasOtherRunningOnDevice(deviceId, null);
    }

    public boolean nativeBrowserEnabled(UUID owner, UUID device) {
        return policy.nativeBrowserEnabled(owner,device);
    }

    public java.util.List<String> connectedBrowsers(UUID device) {
        return agents == null || device == null ? java.util.List.of() : agents.connectedBrowsers(device);
    }

    ToolRequests(ToolRequestStore store, ToolPolicy policy, AiAutoApprovalSettings aiAutoSettings) {
        this.store = store;
        this.policy = policy;
        this.aiAutoSettings = aiAutoSettings;
    }

    @Transactional
    public ToolHistory.View create(UUID owner, UUID key, UUID device, String code, JsonNode arguments) {
        var result = request(owner, key, device, code, arguments, TrustSource.DIRECT, null);
        if (result.request() == null) {
            throw ToolPolicy.Denial.valueOf(result.errorCode()).exception();
        }
        return result.request();
    }

    @Transactional
    public Proposal propose(UUID owner, UUID key, UUID device, String code, JsonNode arguments, boolean directIntent) {
        return propose(owner, key, device, code, arguments,
                directIntent ? TrustSource.DIRECT : TrustSource.NONE, null);
    }

    @Transactional
    public Proposal propose(UUID owner, UUID key, UUID device, String code, JsonNode arguments,
                            TrustSource trustSource, String verifiedTabUrl) {
        // Only the explicit Owner endpoint (create) can request local window assistance.
        if ("vision_counter".equals(code) || "window_assist".equals(code)) return new Proposal(null,"UNKNOWN_TOOL");
        return request(owner, key, device, code, arguments, trustSource, verifiedTabUrl);
    }

    /** Validate an entire native batch before creating any executable request. Policy still rechecks at dispatch. */
    public String validateProposal(UUID owner, UUID device, String code, JsonNode arguments) {
        if ("vision_counter".equals(code) || "window_assist".equals(code)) return "UNKNOWN_TOOL";
        var decision = policy.evaluate(owner, device, code, arguments, false);
        return decision.outcome() == ToolPolicy.Outcome.DENY ? decision.denial().name() : null;
    }

    /** Whether the Owner allows this tool on this device, before any exact target is known. Grants nothing. */
    public boolean permitted(UUID owner, UUID device, String code) {
        return policy.permitted(owner, device, code);
    }

    private Proposal request(UUID owner, UUID key, UUID device, String code, JsonNode arguments,
                             TrustSource trustSource, String verifiedTabUrl) {
        store.lockOwner(owner);
        var previous = store.replay(owner, key);
        if (previous.isPresent()) {
            var view = previous.get().view();
            if (!device.equals(view.deviceId()) || !code.equals(view.toolCode()) || !arguments.equals(view.arguments())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key is bound to another request.");
            }
            return new Proposal(view, null);
        }
        boolean lockDevice = trustSource == TrustSource.DIRECT;
        var decision = policy.evaluate(owner, device, code, arguments, lockDevice);
        if (decision.outcome() == ToolPolicy.Outcome.DENY) {
            return new Proposal(null, decision.denial().name());
        }
        UUID grant = null;
        boolean aiAuto = false;
        if (trustSource == TrustSource.DIRECT) {
            grant = decision.grant();
        } else if (trustSource == TrustSource.AI_AUTO
                && aiAutoEligible(owner, device, code, arguments, decision, verifiedTabUrl)) {
            grant = AiAutoApproval.GRANT_ID;
            aiAuto = true;
        }
        UUID id = store.create(owner, device, decision.tool().id(), key, arguments, grant, aiAuto, decision.application());
        if (grant == null) {
            store.openApproval(id, store.now().plusSeconds(120));
        }
        return new Proposal(store.view(owner, id), null);
    }

    private boolean aiAutoEligible(UUID owner, UUID device, String code, JsonNode arguments,
                                   ToolPolicy.Decision decision, String verifiedTabUrl) {
        if (!aiAutoSettings.isEnabled(device)) {
            return false;
        }
        if (!AiAutoApproval.allows(code, verifiedTabUrl, arguments)) {
            return false;
        }
        if (dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION.equals(code))
            return inputPermits!=null&&inputPermits.routineFor(owner,device,arguments);
        if ("window_vision_read".equals(code))
            return payloadStore != null && payloadStore.visionAuthorizedFor(owner, device, arguments);
        if (!"browser_read_page".equals(code) && decision.tool() != null
                && "HIGH".equals(decision.tool().riskLevel())) {
            return false;
        }
        if ("open_application".equals(code) && AiAutoApproval.safeBuiltInApplication(arguments)) return true;
        if ("open_application".equals(code) || "close_application".equals(code)) {
            return arguments != null
                    && arguments.has("applicationId")
                    && arguments.has("fingerprint")
                    && decision.application() != null
                    && (decision.application().autoEligible() || AiAutoApproval.routineLaunch(code, decision.application()));
        }
        return true;
    }

    public enum TrustSource {
        DIRECT, AI_AUTO, NONE
    }

    public record Proposal(ToolHistory.View request, String errorCode) {
    }

    @Transactional
    public boolean cancelTaskStep(UUID owner, UUID id) {
        return cancel(owner, id, false);
    }

    /** Only an explicit Owner Stop uses the low-latency route. Normal cancellation stays after commit. */
    public void interruptDrive(UUID owner, UUID device, UUID turn) {
        if (agents != null) agents.interruptDrive(owner,device,turn);
    }

    public void clearPointer(UUID owner, UUID device) {
        if (agents == null || owner == null || device == null) return;
        Runnable send = () -> agents.clearPointer(owner, device);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { send.run(); }
                    });
        } else {
            send.run();
        }
    }

    public void clearPointerNow(UUID owner, UUID device) {
        if (agents != null && owner != null && device != null) agents.clearPointer(owner, device);
    }

    /** Native runs fence subsequent calls and cooperatively cancel an already dispatched operation. */
    @Transactional
    public boolean cancelRunStep(UUID owner, UUID id) {
        return cancel(owner, id, true);
    }

    private static final org.slf4j.Logger STOP_LOG = org.slf4j.LoggerFactory.getLogger("dev.jarvis.server.stop");

    private boolean cancel(UUID owner, UUID id, boolean nativeRun) {
        store.lockOwner(owner);
        var row = store.lock(id).filter(item -> owner.equals(item.owner())).orElseThrow();
        boolean dispatched = row.view().execution() != null && row.view().execution().dispatchedAt() != null;
        STOP_LOG.info("NEXA STOP_CANCEL request={} tool={} status={} dispatched={} nativeRun={} cancelFrame={}",
                id, row.view().toolCode(), row.view().status(), dispatched, nativeRun,
                row.view().status() == ToolState.RUNNING && dispatched && nativeRun ? "AFTER_COMMIT"
                        : "NOT_SENT_" + row.view().status());
        switch (row.view().status()) {
            case PENDING_APPROVAL -> store.decide(row, ApprovalDecision.DENIED, store.now());
            case QUEUED -> store.stopQueued(row, ToolState.CANCELLED, "TASK_CANCELLED");
            case RUNNING -> {
                if (row.view().execution().dispatchedAt() != null) {
                    if (!nativeRun) return false;
                    // Mark per-device handoff fence BEFORE committing UNCERTAIN / sending Cancel.
                    // Never allow a steered run to dispatch physical input until Agent confirms halt or disconnects.
                    if (executionFence != null) {
                        executionFence.markPendingCancel(row.view().deviceId(), row.view().id(), row.connection());
                    }
                    // The OS effect may already have occurred. Never report rollback or replay this request.
                    store.finish(row, ToolState.UNCERTAIN, "TASK_CANCELLED", null, store.now());
                    cancelAfterCommit(row);
                    return false;
                }
                store.finish(row, ToolState.CANCELLED, "TASK_CANCELLED", null, store.now());
            }
            case UNCERTAIN -> { if (nativeRun) return false; }
            default -> { }
        }
        return true;
    }

    /** Revoke a completed read's bounded local observer without changing its historical receipt. */
    @Transactional
    public void cancelObservationLease(UUID owner,UUID requestId) {
        store.lockOwner(owner);
        var row=store.lock(requestId).filter(v->owner.equals(v.owner())).orElse(null);
        if(row==null || !"window_vision_read".equals(row.view().toolCode()) || row.view().arguments().path("observe_ms").asInt(0)<=0
                || row.connection()==null || row.view().execution()==null || row.view().execution().dispatchedAt()==null)return;
        cancelAfterCommit(row);
    }

    public void cancelOverlay(UUID device, UUID requestId) {
        if (device == null || requestId == null || agents == null) return;
        Runnable send = () -> {
            UUID conn = agents.toolConnection(device, dev.jarvis.shared.protocol.ToolCatalog.SCREEN_ANNOTATE);
            if (conn == null) return;
            try {
                agents.sendTool(device, conn, new dev.jarvis.shared.protocol.ToolProtocol.Cancel(requestId));
            } catch (java.io.IOException disconnected) {
                // Agent disconnect clears overlay locally.
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { send.run(); }
                    });
        } else {
            send.run();
        }
    }

    private void cancelAfterCommit(ToolRequestStore.Row row) {
        Runnable send = () -> {
            try {
                boolean sent = agents != null && agents.sendTool(row.view().deviceId(), row.connection(),
                        new dev.jarvis.shared.protocol.ToolProtocol.Cancel(row.view().id()));
                STOP_LOG.info("NEXA STOP_CANCEL_SENT request={} sent={}{}", row.view().id(), sent,
                        sent ? "" : " reason=CONNECTION_NOT_CURRENT");
            } catch (java.io.IOException disconnected) {
                // The durable uncertain outcome is already committed; no blind retry.
                STOP_LOG.warn("NEXA STOP_CANCEL_SENT request={} sent=false reason=SOCKET_CLOSED", row.view().id());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { send.run(); }
                    });
        } else {
            send.run();
        }
    }
}
