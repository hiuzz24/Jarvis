package dev.jarvis.server.chat;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
@RestController
@RequestMapping("/api/v1/cloud-consents")
class CloudConsentController {
 private final CloudConsents consents;
 CloudConsentController(CloudConsents consents){this.consents=consents;}
 @GetMapping List<CloudConsents.View> list(Authentication auth){return consents.list(UUID.fromString(auth.getName()));}
 @PutMapping("/{provider}") CloudConsents.View update(Authentication auth,@PathVariable String provider,@RequestBody Change body){return consents.update(UUID.fromString(auth.getName()),provider,body.mode(),body.policyVersion(),body.dataScope());}
 record Change(CloudConsents.Mode mode,String policyVersion,String dataScope){}
}
