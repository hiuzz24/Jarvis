package dev.jarvis.server.tools;

public enum ToolState {
    CREATED, PENDING_APPROVAL, QUEUED, RUNNING, SUCCEEDED, FAILED, DENIED, EXPIRED, CANCELLED, UNCERTAIN;

    public boolean terminal() {
        return switch (this) {
            case SUCCEEDED, FAILED, DENIED, EXPIRED, CANCELLED, UNCERTAIN -> true;
            default -> false;
        };
    }

    void requireTransitionTo(ToolState next) {
        boolean allowed = switch (this) {
            case CREATED -> next == PENDING_APPROVAL;
            case PENDING_APPROVAL -> next == QUEUED || next == DENIED || next == EXPIRED;
            case QUEUED -> next == RUNNING || next == CANCELLED || next == EXPIRED;
            case RUNNING -> next == SUCCEEDED || next == FAILED || next == CANCELLED || next == UNCERTAIN;
            default -> false;
        };
        if (!allowed) {
            throw new IllegalStateException("Invalid tool request state transition");
        }
    }
}
