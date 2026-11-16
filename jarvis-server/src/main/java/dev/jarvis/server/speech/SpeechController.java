package dev.jarvis.server.speech;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
class SpeechController {
    private final SpeechService speech;
    SpeechController(SpeechService speech) { this.speech=speech; }
    @GetMapping("/speech/catalog") Map<String,Object> catalog() { return speech.catalog(); }
    @GetMapping("/devices/{id}/speech/settings") SpeechService.Settings settings(Authentication auth,@PathVariable UUID id) {
        return speech.settings(owner(auth),id);
    }
    @PutMapping("/devices/{id}/speech/settings") SpeechService.Settings configure(Authentication auth,@PathVariable UUID id,
            @RequestBody SpeechService.Settings settings) { return speech.configure(owner(auth),id,settings); }
    @GetMapping("/devices/{id}/speech/jobs") List<SpeechService.Job> jobs(Authentication auth,@PathVariable UUID id) { return speech.jobs(owner(auth),id); }
    @GetMapping("/devices/{id}/speech/usage") Map<String,Object> usage(Authentication auth,@PathVariable UUID id) { return speech.usage(owner(auth),id); }
    @PostMapping("/devices/{id}/speech/test") SpeechService.Job test(Authentication auth,@PathVariable UUID id) { return speech.test(owner(auth),id); }
    @PostMapping("/devices/{id}/speech/stop") void stop(Authentication auth,@PathVariable UUID id) { speech.stop(owner(auth),id); }
    @PostMapping("/devices/{id}/speech/replay/{turn}") void replay(Authentication auth,@PathVariable UUID id,@PathVariable UUID turn) { speech.replay(owner(auth),id,turn); }
    private UUID owner(Authentication auth) { return UUID.fromString(auth.getName()); }
}
