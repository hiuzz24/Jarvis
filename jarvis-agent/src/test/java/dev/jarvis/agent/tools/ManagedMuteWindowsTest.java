package dev.jarvis.agent.tools;
import com.microsoft.playwright.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.api.condition.*;import java.nio.file.Path;import java.util.*;import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_MEDIA_LOCAL_REGRESSION",matches="1")
class ManagedMuteWindowsTest {
 @Test void playerAndMediaRemainSynchronizedAcrossPlaybackResetAndExplicitUnmute(){
  try(var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));var b=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))){
   var p=b.newPage();String url="https://www.youtube.com/watch?v=YE7VzlLtp-4";
   p.route("**/*",r->r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<div id='movie_player'><video class='html5-main-video'></video></div><script>const v=document.querySelector('video'),p=document.querySelector('#movie_player');p.modelMuted=false;p.mute=()=>{p.modelMuted=true;v.muted=true};p.unMute=()=>{p.modelMuted=false;v.muted=false};p.isMuted=()=>p.modelMuted;</script>")));
   p.navigate(url);ManagedBrowser.setPlayerMuted(p,url,true,()->true);
   assertEquals(true,p.evaluate("document.querySelector('#movie_player').isMuted() && document.querySelector('video').muted"));
   p.evaluate("document.querySelector('video').muted=false"); // Simulate player replacing/resetting media on replay.
   ManagedBrowser.setPlayerMuted(p,url,true,()->true);assertEquals(true,p.evaluate("document.querySelector('video').muted"));
   ManagedBrowser.setPlayerMuted(p,url,false,()->true);assertEquals(false,p.evaluate("document.querySelector('#movie_player').isMuted() || document.querySelector('video').muted"));
   assertThrows(ToolFailure.class,()->ManagedBrowser.setPlayerMuted(p,"https://www.youtube.com/watch?v=abcdefghijk",true,()->true));
   assertThrows(ToolFailure.class,()->ManagedBrowser.setPlayerMuted(p,url,true,()->false));
   p.evaluate("document.querySelector('#movie_player').classList.add('ad-showing')");assertThrows(ToolFailure.class,()->ManagedBrowser.setPlayerMuted(p,url,true,()->true));
   assertEquals(false,p.evaluate("document.querySelector('video').muted"));
  }
 }
}