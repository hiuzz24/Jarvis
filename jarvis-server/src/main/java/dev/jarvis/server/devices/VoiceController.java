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
 @PutMapping("/devices/{id}/groq-asr") VoiceBridge.Preferences groqAsr(Authentication a,@PathVariable UUID id,@RequestBody AudioConsent value){
  if(value.allowed()==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"VOICE_AUDIO_CONSENT_REQUIRED");
  return voice.configureGroqAsr(owner(a),id,value.allowed());
 }
 record AudioConsent(Boolean allowed){}
 @PostMapping("/devices/{id}/lease") void lease(Authentication a,@PathVariable UUID id){voice.lease(owner(a),id);}
 @PostMapping("/devices/{id}/suspend") void suspend(Authentication a,@PathVariable UUID id){voice.suspend(owner(a),id);}
 @PostMapping("/devices/{id}/start") VoiceBridge.View start(Authentication a,@PathVariable UUID id,@RequestBody Begin b){return voice.start(owner(a),id,b.id());}
 @PostMapping("/devices/{id}/cancel") void cancel(Authentication a,@PathVariable UUID id){voice.cancel(owner(a),id);}
 @PostMapping("/devices/{id}/vision/wake") VoiceBridge.View armVision(Authentication a,@PathVariable UUID id,@RequestBody Begin b){
  return voice.armVision(owner(a),id,b.id());
 }
 @PostMapping("/devices/{id}/vision") VoiceBridge.View startVision(Authentication a,@PathVariable UUID id,@RequestBody Begin b){
  return voice.start(owner(a),id,b.id(),true);
 }
 @GetMapping("/devices/{id}/vision/{session}") org.springframework.http.ResponseEntity<VoiceBridge.View> vision(Authentication a,@PathVariable UUID id,@PathVariable UUID session){
  return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(voice.vision(owner(a),id,session));
 }
 @PostMapping("/devices/{id}/vision/{session}/stop") void stopVision(Authentication a,@PathVariable UUID id,@PathVariable UUID session){
  voice.stopVision(owner(a),id,session);
 }
 record Begin(UUID id){}
}
