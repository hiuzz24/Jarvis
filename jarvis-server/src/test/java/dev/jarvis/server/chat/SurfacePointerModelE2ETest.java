package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import com.microsoft.playwright.*;
import dev.jarvis.agent.connection.AgentConnection;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.sun.net.httpserver.HttpServer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.POINT;
import java.time.Duration;
import java.net.*;import java.net.http.*;import java.nio.file.*;import java.util.*;
import java.util.concurrent.*;import java.util.concurrent.atomic.*;import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;import static org.mockito.Mockito.*;
@EnabledIfEnvironmentVariable(named="NEXA_SURFACE_E2E",matches="SYNTHETIC_OFFLINE|SYNTHETIC_LIVE8_TOTAL188")
@SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,properties={"nexa.agent.loop.enabled=true"})
class SurfacePointerModelE2ETest {
 static final ObjectMapper JSON=AgentProtocol.mapper();static final String ID="srf_2222333344445555";
 static final boolean LIVE="SYNTHETIC_LIVE8_TOTAL188".equals(System.getenv("NEXA_SURFACE_E2E"));
 static final String SCHEMA="surface188_"+UUID.randomUUID().toString().replace("-","");
 static final Path TASK=Path.of("D:/jarvis/.local/nexa-surface-model-20261222",SCHEMA);
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){p.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);p.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));p.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));p.add("spring.flyway.schemas",()->SCHEMA);if(!LIVE)p.add("jarvis-deepseek.api-key",()->"synthetic-fixture-unused");}
 @LocalServerPort int port;@Autowired JdbcClient jdbc;@Autowired LoopCoordinator loop;@Autowired LoopStore store;
 @MockitoSpyBean DeepSeekCloudProvider provider;@MockitoBean AiWorker worker;
 static JsonNode body(HttpResponse<String> response)throws Exception{return JSON.readTree(response.body());}record Csrf(String header,String token){}
 static String ref(JsonNode snapshot,String name){for(var x:snapshot.path("refs"))if(name.equals(x.path("name").asText()))return x.path("ref").asText();throw new AssertionError("Observed ref absent: "+name);}
 static NativeReply proposal(String call,String tool,JsonNode args){return new NativeReply(null,List.of(new NativeToolCall(call,tool,args.toString(),args,null)),new AiProvider.Usage(1,1),"tool_calls");}
 @Test void modelToApprovalAgentIndependentPointerAndReadback()throws Exception{
  Files.createDirectories(TASK);AgentConnection agent=null;Thread connection=null;HttpServer fixture=null;UUID run=null;int[] requests={0};long[] last={0};var approvals=JSON.createArrayNode();var states=new AtomicReference<JsonNode>(JSON.createObjectNode());var scripted=new AtomicInteger();
  var ledger=new ScreeningLedger(Path.of("D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson"),100,188);
  doAnswer(inv->{if(!LIVE)throw new AssertionError("Offline test attempted cloud transport");if(requests[0]>=8)throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","SURFACE_LIVE_CAP8");long wait=3100-(System.currentTimeMillis()-last[0]);if(wait>0)Thread.sleep(wait);ledger.reserve("surface_model_click_drag");requests[0]++;last[0]=System.currentTimeMillis();return null;}).when(provider).reserveTestRequest();
  if(!LIVE)doAnswer(inv->{int step=scripted.getAndIncrement();
   if(step==0||step==2||step==4)return proposal("read"+step,"surface_snapshot",JSON.createObjectNode().put("surface_id",ID));
   if(step==1||step==3){JsonNode snap=null;for(var c:store.calls(UUID.fromString(Files.readString(TASK.resolve("run-id.txt")))))if("surface_snapshot".equals(c.code())&&c.result()!=null)snap=c.result().path("data");assertNotNull(snap);String a=step==1?"Increment":"Blue tile",b=step==1?a:"Green zone";return proposal("gesture"+step,"surface_pointer",JSON.createObjectNode().put("surface_id",ID).put("snapshot_id",snap.path("snapshotId").asText()).put("action",step==1?"click":"drag").put("ref",ref(snap,a)).put("target_ref",ref(snap,b)));}
   return new NativeReply("Count: 1; Dropped: 1.",List.of(),new AiProvider.Usage(1,1),"stop");
  }).when(provider).requestNative(anyList(),anySet());
  else doAnswer(inv->{var reply=(NativeReply)inv.callRealMethod();for(var c:reply.toolCalls())if(!SurfacePointerProtocol.TOOLS.contains(c.name())||!ID.equals(c.arguments().path("surface_id").asText()))throw new AiProvider.Failure("SYNTHETIC_SCOPE_BLOCKED");return reply;}).when(provider).requestNative(anyList(),anySet());
  var http=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
  try(var owner=new Browser()){
   var cred=Map.of("username","surface-owner","password",UUID.randomUUID().toString());assertEquals(201,owner.mutate("POST","/setup/owner",cred,null).statusCode());assertEquals(200,owner.mutate("POST","/auth/login",cred,null).statusCode());var pair=body(owner.mutate("POST","/devices/pair/start",Map.of(),null));
   var paired=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/agent/pair")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("code",pair.path("code").asText(),"name","NEXA Surface Fixture")))).build(),HttpResponse.BodyHandlers.ofString());assertEquals(201,paired.statusCode());var p=body(paired);UUID device=UUID.fromString(p.path("deviceId").asText());
   fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);String nonce=UUID.randomUUID().toString();
   final String html=HTML.replace("STATE_ENDPOINT","/"+nonce+"/state");
   fixture.createContext("/"+nonce+"/state",e->{try{var v=JSON.readTree(e.getRequestBody().readNBytes(8192));states.updateAndGet(old->v.path("seq").asInt()>old.path("seq").asInt()?v:old);e.sendResponseHeaders(204,-1);}finally{e.close();}});
   fixture.createContext("/"+nonce+"/",e->{try{byte[] bytes=html.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","text/html;charset=utf-8");e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);}finally{e.close();}});fixture.start();String url="http://127.0.0.1:"+fixture.getAddress().getPort()+"/"+nonce+"/";
   var pwRef=new AtomicReference<Playwright>();var browserRef=new AtomicReference<com.microsoft.playwright.Browser>();
   agent=new AgentConnection(http,port,"surface-e2e-candidate","Windows");
   agent.registerOwnedSurface(ID,()->{var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));pwRef.set(pw);var b=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true));browserRef.set(b);var page=b.newPage(new com.microsoft.playwright.Browser.NewPageOptions().setViewportSize(700,420));page.navigate(url);return page;},()->true,()->{if(browserRef.get()!=null)browserRef.get().close();if(pwRef.get()!=null)pwRef.get().close();}).get(5,TimeUnit.SECONDS);
   var running=agent;connection=Thread.ofPlatform().daemon().start(()->{try{running.run(p.path("credential").asText());}catch(InterruptedException stopped){Thread.currentThread().interrupt();}});
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);boolean online=false;while(System.nanoTime()<deadline&&!online){for(var d:body(owner.get("/devices")))if(device.toString().equals(d.path("id").asText())&&"ONLINE".equals(d.path("status").asText()))online=true;Thread.sleep(80);}assertTrue(online);
   for(String tool:SurfacePointerProtocol.TOOLS)assertEquals(200,owner.mutate("PUT","/devices/"+device+"/permissions/"+tool,Map.of("allowed",true),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/cloud-consents/deepseek",Map.of("mode","ALWAYS","policyVersion","cloud-text-v1","dataScope","message,recent-provider-context,tool-catalog,verified-results"),null).statusCode());
   assertEquals(200,owner.mutate("PUT","/ai/execution-mode",Map.of("mode","DRIVE"),null).statusCode());
   var pointerBefore=agent.pointerDiagnostics();var before=new POINT();assertTrue(User32.INSTANCE.GetCursorPos(before));var fgBefore=User32.INSTANCE.GetForegroundWindow();
   var conv=body(owner.mutate("POST","/conversations",Map.of("title","Independent surface acceptance"),null));
   var turn=owner.mutate("POST","/conversations/"+conv.path("id").asText()+"/messages",Map.of("content","Trong surface được cấp quyền "+ID+", bấm Increment đúng một lần, sau đó kéo Blue tile vào Green zone. Quan sát lại để xác minh Count và Dropped; không dùng cửa sổ hay surface khác.","provider","deepseek","model",DeepSeekCloudProvider.MODEL,"deviceId",device,"cloudConsent",true,"executionMode","DRIVE"),UUID.randomUUID());assertEquals(202,turn.statusCode());run=UUID.fromString(body(turn).path("id").asText());Files.writeString(TASK.resolve("run-id.txt"),run.toString());
   deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(150);
   while(System.nanoTime()<deadline){loop.process(run);loop.reconcile();for(var c:store.calls(run))if(c.request()!=null){assertTrue(SurfacePointerProtocol.TOOLS.contains(c.code()));assertEquals(ID,c.arguments().path("surface_id").asText());var v=body(owner.get("/tool-requests/"+c.request()));if("PENDING_APPROVAL".equals(v.path("status").asText())){assertEquals(200,owner.mutate("POST","/approvals/"+v.path("approval").path("id").asText()+"/approve",null,null).statusCode());approvals.addObject().put("tool",c.code()).put("request",c.request().toString());}}
    if(store.find(run).orElseThrow().terminal())break;Thread.sleep(50);
   }
   var result=JSON.createObjectNode().put("mode",LIVE?"REAL_MODEL":"SCRIPTED").put("run",run.toString()).put("runState",store.find(run).orElseThrow().state()).put("requests",requests[0]).put("errorCode",jdbc.sql("SELECT COALESCE(error_code,'') FROM ai_requests WHERE id=?").param(run).query(String.class).single());result.set("fixture",states.get());result.set("approvals",approvals);var calls=result.putArray("calls");for(var c:store.calls(run)){var x=calls.addObject().put("tool",c.code());if(c.result()!=null)x.set("result",c.result());}
   var after=new POINT();assertTrue(User32.INSTANCE.GetCursorPos(after));result.put("systemCursorUnchanged",before.x==after.x&&before.y==after.y).put("foregroundUnchanged",Objects.equals(fgBefore,User32.INSTANCE.GetForegroundWindow()));result.set("pointerBefore",JSON.valueToTree(pointerBefore));result.set("pointerAfter",JSON.valueToTree(agent.pointerDiagnostics()));Files.writeString(TASK.resolve("RESULT.json"),result.toPrettyString());
   assertEquals("COMPLETED",store.find(run).orElseThrow().state());assertEquals(1,states.get().path("count").asInt());assertEquals(1,states.get().path("drops").asInt());assertEquals(1,states.get().path("dragDown").asInt());assertEquals(1,states.get().path("dragUp").asInt());assertTrue(states.get().path("cursorSeen").asBoolean());assertFalse(states.get().path("cursorHeld").asBoolean());assertEquals(pointerBefore.get("injected"),agent.pointerDiagnostics().get("injected"),"No system pointer injection allowed");if(pointerBefore.get("physical").equals(agent.pointerDiagnostics().get("physical"))){assertTrue(result.path("systemCursorUnchanged").asBoolean());assertTrue(result.path("foregroundUnchanged").asBoolean());}assertEquals(0,jdbc.sql("SELECT count(*) FROM device_execution_fences WHERE device_id=?").param(device).query(Integer.class).single());
  }finally{Files.writeString(TASK.resolve("cloud-count.json"),"{\"requests\":"+requests[0]+",\"live\":"+LIVE+"}");if(agent!=null)agent.shutdown();if(connection!=null)connection.join(2000);if(fixture!=null)fixture.stop(0);http.close();}
 }
 static final String HTML="""
 <!doctype html><html><head><title>NEXA independent pointer fixture</title></head><body>
 <button aria-label="Increment" style="position:absolute;left:50px;top:40px">Increment</button>
 <p style="position:absolute;left:220px;top:35px" id="count">Count: 0</p>
 <div role="button" aria-label="Blue tile" id="tile" style="position:absolute;left:60px;top:160px;width:60px;height:60px;background:royalblue;color:white;touch-action:none">Blue tile</div>
 <div role="region" aria-label="Green zone" id="zone" style="position:absolute;left:370px;top:140px;width:200px;height:160px;border:3px solid green">Green zone</div>
 <p id="drop" style="position:absolute;left:240px;top:330px">Dropped: 0</p>
 <script>let seq=0,count=0,drops=0,dragDown=0,dragUp=0,moves=0,cursorSeen=false,cursorHeld=false;
 function post(){let h=document.getElementById('__nexa_surface_pointer');if(h){cursorSeen=true;cursorHeld=h.dataset.held==='true'}fetch('STATE_ENDPOINT',{method:'POST',body:JSON.stringify({seq:++seq,count,drops,dragDown,dragUp,moves,cursorSeen,cursorHeld})})}
 const tile=document.getElementById('tile'),zone=document.getElementById('zone');document.querySelector('button').onclick=()=>{count++;document.getElementById('count').textContent='Count: '+count;post()};
 tile.onpointerdown=e=>{dragDown++;tile.setPointerCapture(e.pointerId);post()};
 tile.onpointermove=e=>{if(e.buttons===1){moves++;tile.style.left=(e.clientX-30)+'px';tile.style.top=(e.clientY-30)+'px';post()}};
 tile.onpointerup=e=>{dragUp++;const r=zone.getBoundingClientRect();if(e.clientX>=r.x&&e.clientX<=r.right&&e.clientY>=r.y&&e.clientY<=r.bottom){drops++;document.getElementById('drop').textContent='Dropped: '+drops}tile.releasePointerCapture(e.pointerId);post()};
 new MutationObserver(()=>post()).observe(document.documentElement,{attributes:true,childList:true,subtree:true});post();</script></body></html>
 """;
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
