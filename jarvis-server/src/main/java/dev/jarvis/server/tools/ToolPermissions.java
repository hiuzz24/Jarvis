package dev.jarvis.server.tools;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class ToolPermissions {

    private final dev.jarvis.server.audit.AuditEvents audit;
    private final JdbcClient jdbc;
    private final ToolRegistry registry;
    private final AgentConnections agents;
    private final ApplicationCatalog applications;

    ToolPermissions(JdbcClient jdbc, ToolRegistry registry, AgentConnections agents, ApplicationCatalog applications,
                    dev.jarvis.server.audit.AuditEvents audit) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.registry = registry;
        this.agents = agents;
        this.applications = applications;
    }

    DeviceAccess device(UUID owner, UUID id, boolean lock) {
        return jdbc.sql("""
                SELECT revoked_at IS NOT NULL AS revoked FROM devices
                WHERE owner_id = ? AND id = ?
                """ + (lock ? " FOR UPDATE" : ""))
                .params(owner, id).query((row, index) -> row.getBoolean("revoked")
                        ? DeviceAccess.REVOKED : DeviceAccess.ACTIVE).optional().orElse(DeviceAccess.MISSING);
    }

    boolean allowed(UUID device, UUID tool) {
        return jdbc.sql("SELECT allowed FROM tool_permissions WHERE device_id = ? AND tool_id = ?")
                .params(device, tool).query(Boolean.class).optional().orElseGet(() ->
                        jdbc.sql("""
                                SELECT code, default_always_ask OR (code='personal_tab' AND EXISTS (
                                    SELECT 1 FROM app_metadata WHERE metadata_key=? AND metadata_value='true'
                                )) AS default_always_ask FROM tools WHERE id=?
                                """).params(AiAutoApprovalSettings.key(device),tool)
                                .query((row, index) -> defaultAllowed(row.getString("code"),
                                        row.getBoolean("default_always_ask"))).optional().orElse(false));
    }

    static boolean defaultAllowed(String code, boolean alwaysAsk) {
        return alwaysAsk || !ToolCatalog.interactiveOnly(code) && ("open_application".equals(code)
                || "youtube_entities".equals(code) || ToolCatalog.browserTask(code) || ToolCatalog.WINDOW_TOOLS.contains(code));
    }

    public boolean personalTabEnabled(UUID owner, UUID device) {
        return device != null && device(owner,device,false) == DeviceAccess.ACTIVE
                && registry.permissionTool("personal_tab").filter(ToolRegistry.Tool::enabled)
                    .filter(tool -> allowed(device,tool.id())).isPresent();
    }

    public boolean allowsNexaControl(UUID owner, UUID device) {
        return device != null && device(owner, device, true) == DeviceAccess.ACTIVE
                && registry.permissionTool("nexa_control").filter(ToolRegistry.Tool::enabled)
                    .map(tool -> allowed(device, tool.id())).orElse(false);
    }

    Grant grant(UUID device, UUID tool) {
        return jdbc.sql("""
                SELECT trusted_grant_id, trusted_url, trusted_applications, trusted_scope FROM tool_permissions
                WHERE device_id = ? AND tool_id = ? AND trusted_grant_id IS NOT NULL
                """).params(device, tool).query((row, index) ->
                new Grant(row.getObject("trusted_grant_id", UUID.class), row.getString("trusted_url"),
                        row.getString("trusted_applications"), row.getString("trusted_scope")))
                .optional().orElse(null);
    }

    List<Permission> list(UUID owner, UUID device) {
        DeviceAccess access = device(owner, device, false);
        if (access == DeviceAccess.MISSING) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found.");
        }
        return registry.list().stream().map(tool -> {
            boolean allowed = access == DeviceAccess.ACTIVE && allowed(device, tool.id());
            var grant = allowed ? grant(device, tool.id()) : null;
            return permission(device, tool.code(), allowed, grant);
        }).toList();
    }

    @Transactional
    public Permission set(UUID owner, UUID device, String code, boolean allowed) {
        return save(owner, device, code, allowed ? Mode.ALWAYS_ASK : Mode.BLOCKED, null, null);
    }

    @Transactional
    public Permission setPolicy(UUID owner, UUID device, String code, Mode mode, String url) {
        return save(owner, device, code, mode, url, null);
    }

    @Transactional
    public Permission setPolicy(UUID owner, UUID device, String code, Mode mode, String url,
            com.fasterxml.jackson.databind.JsonNode scope) {
        return save(owner, device, code, mode, url, scope);
    }

    private Permission save(UUID owner, UUID device, String code, Mode mode, String url,
            com.fasterxml.jackson.databind.JsonNode scope) {
        DeviceAccess access = device(owner, device, true);
        if (access != DeviceAccess.ACTIVE) {
            throw new ResponseStatusException(access == DeviceAccess.MISSING ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                    access == DeviceAccess.MISSING ? "Device not found." : "Device was revoked.");
        }
        var tool = registry.permissionTool(code)
                .filter(found -> ToolRegistry.implemented(found.code()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown tool."));
        Grant grant = null;
        String trustedApplications = null;
        if (mode == Mode.TRUSTED_SCOPE) {
            if ("open_application".equals(code) && scope != null) {
                if (url != null || !scope.isObject() || scope.size()!=2) throw invalidScope();
                String appId=scope.path("applicationId").asText();
                String fingerprint=scope.path("fingerprint").asText();
                var app=applications.find(device, appId, fingerprint);
                if (app==null || !app.available() || !app.autoEligible()) throw invalidScope();
                var selected=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode();
                selected.put(app.id(),app.fingerprint());
                trustedApplications=selected.toString();
                var previous=grant(device,tool.id());
                grant=previous!=null && trustedApplications.equals(previous.applications()) ? previous
                        : new Grant(UUID.randomUUID(),null,trustedApplications,null);
            } else if (scope != null) {
                if (url != null || !AutomaticScope.valid(code, scope)) throw invalidScope();
                if ("browser_open_in".equals(code)) {
                    var app = applications.find(device, scope.path("applicationId").asText(), scope.path("fingerprint").asText());
                    if (app == null || !app.autoEligible() || !ToolCatalog.browserIdentity(
                            scope.path("browser").asText(), app.target(), app.publisher())) throw invalidScope();
                }
                var previous = grant(device, tool.id());
                grant = previous != null && scope.equals(parseScope(previous.scope())) ? previous
                        : new Grant(UUID.randomUUID(), null, null, scope.toString());
            } else if ("open_application".equals(code) && url == null) {
                var state = applications.snapshot(owner, device, false, null);
                if (state.loading()) throw invalidScope();
                var appScope = dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode();
                state.applications().stream().filter(app -> app.autoEligible() && app.available())
                        .forEach(app -> appScope.put(app.id(), app.fingerprint()));
                trustedApplications = appScope.toString();
                var previous = grant(device, tool.id());
                grant = previous != null && trustedApplications.equals(previous.applications()) ? previous
                        : new Grant(UUID.randomUUID(), null, trustedApplications, null);
            } else {
            if (url == null || !TrustedWebsite.options(code).contains(url)) {
                throw invalidScope();
            }
            var previous = grant(device, tool.id());
            grant = previous != null && url.equals(previous.url()) ? previous : new Grant(UUID.randomUUID(), url, null, null);
            }
        } else if (url != null || scope != null) {
            throw invalidScope();
        }
        boolean allowed = mode != Mode.BLOCKED;
        jdbc.sql("""
                INSERT INTO tool_permissions (id, device_id, tool_id, allowed, trusted_url, trusted_grant_id, trusted_applications, trusted_scope)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
                ON CONFLICT (device_id, tool_id)
                DO UPDATE SET allowed = EXCLUDED.allowed, trusted_url = EXCLUDED.trusted_url,
                    trusted_grant_id = EXCLUDED.trusted_grant_id, trusted_applications = EXCLUDED.trusted_applications,
                    trusted_scope = EXCLUDED.trusted_scope,
                    updated_at = clock_timestamp()
                """).param(UUID.randomUUID()).param(device).param(tool.id()).param(allowed)
                .param(url).param(grant == null ? null : grant.id()).param(trustedApplications)
                .param(grant == null ? null : grant.scope()).update();
        audit.record(switch (mode) {
            case TRUSTED_SCOPE -> dev.jarvis.server.audit.AuditEvents.Kind.TOOL_SCOPE_GRANTED;
            case ALWAYS_ASK -> dev.jarvis.server.audit.AuditEvents.Kind.TOOL_SCOPE_RESET;
            case BLOCKED -> dev.jarvis.server.audit.AuditEvents.Kind.TOOL_SCOPE_BLOCKED;
        }, owner, device);
        if (!allowed && (ToolCatalog.SCREEN_ANNOTATE.equals(code) || "uia_snapshot".equals(code))) {
            revokeDeviceOverlayAfterCommit(device);
        }
        return permission(device, tool.code(), allowed, grant);
    }

    private void revokeDeviceOverlayAfterCommit(UUID device) {
        Runnable send = () -> {
            if (agents == null) return;
            UUID conn = agents.toolConnection(device, ToolCatalog.SCREEN_ANNOTATE);
            if (conn == null) return;
            try {
                agents.sendTool(device, conn, new dev.jarvis.shared.protocol.ToolProtocol.Cancel(ToolCatalog.OVERLAY_REVOKE_REQUEST_ID));
            } catch (java.io.IOException disconnected) {
                // Agent disconnected; disconnect hook clears any visible overlay locally.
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

    private static ResponseStatusException invalidScope() {
        var failure = new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported trusted scope.");
        failure.getBody().setProperty("code", "INVALID_TRUSTED_SCOPE");
        return failure;
    }

    private Permission permission(UUID device, String code, boolean allowed, Grant grant) {
        com.fasterxml.jackson.databind.JsonNode applicationScope = null;
        if (grant != null && grant.applications() != null) {
            try { applicationScope = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(grant.applications()); }
            catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid application scope", invalid); }
        }
        boolean emptyTrustedScope = AutomaticScope.valid(code, dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode());
        return new Permission(code, allowed, "nexa_control".equals(code) || agents.toolConnection(device,
                ToolCatalog.browserTask(code) ? ToolCatalog.BROWSER_TASKS : code) != null,
                agents.toolConnection(device, ToolCatalog.ADVANCED_APPLICATIONS) != null,
                !allowed ? Mode.BLOCKED : grant == null ? Mode.ALWAYS_ASK : Mode.TRUSTED_SCOPE,
                grant == null ? null : grant.url(), TrustedWebsite.options(code), applicationScope,
                grant == null ? null : parseScope(grant.scope()), emptyTrustedScope);
    }

    private static com.fasterxml.jackson.databind.JsonNode parseScope(String scope) {
        if (scope == null) return null;
        try { return dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(scope); }
        catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid automatic scope", invalid); }
    }

    enum DeviceAccess { ACTIVE, REVOKED, MISSING }
    enum Mode { ALWAYS_ASK, TRUSTED_SCOPE, BLOCKED }
    record Grant(UUID id, String url, String applications, String scope) {
        Grant(UUID id, String url, String applications) { this(id,url,applications,null); }
    }
    record Permission(String toolCode, boolean allowed, boolean supported, boolean advancedApplications,
                      Mode mode, String trustedUrl, List<String> trustedOptions,
                      com.fasterxml.jackson.databind.JsonNode trustedApplications,
                      com.fasterxml.jackson.databind.JsonNode trustedScope, boolean emptyTrustedScope) {
    }
}
