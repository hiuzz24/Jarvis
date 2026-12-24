package dev.jarvis.server.chat;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;

@RequestMapping("/api/v1/ai/openrouter")
class OpenRouterController {
    private final OpenRouterPreferences preferences;
    private final OpenRouterSettings settings;
    private final OpenRouterModelRouter router;
    private final OpenRouterQuota quota;
    OpenRouterController(OpenRouterPreferences preferences, OpenRouterSettings settings, OpenRouterModelRouter router, OpenRouterQuota quota) {
        this.preferences = preferences; this.settings = settings; this.router = router; this.quota = quota;
    }
    @GetMapping("/settings") View get(Authentication owner) {
        if (owner == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var config = preferences.get();
        return new View(config, settings.configured(), router.currentModel(), router.states(), quota.snapshot(), quota.models(config.models()));
    }
    @PutMapping("/settings") View save(Authentication owner, @RequestBody OpenRouterPreferences.Config config) {
        if (owner == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        preferences.save(config); return get(owner);
    }
    @PostMapping("/quota/refresh") View refresh(Authentication owner) {
        if (owner == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        quota.refresh(); return get(owner);
    }
    record View(OpenRouterPreferences.Config config, boolean credentialConfigured, String currentModel,
                List<OpenRouterModelRouter.State> states, OpenRouterQuota.Snapshot quota, List<OpenRouterQuota.ModelView> observations) {}
}
