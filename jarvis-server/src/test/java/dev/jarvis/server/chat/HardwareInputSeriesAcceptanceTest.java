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
/** Authenticated Server -> real Agent -> owned WinForms, scripted provider, zero cloud transport. */
@EnabledIfEnvironmentVariable(named="NEXA_HW_SERIES_APPROVED",matches="SYNTHETIC_ONLY_NO_CLOUD")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true","jarvis-deepseek.api-key=synthetic-fixture-unused"})
class HardwareInputSeriesAcceptanceTest {
 static final ObjectMapper JSON=AgentProtocol.mapper();
 static final String SCHEMA="hardware188_"+UUID.randomUUID().toString().replace("-","");
 static final Path BASE=Path.of("D:/jarvis/.local/nexa-input-series-188-20261221");
 static final Path TASK=BASE.resolve(SCHEMA);
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){p.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);p.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));p.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));p.add("spring.flyway.schemas",()->SCHEMA);}
 @LocalServerPort int port;@Autowired JdbcClient jdbc;@Autowired LoopCoordinator loop;@Autowired LoopStore store;
 @MockitoBean DeepSeekCloudProvider provider;@MockitoBean AiWorker worker;
 static JsonNode body(HttpResponse<String> r)throws Exception{return JSON.readTree(r.body());}record Csrf(String header,String token){}
 JsonNode state()throws Exception{for(int i=0;i<30;i++)try{return JSON.readTree(Files.readString(TASK.resolve("fixture-state/state.json")));}catch(java.io.IOException writing){Thread.sleep(30);}throw new java.io.IOException("Fixture state unavailable");}
 void propose(String id,String tool,JsonNode args)throws Exception{
  assertNull(NativeToolSchema.validationError(tool,args));when(provider.buildNativeRequest(anyList(),anySet())).thenReturn(JSON.createObjectNode());
  when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(new NativeToolCall(id,tool,args.toString(),args,null)),new AiProvider.Usage(1,1),"tool_calls"));
 }
 void awaitCall(Browser owner,UUID run,String id)throws Exception{
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
  while(System.nanoTime()<end){loop.reconcile();
   for(var c:store.calls(run))if(c.id().equals(id)){
    if("FINAL".equals(c.state()))return;
    if(c.request()!=null){var v=body(owner.get("/tool-requests/"+c.request()));if("PENDING_APPROVAL".equals(v.path("status").asText()))assertEquals(200,owner.mutate("POST","/approvals/"+v.path("approval").path("id").asText()+"/approve",null,null).statusCode());}
   }Thread.sleep(40);
  }fail("Authenticated Agent result missing for "+id);
 }
 @Test void realMouseAndKeyboardMatrix()throws Exception{
  Files.createDirectories(TASK.resolve("tmp"));Process agent=null,fixture=null;var results=JSON.createArrayNode();
  when(provider.status(anyString())).thenReturn(new AiProvider.Status("deepseek",DeepSeekCloudProvider.MODEL,true,null));
  try(var owner=new Browser()){
   var credentials=Map.of("username","hardware-input-owner","password",UUID.randomUUID().toString());assertEquals(201,owner.mutate("POST","/setup/owner",credentials,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",credentials,null).statusCode());
   var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),"-Djava.awt.headless=true","-Djarvis.agent.port="+port,"-Djarvis.microphone.name=NEXA_NO_REAL_MIC","-Djava.io.tmpdir="+TASK.resolve("tmp"),"-jar",System.getProperty("nexa.e2e.agentJar"));pb.directory(TASK.toFile());pb.environment().put("JARVIS_AGENT_STATE_DIR",TASK.resolve("agent-state").toString());pb.environment().put("COMPUTERNAME","NEXA-HARDWARE-SYNTHETIC");
   for(String key:List.of("DEEPSEEK_API_KEY","GROQ_API_KEY","QWEN_API_KEY","DASHSCOPE_API_KEY"))pb.environment().remove(key);
   pb.redirectOutput(TASK.resolve("agent-out.log").toFile());pb.redirectError(TASK.resolve("agent-error.log").toFile());agent=pb.start();agent.getOutputStream().write((pair.path("code").asText()+"\n").getBytes());agent.getOutputStream().flush();
   UUID device=null;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);while(device==null&&System.nanoTime()<end){for(var d:body(owner.get("/devices")))if("ONLINE".equals(d.path("status").asText()))device=UUID.fromString(d.path("id").asText());Thread.sleep(80);}assertNotNull(device);
   for(String tool:List.of("uia_snapshot","window_input_action"))assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());
   fixture=new ProcessBuilder(BASE.resolve("NexaInputLab.exe").toString(),TASK.resolve("fixture-state").toString()).directory(TASK.toFile()).start();
   end=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);while(!Files.exists(TASK.resolve("fixture-state/ready.txt"))&&System.nanoTime()<end)Thread.sleep(30);assertTrue(Files.exists(TASK.resolve("fixture-state/ready.txt")));
   String[][] cases={{"click_increment","Increment","click",""},{"click_input","Input Field","click",""},{"unicode","Input Field","type","NEXA kiểm thử 188"},{"select_all","Input Field","hotkey","ctrl+a"},{"replace","Input Field","type","DA THAY THE 188"},{"find_shortcut","Input Field","hotkey","ctrl+f"},{"search_text","Search Field","type","red"},{"search_enter","Search Field","hotkey","enter"}};
   for(int i=0;i<cases.length;i++){
    String[] c=cases[i];var before=state();var conv=body(owner.mutate("POST","/conversations",Map.of("title","Synthetic hardware "+c[0]),null));
    var turn=owner.mutate("POST","/conversations/"+conv.path("id").asText()+"/messages",Map.of("content","Synthetic hardware acceptance "+c[0],"provider","deepseek","model",DeepSeekCloudProvider.MODEL,"deviceId",device,"cloudConsent",true,"executionMode","DRIVE"),UUID.randomUUID());assertEquals(202,turn.statusCode());UUID run=UUID.fromString(body(turn).path("id").asText());
    propose("observe","uia_snapshot",JSON.createObjectNode().put("app","NEXA Input Lab"));loop.process(run);awaitCall(owner,run,"observe");
    var snap=store.calls(run).getFirst().result().path("data");assertEquals("OK",snap.path("status").asText());String ref=null;for(var r:snap.path("refs"))if(c[1].equals(r.path("n").asText()))ref=r.path("r").asText();assertNotNull(ref,"Actual visible control required: "+c[1]);
    var args=JSON.createObjectNode().put("binding_id",snap.path("bindingId").asText()).put("snapshot_id",snap.path("snapshotId").asText()).put("ref",ref).put("action",c[2]).put("effect_class","LOCAL_UI").put("text",c[3]);
    propose("act","window_input_action",args);loop.process(run);awaitCall(owner,run,"act");Thread.sleep(150);var after=state();
    boolean actual=switch(i){case 0->after.path("clicks").asInt()==before.path("clicks").asInt()+1;case 1->"Input Field".equals(after.path("lastMouseControl").asText())&&after.path("inputFocused").asBoolean();case 2->"NEXA kiểm thử 188".equals(after.path("input").asText());case 3->after.path("ctrlA").asInt()==before.path("ctrlA").asInt()+1&&after.path("selectionLength").asInt()==before.path("input").asText().length();case 4->"DA THAY THE 188".equals(after.path("input").asText());case 5->after.path("ctrlF").asInt()==before.path("ctrlF").asInt()+1&&after.path("searchVisible").asBoolean();case 6->"red".equals(after.path("search").asText());default->after.path("enters").asInt()==before.path("enters").asInt()+1&&after.path("matches").asInt()==2;};
    var receipt=store.calls(run).stream().filter(call->"act".equals(call.id())).findFirst().orElseThrow().result();
    var row=results.addObject().put("caseId",c[0]).put("actuation",actual?"PASS":"FAIL").put("receiptStatus",receipt.path("status").asText()).put("code",receipt.path("code").asText()).put("reason",receipt.path("data").path("reason").asText()).put("run",run.toString()).put("realCloudRequests",0).put("model","SCRIPTED");row.set("before",before);row.set("after",after);
    Files.writeString(TASK.resolve("hardware-results.json"),results.toPrettyString());
    if(!store.find(run).orElseThrow().terminal()){
     when(provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Kiểm thử kết thúc.",List.of(),new AiProvider.Usage(1,1),"stop"));
     for(int finish=0;finish<3&&!store.find(run).orElseThrow().terminal();finish++){loop.process(run);loop.reconcile();}
    }
    assertEquals(0,jdbc.sql("SELECT count(*) FROM device_execution_fences WHERE device_id=?").param(device).query(Integer.class).single());
    if(!actual)break;
   }
   assertEquals(8,results.size());for(var row:results)assertEquals("PASS",row.path("actuation").asText());
   verify(provider,never()).reserveTestRequest();
  }finally{Files.writeString(TASK.resolve("hardware-results.json"),results.toPrettyString());if(fixture!=null){fixture.destroy();if(!fixture.waitFor(3,TimeUnit.SECONDS))fixture.destroyForcibly();}if(agent!=null){agent.destroy();if(!agent.waitFor(5,TimeUnit.SECONDS))agent.destroyForcibly();}}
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
