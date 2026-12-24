package dev.jarvis.server.tools;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class ToolsController {

    private final ToolRegistry registry;
    private final ToolPermissions permissions;
    private final ToolRequests requests;
    private final ToolHistory history;
    private final ApprovalService approvals;
    private final AiAutoApprovalSettings aiAutoSettings;

    ToolsController(ToolRegistry registry, ToolPermissions permissions, ToolRequests requests,
            ToolHistory history, ApprovalService approvals,
            AiAutoApprovalSettings aiAutoSettings) {
        this.registry = registry;
        this.permissions = permissions;
        this.requests = requests;
        this.history = history;
        this.approvals = approvals;
        this.aiAutoSettings = aiAutoSettings;
    }

    @GetMapping("/tools")
    List<ToolRegistry.Tool> tools() {
        return registry.list();
    }

    @PostMapping("/tool-requests")
    @ResponseStatus(HttpStatus.CREATED)
    ToolHistory.View request(Authentication authentication, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody Create body) {
        return requests.create(owner(authentication), key, body.deviceId(), body.toolCode(), body.arguments());
    }

    @GetMapping("/tool-requests/{id}")
    org.springframework.http.ResponseEntity<ToolHistory.View> request(Authentication authentication, @PathVariable UUID id) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(history.detail(owner(authentication), id));
    }

    @GetMapping("/tools/executions")
    List<ToolHistory.View> executions(Authentication authentication) {
        return history.list(owner(authentication));
    }

    @PostMapping("/approvals/{id}/approve")
    ToolHistory.View approve(Authentication authentication, @PathVariable UUID id) {
        return approvals.decide(owner(authentication), id, true);
    }

    @PostMapping("/approvals/{id}/trust")
    ToolHistory.View trust(Authentication authentication, @PathVariable UUID id) {
        return approvals.trust(owner(authentication), id);
    }

    @PostMapping("/approvals/{id}/deny")
    ToolHistory.View deny(Authentication authentication, @PathVariable UUID id) {
        return approvals.decide(owner(authentication), id, false);
    }

    @GetMapping("/devices/{id}/permissions")
    List<ToolPermissions.Permission> permissions(Authentication authentication, @PathVariable UUID id) {
        return permissions.list(owner(authentication), id);
    }

    @PutMapping("/devices/{id}/permissions/{toolCode}")
    ToolPermissions.Permission permission(Authentication authentication, @PathVariable UUID id,
            @PathVariable String toolCode, @Valid @RequestBody PermissionInput input) {
        return permissions.set(owner(authentication), id, toolCode, input.allowed());
    }

    private static UUID owner(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    @PutMapping("/devices/{id}/permissions/{toolCode}/policy")
    ToolPermissions.Permission policy(Authentication authentication, @PathVariable UUID id,
            @PathVariable String toolCode, @Valid @RequestBody PolicyInput input) {
        return permissions.setPolicy(owner(authentication), id, toolCode, input.mode(), input.trustedUrl(), input.scope());
    }

    @GetMapping("/devices/{id}/ai-auto-approve")
    AiAutoApprovalSettings.State aiAutoApprove(Authentication authentication, @PathVariable UUID id) {
        return aiAutoSettings.get(owner(authentication), id);
    }

    @PutMapping("/devices/{id}/ai-auto-approve")
    AiAutoApprovalSettings.State setAiAutoApprove(Authentication authentication, @PathVariable UUID id,
            @Valid @RequestBody AiAutoApproveInput input) {
        return aiAutoSettings.set(owner(authentication), id, input.enabled());
    }

    record Create(@NotNull UUID deviceId, @NotBlank @Size(max = 64) String toolCode, @NotNull JsonNode arguments) {
        @JsonAnySetter
        void rejectUnknownField(String field, JsonNode value) {
            throw new IllegalArgumentException("Unknown tool request field");
        }
    }

    record PermissionInput(@NotNull Boolean allowed) {
    }

    record PolicyInput(@NotNull ToolPermissions.Mode mode, @Size(max = 200) String trustedUrl, JsonNode scope) {
    }

    record AiAutoApproveInput(@NotNull Boolean enabled) {
        @JsonAnySetter
        void rejectUnknownField(String field, JsonNode value) {
            throw new IllegalArgumentException("Unknown AI auto-approve field");
        }
    }
}
