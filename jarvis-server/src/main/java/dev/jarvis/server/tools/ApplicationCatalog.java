package dev.jarvis.server.tools;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.server.devices.ApplicationSnapshots;
import dev.jarvis.shared.protocol.ApplicationProtocol;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.*;

@Service
public class ApplicationCatalog {
    private static final long BROWSER_SNAPSHOT_MAX_AGE_MS = 60_000;
    private static final long FULL_SNAPSHOT_MAX_AGE_MS = 300_000;
    private final AgentConnections agents;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration verifyRefreshTimeout;

    @Autowired
    ApplicationCatalog(AgentConnections agents, JdbcClient jdbc) {
        this(agents, jdbc, Clock.systemUTC(), Duration.ofSeconds(5));
    }

    ApplicationCatalog(AgentConnections agents, JdbcClient jdbc, Clock clock, Duration verifyRefreshTimeout) {
        this.agents = agents;
        this.jdbc = jdbc;
        this.clock = clock;
        this.verifyRefreshTimeout = verifyRefreshTimeout;
    }

    public ApplicationSnapshots.Snapshot snapshot(UUID owner, UUID device, boolean refresh, String portable) {
        requireOwner(owner, device);
        return snapshot(device, refresh, portable, false);
    }

    public ApplicationSnapshots.Snapshot browserSnapshot(UUID owner, UUID device, String family) {
        requireOwner(owner, device);
        if (agents.toolConnection(device, ApplicationProtocol.BROWSER_CAPABILITY) == null) {
            return snapshot(device, false, null, false);
        }
        var browsers = snapshot(device, false, null, true);
        if (browsers.loading()) return browsers;
        // Full discovery can find non-registered or portable installs. Preserve ambiguity checks.
        if (browsers.error() != null || BrowserResolver.select(family, browsers.applications()).entry() == null) {
            return snapshot(device, false, null, false);
        }
        return browsers;
    }

    private ApplicationSnapshots.Snapshot snapshot(UUID device, boolean refresh, String portable, boolean browsers) {
        var capability = browsers ? ApplicationProtocol.BROWSER_CAPABILITY : ApplicationProtocol.CAPABILITY;
        var connection = agents.toolConnection(device, capability);
        if (connection == null) {
            var failure = new ResponseStatusException(HttpStatus.CONFLICT, "Agent application discovery unavailable.");
            failure.getBody().setProperty("code", agents.online(device) ? "AGENT_UNSUPPORTED" : "AGENT_OFFLINE");
            throw failure;
        }
        var state = ApplicationSnapshots.get(device, connection, browsers);
        long maxAge = browsers ? BROWSER_SNAPSHOT_MAX_AGE_MS : FULL_SNAPSHOT_MAX_AGE_MS;
        long now = clock.millis();
        if (!refresh && state != null && now - state.started() <= maxAge) return state;
        return ApplicationSnapshots.begin(device, connection, browsers, now, next -> {
            try {
                if (!agents.sendTool(device, connection, new ApplicationProtocol.Refresh(next.revision(), portable,
                        browsers ? "browsers" : null))) {
                    throw new java.io.IOException("Agent disconnected");
                }
            } catch (java.io.IOException failed) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent disconnected.");
            }
        });
    }

    private void requireOwner(UUID owner, UUID device) {
        if (!jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE owner_id=? AND id=? AND revoked_at IS NULL)")
                .params(owner, device).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found.");
        }
    }

    public ApplicationProtocol.Entry find(UUID device, String id, String fingerprint) {
        var fullConnection = agents.toolConnection(device, ApplicationProtocol.CAPABILITY);
        var state = fullConnection == null ? null : ApplicationSnapshots.get(device, fullConnection);
        var match = find(state, id, fingerprint);
        if (match != null) return match;
        var browserConnection = agents.toolConnection(device, ApplicationProtocol.BROWSER_CAPABILITY);
        var readConnection = browserConnection != null ? browserConnection : fullConnection;
        var browsers = readConnection == null ? null : ApplicationSnapshots.get(device, readConnection, true);
        if (browsers == null || clock.millis() - browsers.started() > BROWSER_SNAPSHOT_MAX_AGE_MS) return null;
        return find(browsers, id, fingerprint);
    }

    /** Resolve on the paired device only. Never turn fuzzy matches into launch authority. */
    public ApplicationProtocol.Entry resolveBrowser(UUID owner,UUID device,String family) throws InterruptedException {
        requireOwner(owner,device);
        var known=BrowserResolver.select(family,known(device)).entry();
        if(known!=null)return known;
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        do {
            var state=browserSnapshot(owner,device,family);
            if(!state.loading())return state.error()==null?BrowserResolver.select(family,state.applications()).entry():null;
            Thread.sleep(200);
        } while(System.nanoTime()<end);
        return null;
    }

    public String defaultBrowser(UUID device) {
        for(String family:List.of("edge","brave","chrome","firefox"))
            if(agents.toolConnection(device,ApplicationProtocol.HTTPS_DEFAULT+family)!=null)return family;
        return null;
    }

    @org.springframework.context.event.EventListener
    void connected(AgentConnections.Connected agent) { warm(agent.device()); }

    /** Start reading the installed applications before one is asked for; the first read takes about 20 s. Never waits. */
    public void warm(UUID device) {
        var connection=agents.toolConnection(device,ApplicationProtocol.CAPABILITY);
        var state=connection==null?null:ApplicationSnapshots.get(device,connection);
        if(connection==null || state!=null && state.error()==null && clock.millis()-state.started()<1_800_000)return;
        try { snapshot(device,false,null,false); }
        catch(ResponseStatusException unavailable) { /* the launch itself reports this */ }
    }

    private List<ApplicationProtocol.Entry> known(UUID device) {
        var connection=agents.toolConnection(device,ApplicationProtocol.CAPABILITY);
        var state=connection==null?null:ApplicationSnapshots.get(device,connection);
        return state==null||state.loading()||state.error()!=null?List.of():state.applications();
    }

    public ApplicationProtocol.Entry resolveInstalled(UUID owner,UUID device,String label) throws InterruptedException {
        requireOwner(owner,device);
        // An older list still names the application; the Agent checks its identity again before it starts anything.
        var known=exactApplications(known(device),label);
        if(known.size()==1)return known.getFirst();
        var state=snapshot(owner,device,false,null);
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        for(int attempt=0;attempt<2;attempt++) {
            while(state!=null && state.loading() && System.nanoTime()<deadline) {
                Thread.sleep(200);
                state=snapshot(owner,device,false,null);
            }
            if(state==null || state.loading() || state.error()!=null)return null;
            var matches=exactApplications(state.applications(),label);
            if(matches.size()==1)return matches.getFirst();
            if(!matches.isEmpty() || attempt!=0 || System.nanoTime()>=deadline)return null;
            // No command has been dispatched. Re-read Start registrations once on a miss.
            state=snapshot(owner,device,true,null);
        }
        return null;
    }

    static List<ApplicationProtocol.Entry> exactApplications(List<ApplicationProtocol.Entry> entries,String label) {
        return entries.stream().filter(ApplicationProtocol.Entry::available)
            .filter(app->app.name().strip().equalsIgnoreCase(label)).toList();
    }

    public BrowserLookup verifyBrowser(UUID device, String id, String fingerprint) {
        return verifyBrowser(device, id, fingerprint, true);
    }

    public BrowserLookup verifyBrowser(UUID device, String id, String fingerprint, boolean allowRefresh) {
        var cached = find(device, id, fingerprint);
        if (cached != null) return BrowserLookup.verified(cached);

        long now = clock.millis();
        UUID fullConnection = agents.toolConnection(device, ApplicationProtocol.CAPABILITY);
        UUID browserConnection = agents.toolConnection(device, ApplicationProtocol.BROWSER_CAPABILITY);
        var fullState = fullConnection == null ? null : ApplicationSnapshots.get(device, fullConnection, false);
        UUID readBrowserConnection = browserConnection != null ? browserConnection : fullConnection;
        var browserState = readBrowserConnection == null ? null : ApplicationSnapshots.get(device, readBrowserConnection, true);

        if (browserState != null && !browserState.loading() && browserState.error() == null
                && now - browserState.started() <= BROWSER_SNAPSHOT_MAX_AGE_MS) {
            return BrowserLookup.identityChanged();
        }
        if (fullState != null && !fullState.loading() && fullState.error() == null
                && now - fullState.started() <= FULL_SNAPSHOT_MAX_AGE_MS
                && (browserState == null || browserState.error() == null)) {
            return BrowserLookup.identityChanged();
        }
        if (!allowRefresh) {
            return BrowserLookup.snapshotUnavailable();
        }

        boolean useBrowsers = browserConnection != null;
        UUID refreshConnection = useBrowsers ? browserConnection : fullConnection;
        if (refreshConnection == null) return BrowserLookup.snapshotUnavailable();

        ApplicationSnapshots.Snapshot started;
        try {
            started = ApplicationSnapshots.begin(device, refreshConnection, useBrowsers, now, next -> {
                try {
                    if (!agents.sendTool(device, refreshConnection, new ApplicationProtocol.Refresh(
                            next.revision(), null, useBrowsers ? "browsers" : null))) {
                        throw new java.io.IOException("Agent disconnected");
                    }
                } catch (java.io.IOException failed) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent disconnected.");
                }
            });
        } catch (RuntimeException failed) {
            return BrowserLookup.snapshotUnavailable();
        }

        var refreshed = ApplicationSnapshots.await(device, refreshConnection, started.revision(), useBrowsers,
                verifyRefreshTimeout.toMillis());
        if (refreshed == null || refreshed.loading() || refreshed.error() != null) {
            if (useBrowsers) {
                ApplicationSnapshots.abandonIfLoading(device, refreshConnection, started.revision(), true);
            }
            return BrowserLookup.snapshotUnavailable();
        }
        var verified = find(refreshed, id, fingerprint);
        return verified != null ? BrowserLookup.verified(verified) : BrowserLookup.identityChanged();
    }

    public enum BrowserLookupStatus { VERIFIED, IDENTITY_CHANGED, SNAPSHOT_UNAVAILABLE }

    public record BrowserLookup(BrowserLookupStatus status, ApplicationProtocol.Entry entry) {
        static BrowserLookup verified(ApplicationProtocol.Entry entry) {
            return new BrowserLookup(BrowserLookupStatus.VERIFIED, entry);
        }

        static BrowserLookup identityChanged() {
            return new BrowserLookup(BrowserLookupStatus.IDENTITY_CHANGED, null);
        }

        static BrowserLookup snapshotUnavailable() {
            return new BrowserLookup(BrowserLookupStatus.SNAPSHOT_UNAVAILABLE, null);
        }
    }

    private static ApplicationProtocol.Entry find(ApplicationSnapshots.Snapshot state, String id, String fingerprint) {
        if (state == null || state.loading() || state.error() != null) return null;
        return state.applications().stream().filter(app -> app.id().equals(id) && app.fingerprint().equals(fingerprint)
                && app.available()).findFirst().orElse(null);
    }

    public List<ApplicationProtocol.Entry> matches(UUID owner, UUID device, String query) {
        var state = snapshot(owner, device, false, null);
        if (state == null || state.loading()) return List.of();
        String normalized = normalize(query);
        String alias = Map.of("code", "visual studio code", "vs code", "visual studio code", "edge", "microsoft edge",
                "idea", "intellij idea", "may tinh", "calculator", "ghi chu", "notepad").getOrDefault(normalized, normalized);
        var available = state.applications().stream().filter(ApplicationProtocol.Entry::available).toList();
        var exact = available.stream().filter(app -> normalize(app.name()).equals(alias)).toList();
        if (!exact.isEmpty()) return exact;
        var prefix = available.stream().filter(app -> normalize(app.name()).startsWith(alias + " ")
                || normalize(app.name()).endsWith(" " + alias)).toList();
        if (!prefix.isEmpty()) return prefix;
        if (alias.length() < 5) return List.of();
        return available.stream().filter(app -> distance(normalize(app.name()), alias) <= (alias.length() > 9 ? 2 : 1)).toList();
    }

    static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").replace('đ','d').replaceAll("[^a-z0-9]+", " ").strip();
    }
    private static int distance(String left, String right) {
        int[] previous = new int[right.length()+1];
        for (int i=0;i<previous.length;i++) previous[i]=i;
        for (int i=1;i<=left.length();i++) {
            int[] current = new int[right.length()+1];
            current[0]=i;
            for (int j=1;j<=right.length();j++) current[j]=Math.min(Math.min(current[j-1]+1, previous[j]+1),
                    previous[j-1]+(left.charAt(i-1)==right.charAt(j-1)?0:1));
            previous=current;
        }
        return previous[right.length()];
    }
}
