package dev.jarvis.server.tools;

import java.time.OffsetDateTime;

enum ApprovalDecision {
    PENDING, APPROVED, DENIED, EXPIRED;

    ApprovalDecision decide(OffsetDateTime expiresAt, OffsetDateTime now, boolean allow) {
        if (this != PENDING) {
            throw new IllegalStateException("Approval was already decided");
        }
        if (!now.isBefore(expiresAt)) {
            return EXPIRED;
        }
        return allow ? APPROVED : DENIED;
    }
}
