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
@EnabledIfEnvironmentVariable(named="NEXA_INPUT_SERIES188_APPROVED",matches="GUI_SYNTHETIC_VISION16_TOTAL188")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true"})
class DesktopInputSeries188E2ETest {
 static final ObjectMapper JSON=AgentProtocol.mapper();
 static final String SCHEMA="series188_"+UUID.randomUUID().toString().replace("-","");
 static final Path BASE=Path.of("D:/jarvis/.local/nexa-input-series-188-20261221");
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
 static boolean allowedTarget(String value){String query=value.strip().toLowerCase(Locale.ROOT);if(query.endsWith(".exe"))query=query.substring(0,query.length()-4);return Set.of("nexa input lab","nexainputlab").contains(query);}
 void awaitFile(Path file,Process nativeUi,long seconds)throws Exception{
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
  while(!Files.exists(file)&&nativeUi.isAlive()&&System.nanoTime()<end)Thread.sleep(30);
  assertTrue(Files.exists(file),"Native UI evidence missing: "+file.getFileName());
 }
 JsonNode labState()throws Exception{
  for(int i=0;i<30;i++){try{return JSON.readTree(Files.readString(TASK.resolve("fixture-state/state.json")));}catch(java.io.IOException writing){Thread.sleep(30);}}
  throw new java.io.IOException("Fixture state unavailable");
 }
 boolean safeApproval(LoopStore.Call c,UUID run){
  if(Set.of("uia_snapshot","window_vision_read").contains(c.code()))return allowedTarget(c.arguments().path("app").asText());
  if(!"window_input_action".equals(c.code()))return false;
  var a=c.arguments();String action=a.path("action").asText(),text=a.path("text").asText();
  if(Set.of("type","type_and_submit").contains(action)&&!Set.of("NEXA kiểm thử 188","DA THAY THE 188").contains(java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFC)))return false;
  for(var prior:store.calls(run))if("uia_snapshot".equals(prior.code())&&prior.result()!=null){
   var d=prior.result().path("data");
   if(!d.path("bindingId").equals(a.path("binding_id"))||!d.path("snapshotId").equals(a.path("snapshot_id")))continue;
   for(var ref:d.path("refs"))if(ref.path("r").asText().equals(a.path("ref").asText())){
    String n=ref.path("n").asText().toLowerCase(Locale.ROOT);
    return n.equals("input field")||n.equals("increment")||n.equals("search field");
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
   if(sent[0]>=Math.min(16,Integer.getInteger("nexa.series.requestCap",16)))throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","E2E_SCREEN_CAP");
   long wait=3100-(System.currentTimeMillis()-lastSent[0]);if(wait>0)Thread.sleep(wait);
   ledger.reserve("v129_input_vision_series_"+current[0]);sent[0]++;lastSent[0]=System.currentTimeMillis();return null;
  }).when(provider).reserveTestRequest();
  doAnswer(inv->{
   NativeReply reply=(NativeReply)inv.callRealMethod();
   for(var c:reply.toolCalls()){
    boolean unknownTarget=Set.of("uia_snapshot","window_vision_read").contains(c.name())&&!allowedTarget(c.arguments().path("app").asText());
    if(unknownTarget || !Set.of("uia_snapshot","window_input_action","window_vision_read").contains(c.name())) {
     var reason=JSON.createObjectNode().put("caseId",current[0]).put("tool",c.name()).put("unknownTarget",unknownTarget)
       .put("targetHasExeSuffix",c.arguments().path("app").asText().toLowerCase(Locale.ROOT).endsWith(".exe"));
     Files.writeString(TASK.resolve("scope-rejections.ndjson"),reason.toString()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
     throw new AiProvider.Failure("SYNTHETIC_SCOPE_BLOCKED");
    }
   }
   return reply;
  }).when(provider).requestNative(anyList(),anySet());
  doAnswer(inv->{
   int before=sent[0];long started=System.nanoTime();
   var trace=JSON.createObjectNode().put("caseId",current[0]).put("jpegBytes",((byte[])inv.getArgument(1)).length);
   try {
    var description=(DeepSeekCloudProvider.Description)inv.callRealMethod();
    trace.put("status","OK").set("usage",JSON.valueToTree(description.usage()));
    return description;
   }catch(AiProvider.Failure failure){trace.put("errorCode",failure.code());throw failure;}
   finally{
    trace.put("outboundReserved",sent[0]>before).put("latencyMs",(System.nanoTime()-started)/1_000_000);
    Files.writeString(TASK.resolve("vision-transport.ndjson"),trace.toString()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
   }
  }).when(provider).describeImage(anyString(),any(byte[].class));
  try{
   var credentials=Map.of("username","user-e2e-owner","password",UUID.randomUUID().toString());
   assertEquals(201,owner.mutate("POST","/setup/owner",credentials,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",credentials,null).statusCode());
   var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),"-Djava.awt.headless=true","-Dnexa.capture.dxgi.library=D:/jarvis/jarvis-agent/native-capture/bin/nexa_dxgi_capture.dll","-Djarvis.agent.port="+port,"-Djarvis.microphone.name=NEXA_NO_REAL_MIC","-Djava.io.tmpdir="+TASK.resolve("tmp"),"-jar",System.getProperty("nexa.e2e.agentJar","D:/jarvis/jarvis-agent/target/jarvis-agent-0.0.1.jar"));
   pb.directory(TASK.toFile());pb.environment().put("JARVIS_AGENT_STATE_DIR",TASK.resolve("agent-state").toString());pb.environment().put("COMPUTERNAME","NEXA-USER-E2E-SYNTHETIC");pb.environment().put("NEXA_DESKTOP_EXE","D:/jarvis/.local/desktop-argon-installed/JARVIS.exe");
   for(String key:List.of("DEEPSEEK_API_KEY","GROQ_API_KEY","QWEN_API_KEY","DASHSCOPE_API_KEY"))pb.environment().remove(key);
   pb.redirectOutput(TASK.resolve("agent-out.log").toFile());pb.redirectError(TASK.resolve("agent-error.log").toFile());agent=pb.start();agent.getOutputStream().write((pair.path("code").asText()+"\n").getBytes());agent.getOutputStream().flush();
   UUID device=null;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
   while(device==null&&System.nanoTime()<end){for(var d:body(owner.get("/devices")))if("ONLINE".equals(d.path("status").asText()))device=UUID.fromString(d.path("id").asText());Thread.sleep(100);}
   assertNotNull(device);
   for(String tool:List.of("uia_snapshot","window_input_action","window_vision_read"))assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/ai/execution-mode",Map.of("mode","DRIVE"),null).statusCode());
   fixture=new ProcessBuilder("D:/jarvis/.local/nexa-input-series-188-20261221/NexaInputLab.exe",TASK.resolve("fixture-state").toString()).directory(TASK.toFile()).start();
   end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);while(!Files.exists(TASK.resolve("fixture-state/ready.txt"))&&System.nanoTime()<end)Thread.sleep(30);assertTrue(Files.exists(TASK.resolve("fixture-state/ready.txt")));
   nativeUi=new ProcessBuilder("node.exe","D:/jarvis/tests/e2e/native-input-series188.cjs").directory(Path.of("D:/jarvis").toFile()).redirectOutput(TASK.resolve("native-out.log").toFile()).redirectError(TASK.resolve("native-error.log").toFile()).start();
   nativeUi.getOutputStream().write((JSON.writeValueAsString(Map.of("task",TASK.toString(),"apiPort",port,"credentials",credentials,"device",device.toString()))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));nativeUi.getOutputStream().close();
   awaitFile(TASK.resolve("native-ui-ready.json"),nativeUi,50);
   String[] ids={"click","unicode","replace","image"};String[] prompts={
    "Trong NEXA Input Lab, bấm nút Increment đúng một lần.",
    "Trong NEXA Input Lab, gõ chính xác NEXA kiểm thử 188 vào ô Input Field. Không nhấn Enter, không lưu.",
    "Trong NEXA Input Lab, dùng Ctrl+A chọn hết nội dung ô Input Field rồi thay bằng DA THAY THE 188. Không nhấn Enter, không lưu.","Chỉ đọc ảnh cửa sổ NEXA Input Lab và cho biết số Count đang hiển thị cùng nội dung ô Input Field. Phải dùng ảnh để xác minh; không click hay gõ."};
   var selected=Set.of(System.getProperty("nexa.series.caseIds","click,unicode,replace").split(","));assertTrue(Set.of(ids).containsAll(selected));
   long campaignEnd=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
   for(int index=0;index<ids.length;index++){
    if(System.nanoTime()>=campaignEnd){results.addObject().put("caseId",ids[index]).put("status","NOT_TESTED_TIME_BUDGET");break;}
    if(!selected.contains(ids[index]))continue;
    current[0]=ids[index];
    var before=labState();Files.writeString(TASK.resolve("before-"+ids[index]+".json"),before.toPrettyString());
    if(index==2&&!"NEXA kiểm thử 188".equals(java.text.Normalizer.normalize(before.path("input").asText(),java.text.Normalizer.Form.NFC))){
     results.addObject().put("caseId",ids[index]).put("status","BLOCKED_PRECONDITION");continue;
    }
    Files.writeString(TASK.resolve("command-"+ids[index]+".json"),JSON.writeValueAsString(Map.of("content",prompts[index])));
    awaitFile(TASK.resolve("submitted-"+ids[index]+".json"),nativeUi,20);
    active=UUID.fromString(JSON.readTree(Files.readString(TASK.resolve("submitted-"+ids[index]+".json"))).path("id").asText());
    end=Math.min(campaignEnd,System.nanoTime()+TimeUnit.SECONDS.toNanos(90));String blocked=null;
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
    Thread.sleep(150);var after=labState();Files.writeString(TASK.resolve("after-"+ids[index]+".json"),after.toPrettyString());
    boolean observed=switch(index){case 0->after.path("clicks").asInt()-before.path("clicks").asInt()==1 && "Increment".equals(after.path("lastMouseControl").asText());case 1->"NEXA kiểm thử 188".equals(java.text.Normalizer.normalize(after.path("input").asText(),java.text.Normalizer.Form.NFC))&&after.path("enters").asInt()==0;case 2->"DA THAY THE 188".equals(after.path("input").asText())&&after.path("ctrlA").asInt()>before.path("ctrlA").asInt()&&after.path("enters").asInt()==0;default->Files.exists(TASK.resolve("vision-transport.ndjson"))&&Files.readString(TASK.resolve("vision-transport.ndjson")).contains("\"status\":\"OK\"")&&after.path("clicks").equals(before.path("clicks"))&&after.path("input").equals(before.path("input"));};
    var row=results.addObject().put("caseId",ids[index]).put("runId",active.toString()).put("runState",state.state()).put("observedOutcome",observed).put("status",observed&&"COMPLETED".equals(state.state())?"PASS":"FAIL").put("newRequestsSoFar",sent[0]);
    if(blocked!=null)row.put("blocked",blocked);
    if(index==3)row.set("visibleReply",body(owner.get("/ai/turns/"+active)).path("reply"));
    var error=jdbc.sql("SELECT error_code FROM ai_requests WHERE id=?").param(active).query(String.class).optional();
    error.ifPresent(code->row.put("errorCode",code));
    var trace=row.putArray("calls");for(var c:store.calls(active)){
     var d=c.result()==null?JSON.nullNode():c.result();trace.addObject().put("tool",c.code()).put("state",c.state()).put("status",d.path("status").asText()).put("code",d.path("code").asText()).put("dataStatus",d.path("data").path("status").asText()).put("reason",d.path("data").path("reason").asText()).put("refCount",d.path("data").path("refs").size());
    }
    Files.writeString(TASK.resolve("input-series-results.json"),results.toPrettyString());
    if(!state.terminal()){
     Files.writeString(TASK.resolve("stop-request.json"),JSON.writeValueAsString(Map.of("id",active.toString())));Thread.sleep(1000);loop.reconcile();
    }
    assertEquals(0,jdbc.sql("SELECT count(*) FROM device_execution_fences WHERE device_id=?").param(device).query(Integer.class).single(),"No next task while old input may remain active");
    if(blocked!=null||"SYNTHETIC_SCOPE_BLOCKED".equals(error.orElse("")))break;
   }
   assertEquals(selected.size(),results.size());for(var row:results)assertEquals("PASS",row.path("status").asText(),"Actual user outcome failed; keep evidence, no blind retry");
  }finally{
   Files.writeString(TASK.resolve("input-series-results.json"),results.toPrettyString());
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
