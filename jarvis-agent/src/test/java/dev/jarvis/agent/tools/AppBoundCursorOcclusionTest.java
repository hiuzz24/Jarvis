package dev.jarvis.agent.tools;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_MEDIA_LOCAL_REGRESSION", matches="1")
class AppBoundCursorOcclusionTest {
    @Test void hidesCueWhenTargetBecomesOccluded() {
        try (var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1"))); var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))) {
            var p=browser.newPage(); String q="NEXA_DRAFT_123456abcdef", name=q+"_B.txt";
            p.setContent("<title>"+q+" - fixture</title><div class='monaco-editor' style='position:absolute;left:90px;top:140px;width:480px;height:240px'><textarea aria-label='"+name+"' style='width:0;height:0;border:0;padding:0'></textarea></div>");
            var e=p.getByRole(com.microsoft.playwright.options.AriaRole.TEXTBOX, new Page.GetByRoleOptions().setName(name).setExact(true));
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => { const c=document.createElement('div'); c.id='cover'; c.style.cssText='position:absolute;left:90px;top:140px;width:480px;height:240px;z-index:10'; document.body.append(c); }");
            var result=AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING");
            assertFalse(result.visible()); assertEquals("TARGET_OCCLUDED",result.reason());
            assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
            p.locator("#cover").evaluate("e=>e.remove()");
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => { const c=document.createElement('div'); c.style.cssText='position:absolute;left:90px;top:140px;width:480px;height:240px;z-index:10'; document.body.append(c); }");
            p.waitForFunction("() => document.getElementById('nexa-virtual-cursor').dataset.state === 'STALE'", null, new Page.WaitForFunctionOptions().setTimeout(2000));
            assertEquals("none", p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
        }
    }
    @Test void hidesCueImmediatelyWhenNewTargetIsRejected() {
        try (var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1"))); var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))) {
            var p=browser.newPage(); String q="NEXA_DRAFT_123456abcdef", name=q+"_B.txt";
            p.setContent("<title>"+q+" - fixture</title><div class='monaco-editor' style='position:absolute;left:90px;top:140px;width:480px;height:240px'><textarea aria-label='"+name+"' style='width:0;height:0;border:0;padding:0'></textarea></div>");
            var e=p.locator("textarea");
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => clearInterval(window.__nexaCursorV1.guard)");
            var changed=AppBoundCursor.show(e,p.url(),"wrong",name,"edit","type","POINTING");
            assertFalse(changed.visible()); assertEquals("TARGET_CHANGED",changed.reason());
            assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => { clearInterval(window.__nexaCursorV1.guard); document.querySelector('.monaco-editor').style.display='none'; }");
            var hidden=AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING");
            assertFalse(hidden.visible()); assertEquals("SURFACE_HIDDEN",hidden.reason());
            assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
            p.evaluate("() => document.querySelector('.monaco-editor').style.display=''");
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => { clearInterval(window.__nexaCursorV1.guard); document.querySelector('.monaco-editor').classList.remove('monaco-editor'); }");
            var missing=AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING");
            assertFalse(missing.visible()); assertEquals("SURFACE_MISSING",missing.reason());
            assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
            p.evaluate("() => document.querySelector('textarea').parentElement.classList.add('monaco-editor')");
            assertTrue(AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING").visible());
            p.evaluate("() => { clearInterval(window.__nexaCursorV1.guard); document.querySelector('.monaco-editor').style.left='-478px'; }");
            var clipped=AppBoundCursor.show(e,p.url(),q,name,"edit","type","POINTING");
            assertFalse(clipped.visible()); assertEquals("SURFACE_CLIPPED",clipped.reason());
            assertEquals("none",p.locator("#nexa-virtual-cursor").evaluate("e=>getComputedStyle(e).display"));
        }
    }
    @Test void findVisualContainerIncludesItsOwnTextDecorationButRejectsExternalCover(){
        try(var pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true))){
            var p=browser.newPage();String q="NEXA_DRAFT_123456abcdef";
            p.setContent("<title>"+q+" - fixture</title><div class='monaco-editor'><div class='find-widget'><div class='monaco-inputbox' style='position:absolute;left:90px;top:80px;width:240px;height:30px;background:white'><textarea aria-label='Find' style='position:absolute;inset:0;width:240px;height:30px;pointer-events:none'>RIVER</textarea><span style='position:absolute;inset:0'>RIVER</span></div></div></div>");
            var input=p.locator("textarea");
            assertTrue(AppBoundCursor.show(input,p.url(),q,"Find","edit","type","VERIFIED").visible());
            assertTrue(AppBoundCursor.show(input,p.url(),q,"Find","edit","escape","POINTING").visible());
            p.evaluate("()=>{const cover=document.createElement('div');cover.style.cssText='position:absolute;left:90px;top:80px;width:240px;height:30px;z-index:100';document.body.append(cover);}");
            var blocked=AppBoundCursor.show(input,p.url(),q,"Find","edit","escape","ACTING");
            assertFalse(blocked.visible());assertEquals("TARGET_OCCLUDED",blocked.reason());
        }
    }
}