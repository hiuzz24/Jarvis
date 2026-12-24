package dev.jarvis.server.chat;

import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ai/issues")
class CommandIssuesController {
    private final CommandIssues issues;
    CommandIssuesController(CommandIssues issues) { this.issues = issues; }
    record Review(List<UUID> requestIds, boolean reviewed) {}
    private static UUID owner(Authentication auth) { return UUID.fromString(auth.getName()); }
    @GetMapping ResponseEntity<CommandIssues.View> list(Authentication auth,
            @RequestParam(defaultValue="30") int days, @RequestParam(required=false) UUID deviceId,
            @RequestParam(defaultValue="false") boolean includeReviewed) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(issues.list(owner(auth),deviceId,days,includeReviewed));
    }
    @PostMapping("/{id}/report") @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(Authentication auth, @PathVariable UUID id) { issues.report(owner(auth),id); }
    @PutMapping("/review") @ResponseStatus(HttpStatus.NO_CONTENT)
    void review(Authentication auth, @RequestBody Review body) { issues.review(owner(auth),body.requestIds(),body.reviewed()); }
}
