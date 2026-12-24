package dev.jarvis.agent.tools;
import com.microsoft.playwright.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.api.condition.*;import java.nio.file.Path;import java.util.Map;import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS) @EnabledIfEnvironmentVariable(named="NEXA_MEDIA_LOCAL_REGRESSION",matches="1")
class AppBoundCursorWindowsTest {
 @Test void zeroSizeAccessibilityCaretUsesRealEditorContainerAndStopPersists(){
  try(var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))){
   var p=browser.newPage();String q="NEXA_DRAFT_123456abcdef",name=q+"_B.txt";p.setContent("<title>"+q+" - fixture</title><div class='monaco-editor' style='position:absolute;left:90px;top:140px;width:480px;height:240px'><textarea aria-label='"+name+"' style='position:absolute;width:0;height:0;border:0;padding:0'></textarea></div>");
   var e=p.getByRole(com.microsoft.playwright.options.AriaRole.TEXTBOX,new Page.GetByRoleOptions().setName(name).setExact(true));assertEquals(0,((Number)e.evaluate("e=>e.getBoundingClientRect().width")).intValue());
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
   assertEquals(480,((Number)p.evaluate("JSON.parse(document.getElementById('nexa-virtual-cursor').dataset.rect).width")).intValue());
   assertEquals("none",p.evaluate("getComputedStyle(document.getElementById('nexa-virtual-cursor')).pointerEvents"));
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","ACTING").visible());assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","VERIFIED").visible());
   p.locator(".monaco-editor").evaluate("e=>e.style.top='190px'");
   p.waitForFunction("document.getElementById('nexa-virtual-cursor').dataset.state==='STALE'");
   assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
   p.evaluate("()=>{const x=document.createElement('input');x.type='password';document.body.append(x);}");assertFalse(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());assertEquals("PRIVATE",p.locator("#nexa-virtual-cursor").getAttribute("data-state"));p.locator("input[type=password]").evaluate("e=>e.remove()");
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
   p.evaluate("window.__nexaCursorV1.pill.querySelector('button').dispatchEvent(new PointerEvent('pointerdown'))");assertEquals("STOPPED",p.locator("#nexa-virtual-cursor").getAttribute("data-state"));
   assertFalse(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
  }
 }
 @Test void guideCalloutFitsSmallViewportWithoutInterceptingTargetAndArrowPointsAtIt(){
  try(var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))){
   var p=browser.newPage(new Browser.NewPageOptions().setViewportSize(360,300));String q="NEXA_DRAFT_123456abcdef",name=q+"_B.txt";
   p.setContent("<title>"+q+" - fixture</title><body style='margin:0;background:#202020;color:white'><div class='monaco-editor' style='position:absolute;right:8px;bottom:12px;width:180px;height:40px'><textarea aria-label='"+name+"' style='width:150px;height:24px'></textarea></div></body>");
   var e=p.getByRole(com.microsoft.playwright.options.AriaRole.TEXTBOX,new Page.GetByRoleOptions().setName(name).setExact(true));
   String label="Hướng dẫn chọn toàn bộ văn bản trong ô đang được đánh dấu. ".repeat(2);
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","guide","POINTING",label,"cyan","arrow",6000).visible());
   assertEquals("Hướng dẫn",p.evaluate("window.__nexaCursorV1.mode.textContent"));
   assertEquals("block",p.evaluate("getComputedStyle(window.__nexaCursorV1.arrow).display"));
   assertEquals(true,p.evaluate("()=>{const r=window.__nexaCursorV1.pill.getBoundingClientRect();return r.left>=0&&r.top>=0&&r.right<=innerWidth&&r.bottom<=innerHeight}"));
   assertEquals(true,p.evaluate("()=>{const s=window.__nexaCursorV1,r=JSON.parse(s.host.dataset.point);return document.elementFromPoint(r.x,r.y).closest('.monaco-editor')!==null}"));
   String evidence=System.getenv("NEXA_CURSOR_EVIDENCE_DIR");if(evidence!=null&&!evidence.isBlank())p.screenshot(new Page.ScreenshotOptions().setPath(Path.of(evidence,"overlay-guide-small.png")));
   assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","hotkey","VERIFIED").visible());
   assertEquals("Chạy nền",p.evaluate("window.__nexaCursorV1.mode.textContent"));
   assertEquals("Ctrl+A",p.evaluate("window.__nexaCursorV1.typing.textContent"));
   if(evidence!=null&&!evidence.isBlank())p.screenshot(new Page.ScreenshotOptions().setPath(Path.of(evidence,"overlay-verified-small.png")));
  }
 }
 @Test void unrelatedOwnerInputDoesNotYieldBackground(){assertFalse(ManagedCodeDrafts.ownerIntervened(10,11,55,77));assertTrue(ManagedCodeDrafts.ownerIntervened(10,11,77,77));assertFalse(ManagedCodeDrafts.ownerIntervened(10,10,77,77));}
}