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
    private final ToolPolicy policy;

    ToolRequests(ToolRequestStore store, ToolPolicy policy) {
        this.store = store;
        this.policy = policy;
    }

    @Transactional
    public ToolHistory.View create(UUID owner, UUID key, UUID device, String code, JsonNode arguments) {
        var result = request(owner, key, device, code, arguments, true);
        if (result.request() == null) {
            throw ToolPolicy.Denial.valueOf(result.errorCode()).exception();
        }
        return result.request();
    }

    @Transactional
    public Proposal propose(UUID owner, UUID key, UUID device, String code, JsonNode arguments, boolean directIntent) {
        return request(owner, key, device, code, arguments, directIntent);
    }

    private Proposal request(UUID owner, UUID key, UUID device, String code, JsonNode arguments, boolean allowTrust) {
        store.lockOwner(owner);
        var previous = store.replay(owner, key);
        if (previous.isPresent()) {
            var view = previous.get().view();
            if (!device.equals(view.deviceId()) || !code.equals(view.toolCode()) || !arguments.equals(view.arguments())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key is bound to another request.");
            }
            return new Proposal(view, null);
        }
        var decision = policy.evaluate(owner, device, code, arguments, allowTrust);
        if (decision.outcome() == ToolPolicy.Outcome.DENY) {
            return new Proposal(null, decision.denial().name());
        }
        UUID grant = allowTrust ? decision.grant() : null;
        UUID id = store.create(owner, device, decision.tool().id(), key, arguments, grant, decision.application());
        if (grant == null) {
            store.openApproval(id, store.now().plusSeconds(120));
        }
        return new Proposal(store.view(owner, id), null);
    }

    public record Proposal(ToolHistory.View request, String errorCode) {
    }

    @Transactional
    public boolean cancelTaskStep(UUID owner, UUID id) {
        var row = store.lock(id).filter(item -> owner.equals(item.owner())).orElseThrow();
        switch (row.view().status()) {
            case PENDING_APPROVAL -> store.decide(row, ApprovalDecision.DENIED, store.now());
            case QUEUED -> store.stopQueued(row, ToolState.CANCELLED, "TASK_CANCELLED");
            case RUNNING -> {
                if (row.view().execution().dispatchedAt() != null) return false;
                store.finish(row, ToolState.CANCELLED, "TASK_CANCELLED", null, store.now());
            }
            default -> { }
        }
        return true;
    }
}
