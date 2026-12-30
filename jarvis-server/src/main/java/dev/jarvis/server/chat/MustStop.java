package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/**
 * Only these outcomes may close a native run. A diagnostic supplied by a provider, a device
 * or a page is never a free-form terminal reason. WAITING_USER is a separate, non-terminal state.
 */
enum MustStop {
    COMPLETED, NATIVE_RESULT_UNVERIFIED, NATIVE_LOOP_BLOCKED,
    SUPERSEDED_BY_STEERING, CANCELLED, NATIVE_INTERRUPTED, NATIVE_MODEL_INTERRUPTED,
    NATIVE_EXECUTION_STOPPED, NATIVE_VERSION_CHANGED, NATIVE_SCOPE_CHANGED, NATIVE_DEADLINE,
    CLOUD_CONSENT_REVOKED, CLOUD_MODEL_BLOCKED_IN_CANDIDATE, CLOUD_TOKEN_BUDGET,
    NATIVE_REQUEST_LIMIT, NATIVE_CALL_LIMIT, NATIVE_CONTEXT_LIMIT,
    SENSITIVE_CONTENT, PROVIDER_CONTENT_FILTER, PROVIDER_AUTH, PROVIDER_QUOTA,
    NATIVE_PERMISSION_DENIED, INPUT_PERMIT_UNAVAILABLE, SURFACE_DRIVE_AUTHORIZATION_REQUIRED,
    PERMIT_REQUIRED, PERMIT_REPLAYED, APPROVAL_DENIED, APPROVAL_EXPIRED, EXECUTION_CANCELLED,
    OWNER_EFFECT_NOT_REQUESTED, PROTECTED_INPUT_BLOCKED, ACTION_BLOCKED,
    TARGET_CHANGED, POLICY_DENIED, VISION_PAYLOAD_IDENTITY, VISION_REVALIDATION_FAILED,
    BROWSER_SECURITY_WARNING, BROWSER_LEAVE_PAGE, BROWSER_ALTERNATIVE_REQUIRED,
    BROWSER_LINK_OUT_OF_SCOPE, BROWSER_RETURN_UNVERIFIED, BROWSER_DOMAIN_UNVERIFIED,
    BROWSER_DOMAIN_CHANGED, MULTISTEP_DIVERGED;

    String code() { return this==COMPLETED ? null : name(); }

    static MustStop provider(String code) {
        return switch (Objects.toString(code,"")) {
            case "PROVIDER_QUOTA" -> PROVIDER_QUOTA;
            case "PROVIDER_AUTH","PROVIDER_CONFIG_INVALID" -> PROVIDER_AUTH;
            case "PROVIDER_CONTENT_FILTER" -> PROVIDER_CONTENT_FILTER;
            case "SENSITIVE_CONTENT" -> SENSITIVE_CONTENT;
            case "CLOUD_TOKEN_BUDGET" -> CLOUD_TOKEN_BUDGET;
            case "CLOUD_MODEL_BLOCKED_IN_CANDIDATE" -> CLOUD_MODEL_BLOCKED_IN_CANDIDATE;
            case "CLOUD_CONSENT_REVOKED" -> CLOUD_CONSENT_REVOKED;
            case "NATIVE_INTERRUPTED","STREAM_CANCELLED" -> NATIVE_INTERRUPTED;
            case "CONTEXT_LIMIT","NATIVE_CONTEXT_LIMIT" -> NATIVE_CONTEXT_LIMIT;
            case "VISION_REVALIDATION_FAILED" -> VISION_REVALIDATION_FAILED;
            default -> null;
        };
    }

    /** The calling site supplies a proven web violation, never a string from page content. */
    static MustStop web(String issue) {
        return switch (Objects.toString(issue,"")) {
            case WebReadback.WARNING -> BROWSER_SECURITY_WARNING;
            case WebReadback.LEAVE -> BROWSER_LEAVE_PAGE;
            case WebReadback.ALTERNATIVE -> BROWSER_ALTERNATIVE_REQUIRED;
            case OwnerWebLaunch.LINK_DENIED -> BROWSER_LINK_OUT_OF_SCOPE;
            case BrowserReturn.FAILED -> BROWSER_RETURN_UNVERIFIED;
            case OwnerWebLaunch.UNREADABLE -> BROWSER_DOMAIN_UNVERIFIED;
            case OwnerWebLaunch.REDIRECT -> BROWSER_DOMAIN_CHANGED;
            default -> null;
        };
    }

    static MustStop receipt(JsonNode result) {
        var primary=receiptCode(result.path("code").textValue());
        return primary!=null ? primary : receiptCode(result.at("/data/reason").textValue());
    }

    static MustStop receiptCode(String code) {
        return switch(Objects.toString(code,"")) {
            case "APPROVAL_DENIED" -> APPROVAL_DENIED;
            case "APPROVAL_EXPIRED" -> APPROVAL_EXPIRED;
            case "EXECUTION_CANCELLED","CANCELLED" -> EXECUTION_CANCELLED;
            case "PERMIT_REQUIRED" -> PERMIT_REQUIRED;
            case "PERMIT_REPLAYED" -> PERMIT_REPLAYED;
            case "TARGET_CHANGED","DEVICE_CHANGED","PROCESS_CHANGED","BROWSER_IDENTITY_CHANGED" -> TARGET_CHANGED;
            case "PERMISSION_DENIED","ACCESS_DENIED","UNAUTHORIZED","UPLOAD_UNAUTHORIZED","UPLOAD_FORBIDDEN" ->
                    NATIVE_PERMISSION_DENIED;
            case "CODE_EXECUTION_BLOCKED","CONSEQUENCE_REQUIRES_REVIEW","PROTECTED_INPUT_BLOCKED",
                 "ACTION_BLOCKED","PRIVATE","SECURE_DESKTOP","PASSWORD_FIELD" -> ACTION_BLOCKED;
            case "POLICY_DENIED" -> POLICY_DENIED;
            case "INPUT_INTERRUPTED","USER_INPUT_DETECTED","STOPPED","USER_TAKEOVER" -> NATIVE_EXECUTION_STOPPED;
            default -> provider(code);
        };
    }
}
