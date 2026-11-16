package dev.jarvis.server.tools;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
class ApprovalService {

    private final ToolRequestStore store;

    ApprovalService(ToolRequestStore store) {
        this.store = store;
    }

    @Transactional
    public ToolHistory.View decide(UUID owner, UUID approval, boolean allow) {
        UUID id = store.requestForApproval(owner, approval)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found."));
        var row = store.lock(id).orElseThrow();
        if (row.view().status() != ToolState.PENDING_APPROVAL || row.view().approval().status() != ApprovalDecision.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Approval has already been decided or expired.");
        }
        var now = store.now();
        var decision = row.view().approval().status().decide(row.view().approval().expiresAt(), now, allow);
        store.decide(row, decision, now);
        return store.view(owner, id);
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
