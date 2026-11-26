package dev.jarvis.server.chat;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Owner/provider authorization. Browser preferences never grant transmission permission. */
@Service
public class CloudConsents {
 public static final String POLICY="cloud-text-v1";
 public static final String SCOPE="message,recent-provider-context,tool-catalog,verified-results";
 public enum Mode { ASK, ALWAYS, NEVER }
 public record View(String provider, Mode mode, String policyVersion, String dataScope, long revision) {}
 private final JdbcClient jdbc;
 public CloudConsents(JdbcClient jdbc) { this.jdbc=jdbc; }
 private void provider(String id) { if(!Set.of("gemini","qwen").contains(id)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown cloud provider"); }
 public View get(UUID owner,String provider) {
  provider(provider);
  return jdbc.sql("SELECT * FROM owner_cloud_consents WHERE owner_id=? AND provider=?").params(owner,provider)
   .query((r,n)->new View(provider,Mode.valueOf(r.getString("mode")),r.getString("policy_version"),r.getString("data_scope"),r.getLong("revision")))
   .optional().orElse(new View(provider,Mode.ASK,POLICY,SCOPE,0));
 }
 public List<View> list(UUID owner) { return List.of(get(owner,"gemini"),get(owner,"qwen")); }
 @Transactional public View update(UUID owner,String provider,Mode mode,String policy,String scope) {
  provider(provider);
  if(mode==null || !POLICY.equals(policy) || !SCOPE.equals(scope)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Review the current consent policy and data scope");
  jdbc.sql("SELECT id FROM users WHERE id=? FOR UPDATE").param(owner).query(UUID.class).single();
  jdbc.sql("INSERT INTO owner_cloud_consents(owner_id,provider,mode,policy_version,data_scope) VALUES(?,?,?,?,?) ON CONFLICT(owner_id,provider) DO UPDATE SET mode=EXCLUDED.mode,policy_version=EXCLUDED.policy_version,data_scope=EXCLUDED.data_scope,revision=owner_cloud_consents.revision+1,updated_at=clock_timestamp()")
   .params(owner,provider,mode.name(),policy,scope).update();
  View view=get(owner,provider);
  jdbc.sql("INSERT INTO owner_cloud_consent_audit(id,owner_id,provider,mode,policy_version,data_scope,revision) VALUES(?,?,?,?,?,?,?)")
   .params(UUID.randomUUID(),owner,provider,mode.name(),policy,scope,view.revision()).update();
  return view;
 }
 public View authorize(UUID owner,String provider,boolean perTurn) {
  View v=get(owner,provider);
  if(v.mode()==Mode.NEVER) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"CLOUD_CONSENT_DENIED");
  if(!POLICY.equals(v.policyVersion()) || !SCOPE.equals(v.dataScope()) || (v.mode()!=Mode.ALWAYS && !perTurn))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"CLOUD_CONSENT_REQUIRED");
  return v;
 }
 public void bind(UUID request,long revision) { jdbc.sql("UPDATE ai_requests SET consent_revision=? WHERE id=?").params(revision,request).update(); }
 public boolean valid(UUID request) {
  return jdbc.sql("SELECT c.owner_id, r.provider, r.cloud_consent, COALESCE(r.consent_revision,0) revision FROM ai_requests r JOIN conversations c ON c.id=r.conversation_id WHERE r.id=?")
   .param(request).query((r,n)->{
    if("mock".equals(r.getString("provider"))) return true;
    var v=get(r.getObject("owner_id",UUID.class),r.getString("provider"));
    return r.getBoolean("cloud_consent") && v.mode()!=Mode.NEVER && v.revision()==r.getLong("revision") && POLICY.equals(v.policyVersion()) && SCOPE.equals(v.dataScope());
   }).optional().orElse(false);
 }
 public void requireValid(UUID request) { if(!valid(request)) throw new AiProvider.Failure("CLOUD_CONSENT_REVOKED"); }
}
