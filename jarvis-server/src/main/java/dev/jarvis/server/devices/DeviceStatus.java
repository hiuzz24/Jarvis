package dev.jarvis.server.devices;

import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
class DeviceStatus {

    private final DeviceStore store;
    private final AgentConnections connections;

    DeviceStatus(DeviceStore store, AgentConnections connections) {
        this.store = store;
        this.connections = connections;
    }

    List<View> list(UUID ownerId) {
        return store.list(ownerId).stream().map(this::view).toList();
    }

    View get(UUID ownerId, UUID id) {
        return view(store.find(ownerId, id));
    }

    private View view(DeviceStore.Device device) {
        var capabilities = device.revokedAt() == null ? connections.onlineCapabilities(device.id()) : null;
        State state = device.revokedAt() != null ? State.REVOKED
                : capabilities != null ? State.ONLINE : State.OFFLINE;
        return new View(device.id(), device.name(), state, device.version(), device.platform(),
                device.lastHeartbeatAt(), capabilities == null ? Set.of() : capabilities, device.permissionRevision(),
                state==State.ONLINE ? connections.connectedBrowsers(device.id()) : List.of());
    }

    enum State { ONLINE, OFFLINE, REVOKED }

    record View(UUID id, String name, State status, String version, String platform, OffsetDateTime lastHeartbeatAt,
                Set<String> capabilities, String permissionRevision, List<String> connectedBrowsers) {
    }
}
