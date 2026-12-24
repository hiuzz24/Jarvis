package dev.jarvis.server.chat;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/** Opt-in real Server/Agent cancellation on a task-owned fixture. Only the model is scripted. */
@EnabledIfEnvironmentVariable(named="NEXA_PHYSICAL_STOP_APPROVED",matches="SYNTHETIC_FIXTURE_ONLY")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true","jarvis-deepseek.api-key=synthetic-fixture-unused"})
class PhysicalAgentStopAcceptanceTest {
 static String readText(Path p)throws Exception{return Files.readString(p);}
 static final ObjectMapper JSON=AgentProtocol.mapper();
 static final String SCHEMA="physical_stop_"+UUID.randomUUID().toString().replace("-","");
 static final Path BASE=evidenceBase();
 static Path evidenceBase(){
  String configured=System.getenv("NEXA_STOP_EVIDENCE_DIR");
  Path base=Path.of(configured==null?"D:/jarvis/.local/nexa-stop-harness-1123-20261221":configured).toAbsolutePath().normalize();
  if(!base.startsWith(Path.of("D:/jarvis/.local").toAbsolutePath().normalize()))throw new IllegalArgumentException("Evidence must stay beneath D:/jarvis/.local");
  return base;
 }
 static final Path TASK=BASE.resolve(SCHEMA);
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){
  p.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
  p.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));p.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));p.add("spring.flyway.schemas",()->SCHEMA);
 }
 @LocalServerPort int port;
 @Autowired JdbcClient jdbc; @Autowired LoopCoordinator loop; @Autowired LoopStore store; @Autowired ChatStore chats;
 @MockitoSpyBean ToolResults toolResults;
 @MockitoBean DeepSeekCloudProvider provider; @MockitoBean AiWorker worker;
 static JsonNode body(HttpResponse<String> r)throws Exception{return JSON.readTree(r.body());}
 record Csrf(String header,String token){}
 void call(String id,String name,JsonNode args)throws Exception{
  assertNull(NativeToolSchema.validationError(name,args));
  when(provider.buildNativeRequest(anyList(),anySet())).thenReturn(JSON.createObjectNode());
  when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(new NativeToolCall(id,name,args.toString(),args,null)),new AiProvider.Usage(1,1),"tool_calls"));
 }
 void approvePending(Browser owner,UUID run)throws Exception{
  for(var c:store.calls(run))if(c.request()!=null&&!"FINAL".equals(c.state())){
   var v=body(owner.get("/tool-requests/"+c.request()));
   if("PENDING_APPROVAL".equals(v.path("status").asText()))assertEquals(200,owner.mutate("POST","/approvals/"+v.path("approval").path("id").asText()+"/approve",null,null).statusCode());
  }
 }
 @Test void cancelWhileRealAgentTypes()throws Exception{
  Files.createDirectories(TASK.resolve("tmp"));Files.createDirectories(TASK.resolve("agent-state-"+SCHEMA));Process agent=null,fixture=null,nativeUi=null;
  boolean nativeButton="INSTALLED_SYNTHETIC_ONLY".equals(System.getenv("NEXA_NATIVE_STOP_UI_APPROVED"));

  when(provider.status(anyString())).thenReturn(new AiProvider.Status("deepseek",DeepSeekCloudProvider.MODEL,true,null));
  try(var owner=new Browser()){
   var credentials=Map.of("username","physical-stop-owner","password",UUID.randomUUID().toString());
   assertEquals(201,owner.mutate("POST","/setup/owner",credentials,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",credentials,null).statusCode());
   var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),"-Djava.awt.headless=true","-Djarvis.agent.port="+port,"-Djarvis.microphone.name=NEXA_NO_REAL_MIC","-Djava.io.tmpdir="+TASK.resolve("tmp"),"-jar","D:/jarvis/jarvis-agent/target/jarvis-agent-0.0.1.jar");
   pb.directory(TASK.toFile());pb.environment().put("JARVIS_AGENT_STATE_DIR",TASK.resolve("agent-state-"+SCHEMA).toString());pb.environment().put("COMPUTERNAME","NEXA-STOP-SYNTHETIC");
   for(String key:List.of("DEEPSEEK_API_KEY","GROQ_API_KEY","QWEN_API_KEY","DASHSCOPE_API_KEY"))pb.environment().remove(key);
   pb.redirectOutput(TASK.resolve("agent-out.log").toFile());pb.redirectError(TASK.resolve("agent-error.log").toFile());agent=pb.start();agent.getOutputStream().write((pair.path("code").asText()+"\n").getBytes());agent.getOutputStream().flush();
   UUID device=null;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
   while(device==null&&System.nanoTime()<end){for(var d:body(owner.get("/devices")))if("ONLINE".equals(d.path("status").asText()))device=UUID.fromString(d.path("id").asText());Thread.sleep(100);}
   assertNotNull(device,"Real authenticated Agent online");
   for(String tool:List.of("uia_snapshot","window_input_action"))assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ASK","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());
   var conv=body(owner.mutate("POST","/conversations",Map.of("title","Physical Stop synthetic"),null));
   var turn=owner.mutate("POST","/conversations/"+conv.path("id").asText()+"/messages",Map.of("content","Synthetic fixture typing cancellation acceptance","provider","deepseek","model",DeepSeekCloudProvider.MODEL,"deviceId",device,"cloudConsent",true,"executionMode","DRIVE"),UUID.randomUUID());
   assertEquals(202,turn.statusCode(),turn::body);UUID run=UUID.fromString(body(turn).path("id").asText());
   if(nativeButton){
    nativeUi=new ProcessBuilder("node.exe","D:/jarvis/tests/e2e/native-stop-agent.cjs").directory(Path.of("D:/jarvis").toFile()).redirectOutput(TASK.resolve("native-harness-out.log").toFile()).redirectError(TASK.resolve("native-harness-error.log").toFile()).start();
    nativeUi.getOutputStream().write((JSON.writeValueAsString(Map.of("task",TASK.toString(),"apiPort",port,"credentials",credentials,"run",run.toString()))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));nativeUi.getOutputStream().close();
    end=System.nanoTime()+TimeUnit.SECONDS.toNanos(55);while(!Files.exists(TASK.resolve("native-ui-ready.json"))&&nativeUi.isAlive()&&System.nanoTime()<end)Thread.sleep(50);
    assertTrue(Files.exists(TASK.resolve("native-ui-ready.json")),"Installed native app authenticated and ready; inspect native-harness-error.log");
   }
   fixture=new ProcessBuilder(BASE.resolve("PhysicalStopFixture.exe").toString(),TASK.resolve("fixture-state").toString()).directory(TASK.toFile()).start();
   Path focusDir=TASK.resolve("fixture-state");end=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
   while(!Files.exists(focusDir.resolve("ready.txt"))&&System.nanoTime()<end)Thread.sleep(20);
   assertTrue(Files.exists(focusDir.resolve("ready.txt")),"Task-owned fixture ready");
   Files.writeString(focusDir.resolve("focus.request"),SCHEMA);
   while(!Files.exists(focusDir.resolve("focus.ack"))&&System.nanoTime()<end)Thread.sleep(20);
   String focused=Files.readString(focusDir.resolve("focus.ack"));
   assertTrue(focused.startsWith(SCHEMA+"|True|"+fixture.pid()+"|"),"Actual fixture focus verified: "+focused);
   call("observe","uia_snapshot",JSON.createObjectNode().put("app","NEXA Stop Acceptance Fixture"));loop.process(run);approvePending(owner,run);
   end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
   while(System.nanoTime()<end){loop.reconcile();if(!store.calls(run).isEmpty()&&"FINAL".equals(store.calls(run).getFirst().state()))break;Thread.sleep(50);}
   var observed=store.calls(run).getFirst().result();Files.writeString(TASK.resolve("observation.json"),observed.toPrettyString());assertEquals("verified",observed.path("status").asText());
   var data=observed.path("data");String ref=null;for(var v:data.path("refs"))if("edit".equals(v.path("k").asText())&&v.path("n").asText().startsWith("Input Field"))ref=v.path("r").asText();assertNotNull(ref);
   String text="NEXA_SYNTHETIC_STOP_".repeat(10);assertTrue(text.length()<=200);
   Csrf cancelCsrf=owner.csrf();
   Files.writeString(TASK.resolve("typing-proposal-at.txt"),Instant.now().toString());
   call("typing","window_input_action",JSON.createObjectNode().put("binding_id",data.path("bindingId").asText()).put("snapshot_id",data.path("snapshotId").asText()).put("ref",ref).put("action","type").put("effect_class","LOCAL_UI").put("text",text));loop.process(run);approvePending(owner,run);
   Path state=TASK.resolve("fixture-state/text.txt");String prefix="";end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
   while(prefix.isEmpty()&&System.nanoTime()<end){try{prefix=Files.readString(state);}catch(java.io.IOException writing){prefix="";}if(prefix.isEmpty())Thread.sleep(1);}
   Files.writeString(TASK.resolve("fixture-diagnostic.json"),JSON.createObjectNode().put("fixtureAlive",fixture.isAlive()).put("fixturePid",fixture.pid()).put("observedChars",prefix.length()).put("at",Instant.now().toString()).toPrettyString());
   if(prefix.isEmpty()) {
    loop.reconcile();
    var diagnostic=JSON.createObjectNode().put("at",Instant.now().toString());
    for(var c:store.calls(run))if("typing".equals(c.id())){
     diagnostic.put("callState",c.state());
     if(c.result()!=null){
      diagnostic.put("receiptStatus",c.result().path("status").asText());
      diagnostic.put("code",c.result().path("code").asText());
      diagnostic.put("inputStatus",c.result().path("data").path("status").asText());
      diagnostic.put("reason",c.result().path("data").path("reason").asText());
      diagnostic.set("effectOccurred",c.result().path("data").path("effectOccurred"));
     }
    }
    Files.writeString(TASK.resolve("zero-input-result.json"),diagnostic.toPrettyString());
   }
   assertFalse(prefix.isEmpty(),"Actual fixture received input");assertTrue(prefix.length()<text.length(),"Cancellation must overlap typing, not occur after completion");
   UUID typingRequest=store.calls(run).stream().filter(c->"typing".equals(c.id())).findFirst().orElseThrow().request();
   UUID agentConnection=jdbc.sql("SELECT connection_id FROM tool_executions WHERE request_id=?").param(typingRequest).query(UUID.class).single();
   Instant cancelAtUtc=Instant.now();long cancelAt=System.nanoTime();int cancelHttp;
   if(nativeButton){Files.writeString(TASK.resolve("click-stop.request"),"synthetic typing has begun");end=System.nanoTime()+TimeUnit.SECONDS.toNanos(9);while(!Files.exists(TASK.resolve("native-button-result.json"))&&nativeUi.isAlive()&&System.nanoTime()<end)Thread.sleep(2);assertTrue(Files.exists(TASK.resolve("native-button-result.json")),"Real native Stop button must cancel this run");cancelHttp=JSON.readTree(Files.readString(TASK.resolve("native-button-result.json"))).path("cancelHttp").asInt();}
   else {var cancelled=owner.send("POST","/ai/turns/"+run+"/cancel",null,null,cancelCsrf).get(6,TimeUnit.SECONDS);cancelHttp=cancelled.statusCode();}
   assertEquals(200,cancelHttp);
   long cancelResponseAt=System.nanoTime();
   Thread.sleep(1000);String finalText=Files.readString(state);Thread.sleep(500);assertEquals(finalText,Files.readString(state),"No late input after Stop");assertTrue(finalText.length()<text.length());
   verify(toolResults,timeout(3000).atLeastOnce()).rejection(eq(device),eq(agentConnection),argThat(frame -> frame instanceof ToolProtocol.Result result && result.requestId().equals(typingRequest)));
   assertEquals(0,jdbc.sql("SELECT count(*) FROM device_execution_fences WHERE device_id=?").param(device).query(Integer.class).single(),"Authenticated Agent result clears execution fence");
   loop.reconcile();assertEquals("CANCELLED",store.find(run).orElseThrow().state());verify(provider,times(2)).requestNative(anyList(),anySet());
   assertFalse(Files.exists(TASK.resolve("fixture-state/enter.txt")),"Stop must not submit or replay input");
   Files.writeString(TASK.resolve("stop-result.json"),JSON.createObjectNode().put("schema",SCHEMA).put("agentPid",agent.pid()).put("receivedAtCancel",prefix.length()).put("receivedFinal",finalText.length()).put("requested",text.length()).put("stableAfterMs",1500).put("httpCancel",cancelHttp).put("cancelHttpMs",(cancelResponseAt-cancelAt)/1_000_000d).put("computerUse",false).put("cancelAtUtc",cancelAtUtc.toString()).put("authenticatedAgentResultObserved",true).put("executionFenceCleared",true).put("modelMockCalls",2).put("noSubmit",true).put("agentJarSha256",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of("D:/jarvis/jarvis-agent/target/jarvis-agent-0.0.1.jar"))))).put("nativeButton",nativeButton).put("scope",nativeButton?"Installed native app button DOM activation -> native gateway -> real Server -> authenticated Agent; physical pointer hit-test not covered":"Real Server/Agent, authenticated HTTP cancel; UI click not covered").toPrettyString());
  }finally{if(nativeUi!=null){Files.writeString(TASK.resolve("native-test-finished"),"done");if(!nativeUi.waitFor(8,TimeUnit.SECONDS))nativeUi.destroy();}if(fixture!=null){fixture.destroy();if(!fixture.waitFor(3,TimeUnit.SECONDS))fixture.destroyForcibly();}if(agent!=null){agent.destroy();if(!agent.waitFor(5,TimeUnit.SECONDS))agent.destroyForcibly();}}
 }
    private final class Browser implements AutoCloseable {
        final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(4)).build();

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null, null, null).get(6, TimeUnit.SECONDS);
        }

        HttpResponse<String> mutate(String method, String path, Map<String, ?> input, UUID key) throws Exception {
            return send(method, path, input, key, csrf()).get(6, TimeUnit.SECONDS);
        }

        Csrf csrf() throws Exception {
            var response = get("/auth/csrf");
            assertEquals(200, response.statusCode());
            var json = body(response);
            return new Csrf(json.get("headerName").asText(), json.get("token").asText());
        }

        CompletableFuture<HttpResponse<String>> send(String method, String path, Map<String, ?> input, UUID key,
                Csrf csrf) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .timeout(Duration.ofSeconds(5));
            if (key != null) {
                request.header("Idempotency-Key", key.toString());
            }
            if (csrf != null) {
                request.header(csrf.header(), csrf.token());
            }
            if (input != null) {
                request.header("Content-Type", "application/json");
            }
            return http.sendAsync(request.method(method, input == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input))).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        @Override public void close() { http.close(); }
    }


}
