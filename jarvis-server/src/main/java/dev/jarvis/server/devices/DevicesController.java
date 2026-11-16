package dev.jarvis.server.devices;

import dev.jarvis.server.security.RateLimits;
import dev.jarvis.shared.protocol.AgentProtocol.PairRequest;
import dev.jarvis.shared.protocol.AgentProtocol.PairResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class DevicesController {

    private final DeviceStore devices;
    private final DeviceStatus statuses;
    private final DeviceEvents events;
    private final AgentConnections connections;
    private final RateLimits limits;

    DevicesController(DeviceStore devices, DeviceStatus statuses, DeviceEvents events,
            AgentConnections connections, RateLimits limits) {
        this.devices = devices;
        this.statuses = statuses;
        this.events = events;
        this.connections = connections;
        this.limits = limits;
    }

    @PostMapping("/devices/pair/start")
    @ResponseStatus(HttpStatus.CREATED)
    DeviceStore.PairCode start(Authentication authentication) {
        return devices.createCode(owner(authentication));
    }

    @PostMapping(path = "/agent/pair", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PairResponse pair(@RequestBody PairRequest request) {
        limits.pairing();
        String code = request.code() == null || request.code().length() > 32 ? ""
                : request.code().strip().replace("-", "").toUpperCase(Locale.ROOT);
        String name = request.name() == null ? "" : request.name().strip();
        if (!name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._-]{0,99}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid device name.");
        }
        return devices.pair(code, name)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Pairing code is invalid or expired."));
    }

    @GetMapping("/devices")
    List<DeviceStatus.View> list(Authentication authentication) {
        return statuses.list(owner(authentication));
    }

    @GetMapping("/devices/{id}/status")
    DeviceStatus.View status(Authentication authentication, @PathVariable UUID id) {
        return statuses.get(owner(authentication), id);
    }

    @GetMapping(path = "/devices/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(Authentication authentication, HttpSession session) {
        return events.open(owner(authentication), session.getId());
    }

    @DeleteMapping("/devices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(Authentication authentication, @PathVariable UUID id) {
        devices.revoke(owner(authentication), id);
        connections.revoke(id);
    }

    private static UUID owner(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
