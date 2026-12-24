
package dev.jarvis.server.chat;

import dev.jarvis.server.JarvisServerApplication;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL",matches="jdbc:postgresql:.+")
@org.springframework.context.annotation.Import(GeminiQuotaIntegrationTest.LegacyQuota.class)
@SpringBootTest(classes=JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,useMainMethod=SpringBootTest.UseMainMethod.ALWAYS)
class GeminiQuotaIntegrationTest {
 // Retired adapter lives in test sources only. Keep transactional admission under Spring.
 @org.springframework.boot.test.context.TestConfiguration
 static class LegacyQuota {
  @org.springframework.context.annotation.Bean GeminiSettings settings(){return new GeminiSettings("fixture","quota-test",30,5,"low",true,4096);}
  @org.springframework.context.annotation.Bean GeminiQuotaStore store(JdbcClient db,GeminiSettings cfg){return new GeminiQuotaStore(db,cfg);}
 }
 static final String SCHEMA="gquota_"+UUID.randomUUID().toString().replace("-","");
 @DynamicPropertySource static void db(DynamicPropertyRegistry r){
  r.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
  r.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
  r.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
  r.add("spring.flyway.schemas",()->SCHEMA);
  r.add("jarvis-gemini.project-ref",()->"quota-test");
 }
 @Autowired GeminiQuotaStore quota;@Autowired GeminiSettings settings;@Autowired JdbcClient jdbc;
 @BeforeEach void reset(){jdbc.sql("DELETE FROM gemini_attempts").update();jdbc.sql("DELETE FROM gemini_model_state").update();}
 @Test void concurrentReservationsNeverOverbookMinuteLimit()throws Exception{
  String model=GeminiModels.IDS.getFirst();
  try(var executor=Executors.newFixedThreadPool(6)){
   var jobs=new ArrayList<Callable<GeminiQuotaStore.Ticket>>();
   for(int i=0;i<6;i++)jobs.add(()->quota.admit(UUID.randomUUID(),null,model,1000,Instant.now()));
   var answers=executor.invokeAll(jobs);
   long admitted=0;for(var f:answers)if(f.get().id()!=null)admitted++;
   assertEquals(5,admitted);
   assertEquals(5,jdbc.sql("SELECT count(*) FROM gemini_attempts WHERE state='RUNNING'").query(Integer.class).single());
  }
 }
 @Test void confirmedQuotaSurvivesNewStoreAndKeyRotationUntilReset(){
  String model=GeminiModels.IDS.getFirst();Instant now=Instant.now();
  var ticket=quota.admit(UUID.randomUUID(),null,model,1000,now);assertNotNull(ticket.id());
  quota.fail(ticket.id(),model,new GeminiErrors.Error(GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED,GeminiErrors.nextReset(now),true));
  var rotated=new GeminiSettings("rotated_fixture_key_not_real",settings.projectRef(),30,5,"low",true,4096);
  var reloaded=new GeminiQuotaStore(jdbc,rotated);
  assertEquals("ZERO_DAILY_QUOTA",reloaded.state(model).reason());
  assertNull(quota.admit(UUID.randomUUID(),null,model,1000,now).id());
  jdbc.sql("UPDATE gemini_model_state SET blocked_until=clock_timestamp()-interval '1 second'").update();
  assertNotNull(quota.admit(UUID.randomUUID(),null,model,1000,Instant.now()).id());
 }
 @Test void staleInflightRecoveryAndEstimatesAreNotProviderConfirmed(){
  String model=GeminiModels.IDS.getFirst();
  var old=quota.admit(UUID.randomUUID(),null,model,1000,Instant.now());assertNotNull(old.id());
  jdbc.sql("UPDATE gemini_attempts SET started_at=clock_timestamp()-interval '2 minutes' WHERE id=?").param(old.id()).update();
  assertNotNull(quota.admit(UUID.randomUUID(),null,model,1000,Instant.now()).id());
  assertEquals("INTERRUPTED",jdbc.sql("SELECT state FROM gemini_attempts WHERE id=?").param(old.id()).query(String.class).single());
  var view=quota.views().stream().filter(v->v.model().equals(model)).findFirst().orElseThrow();
  assertEquals(2,view.observedRequests());assertNull(view.confirmedUnavailable());
 }
}
