package dev.jarvis.server.devices;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import java.util.*;
@RestController @RequestMapping("/api/v1/voice")
class VoiceController {
 private final VoiceBridge voice;VoiceController(VoiceBridge voice){this.voice=voice;}
 private UUID owner(Authentication a){return UUID.fromString(a.getName());}
 @GetMapping("/devices/{id}") VoiceBridge.Preferences get(Authentication a,@PathVariable UUID id){return voice.get(owner(a),id);}
 @GetMapping("/devices/{id}/status") VoiceBridge.Status status(Authentication a,@PathVariable UUID id){return voice.status(owner(a),id);}
 @PutMapping("/devices/{id}") VoiceBridge.Preferences put(Authentication a,@PathVariable UUID id,@RequestBody VoiceBridge.Preferences value){return voice.configure(owner(a),id,value);}
 @PostMapping("/devices/{id}/lease") void lease(Authentication a,@PathVariable UUID id){voice.lease(owner(a),id);}
 @PostMapping("/devices/{id}/suspend") void suspend(Authentication a,@PathVariable UUID id){voice.suspend(owner(a),id);}
 @PostMapping("/devices/{id}/start") VoiceBridge.View start(Authentication a,@PathVariable UUID id,@RequestBody Begin b){return voice.start(owner(a),id,b.id());}
 @PostMapping("/devices/{id}/cancel") void cancel(Authentication a,@PathVariable UUID id){voice.cancel(owner(a),id);}
 record Begin(UUID id){}
}
