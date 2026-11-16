package dev.jarvis.server.health;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {

    private final String version;

    HealthController(@Value("${jarvis.version}") String version) {
        this.version = version;
    }

    @GetMapping("/api/v1/health")
    HealthResponse health() {
        return new HealthResponse("UP", "JARVIS", version);
    }

    record HealthResponse(String status, String application, String version) {
    }
}
