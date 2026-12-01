package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.ApplicationProtocol;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class ApplicationSnapshots {
    private static final Map<UUID, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Snapshot> BROWSERS = new ConcurrentHashMap<>();
    private ApplicationSnapshots() {}
    public static synchronized Snapshot begin(UUID device, UUID connection, boolean browsers, java.util.function.Consumer<Snapshot> send) {
        return begin(device, connection, browsers, System.currentTimeMillis(), send);
    }
    public static synchronized Snapshot begin(UUID device, UUID connection, boolean browsers, long nowMillis,
                                            java.util.function.Consumer<Snapshot> send) {
        var snapshots = browsers ? BROWSERS : SNAPSHOTS;
        var old = snapshots.get(device);
        if (old != null && old.connection().equals(connection) && old.loading()
                && nowMillis - old.started() < 100_000) return old;
        var next = new Snapshot(connection, UUID.randomUUID(), nowMillis, true, List.of(), null);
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
        if (item.complete()) {
            ApplicationSnapshots.class.notifyAll();
        }
    }
    public static synchronized Snapshot await(UUID device, UUID connection, UUID revision, boolean browsers, long timeoutMillis) {
        long deadline = System.nanoTime() + Math.max(0L, timeoutMillis) * 1_000_000L;
        var snapshots = browsers ? BROWSERS : SNAPSHOTS;
        while (true) {
            var current = snapshots.get(device);
            if (current == null || !current.connection().equals(connection) || !current.revision().equals(revision)) {
                return null;
            }
            if (!current.loading()) {
                return current;
            }
            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0L) {
                return null;
            }
            long waitMillis = remainingNanos / 1_000_000L;
            int extraNanos = (int) (remainingNanos % 1_000_000L);
            try {
                ApplicationSnapshots.class.wait(waitMillis, extraNanos);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }
    public static synchronized void abandonIfLoading(UUID device, UUID connection, UUID revision, boolean browsers) {
        var snapshots = browsers ? BROWSERS : SNAPSHOTS;
        var current = snapshots.get(device);
        if (current != null && current.connection().equals(connection)
                && current.revision().equals(revision) && current.loading()) {
            snapshots.remove(device, current);
            ApplicationSnapshots.class.notifyAll();
        }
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
