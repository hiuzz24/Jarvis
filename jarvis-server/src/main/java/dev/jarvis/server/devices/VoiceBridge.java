package dev.jarvis.server.devices;
import dev.jarvis.shared.protocol.VoiceProtocol;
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
 public record Preferences(boolean enabled,boolean background){}
 public record View(UUID device,UUID id,String state,String transcript,long at){}
 public record Observation(String state,long ageMs,String errorCode){}
 public record Status(boolean preferenceEnabled,boolean background,boolean leaseActive,long leaseRemainingMs,boolean suspended,boolean agentVoiceCapability,Observation lastObservation,boolean controlSent,boolean micEnabled){}
 private final JdbcClient jdbc;private final AgentConnections agents;
 private final Map<UUID,View> latest=new ConcurrentHashMap<>();
 private final Map<UUID,Long> lease=new ConcurrentHashMap<>();
 private final Set<UUID> suspended=ConcurrentHashMap.newKeySet();
 private final Map<UUID,String> sent=new ConcurrentHashMap<>();
 public VoiceBridge(JdbcClient jdbc,AgentConnections agents){this.jdbc=jdbc;this.agents=agents;}
 private void owns(UUID owner,UUID device){if(!jdbc.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=? AND revoked_at IS NULL)").params(device,owner).query(Boolean.class).single())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Device not found");}
 public Preferences get(UUID owner,UUID device){owns(owner,device);return preferences(device);}
 private Preferences preferences(UUID device){return jdbc.sql("SELECT enabled,background FROM device_voice_preferences WHERE device_id=?").param(device).query((r,n)->new Preferences(r.getBoolean(1),r.getBoolean(2))).optional().orElse(new Preferences(false,false));}
 /** Read-only diagnostics: never exposes transcripts or machine paths. */
 public Status status(UUID owner,UUID device){
  owns(owner,device);var p=preferences(device);long now=System.currentTimeMillis();long remaining=Math.max(0,lease.getOrDefault(device,0L)-now);
  String signature=sent.get(device);
  return new Status(p.enabled(),p.background(),remaining>0,remaining,suspended.contains(device),agents.toolConnection(device,VoiceProtocol.CAPABILITY)!=null,observe(latest.get(device),now),signature!=null,signature!=null&&signature.endsWith(":true"));
 }
 static Observation observe(View v,long now){
  if(v==null)return null;
  String code=v.state().equals("ERROR")&&v.transcript().matches("[A-Z_]{1,40}")?v.transcript():null;
  return new Observation(v.state(),Math.max(0,now-v.at()),code);
 }
 public Preferences configure(UUID owner,UUID device,Preferences value){owns(owner,device);jdbc.sql("INSERT INTO device_voice_preferences(device_id,enabled,background) VALUES(?,?,?) ON CONFLICT(device_id) DO UPDATE SET enabled=EXCLUDED.enabled,background=EXCLUDED.background,updated_at=clock_timestamp()").params(device,value.enabled(),value.background()).update();if(!value.enabled())cancel(owner,device);sent.remove(device);return value;}
 public void lease(UUID owner,UUID device){owns(owner,device);lease.put(device,System.currentTimeMillis()+12000);suspended.remove(device);}
 public void suspend(UUID owner,UUID device){owns(owner,device);suspended.add(device);lease.remove(device);cancel(owner,device);sent.remove(device);controls();}
 public View start(UUID owner,UUID device,UUID id){owns(owner,device);if(id==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"VOICE_SESSION_ID_REQUIRED");var old=latest.get(device);if(old!=null&&old.id().equals(id))return old;if(old!=null&&Set.of("STARTING","ACTIVATED","LISTENING","PARTIAL").contains(old.state())&&System.currentTimeMillis()-old.at()<20000)throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_BUSY");var connection=agents.toolConnection(device,VoiceProtocol.CAPABILITY);if(connection==null)throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_AGENT_UNAVAILABLE");var view=new View(device,id,"STARTING","",System.currentTimeMillis());latest.put(device,view);try{if(!agents.sendTool(device,connection,new VoiceProtocol.Start(id)))throw new java.io.IOException();}catch(java.io.IOException failed){latest.remove(device,view);throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_AGENT_DISCONNECTED");}return view;}
 public void cancel(UUID owner,UUID device){owns(owner,device);var old=latest.get(device);if(old!=null){var c=agents.toolConnection(device,VoiceProtocol.CAPABILITY);if(c!=null)try{agents.sendTool(device,c,new VoiceProtocol.Stop(old.id()));}catch(java.io.IOException ignored){}latest.put(device,new View(device,old.id(),"CANCELLED","",System.currentTimeMillis()));}}
 public View requireFinal(UUID owner,UUID device,UUID session){owns(owner,device);var v=latest.get(device);if(v==null||!v.id().equals(session)||!v.state().equals("FINAL")||v.transcript().isBlank())throw new ResponseStatusException(HttpStatus.CONFLICT,"VOICE_FINAL_UNAVAILABLE");return v;}
 public List<View> list(UUID owner){var ids=jdbc.sql("SELECT id FROM devices WHERE owner_id=? AND revoked_at IS NULL").param(owner).query(UUID.class).list();return ids.stream().map(latest::get).filter(Objects::nonNull).toList();}
 @EventListener public synchronized void receive(AgentConnections.VoiceReceipt receipt){
  var e=receipt.event();var old=latest.get(receipt.device());long now=System.currentTimeMillis();
  if(e.state().equals("ACTIVATED")){
   if(!preferences(receipt.device()).enabled()||suspended.contains(receipt.device())||(old!=null&&now-old.at()<4000))return;
  }else if(old==null||!old.id().equals(e.id())||Set.of("FINAL","ERROR","CANCELLED").contains(old.state()))return;
  if(e.state().equals("FINAL")&&old!=null&&!Set.of("LISTENING","PARTIAL").contains(old.state()))return;
  if(latest.size()>=64&&!latest.containsKey(receipt.device()))return;
  latest.put(receipt.device(),new View(receipt.device(),e.id(),e.state(),e.transcript(),now));
 }
 private boolean interactionBusy(UUID device){
  var v=latest.get(device);if(v==null)return false;
  if(Set.of("STARTING","ACTIVATED","LISTENING","PARTIAL").contains(v.state()))return true;
  if(!v.state().equals("FINAL"))return false;
  boolean unfinished=jdbc.sql("SELECT EXISTS(SELECT 1 FROM voice_submissions s JOIN ai_requests r ON r.id=s.request_id WHERE s.session_id=? AND r.device_id=? AND r.status IN ('QUEUED','RUNNING','WAITING_TOOL'))").params(v.id(),device).query(Boolean.class).single();
  boolean speaking=jdbc.sql("SELECT EXISTS(SELECT 1 FROM speech_jobs WHERE device_id=? AND status IN ('QUEUED','SYNTHESIZING','SENDING','RECEIVING','SPEAKING'))").param(device).query(Boolean.class).single();
  boolean unsubmitted=!jdbc.sql("SELECT EXISTS(SELECT 1 FROM voice_submissions WHERE session_id=?)").param(v.id()).query(Boolean.class).single()&&System.currentTimeMillis()-v.at()<30000;
  return unfinished||speaking||unsubmitted;
 }
 @Scheduled(fixedDelay=1000) public void controls(){
  var ids=jdbc.sql("SELECT id FROM devices WHERE revoked_at IS NULL").query(UUID.class).list();
  for(var device:ids){var c=agents.toolConnection(device,VoiceProtocol.CAPABILITY);if(c==null){sent.remove(device);continue;}var p=preferences(device);boolean enabled=p.enabled()&&!suspended.contains(device)&&lease.getOrDefault(device,0L)>System.currentTimeMillis()&&!interactionBusy(device);String signature=c+":"+enabled;if(signature.equals(sent.get(device)))continue;try{if(agents.sendTool(device,c,new VoiceProtocol.Control(enabled)))sent.put(device,signature);}catch(java.io.IOException failed){sent.remove(device);}}
 }
}
