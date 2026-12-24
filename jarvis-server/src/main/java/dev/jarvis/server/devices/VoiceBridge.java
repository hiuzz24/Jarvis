package dev.jarvis.server.devices;
import dev.jarvis.shared.protocol.VoiceProtocol;
import dev.jarvis.shared.protocol.VoiceAudio;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/** Authenticated voice observations, not an authorization source for computer actions. */
@Service public class VoiceBridge {
 public record Preferences(boolean enabled,boolean background,Boolean cloudAsr,Boolean groqAsr){}
 public enum Source { GROQ }
 public record View(UUID device,UUID id,String state,String transcript,long at,Source source,Integer level){
  public View(UUID device,UUID id,String state,String transcript,long at,Source source){
   this(device,id,state,transcript,at,source,null);
  }
  public View(UUID device,UUID id,String state,String transcript,long at){
   this(device,id,state,transcript,at,null);
  }
 }
 public record Observation(String state,long ageMs,String errorCode,Source source){}
 public record Status(boolean preferenceEnabled,boolean background,boolean leaseActive,long leaseRemainingMs,boolean suspended,boolean agentVoiceCapability,Observation lastObservation,boolean controlSent,boolean micEnabled,String groqBlocker){}
 private final JdbcClient jdbc;private final AgentConnections agents;private final GroqAsr groqAsr;
 private final Semaphore cloudSlots=new Semaphore(4);
 private record AudioSession(UUID id,UUID connection){}
 private final Map<UUID,AudioSession> audioSessions=new ConcurrentHashMap<>();
 private final Map<UUID,View> latest=new ConcurrentHashMap<>();
 private final Map<UUID,Long> lease=new ConcurrentHashMap<>();
 private final Set<UUID> suspended=ConcurrentHashMap.newKeySet();
 private final Map<UUID,String> sent=new ConcurrentHashMap<>();
 public VoiceBridge(JdbcClient jdbc,AgentConnections agents,GroqAsr groqAsr){this.jdbc=jdbc;this.agents=agents;this.groqAsr=groqAsr;}
 private void owns(UUID owner,UUID device){if(!jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=? AND revoked_at IS NULL)").params(device,owner).query(Boolean.class).single())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Device not found");}
 public Preferences get(UUID owner,UUID device){owns(owner,device);return preferences(device);}
 private Preferences preferences(UUID device){return jdbc.sql("SELECT enabled,background,cloud_asr,groq_asr FROM device_voice_preferences WHERE device_id=?").param(device).query((r,n)->new Preferences(r.getBoolean(1),r.getBoolean(2),false,r.getBoolean(4))).optional().orElse(new Preferences(false,false,false,false));}
 /** Read-only diagnostics: never exposes transcripts or machine paths. */
 public Status status(UUID owner,UUID device){
  owns(owner,device);var p=preferences(device);long now=System.currentTimeMillis();long remaining=Math.max(0,lease.getOrDefault(device,0L)-now);
  String signature=sent.get(device);
  UUID connection=agents.toolConnection(device,VoiceProtocol.CAPABILITY);
  return new Status(p.enabled(),p.background(),remaining>0,remaining,suspended.contains(device),connection!=null,observe(latest.get(device),now),signature!=null,signature!=null&&signature.endsWith(":true"),blocker(device,connection,p));
 }
 static Observation observe(View v,long now){
  if(v==null)return null;
  String code=v.state().equals("ERROR")&&v.transcript().matches("[A-Z_]{1,40}")?v.transcript():null;
  return new Observation(v.state(),Math.max(0,now-v.at()),code,v.source());
 }
 public synchronized Preferences configure(UUID owner,UUID device,Preferences value){
  owns(owner,device);
  jdbc.sql("INSERT INTO device_voice_preferences(device_id,enabled,background) VALUES(?,?,?) ON CONFLICT(device_id) DO UPDATE SET enabled=EXCLUDED.enabled,background=EXCLUDED.background,updated_at=clock_timestamp()")
      .params(device,value.enabled(),value.background()).update();
  if(!value.enabled())cancel(owner,device);
  sent.remove(device);
  return preferences(device);
 }
 public synchronized Preferences configureCloudAsr(UUID owner,UUID device,boolean allowed){owns(owner,device);throw new ResponseStatusException(HttpStatus.GONE,"VOICE_PROVIDER_RETIRED");}
 public synchronized Preferences configureGroqAsr(UUID owner,UUID device,boolean allowed){
  owns(owner,device);
  jdbc.sql("INSERT INTO device_voice_preferences(device_id,enabled,background,groq_asr) VALUES(?,false,false,?) ON CONFLICT(device_id) DO UPDATE SET groq_asr=EXCLUDED.groq_asr,updated_at=clock_timestamp()")
      .params(device,allowed).update();
  if(!allowed){
   visionWake.remove(device);
   if(interactionActive(latest.get(device))) cancel(owner,device);
  }
  sent.remove(device);
  return preferences(device);
 }
 private String blocker(UUID device, UUID connection, Preferences p){
  if(!Boolean.TRUE.equals(p.groqAsr()))return "GROQ_CONSENT_REQUIRED";
  if(!groqAsr.available())return "GROQ_NOT_CONFIGURED";
  if(connection==null)return "VOICE_AGENT_UNAVAILABLE";
  if(!connection.equals(agents.toolConnection(device,VoiceAudio.CAPABILITY)))return "VOICE_AGENT_UPDATE_REQUIRED";
  return null;
 }
 private static boolean interactionActive(View view){
  return view!=null && Set.of("STARTING","ACTIVATED","LISTENING","TRANSCRIBING").contains(view.state());
 }
 public void lease(UUID owner,UUID device){owns(owner,device);lease.put(device,System.currentTimeMillis()+12000);suspended.remove(device);}
 public void suspend(UUID owner,UUID device){owns(owner,device);suspended.add(device);lease.remove(device);cancel(owner,device);sent.remove(device);controls();}
 // A Vision question is private to its requesting dialog, never a chat or wake command.
 private final Map<UUID,UUID> visionSessions=new HashMap<>();
 private record WakeTicket(UUID id,UUID connection,long expires,UUID captured){}
 private final Map<UUID,WakeTicket> visionWake=new HashMap<>();

 synchronized View armVision(UUID owner,UUID device,UUID id){
  owns(owner,device);
  long now=System.currentTimeMillis();
  var connection=agents.toolConnection(device,VoiceProtocol.CAPABILITY);
  var prefs=preferences(device);
  if(id==null || connection==null || !prefs.enabled() || blocker(device,connection,prefs)!=null
      || suspended.contains(device)||lease.getOrDefault(device,0L)<=now||interactionBusy(device)
      || visionWake.containsKey(device)||visionSessions.containsKey(device))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"VISION_WAKE_UNAVAILABLE");
  visionWake.put(device,new WakeTicket(id,connection,now+30000,null));
  return new View(device,id,"WAITING_WAKE","",now);
 }
 public synchronized View start(UUID owner,UUID device,UUID id){
  return start(owner,device,id,false);
 }
 synchronized View start(UUID owner,UUID device,UUID id,boolean vision){
  owns(owner,device);
  if(id==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"VOICE_SESSION_ID_REQUIRED");
  var old=latest.get(device);
  if(old!=null&&old.id().equals(id)){
   if(vision!=id.equals(visionSessions.get(device)))throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_BUSY");
   return old;
  }
  if(interactionActive(old)&&System.currentTimeMillis()-old.at()<20000)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_BUSY");
  visionWake.remove(device);
  var view=begin(device,id,agents.toolConnection(device,VoiceProtocol.CAPABILITY),preferences(device),false);
  if(vision)visionSessions.put(device,id);else visionSessions.remove(device);
  return view;
 }

 synchronized View vision(UUID owner,UUID device,UUID id){
  owns(owner,device);
  var view=latest.get(device);
  var ticket=visionWake.get(device);
  var actual=id;
  if(ticket!=null){
   if(!ticket.id().equals(id))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"VISION_SESSION_UNAVAILABLE");
   if(ticket.captured()==null){
    if(ticket.expires()<=System.currentTimeMillis())throw new ResponseStatusException(HttpStatus.GONE,"VISION_WAKE_EXPIRED");
    return new View(device,id,"WAITING_WAKE","",ticket.expires()-30000);
   }
   actual=ticket.captured();
  }
  if(view==null||!view.id().equals(actual)||!actual.equals(visionSessions.get(device))||
      System.currentTimeMillis()-view.at()>30000)
   throw new ResponseStatusException(HttpStatus.NOT_FOUND,"VISION_SESSION_UNAVAILABLE");
  return new View(device,id,view.state(),view.transcript(),view.at(),view.source(),view.level());
 }

 synchronized void stopVision(UUID owner,UUID device,UUID id){
  var view=vision(owner,device,id);
  visionWake.remove(device);
  if(view.state().equals("WAITING_WAKE"))return;
  if(interactionActive(view))cancelCurrent(device);
  latest.remove(device);
  visionSessions.remove(device);
 }

 private View failure(UUID device,UUID id,String code,Source source){
  audioSessions.remove(device);
  var result=new View(device,id,"ERROR",code,System.currentTimeMillis(),source);
  latest.put(device,result);
  return result;
 }

 private View begin(UUID device,UUID id,UUID connection,Preferences prefs,boolean wake){
  String reason=blocker(device,connection,prefs);
  if(reason!=null)return failure(device,id,reason,null);
  if(suspended.contains(device))return failure(device,id,"VOICE_DEVICE_UNAVAILABLE",null);
  var view=new View(device,id,wake?"ACTIVATED":"STARTING","",System.currentTimeMillis());
  latest.put(device,view);
  audioSessions.put(device,new AudioSession(id,connection));
  try {
   if(agents.sendTool(device,connection,new VoiceProtocol.Start(id,true)))return view;
  }catch(java.io.IOException disconnected){
   return failure(device,id,"VOICE_AGENT_DISCONNECTED",null);
  }
  return failure(device,id,"VOICE_AGENT_DISCONNECTED",null);
 }
 public synchronized void cancel(UUID owner,UUID device){owns(owner,device);cancelCurrent(device);}
 private void cancelCurrent(UUID device){visionWake.remove(device);audioSessions.remove(device);var old=latest.get(device);if(old!=null){var c=agents.toolConnection(device,VoiceProtocol.CAPABILITY);if(c!=null)try{agents.sendTool(device,c,new VoiceProtocol.Stop(old.id()));}catch(java.io.IOException ignored){}latest.put(device,new View(device,old.id(),"CANCELLED","",System.currentTimeMillis()));}}
 public synchronized View requireFinal(UUID owner,UUID device,UUID session){owns(owner,device);var v=latest.get(device);if(v==null||v.id().equals(visionSessions.get(device))||!v.id().equals(session)||!v.state().equals("FINAL")||v.source()!=Source.GROQ||v.transcript().isBlank())throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_FINAL_UNAVAILABLE");return v;}
 public List<View> list(UUID owner){
  var ids=jdbc.sql("SELECT id FROM devices WHERE owner_id=? AND revoked_at IS NULL").param(owner).query(UUID.class).list();
  synchronized(this){
   return ids.stream().map(latest::get).filter(Objects::nonNull)
      .filter(v->!v.id().equals(visionSessions.get(v.device()))).toList();
  }
 }
 @EventListener public synchronized void receive(AgentConnections.VoiceReceipt receipt){
  var device=receipt.device();
  var event=receipt.event();
  var old=latest.get(device);
  long now=System.currentTimeMillis();
  if(!receipt.connection().equals(agents.toolConnection(device,VoiceProtocol.CAPABILITY)))return;
  if(event.state().equals("ACTIVATED")){
   if(latest.size()>=64 && old==null)return;
   if(suspended.contains(device)||lease.getOrDefault(device,0L)<=now)return;
   if(old!=null&&(old.id().equals(event.id())||now-old.at()<4000||interactionBusy(device)))return;
   var prefs=preferences(device);
   if(prefs.enabled()){
    var ticket=visionWake.remove(device);
    if(ticket!=null&&ticket.captured()==null){
     if(ticket.expires()<=now||!ticket.connection().equals(receipt.connection()))return;
     visionSessions.put(device,event.id());
     visionWake.put(device,new WakeTicket(ticket.id(),ticket.connection(),ticket.expires(),event.id()));
    }else visionSessions.remove(device);
    begin(device,event.id(),receipt.connection(),prefs,true);
   }
   return;
  }
  var session=audioSessions.get(device);
  if(session==null||!session.id().equals(event.id())||!session.connection().equals(receipt.connection())
      ||old==null||!old.id().equals(event.id()))return;
  switch(event.state()){
   case "LISTENING" -> {
    if(Set.of("ACTIVATED","STARTING").contains(old.state()))
     latest.put(device,new View(device,event.id(),"LISTENING","",now));
   }
   case "PARTIAL" -> {
    if(old.state().equals("LISTENING") && event.transcript().matches("LEVEL_[0-9]")){
     // Preserve the capture start time. Meter updates cannot extend session expiry.
     latest.put(device,new View(device,event.id(),"LISTENING","",old.at(),old.source(),event.transcript().charAt(6)-'0'));
    }
   }
   case "ERROR" -> failure(device,event.id(),event.transcript().matches("[A-Z_]{1,40}")
       ?event.transcript():"ASR_RECOGNITION_FAILED",null);
   case "CANCELLED" -> {
    audioSessions.remove(device);
    latest.put(device,new View(device,event.id(),"CANCELLED","",now));
   }
   default -> { /* Agent transcripts are never accepted. Only Groq can produce FINAL. */ }
  }
 }

 @EventListener public synchronized void receiveAudio(AgentConnections.VoiceAudioReceipt receipt){
  var device=receipt.device();
  var audio=receipt.audio();
  var view=latest.get(device);
  var session=audioSessions.get(device);
  if(view==null||!audio.id().equals(view.id())||!view.state().equals("LISTENING")
      ||System.currentTimeMillis()-view.at()>20000||session==null||!session.id().equals(audio.id())
      ||!receipt.connection().equals(session.connection())
      ||!session.connection().equals(agents.toolConnection(device,VoiceAudio.CAPABILITY)))return;
  audioSessions.remove(device);
  String reason=blocker(device,session.connection(),preferences(device));
  if(reason!=null||suspended.contains(device)){
   failure(device,audio.id(),reason!=null?reason:"VOICE_DEVICE_UNAVAILABLE",null);
   return;
  }
  if(!cloudSlots.tryAcquire()){failure(device,audio.id(),"GROQ_BUSY",null);return;}
  var processing=new View(device,audio.id(),"TRANSCRIBING","",System.currentTimeMillis(),Source.GROQ);
  latest.put(device,processing);
  CompletableFuture<String> recognition;
  try {
   recognition=groqAsr.recognize(audio.pcm());
  } catch(RuntimeException rejected){
   cloudSlots.release();
   failure(device,audio.id(),"GROQ_UNAVAILABLE",Source.GROQ);
   return;
  }
  recognition.whenComplete((text,error)->{
   cloudSlots.release();
   synchronized(this){
    if(latest.get(device)!=processing)return;
    if(!receipt.connection().equals(agents.toolConnection(device,VoiceAudio.CAPABILITY))){
     failure(device,audio.id(),"VOICE_AGENT_DISCONNECTED",null);
    }else if(suspended.contains(device)||!Boolean.TRUE.equals(preferences(device).groqAsr())){
     failure(device,audio.id(),"GROQ_CONSENT_REQUIRED",null);
    }else if(error!=null){
     failure(device,audio.id(),GroqAsr.errorCode(error),Source.GROQ);
    }else if(text==null||text.isBlank()||text.length()>1000){
     failure(device,audio.id(),"GROQ_INVALID_RESPONSE",Source.GROQ);
    }else{
     latest.put(device,new View(device,audio.id(),"FINAL",text,System.currentTimeMillis(),Source.GROQ));
    }
   }
  });
 }
 private boolean interactionBusy(UUID device){
  var v=latest.get(device);if(v==null)return false;
  if(interactionActive(v))return System.currentTimeMillis()-v.at()<20000;
  if(!v.state().equals("FINAL"))return false;
  boolean unfinished=jdbc.sql("SELECT EXISTS(SELECT 1 FROM voice_submissions s JOIN ai_requests r ON r.id=s.request_id WHERE s.session_id=? AND r.device_id=? AND r.status IN ('QUEUED','RUNNING','WAITING_TOOL'))").params(v.id(),device).query(Boolean.class).single();
  boolean speaking=jdbc.sql("SELECT EXISTS(SELECT 1 FROM speech_jobs WHERE device_id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING'))").param(device).query(Boolean.class).single();
  boolean unsubmitted=!jdbc.sql("SELECT EXISTS(SELECT 1 FROM voice_submissions WHERE session_id=?)").param(v.id()).query(Boolean.class).single()&&System.currentTimeMillis()-v.at()<30000;
  return unfinished||speaking||unsubmitted;
 }
 synchronized void expireVision(long now){
  visionWake.entrySet().removeIf(entry->entry.getValue().captured()==null && entry.getValue().expires()<=now);
  visionSessions.entrySet().removeIf(entry->{
   var device=entry.getKey();
   var view=latest.get(device);
   if(view==null||!entry.getValue().equals(view.id()))return true;
   if(now-view.at()<=30000)return false;
   if(interactionActive(view))cancelCurrent(device);
   latest.remove(device);
   visionWake.remove(device);
   return true;
  });
 }
 @Scheduled(fixedDelay=1000) public void controls(){
  expireVision(System.currentTimeMillis());
  var ids=jdbc.sql("SELECT id FROM devices WHERE revoked_at IS NULL").query(UUID.class).list();
  for(var device:ids){
   var connection=agents.toolConnection(device,VoiceProtocol.CAPABILITY);
   if(connection==null){sent.remove(device);continue;}
   var prefs=preferences(device);
   boolean enabled=prefs.enabled()&&!suspended.contains(device)
      &&lease.getOrDefault(device,0L)>System.currentTimeMillis()
      &&connection.equals(agents.toolConnection(device,VoiceAudio.CAPABILITY))&&!interactionBusy(device);
   String signature=connection+":"+enabled;
   if(signature.equals(sent.get(device)))continue;
   try{
    // This grants only local wake detection. A per-turn Start grants audio capture.
    if(agents.sendTool(device,connection,new VoiceProtocol.Control(enabled,false)))sent.put(device,signature);
   }catch(java.io.IOException failed){sent.remove(device);}
  }
 }
}
