package dev.jarvis.server.tools;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/devices/{device}/applications")
class ApplicationsController {
    private final ApplicationCatalog catalog;
    ApplicationsController(ApplicationCatalog catalog) { this.catalog = catalog; }
    @GetMapping
    Object list(Authentication auth, @PathVariable UUID device) {
        return catalog.snapshot(UUID.fromString(auth.getName()), device, false, null);
    }
    @PostMapping("/refresh")
    Object refresh(Authentication auth, @PathVariable UUID device, @Valid @RequestBody Refresh input) {
        return catalog.snapshot(UUID.fromString(auth.getName()), device, true, input.portablePath());
    }
    record Refresh(@Size(max=300) String portablePath) {}
}
