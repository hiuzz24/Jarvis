
package dev.jarvis.server.chat;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/ai/gemini")
class GeminiController {
    private final GeminiPreferences preferences;
    private final GeminiQuotaStore quota;
    private final GeminiSettings settings;
    GeminiController(GeminiPreferences preferences,GeminiQuotaStore quota,GeminiSettings settings){
        this.preferences=preferences;this.quota=quota;this.settings=settings;
    }
    @GetMapping("/settings") View get(Authentication owner){
        if(owner==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED);
        return new View(preferences.get(),settings.configured(),settings.projectRef(),quota.current(),quota.views(),
            GeminiErrors.nextReset(Instant.now()),"America/Los_Angeles","Asia/Ho_Chi_Minh");
    }
    @PutMapping("/settings") View put(Authentication owner,@RequestBody GeminiPreferences.Config config){
        if(owner==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED);
        preferences.save(config);return get(owner);
    }
    record View(GeminiPreferences.Config config,boolean credentialConfigured,String projectRef,String currentModel,
        List<GeminiQuotaStore.ModelView> models,Instant nextPacificReset,String resetZone,String localZone){}
}
