package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.server.devices.AgentConnections;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Component
class ToolPolicy {

    private final ToolRegistry registry;
    private final ToolPermissions permissions;
    private final AgentConnections agents;
    private final ApplicationCatalog applications;

    ToolPolicy(ToolRegistry registry, ToolPermissions permissions, AgentConnections agents, ApplicationCatalog applications) {
        this.registry = registry;
        this.permissions = permissions;
        this.agents = agents;
        this.applications = applications;
    }

    boolean nativeBrowserEnabled(UUID owner, UUID device) {
        var tool=registry.find("browser_open_in").orElse(null);
        return tool!=null && tool.enabled() && ToolRegistry.implemented("browser_open_in")
                && permissions.device(owner,device,false)==ToolPermissions.DeviceAccess.ACTIVE
                && permissions.allowed(device,tool.id()) && agents.online(device)
                && agents.toolConnection(device,ToolCatalog.BROWSER_NAVIGATION)!=null;
    }

    boolean permitted(UUID owner, UUID device, String code) {
        var tool = registry.find(code).orElse(null);
        return tool != null && ToolRegistry.implemented(code) && tool.enabled()
                && permissions.device(owner, device, false) == ToolPermissions.DeviceAccess.ACTIVE
                && permissions.allowed(device, tool.id()) && agents.toolConnection(device, code) != null;
    }

    Decision evaluate(UUID owner, UUID device, String code, JsonNode arguments, boolean lockDevice) {
        var tool = registry.find(code).orElse(null);
        if (tool == null || !ToolRegistry.implemented(code)) {
            return Decision.deny(Denial.UNKNOWN_TOOL);
        }
        if (!tool.enabled()) {
            return Decision.deny(Denial.TOOL_DISABLED);
        }
        var wireArguments = ToolCatalog.arguments(code, arguments);
        if (wireArguments == null) {
            return Decision.deny(Denial.INVALID_ARGUMENTS);
        }
        switch (permissions.device(owner, device, lockDevice)) {
            case MISSING -> { return Decision.deny(Denial.DEVICE_NOT_FOUND); }
            case REVOKED -> { return Decision.deny(Denial.DEVICE_REVOKED); }
            case ACTIVE -> { }
        }
        if (!agents.online(device)) {
            return Decision.deny(Denial.AGENT_OFFLINE);
        }
        UUID connection = agents.toolConnection(device, ToolCatalog.capability(code, wireArguments));
        if (connection == null) {
            return Decision.deny(Denial.AGENT_UNSUPPORTED);
        }
        if (!permissions.allowed(device, tool.id())) {
            return Decision.deny(Denial.PERMISSION_REQUIRED);
        }
        boolean ownerReview = AiAutoApproval.requiresOwnerReview(code, arguments);
        if (ToolCatalog.interactiveOnly(code) && !"site_search".equals(code)
                || "media_control".equals(code) && java.util.Set.of("pause","resume","play_pause").contains(wireArguments.get("action"))) {
            return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, null);
        }
        if ("browser_open_in".equals(code) || "site_search".equals(code)) {
            if ("site_search".equals(code) && !wireArguments.containsKey("applicationId"))
                return Decision.deny(Denial.INVALID_ARGUMENTS);
            if ("normal".equals(wireArguments.get("mode")) && !dev.jarvis.shared.protocol.BrowserDestination.open(wireArguments.get("url")))
                return Decision.deny(Denial.INVALID_ARGUMENTS);
            var lookup = applications.verifyBrowser(device, wireArguments.get("applicationId"),
                    wireArguments.get("fingerprint"), !lockDevice);
            if (lookup.status() == ApplicationCatalog.BrowserLookupStatus.SNAPSHOT_UNAVAILABLE) {
                return Decision.deny(Denial.BROWSER_SNAPSHOT_UNAVAILABLE);
            }
            var browser = lookup.entry();
            if (browser == null || !browser.autoEligible() || !"EXE".equals(browser.mechanism())
                    || !ToolCatalog.browserIdentity(wireArguments.get("browser"), browser.target(), browser.publisher()))
                return Decision.deny(Denial.BROWSER_IDENTITY_CHANGED);
            if ("site_search".equals(code))
                return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, browser);
            if (ownerReview) return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, browser);
            var grant = permissions.grant(device, tool.id());
            if (grant != null && grant.scope() != null) {
                try {
                    if (AutomaticScope.matches(code, dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(grant.scope()), arguments))
                        return new Decision(Outcome.TRUSTED, tool, connection, null, grant.id(), browser);
                } catch (java.io.IOException invalid) {
                    return Decision.deny(Denial.INVALID_ARGUMENTS);
                }
            }
            return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, browser);
        }
        boolean dynamic = ("open_application".equals(code) || "close_application".equals(code))
                && arguments.has("applicationId");
        var app = dynamic ? applications.find(device, arguments.path("applicationId").asText(),
                arguments.path("fingerprint").asText()) : null;
        if (dynamic && app == null) return Decision.deny(Denial.INVALID_ARGUMENTS);
        if (ownerReview) return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, app);
        var grant = permissions.grant(device, tool.id());
        if (grant != null && grant.scope() != null) {
            try {
                var scope = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(grant.scope());
                if (AutomaticScope.matches(code, scope, arguments))
                    return new Decision(Outcome.TRUSTED, tool, connection, null, grant.id(), null);
            } catch (java.io.IOException invalid) { return Decision.deny(Denial.INVALID_ARGUMENTS); }
        }
        if (app != null && app.autoEligible() && grant != null && grant.applications() != null) {
            try {
                var scope = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(grant.applications());
                if (app.fingerprint().equals(scope.path(app.id()).asText())) {
                    return new Decision(Outcome.TRUSTED, tool, connection, null, grant.id(), app);
                }
            } catch (java.io.IOException invalid) { return Decision.deny(Denial.INVALID_ARGUMENTS); }
        }
        if (grant != null && grant.url() != null && TrustedWebsite.matches(code, grant.url(), arguments)) {
            return new Decision(Outcome.TRUSTED, tool, connection, null, grant.id(), null);
        }
        return new Decision(Outcome.REQUIRE_APPROVAL, tool, connection, null, null, app);
    }

    enum Outcome { DENY, REQUIRE_APPROVAL, TRUSTED }

    record Decision(Outcome outcome, ToolRegistry.Tool tool, UUID connection, Denial denial, UUID grant,
                    dev.jarvis.shared.protocol.ApplicationProtocol.Entry application) {
        static Decision deny(Denial denial) {
            return new Decision(Outcome.DENY, null, null, denial, null, null);
        }
    }

    enum Denial {
        UNKNOWN_TOOL(HttpStatus.BAD_REQUEST, "Unknown or unsupported tool."),
        TOOL_DISABLED(HttpStatus.CONFLICT, "Tool is disabled."),
        INVALID_ARGUMENTS(HttpStatus.BAD_REQUEST, "The tool arguments do not match its schema."),
        BROWSER_IDENTITY_CHANGED(HttpStatus.CONFLICT, "Browser identity is stale. Refresh installed applications."),
        BROWSER_SNAPSHOT_UNAVAILABLE(HttpStatus.CONFLICT, "Browser could not be re-verified. Please try again."),
        DEVICE_NOT_FOUND(HttpStatus.NOT_FOUND, "Device not found."),
        DEVICE_REVOKED(HttpStatus.CONFLICT, "Device was revoked."),
        AGENT_OFFLINE(HttpStatus.CONFLICT, "Agent is offline."),
        AGENT_UNSUPPORTED(HttpStatus.CONFLICT, "Agent does not support this tool."),
        PERMISSION_REQUIRED(HttpStatus.FORBIDDEN, "Enable permission for this device first.");

        final HttpStatus status;
        final String message;

        Denial(HttpStatus status, String message) {
            this.status = status;
            this.message = message;
        }

        ResponseStatusException exception() {
            var failure = new ResponseStatusException(status, message);
            failure.getBody().setProperty("code", name());
            return failure;
        }
    }
}
