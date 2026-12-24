package dev.jarvis.agent.tools;
import com.microsoft.playwright.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.api.condition.*;
import dev.jarvis.shared.protocol.AgentProtocol;import java.nio.file.Path;import java.net.*;import java.net.http.*;import java.util.*;import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS) @EnabledIfEnvironmentVariable(named="NEXA_MEDIA_LOCAL_REGRESSION",matches="1")
class CursorIdleEventsWindowsTest {
 @Test void stopConsoleCallbackArrivesWhileToolThreadIsIdleAndOnlyNewTaskResetsLatch()throws Exception{
  int port=ManagedCodeDrafts.freePort();
  try(var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));var b=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true).setArgs(List.of("--remote-debugging-port="+port)));var d=new ManagedCodeDrafts()){
   var page=b.newPage();page.setContent("<title>NEXA_DRAFT_123456abcdef - synthetic</title>");
   page.evaluate("()=>{const host=document.createElement('div');document.body.append(host);window.__nexaCursorV1={host,stopped:false};}");
   // A synthetic driver fixture tests callback delivery, not production target authorization.
   Page adapter=(Page)java.lang.reflect.Proxy.newProxyInstance(Page.class.getClassLoader(),new Class[]{Page.class},(proxy,method,args)->{
    if(method.getName().equals("url"))return "vscode-file://vscode-app/fixture/workbench.html";
    try{return method.invoke(page,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
   });
   var record=Arrays.stream(ManagedCodeDrafts.class.getDeclaredClasses()).filter(c->c.getSimpleName().equals("Draft")).findFirst().orElseThrow();var ctor=record.getDeclaredConstructors()[0];ctor.setAccessible(true);
   var field=ManagedCodeDrafts.class.getDeclaredField("drafts");field.setAccessible(true);@SuppressWarnings("unchecked")var drafts=(Map<Integer,Object>)field.get(d);
   var stoppedField=ManagedCodeDrafts.class.getDeclaredField("stoppedDrafts");stoppedField.setAccessible(true);@SuppressWarnings("unchecked")var stopped=(Set<Integer>)stoppedField.get(d);
   var task=UUID.randomUUID();d.prepareTask(task);var callback=new CountDownLatch(1);
   page.onConsoleMessage(m->{if(m.text().equals("NEXA_CURSOR_OWNER_STOP")){stopped.add(123);callback.countDown();}});
   synchronized(d){drafts.put(123,ctor.newInstance(123,0L,Path.of("fixture.exe"),Path.of("fixture"),"NEXA_DRAFT_123456abcdef",port,b,adapter));}
   try(var http=HttpClient.newHttpClient()){
    var list=AgentProtocol.mapper().readTree(http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/json/list")).build(),HttpResponse.BodyHandlers.ofString()).body());String endpoint=null;for(var x:list)if(x.path("title").asText().startsWith("NEXA_DRAFT_123456abcdef - "))endpoint=x.path("webSocketDebuggerUrl").asText();assertNotNull(endpoint);assertTrue(endpoint.startsWith("ws://127.0.0.1:"+port+"/devtools/page/"));
    var ws=http.newWebSocketBuilder().buildAsync(URI.create(endpoint),new java.net.http.WebSocket.Listener(){}).get(3,TimeUnit.SECONDS);
    try{ws.sendText("{\"id\":1,\"method\":\"Runtime.evaluate\",\"params\":{\"expression\":\"window.__nexaCursorV1.stopped=true;console.debug('NEXA_CURSOR_OWNER_STOP')\"}}",true).get(3,TimeUnit.SECONDS);
     // No Playwright call on this thread while awaiting the actual browser event.
     assertTrue(callback.await(3,TimeUnit.SECONDS),"idle console Stop was not delivered");
    }finally{ws.abort();}
   }
   assertTrue(stopped.contains(123));d.prepareTask(task);assertTrue(stopped.contains(123),"same task must stay stopped");
   d.prepareTask(UUID.randomUUID());assertFalse(stopped.contains(123));synchronized(d){assertEquals(false,page.evaluate("window.__nexaCursorV1.stopped"));}
  }
 }
}
