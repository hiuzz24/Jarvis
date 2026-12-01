package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.ApplicationProtocol;
import java.util.List;
import java.util.UUID;

public final class ApplicationSnapshotsTestSupport {
    private ApplicationSnapshotsTestSupport() {}

    public static void seedBrowserSnapshot(UUID device, UUID connection, long startedMillis,
                                           List<ApplicationProtocol.Entry> entries, String error) {
        var started = ApplicationSnapshots.begin(device, connection, true, startedMillis, snap -> {});
        deliver(device, connection, started.revision(), entries, error);
    }

    public static void deliver(UUID device, UUID connection, UUID revision,
                               List<ApplicationProtocol.Entry> entries, String error) {
        if (entries == null || entries.isEmpty()) {
            ApplicationSnapshots.receive(device, connection,
                    new ApplicationProtocol.Item(revision, null, true, error));
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            boolean complete = i == entries.size() - 1;
            ApplicationSnapshots.receive(device, connection,
                    new ApplicationProtocol.Item(revision, entries.get(i), complete, complete ? error : null));
        }
    }
}
