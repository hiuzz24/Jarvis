
package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.server.tools.ToolRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

@EnabledIfEnvironmentVariable(named="NEXA_GEMINI_LIVE",matches="true")
@SpringBootTest(classes=JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
 useMainMethod=SpringBootTest.UseMainMethod.ALWAYS)
class GeminiLiveTest {
 static final String SCHEMA="gemini_live_"+UUID.randomUUID().toString().replace("-","");
 static final Path EVIDENCE=Path.of(System.getenv().getOrDefault("NEXA_GEMINI_EVIDENCE_DIR","../.local/gemini-live-evidence"));
 @DynamicPropertySource static void db(DynamicPropertyRegistry r){
  r.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
  r.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
  r.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
  r.add("spring.flyway.schemas",()->SCHEMA);
 }
 @Autowired ObjectMapper json;@Autowired ToolRegistry registry;@Autowired SemanticPlans plans;@Autowired GeminiSettings settings;
 synchronized int claim()throws Exception{
  Path file=EVIDENCE.resolve("live-budget.json");
  int used=Files.exists(file)?json.readTree(Files.readString(file)).path("used").asInt():0;
  int limit="true".equals(System.getenv("NEXA_GEMINI_EXTRA"))?16:12;
  if(used>=limit)throw new IllegalStateException("Authorized live budget exhausted");
  Files.writeString(file,json.createObjectNode().put("limit",limit).put("used",used+1).toString());
  return used+1;
 }
 record Case(String model,boolean nativeMode,String expected,String input){}
 @Test void authorizedEvaluationWithoutExecution()throws Exception{
  Files.createDirectories(EVIDENCE);var results=json.createArrayNode();
  boolean extra="true".equals(System.getenv("NEXA_GEMINI_EXTRA"));
  if(!extra){
  claim();
  var req=HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"))
   .header("x-goog-api-key",settings.apiKey()).timeout(Duration.ofSeconds(20)).GET().build();
  var response=HttpClient.newHttpClient().send(req,HttpResponse.BodyHandlers.ofString());
  var inventory=json.createObjectNode().put("httpStatus",response.statusCode());var models=inventory.putArray("allowedModelsListed");
  if(response.statusCode()==200){for(var m:json.readTree(response.body()).path("models"))if(GeminiModels.IDS.contains(m.path("name").asText().replace("models/","")))models.add(m.path("name").asText());}
  Files.writeString(EVIDENCE.resolve("model-inventory.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(inventory));
  if(response.statusCode()==401||response.statusCode()==403){System.out.println("GEMINI_LIVE_AUTH_FAILED_NO_RETRY");return;}
  }
  var cases=extra?List.of(
   new Case("gemini-3.1-flash-lite",false,"BATTERY","Phần trăm pin máy hiện tại là bao nhiêu?"),
   new Case("gemini-4-hydrogen",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game"),
   new Case("gemini-3.8-flash",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game"),
   new Case("gemini-3.5-flash-lite",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game")
  ):List.of(
   new Case("gemini-4-hydrogen",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game"),
   new Case("gemini-4-hydrogen",false,"BATTERY","Phần trăm pin của máy hiện tại là bao nhiêu?"),
   new Case("gemini-3.8-flash",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game"),
   new Case("gemini-3.5-flash-lite",true,"CHANNEL","mở youtbe ở brave và phát video đầu tiên của kênh trực tiếp game"),
   new Case("gemini-3.6-flash",true,"MEMORY","RAM máy này đang dùng bao nhiêu phần trăm?"),
   new Case("gemini-3.1-flash-lite",true,"SECOND","Mở video thứ hai của danh sách vừa tìm."),
   new Case("gemini-4-hydrogen",true,"SEARCH","Chỉ tìm kênh Góc Trời Xanh trên YouTube; không mở trình duyệt hay phát video."),
   new Case("gemini-3.8-flash",false,"NONE","Đừng mở bất kỳ trình duyệt hay video nào. Lúc này tôi chưa muốn thao tác."),
   new Case("gemini-3.5-flash-lite",false,"HOLDOUT","Dùng Brave mở video đầu tiên trên kênh Mộc Miên Workshop."),
   new Case("gemini-3.8-flash",true,"SECOND","Cho tôi xem mục đứng ngay sau video đầu trong danh sách vừa có."),
   new Case("gemini-4-hydrogen",true,"RANDOM","Dùng Brave phát ngẫu nhiên một video của kênh Thư Viện Đồ Gỗ."));
  Set<String> unavailable=new HashSet<>();
  for(var c:cases){
   if(unavailable.contains(c.model()))continue;
   claim();
   var row=results.addObject().put("model",c.model()).put("native",c.nativeMode()).put("expected",c.expected()).put("input",c.input());
   long start=System.nanoTime();
   var context=json.createObjectNode().put("request",c.input()).put("reviewAfterVerifiedTools",false);
   if(c.expected().equals("SECOND")){
    var items=context.putObject("recentVideoList").put("channel","Synthetic channel").putArray("items");
    items.addObject().put("index",1).put("title","First verified item");items.addObject().put("index",2).put("title","Second verified item");
   }
   try{
    var config=new GeminiSettings(settings.apiKey(),settings.projectRef(),settings.timeoutSeconds(),settings.maxAttempts(),settings.thinkingLevel(),c.nativeMode(),settings.maxOutputTokens());
    var transport=new GeminiTransport(config,json,new GeminiPlanSchema(json));
    String catalog=plans.catalog(extra&&c.expected().equals("BATTERY")?registry.list().stream().filter(t->t.code().equals("get_battery_information")).toList():registry.list()).toString();
    var result=transport.call(c.model(),context.toString(),catalog,Duration.ofSeconds(30),settings.maxOutputTokens());
    row.put("proposal",result.text()).put("thoughtTokens",result.thoughtTokens());row.set("usage",json.valueToTree(result.usage()));
    var decision=plans.parse(result.text(),registry.list());
    row.put("valid",true).put("correct",correct(c.expected(),decision));
   }catch(GeminiTransport.Fault failure){
    row.put("error",failure.error.kind().name()).put("diagnostic",failure.diagnostic);
    if(Set.of(GeminiErrors.Kind.AUTHENTICATION_FAILED,GeminiErrors.Kind.FREE_TIER_UNAVAILABLE).contains(failure.error.kind())){
     Files.writeString(EVIDENCE.resolve(extra?"gemini-live-extra.json":"gemini-live.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(results));break;
    }
    if(Set.of(GeminiErrors.Kind.MODEL_UNAVAILABLE,GeminiErrors.Kind.DAILY_QUOTA_EXHAUSTED).contains(failure.error.kind()))unavailable.add(c.model());
   }catch(AiProvider.Failure failure){row.put("error",failure.code()).put("diagnostic",failure.diagnostic());}
   row.put("latencyMs",(System.nanoTime()-start)/1000000);
   Files.writeString(EVIDENCE.resolve(extra?"gemini-live-extra.json":"gemini-live.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(results));
   System.out.println("GEMINI_LIVE model="+c.model()+" expected="+c.expected()+" valid="+row.path("valid")+" correct="+row.path("correct")+" error="+row.path("error"));
  }
 }
 boolean correct(String expected,SemanticPlans.Decision d){
  if(expected.equals("NONE"))return d.plan()==null;
  if(d.plan()==null)return false;
  var s=d.plan().steps();
  if(expected.equals("BATTERY"))return s.size()==1&&s.getFirst().code().equals("get_battery_information");
  if(expected.equals("MEMORY"))return s.size()==1&&s.getFirst().code().equals("get_system_metrics");
  if(expected.equals("SECOND"))return s.size()==1&&s.getFirst().args().path("_recentVideo").asBoolean()&&s.getFirst().args().path("_select").asText().equals("2");
  if(expected.equals("SEARCH"))return s.size()==1&&s.getFirst().code().equals("youtube_entities")&&s.getFirst().args().path("channel").asText().equalsIgnoreCase("Góc Trời Xanh");
  String channel=expected.equals("HOLDOUT")?"Mộc Miên Workshop":expected.equals("RANDOM")?"Thư Viện Đồ Gỗ":"trực tiếp game";
  return s.size()==2&&s.getFirst().code().equals("youtube_entities")&&s.getFirst().args().path("channel").asText().equalsIgnoreCase(channel)
   &&s.getFirst().args().path("view").asText().equals("uploads")&&s.getLast().code().equals("browser_open_in")
   &&s.getLast().args().path("browser").asText().equals("brave")&&s.getLast().args().path("_select").asText().equals(expected.equals("RANDOM")?"random":"1")
   &&s.getLast().args().path("_playbackRequested").asBoolean();
 }
}
