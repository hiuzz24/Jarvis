package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import dev.jarvis.agent.connection.AgentConnection;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;import org.junit.jupiter.api.condition.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.*;import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.sun.jna.Pointer;import com.sun.jna.platform.win32.User32;
import java.time.Duration;import java.net.*;import java.net.http.*;import java.nio.file.*;import java.util.*;
import java.util.concurrent.*;import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;import static org.mockito.ArgumentMatchers.*;import static org.mockito.Mockito.*;
@EnabledIfEnvironmentVariable(named="NEXA_REALAPPS228_E2E",matches="READONLY_PROBE|REAL_LIVE12_TOTAL228")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true"})
class RealApplications228E2ETest {
 static final ObjectMapper JSON=AgentProtocol.mapper();static final boolean LIVE="REAL_LIVE12_TOTAL228".equals(System.getenv("NEXA_REALAPPS228_E2E"));
 static final String SCHEMA="realapps228_"+UUID.randomUUID().toString().replace("-","");
 static final Path BASE=Path.of("D:/jarvis/.local/nexa-real-apps-228-20261222"),TASK=BASE.resolve(SCHEMA);
 static final String CASE=System.getenv().getOrDefault("NEXA_REALAPPS_CASE","note");
 static final String MARKER="web".equals(CASE)?"NEXA_REAL_WEB_228":"NEXA_REAL_NOTE_228";
 static JsonNode scopes() throws Exception{return JSON.readTree(Files.readString(BASE.resolve("real-app-scope.json")).replace("\uFEFF",""));}
 static String query(String role)throws Exception{for(var t:scopes().path("targets"))if(role.equals(t.path("role").asText()))return t.path("query").asText();throw new IllegalArgumentException("Unknown test target");}
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){p.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);p.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));p.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));p.add("spring.flyway.schemas",()->SCHEMA);if(!LIVE)p.add("jarvis-deepseek.api-key",()->"offline-cloud-forbidden");}
 @LocalServerPort int port;@Autowired JdbcClient jdbc;@Autowired LoopCoordinator loop;@Autowired LoopStore store;
 @MockitoSpyBean DeepSeekCloudProvider provider;@MockitoBean AiWorker worker;
 static JsonNode body(HttpResponse<String> r)throws Exception{return JSON.readTree(r.body());}record Csrf(String header,String token){}
 static NativeReply propose(String id,String tool,JsonNode args){return new NativeReply(null,List.of(new NativeToolCall(id,tool,args.toString(),args,null)),new AiProvider.Usage(1,1),"tool_calls");}
 boolean scoped(NativeToolCall call,UUID run){
  if(Set.of("uia_snapshot","list_open_windows","window_vision_read").contains(call.name()))return true;
  if(!"window_input_action".equals(call.name())||run==null)return false;
  var a=call.arguments();String action=a.path("action").asText();
  if(!Set.of("click","type").contains(action)||"type".equals(action)&&!MARKER.equals(a.path("text").asText()))return false;
  for(var c:store.calls(run))if("uia_snapshot".equals(c.code())&&c.result()!=null&&"verified".equals(c.result().path("status").asText())){var d=c.result().path("data");if(d.path("bindingId").equals(a.path("binding_id"))&&d.path("snapshotId").equals(a.path("snapshot_id")))return true;}return false;
 }
 @Test void realApplicationsObservedAndTyped()throws Exception{
  Files.createDirectories(TASK);AgentConnection agent=null;Thread connection=null;UUID run=null;var active=new AtomicReference<UUID>();int[] sent={0};long[] lastSent={0};var step=new AtomicInteger();var approvals=JSON.createArrayNode();
  var ledger=new ScreeningLedger(Path.of("D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson"),100,228);
  doAnswer(inv->{if(!LIVE)throw new AssertionError("Offline cloud transport forbidden");if(sent[0]>=12)throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","REALAPPS_LIVE_CAP12");long wait=3100-(System.currentTimeMillis()-lastSent[0]);if(wait>0)Thread.sleep(wait);ledger.reserve("real_applications228_"+CASE);sent[0]++;lastSent[0]=System.currentTimeMillis();return null;}).when(provider).reserveTestRequest();
  if(!LIVE)doAnswer(inv->{int n=step.getAndIncrement();
   if(n==0)return propose("discover","list_open_windows",JSON.createObjectNode());
   if(n<=2)return propose("read"+n,"uia_snapshot",JSON.createObjectNode().put("app",query(n==1?"note":"web")));
   return new NativeReply("Đã quan sát hai cửa sổ ứng dụng thật; chưa gửi input.",List.of(),new AiProvider.Usage(1,1),"stop");
  }).when(provider).requestNative(anyList(),anySet());
  else doAnswer(inv->{var reply=(NativeReply)inv.callRealMethod();for(var c:reply.toolCalls())if(!scoped(c,active.get())){Files.writeString(TASK.resolve("scope-rejection.json"),JSON.createObjectNode().put("tool",c.name()).put("action",c.arguments().path("action").asText()).toString());throw new AiProvider.Failure("REAL_APP_SCOPE_BLOCKED");}return reply;}).when(provider).requestNative(anyList(),anySet());
  var http=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
  try(var owner=new Browser()){
   var credentials=Map.of("username","desktop-owner","password",UUID.randomUUID().toString());assertEquals(201,owner.mutate("POST","/setup/owner",credentials,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",credentials,null).statusCode());
   var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var paired=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/agent/pair")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("code",pair.path("code").asText(),"name","NEXA Native Desktop Fixture")))).build(),HttpResponse.BodyHandlers.ofString());assertEquals(201,paired.statusCode());var p=body(paired);UUID device=UUID.fromString(p.path("deviceId").asText());
   agent=new AgentConnection(http,port,"desktop228-e2e-candidate","Windows");var running=agent;connection=Thread.ofPlatform().daemon().start(()->{try{running.run(p.path("credential").asText());}catch(InterruptedException stopped){Thread.currentThread().interrupt();}});
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);boolean online=false;while(!online&&System.nanoTime()<deadline){for(var d:body(owner.get("/devices")))if(device.toString().equals(d.path("id").asText())&&"ONLINE".equals(d.path("status").asText()))online=true;Thread.sleep(80);}assertTrue(online);
   for(String tool:List.of("uia_snapshot","window_input_action","window_vision_read"))assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());assertEquals(200,owner.mutate("PUT","/ai/execution-mode",Map.of("mode","DRIVE"),null).statusCode());
   var identities=new java.util.HashMap<Long,Long>();for(var t:scopes().path("targets")){long pid=t.path("pid").asLong(),start=t.path("start").asLong();assertEquals(start,ProcessHandle.of(pid).orElseThrow().info().startInstant().orElseThrow().toEpochMilli());identities.put(pid,start);}agent.restrictNativeProcesses(identities).get(5,TimeUnit.SECONDS);
   for(var permission:body(owner.get("/devices/"+device+"/permissions"))){String code=permission.path("toolCode").asText();if(!Set.of("uia_snapshot","window_input_action","list_open_windows","window_vision_read").contains(code)&&permission.path("allowed").asBoolean())assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+code,Map.of("allowed",false),null).statusCode());}
   var before=agent.pointerDiagnostics();
   var conv=body(owner.mutate("POST","/conversations",Map.of("title","Native desktop acceptance"),null));
   String instruction=!LIVE?"Quan sát các cửa sổ thử đang mở, không thao tác.":"note".equals(CASE)?"Chỉ thao tác tài liệu thử "+query("note")+" đang mở trong Notepad. Bấm vào vùng soạn thảo, nhập đúng "+MARKER+" một lần, không Enter, không lưu. Quan sát lại để xác minh. Không làm lại phần đã có hiệu ứng.":"Chỉ thao tác trang Wikipedia trong cửa sổ thử "+query("web")+". Bấm ô tìm kiếm của trang web, nhập đúng "+MARKER+" một lần, không Enter, không gửi tìm kiếm. Không gõ vào thanh địa chỉ. Quan sát lại để xác minh.";
   var turn=owner.mutate("POST","/conversations/"+conv.path("id").asText()+"/messages",Map.of("content",instruction,"provider","deepseek","model",DeepSeekCloudProvider.MODEL,"deviceId",device,"cloudConsent",true,"executionMode","DRIVE"),UUID.randomUUID());assertEquals(202,turn.statusCode());run=UUID.fromString(body(turn).path("id").asText());active.set(run);Files.writeString(TASK.resolve("run-id.txt"),run.toString());
   deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
   while(System.nanoTime()<deadline){loop.process(run);loop.reconcile();for(var c:store.calls(run))if(c.request()!=null){assertTrue(scoped(new NativeToolCall(c.id(),c.code(),c.arguments().toString(),c.arguments(),null),run));var v=body(owner.get("/tool-requests/"+c.request()));if("PENDING_APPROVAL".equals(v.path("status").asText())){assertEquals(200,owner.mutate("POST","/approvals/"+v.path("approval").path("id").asText()+"/approve",null,null).statusCode());approvals.addObject().put("tool",c.code()).put("request",c.request().toString());}}if(store.find(run).orElseThrow().terminal())break;Thread.sleep(35);}
   Thread.sleep(100);var result=JSON.createObjectNode().put("mode",LIVE?"REAL_MODEL":"READONLY_PROBE").put("case",CASE).put("run",run.toString()).put("state",store.find(run).orElseThrow().state()).put("requests",sent[0]).put("errorCode",jdbc.sql("SELECT COALESCE(error_code,'') FROM ai_requests WHERE id=?").param(run).query(String.class).single());result.set("pointerBefore",JSON.valueToTree(before));result.set("pointerAfter",JSON.valueToTree(agent.pointerDiagnostics()));result.set("pointerOverlay",JSON.valueToTree(agent.pointerOverlayDiagnostics()));var calls=result.putArray("calls");for(var c:store.calls(run)){var row=calls.addObject().put("tool",c.code()).put("action",c.arguments().path("action").asText());if(c.result()!=null)row.set("result",c.result());}Files.writeString(TASK.resolve("RESULT.json"),result.toPrettyString());
   if(LIVE){var oracle=new ProcessBuilder("powershell.exe","-NoProfile","-File",BASE.resolve("read-oracle.ps1").toString(),"-Role",CASE,"-Marker",MARKER,"-Output",TASK.resolve("oracle.json").toString()).directory(BASE.toFile()).redirectErrorStream(true).redirectOutput(TASK.resolve("oracle.log").toFile()).start();assertTrue(oracle.waitFor(15,TimeUnit.SECONDS));assertEquals(0,oracle.exitValue());assertTrue(JSON.readTree(Files.readString(TASK.resolve("oracle.json")).replace("\uFEFF","")).path("matched").asBoolean(),"Independent real-app text oracle");}
   assertEquals("COMPLETED",store.find(run).orElseThrow().state());
   if(!LIVE){assertEquals(0,sent[0]);int ok=0;for(var c:store.calls(run))if("uia_snapshot".equals(c.code())){assertEquals("OK",c.result().path("data").path("status").asText());assertFalse(c.result().path("data").path("refs").isEmpty());ok++;}assertEquals(2,ok);}
  }finally{Files.writeString(TASK.resolve("cloud-count.json"),"{\"requests\":"+sent[0]+",\"live\":"+LIVE+"}");if(agent!=null)agent.shutdown();if(connection!=null)connection.join(2000);http.close();}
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
