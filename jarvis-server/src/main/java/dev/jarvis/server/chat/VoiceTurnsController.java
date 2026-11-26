package dev.jarvis.server.chat;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.simple.JdbcClient;
import dev.jarvis.server.devices.VoiceBridge;
@RestController class VoiceTurnsController {
 private final AiTurns turns;private final VoiceBridge voice;private final JdbcClient jdbc;private final ChatStore store;
 VoiceTurnsController(AiTurns turns,VoiceBridge voice,JdbcClient jdbc,ChatStore store){this.turns=turns;this.voice=voice;this.jdbc=jdbc;this.store=store;}
 @PostMapping("/api/v1/voice/devices/{device}/submit") @Transactional
 public Submitted submit(Authentication a,@PathVariable UUID device,@RequestBody Submit body){
  UUID owner=UUID.fromString(a.getName());
  jdbc.sql("SELECT id FROM users WHERE id=? FOR UPDATE").param(owner).query(UUID.class).single();
  var old=jdbc.sql("SELECT request_id FROM voice_submissions WHERE owner_id=? AND session_id=?").params(owner,body.id()).query((r,n)->new Consumed(r.getObject(1,UUID.class))).optional();
  if(old.isPresent()){if(old.get().request()==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.GONE,"VOICE_SESSION_ALREADY_CONSUMED");var row=store.find(old.get().request()).orElseThrow();if(!Objects.equals(device,row.device())||!Objects.equals(body.provider(),row.provider())||body.model()!=null&&!body.model().equals(row.model())||body.conversation()!=null&&!body.conversation().equals(row.conversation()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"VOICE_SESSION_BOUND_TO_ANOTHER_SCOPE");return new Submitted(row.conversation(),store.view(row));}
  var finalText=voice.requireFinal(owner,device,body.id());
  UUID conversation=body.conversation();if(conversation==null)conversation=turns.create(owner,finalText.transcript().substring(0,Math.min(48,finalText.transcript().length()))).id();
  var turn=turns.send(owner,conversation,body.id(),finalText.transcript(),body.provider(),body.model(),device,body.cloudConsent());
  jdbc.sql("INSERT INTO voice_submissions(owner_id,session_id,conversation_id,request_id) VALUES(?,?,?,?)").params(owner,body.id(),conversation,turn.id()).update();
  return new Submitted(conversation,turn);
 }
 record Consumed(UUID request){}
 record Submit(UUID id,UUID conversation,String provider,String model,boolean cloudConsent){}
 record Submitted(UUID conversation,ChatStore.Turn turn){}
}
