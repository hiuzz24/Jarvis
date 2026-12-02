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
    private final AiAutoApprovalSettings aiAutoSettings;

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
        return request(owner, key, device, code, arguments, trustSource, verifiedTabUrl);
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
                && aiAutoEligible(device, code, arguments, decision, verifiedTabUrl)) {
            grant = AiAutoApproval.GRANT_ID;
            aiAuto = true;
        }
        UUID id = store.create(owner, device, decision.tool().id(), key, arguments, grant, aiAuto, decision.application());
        if (grant == null) {
            store.openApproval(id, store.now().plusSeconds(120));
        }
        return new Proposal(store.view(owner, id), null);
    }

    private boolean aiAutoEligible(UUID device, String code, JsonNode arguments,
                                   ToolPolicy.Decision decision, String verifiedTabUrl) {
        if (!aiAutoSettings.isEnabled(device)) {
            return false;
        }
        if (!AiAutoApproval.allows(code, verifiedTabUrl)) {
            return false;
        }
        if (!"browser_read_page".equals(code) && decision.tool() != null
                && "HIGH".equals(decision.tool().riskLevel())) {
            return false;
        }
        if ("open_application".equals(code) || "close_application".equals(code)) {
            return arguments != null
                    && arguments.has("applicationId")
                    && arguments.has("fingerprint")
                    && decision.application() != null
                    && decision.application().autoEligible();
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
