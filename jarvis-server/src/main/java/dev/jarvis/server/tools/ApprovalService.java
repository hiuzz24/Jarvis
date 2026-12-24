package dev.jarvis.server.tools;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
class ApprovalService {

    private final ToolRequestStore store;

    private final ToolPermissions permissions;
    private final ToolPolicy policy;
    private java.util.List<ToolExecutionGuard> guards = java.util.List.of();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void executionGuards(java.util.List<ToolExecutionGuard> guards) {
        this.guards = java.util.List.copyOf(guards);
    }

    private void requireRunPermit(ToolRequestStore.Row row) {
        var view = row.view();
        if (!guards.stream().allMatch(guard -> guard.allows(view.id(), row.owner(), view.deviceId(),
                view.toolCode(), view.arguments()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Run no longer permits this approval.");
        }
    }

    ApprovalService(ToolRequestStore store, ToolPermissions permissions, ToolPolicy policy) {
        this.policy = policy;
        this.permissions = permissions;
        this.store = store;
    }

    @Transactional
    public ToolHistory.View decide(UUID owner, UUID approval, boolean allow) {
        store.lockOwner(owner);
        UUID id = store.requestForApproval(owner, approval)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found."));
        var row = store.lock(id).orElseThrow();
        if (row.view().status() != ToolState.PENDING_APPROVAL || row.view().approval().status() != ApprovalDecision.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Approval has already been decided or expired.");
        }
        var now = store.now();
        var decision = row.view().approval().status().decide(row.view().approval().expiresAt(), now, allow);
        if (decision == ApprovalDecision.APPROVED) requireRunPermit(row);
        store.decide(row, decision, now);
        return store.view(owner, id);
    }

    @Transactional
    public ToolHistory.View trust(UUID owner, UUID approval) {
        store.lockOwner(owner);
        UUID id = store.requestForApproval(owner, approval)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found."));
        UUID device = store.view(owner,id).deviceId();
        if (permissions.device(owner,device,true) != ToolPermissions.DeviceAccess.ACTIVE)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Device unavailable.");
        var row=store.lock(id).orElseThrow();
        var view=row.view();
        var now=store.now();
        if (view.status()!=ToolState.PENDING_APPROVAL || view.approval().status()!=ApprovalDecision.PENDING
                || !now.isBefore(view.approval().expiresAt()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Approval is no longer pending.");

        var args=view.arguments();
        if ("HIGH".equals(view.riskLevel()) ||
                policy.evaluate(owner,device,view.toolCode(),args,false).outcome()==ToolPolicy.Outcome.DENY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Current policy does not permit persistent approval.");
        }
        var scope=switch (view.toolCode()) {
            case "browser_open_in" -> AutomaticScope.browserGrant(args);
            // Read-only public YouTube lookup: the existing empty automatic scope, now grantable from the dialog.
            case "youtube_entities" -> dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode();
            case "open_application" -> view.application()!=null && view.application().autoEligible()
                    ? dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode()
                        .put("applicationId",view.application().id()).put("fingerprint",view.application().fingerprint())
                    : null;
            default -> null;
        };
        if (scope==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This action has no persistent scope.");
        requireRunPermit(row);
        permissions.setPolicy(owner,device,view.toolCode(),ToolPermissions.Mode.TRUSTED_SCOPE,null,scope);
        store.decide(row,ApprovalDecision.APPROVED,now);
        return store.view(owner,id);
    }

    @Transactional
    public void expire(UUID id) {
        store.lock(id).filter(row -> row.view().status() == ToolState.PENDING_APPROVAL).ifPresent(row -> {
            var now = store.now();
            if (!now.isBefore(row.view().approval().expiresAt())) {
                store.decide(row, ApprovalDecision.EXPIRED, now);
            }
        });
    }
}
