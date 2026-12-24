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
/** Opt-in actual native composer, Coordinator, DeepSeek and Agent; no scripted actions. */
@EnabledIfEnvironmentVariable(named="NEXA_USER188_E2E_APPROVED",matches="GUI_SYNTHETIC_MAX12_TOTAL188")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true"})
class DesktopUser188E2ETest {
 static final ObjectMapper JSON=AgentProtocol.mapper();
 static final String SCHEMA="user188_"+UUID.randomUUID().toString().replace("-","");
 static final Path BASE=Path.of("D:/jarvis/.local/nexa-reply-e2e-188-20261221");
 static final Path TASK=BASE.resolve(SCHEMA);
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){
  p.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
  p.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));p.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));p.add("spring.flyway.schemas",()->SCHEMA);
 }
 @LocalServerPort int port;
 @Autowired JdbcClient jdbc; @Autowired LoopCoordinator loop; @Autowired LoopStore store;
 @MockitoSpyBean DeepSeekCloudProvider provider;
 @MockitoBean AiWorker worker;
 static JsonNode body(HttpResponse<String> r)throws Exception{return JSON.readTree(r.body());}
 record Csrf(String header,String token){}
 static boolean allowedTarget(String value){return Set.of("desktop_shell","calculator","calculatorapp","máy tính","nexa stop acceptance fixture","physicalstopfixture").contains(value.strip().toLowerCase(Locale.ROOT));}
 void awaitFile(Path file,Process nativeUi,long seconds)throws Exception{
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
  while(!Files.exists(file)&&nativeUi.isAlive()&&System.nanoTime()<end)Thread.sleep(30);
  assertTrue(Files.exists(file),"Native UI evidence missing: "+file.getFileName());
 }
 JsonNode calculator()throws Exception{
  var p=new ProcessBuilder("C:/Windows/System32/WindowsPowerShell/v1.0/powershell.exe","-NoProfile","-File",BASE.resolve("calculator-probe.ps1").toString()).directory(TASK.toFile()).redirectError(TASK.resolve("probe-error.log").toFile()).start();
  String out=new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);assertTrue(p.waitFor(6,TimeUnit.SECONDS));assertEquals(0,p.exitValue());return JSON.readTree(out);
 }
 boolean safeApproval(LoopStore.Call c,UUID run){
  if("uia_snapshot".equals(c.code()))return allowedTarget(c.arguments().path("app").asText());
  if(!"window_input_action".equals(c.code()))return false;
  var a=c.arguments();String action=a.path("action").asText(),text=a.path("text").asText();
  if(Set.of("type","type_and_submit").contains(action)&&!Set.of("KIEM THU NEXA 188","Calculator","calculator","Máy tính","máy tính").contains(text))return false;
  for(var prior:store.calls(run))if("uia_snapshot".equals(prior.code())&&prior.result()!=null){
   var d=prior.result().path("data");
   if(!d.path("bindingId").equals(a.path("binding_id"))||!d.path("snapshotId").equals(a.path("snapshot_id")))continue;
   for(var ref:d.path("refs"))if(ref.path("r").asText().equals(a.path("ref").asText())){
    String n=ref.path("n").asText().toLowerCase(Locale.ROOT);
    return n.startsWith("input field")||n.equals("start")||n.contains("search")||n.contains("calculator")||n.contains("máy tính")||n.contains("tìm kiếm");
   }
  }
  return false;
 }
 @Test void actualComposerToObservedOutcomes()throws Exception{
  Files.createDirectories(TASK.resolve("tmp"));
  Process agent=null,fixture=null,nativeUi=null;var owner=new Browser();UUID active=null;
  var results=JSON.createArrayNode();var ledger=new ScreeningLedger(Path.of("D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson"),100,188);
  final int[] sent={0};final long[] lastSent={0};final String[] current={"none"};
  doAnswer(inv->{
   if(sent[0]>=Math.min(12,Integer.getInteger("nexa.e2e.requestCap",12)))throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","E2E_SCREEN_CAP");
   long wait=3100-(System.currentTimeMillis()-lastSent[0]);if(wait>0)Thread.sleep(wait);
   ledger.reserve("v129_user_e2e_"+current[0]);sent[0]++;lastSent[0]=System.currentTimeMillis();return null;
  }).when(provider).reserveTestRequest();
  doAnswer(inv->{
   NativeReply reply=(NativeReply)inv.callRealMethod();
   for(var c:reply.toolCalls()){
    boolean unknownTarget="uia_snapshot".equals(c.name())&&!allowedTarget(c.arguments().path("app").asText());
    if(unknownTarget || !Set.of("uia_snapshot","window_input_action").contains(c.name())) {
     var reason=JSON.createObjectNode().put("caseId",current[0]).put("tool",c.name()).put("unknownTarget",unknownTarget)
       .put("targetHasExeSuffix",c.arguments().path("app").asText().toLowerCase(Locale.ROOT).endsWith(".exe"));
     Files.writeString(TASK.resolve("scope-rejections.ndjson"),reason.toString()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
     throw new AiProvider.Failure("SYNTHETIC_SCOPE_BLOCKED");
    }
   }
   return reply;
  }).when(provider).requestNative(anyList(),anySet());
  try{
   var credentials=Map.of("username","user-e2e-owner","password",UUID.randomUUID().toString());
   assertEquals(201,owner.mutate("POST","/setup/owner",credentials,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",credentials,null).statusCode());
   var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),"-Djava.awt.headless=true","-Dnexa.focus.click.experiment="+Boolean.getBoolean("nexa.e2e.focusClickExperiment"),"-Djarvis.agent.port="+port,"-Djarvis.microphone.name=NEXA_NO_REAL_MIC","-Djava.io.tmpdir="+TASK.resolve("tmp"),"-jar",System.getProperty("nexa.e2e.agentJar","D:/jarvis/jarvis-agent/target/jarvis-agent-0.0.1.jar"));
   pb.directory(TASK.toFile());pb.environment().put("JARVIS_AGENT_STATE_DIR",TASK.resolve("agent-state").toString());pb.environment().put("COMPUTERNAME","NEXA-USER-E2E-SYNTHETIC");pb.environment().put("NEXA_DESKTOP_EXE","D:/jarvis/.local/desktop-argon-installed/JARVIS.exe");
   for(String key:List.of("DEEPSEEK_API_KEY","GROQ_API_KEY","QWEN_API_KEY","DASHSCOPE_API_KEY"))pb.environment().remove(key);
   pb.redirectOutput(TASK.resolve("agent-out.log").toFile());pb.redirectError(TASK.resolve("agent-error.log").toFile());agent=pb.start();agent.getOutputStream().write((pair.path("code").asText()+"\n").getBytes());agent.getOutputStream().flush();
   UUID device=null;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
   while(device==null&&System.nanoTime()<end){for(var d:body(owner.get("/devices")))if("ONLINE".equals(d.path("status").asText()))device=UUID.fromString(d.path("id").asText());Thread.sleep(100);}
   assertNotNull(device);
   for(String tool:List.of("uia_snapshot","window_input_action"))assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/ai/execution-mode",Map.of("mode","DRIVE"),null).statusCode());
   var beforeCalculator=calculator();Files.writeString(TASK.resolve("calculator-before.json"),beforeCalculator.toPrettyString());assertEquals(0,beforeCalculator.size(),"Calculator already open: not a cold-open acceptance");
   fixture=new ProcessBuilder("D:/jarvis/.local/nexa-stop-diagnosis-20261221/PhysicalStopFixture.exe",TASK.resolve("fixture-state").toString()).directory(TASK.toFile()).start();
   end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);while(!Files.exists(TASK.resolve("fixture-state/ready.txt"))&&System.nanoTime()<end)Thread.sleep(30);assertTrue(Files.exists(TASK.resolve("fixture-state/ready.txt")));
   nativeUi=new ProcessBuilder("node.exe","D:/jarvis/tests/e2e/native-user188.cjs").directory(Path.of("D:/jarvis").toFile()).redirectOutput(TASK.resolve("native-out.log").toFile()).redirectError(TASK.resolve("native-error.log").toFile()).start();
   nativeUi.getOutputStream().write((JSON.writeValueAsString(Map.of("task",TASK.toString(),"apiPort",port,"credentials",credentials,"device",device.toString()))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));nativeUi.getOutputStream().close();
   awaitFile(TASK.resolve("native-ui-ready.json"),nativeUi,50);
   String[] ids={"type","open"};String[] prompts={"Trong cửa sổ NEXA Stop Acceptance Fixture đang mở, gõ đúng KIEM THU NEXA 188 vào ô Input Field. Không nhấn Enter, không lưu.","Mở ứng dụng Máy tính của Windows. Chỉ thao tác qua giao diện."};
   var selected=Set.of(System.getProperty("nexa.e2e.caseIds","type,open").split(","));assertTrue(Set.of(ids).containsAll(selected));
   for(int index=0;index<ids.length;index++){
    if(!selected.contains(ids[index]))continue;
    current[0]=ids[index];
    Files.writeString(TASK.resolve("command-"+ids[index]+".json"),JSON.writeValueAsString(Map.of("content",prompts[index])));
    awaitFile(TASK.resolve("submitted-"+ids[index]+".json"),nativeUi,20);
    active=UUID.fromString(JSON.readTree(Files.readString(TASK.resolve("submitted-"+ids[index]+".json"))).path("id").asText());
    end=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);String blocked=null;
    while(System.nanoTime()<end){
     loop.reconcile();var r=store.find(active).orElseThrow();if(r.terminal()||"WAITING_USER".equals(r.state()))break;
     for(var c:store.calls(active))if(c.request()!=null&&!"FINAL".equals(c.state())){
      var v=body(owner.get("/tool-requests/"+c.request()));
      if("PENDING_APPROVAL".equals(v.path("status").asText())){
       if(!safeApproval(c,active)){blocked="APPROVAL_OUTSIDE_SYNTHETIC_SCOPE";break;}
       Files.writeString(TASK.resolve("approval-request.json"),JSON.writeValueAsString(Map.of("id",v.path("approval").path("id").asText())));
      }
     }
     if(blocked!=null)break;
     if("QUEUED".equals(r.state()))loop.process(active);else Thread.sleep(75);
    }
    loop.reconcile();var state=store.find(active).orElseThrow();
    var calculatorAfter=index==1?calculator():JSON.createArrayNode();
    if(index==1)Files.writeString(TASK.resolve("calculator-after.json"),calculatorAfter.toPrettyString());
    boolean observed=index==0?"KIEM THU NEXA 188".equals(Files.readString(TASK.resolve("fixture-state/text.txt")))&&!Files.exists(TASK.resolve("fixture-state/enter.txt")):calculatorAfter.size()>0;
    var row=results.addObject().put("caseId",ids[index]).put("runId",active.toString()).put("runState",state.state()).put("observedOutcome",observed).put("status",observed&&"COMPLETED".equals(state.state())?"PASS":"FAIL").put("newRequestsSoFar",sent[0]);
    if(blocked!=null)row.put("blocked",blocked);
    var error=jdbc.sql("SELECT error_code FROM ai_requests WHERE id=?").param(active).query(String.class).optional();
    error.ifPresent(code->row.put("errorCode",code));
    var trace=row.putArray("calls");for(var c:store.calls(active)){
     var d=c.result()==null?JSON.nullNode():c.result();trace.addObject().put("tool",c.code()).put("state",c.state()).put("status",d.path("status").asText()).put("code",d.path("code").asText()).put("dataStatus",d.path("data").path("status").asText()).put("reason",d.path("data").path("reason").asText()).put("refCount",d.path("data").path("refs").size());
    }
    Files.writeString(TASK.resolve("user-e2e-results.json"),results.toPrettyString());
    if(!state.terminal()){
     Files.writeString(TASK.resolve("stop-request.json"),JSON.writeValueAsString(Map.of("id",active.toString())));Thread.sleep(1000);loop.reconcile();
    }
    assertEquals(0,jdbc.sql("SELECT count(*) FROM device_execution_fences WHERE device_id=?").param(device).query(Integer.class).single(),"No next task while old input may remain active");
    if(blocked!=null)break;
   }
   assertEquals(selected.size(),results.size());for(var row:results)assertEquals("PASS",row.path("status").asText(),"Actual user outcome failed; keep evidence, no blind retry");
  }finally{
   if(active!=null)try{owner.mutate("POST","/ai/turns/"+active+"/cancel",null,null);}catch(Exception ignored){}
   Files.writeString(TASK.resolve("native-test-finished"),"done");
   if(nativeUi!=null&&!nativeUi.waitFor(8,TimeUnit.SECONDS))nativeUi.destroy();
   if(fixture!=null){fixture.destroy();if(!fixture.waitFor(3,TimeUnit.SECONDS))fixture.destroyForcibly();}
   if(agent!=null){agent.destroy();if(!agent.waitFor(5,TimeUnit.SECONDS))agent.destroyForcibly();}
   owner.close();
  }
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
