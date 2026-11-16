package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.ApplicationProtocol;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class ApplicationSnapshots {
    private static final Map<UUID, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Snapshot> BROWSERS = new ConcurrentHashMap<>();
    private ApplicationSnapshots() {}
    public static synchronized Snapshot begin(UUID device, UUID connection, boolean browsers, java.util.function.Consumer<Snapshot> send) {
        var snapshots = browsers ? BROWSERS : SNAPSHOTS;
        var old = snapshots.get(device);
        if (old != null && old.connection().equals(connection) && old.loading()
                && System.currentTimeMillis() - old.started() < 100_000) return old;
        var next = new Snapshot(connection, UUID.randomUUID(), System.currentTimeMillis(), true, List.of(), null);
        snapshots.put(device, next);
        try { send.accept(next); }
        catch (RuntimeException failed) { snapshots.remove(device, next); throw failed; }
        return next;
    }
    static synchronized void receive(UUID device, UUID connection, ApplicationProtocol.Item item) {
        var snapshots = SNAPSHOTS;
        var old = snapshots.get(device);
        if (old == null || !old.revision().equals(item.revision())) {
            snapshots = BROWSERS;
            old = snapshots.get(device);
        }
        if (old == null || !old.connection().equals(connection) || !old.revision().equals(item.revision()) || !old.loading()) return;
        var list = new ArrayList<>(old.applications());
        if (item.application() != null && list.size() < 700) list.add(item.application());
        snapshots.put(device, new Snapshot(connection, old.revision(), old.started(), !item.complete(), List.copyOf(list), item.error()));
    }
    public static Snapshot get(UUID device, UUID connection) {
        return get(device, connection, false);
    }
    public static Snapshot get(UUID device, UUID connection, boolean browsers) {
        var result = (browsers ? BROWSERS : SNAPSHOTS).get(device);
        return result != null && result.connection().equals(connection) ? result : null;
    }
    public record Snapshot(UUID connection, UUID revision, long started, boolean loading,
                           List<ApplicationProtocol.Entry> applications, String error) {}
}
