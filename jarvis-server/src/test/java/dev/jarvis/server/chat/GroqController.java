package dev.jarvis.server.chat;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
@RequestMapping("/api/v1/ai/groq")
class GroqController {
    private final GroqPreferences preferences;private final GroqSettings settings;private final GroqModelRouter router;private final GroqTransport transport;
    GroqController(GroqPreferences preferences,GroqSettings settings,GroqModelRouter router,GroqTransport transport){this.preferences=preferences;this.settings=settings;this.router=router;this.transport=transport;}
    @GetMapping("/settings") View get(Authentication owner) {
        if(owner==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return new View(preferences.get(),settings.configured(),router.currentModel(),router.states(),transport.limits(),GroqPreferences.MODELS);
    }
    @PutMapping("/settings") View save(Authentication owner,@RequestBody GroqPreferences.Config config) {
        if(owner==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        preferences.save(config);return get(owner);
    }
    record View(GroqPreferences.Config config,boolean credentialConfigured,String currentModel,List<GroqModelRouter.State> states,Map<String,GroqTransport.Limits> limits,List<String> availableModels) {}
}
