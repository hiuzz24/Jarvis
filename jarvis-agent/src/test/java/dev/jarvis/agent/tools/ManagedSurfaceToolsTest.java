package dev.jarvis.agent.tools;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.*;
@EnabledOnOs(OS.WINDOWS) @EnabledIfEnvironmentVariable(named="NEXA_ISOLATED_POINTER_TEST",matches="1")
class ManagedSurfaceToolsTest {
 Playwright pw;Browser browser;Page page;ManagedSurfaceTools tools;final String id="srf_1111222233334444";final AtomicBoolean scope=new AtomicBoolean(true);
 @BeforeEach void setup(){pw=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));browser=pw.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true));page=browser.newPage(new Browser.NewPageOptions().setViewportSize(600,360));page.setContent("<button style='position:absolute;left:30px;top:30px' onclick='this.textContent=String(Number(this.textContent)+1)' aria-label='Increment'>0</button><div draggable='true' aria-label='Source' style='position:absolute;left:50px;top:120px;width:40px;height:40px;background:red'></div><div role='region' aria-label='Destination' style='position:absolute;left:250px;top:120px;width:100px;height:100px;background:cyan'></div>");tools=new ManagedSurfaceTools();tools.register(id,()->page,scope::get,()->{});}
 @AfterEach void cleanup(){if(tools!=null)tools.close();if(browser!=null)browser.close();if(pw!=null)pw.close();}
 JsonNode observe(){return tools.execute("surface_snapshot",Map.of("surface_id",id),()->true);}
 String ref(JsonNode s,String name){for(var x:s.path("refs"))if(name.equals(x.path("name").asText()))return x.path("ref").asText();throw new AssertionError(name);}
 Map<String,String> click(JsonNode s){String ref=ref(s,"Increment");return new HashMap<>(Map.of("surface_id",id,"snapshot_id",s.path("snapshotId").asText(),"action","click","ref",ref,"target_ref",ref,"permit_id","inp_"+UUID.randomUUID().toString().replace("-",""),"execution_mode","DRIVE"));}
 @Test void clickUsesRealPointerAndProjectsReleaseWithoutClaimingGoal(){var s=observe();assertTrue(ToolCatalog.validOutput("surface_snapshot",s));var result=tools.execute("surface_pointer",click(s),()->true);assertEquals("DISPATCHED_UNVERIFIED",result.path("status").asText());assertTrue(ToolCatalog.validOutput("surface_pointer",result));assertEquals("1",page.locator("button").innerText());assertEquals("false",page.locator("#__nexa_surface_pointer").getAttribute("data-held"));assertEquals("none",page.locator("#__nexa_surface_pointer").evaluate("e=>getComputedStyle(e).pointerEvents"));String evidence=System.getenv("NEXA_SURFACE_EVIDENCE_DIR");if(evidence!=null)page.screenshot(new Page.ScreenshotOptions().setPath(Path.of(evidence,"surface-pointer-click.png")));}
 @Test void consumedSnapshotAndPermitCannotBeReplayed(){var s=observe();var a=click(s);tools.execute("surface_pointer",a,()->true);assertEquals("PERMIT_REPLAYED",tools.execute("surface_pointer",a,()->true).path("status").asText());a.put("permit_id","inp_"+UUID.randomUUID().toString().replace("-",""));assertEquals("STALE_SURFACE",tools.execute("surface_pointer",a,()->true).path("status").asText());assertEquals("1",page.locator("button").innerText());}
 @Test void revokedScopeAndMissingDriveNeverClick(){var s=observe();var a=click(s);a.remove("execution_mode");assertEquals("PERMIT_REQUIRED",tools.execute("surface_pointer",a,()->true).path("status").asText());scope.set(false);assertEquals("PRIVATE",observe().path("status").asText());assertEquals("0",page.locator("button").innerText());}
 @Test void movingTargetOrOcclusionRefusesInput(){var s=observe();page.locator("button").evaluate("e=>e.style.left='100px'");assertEquals("STALE_SURFACE",tools.execute("surface_pointer",click(s),()->true).path("status").asText());assertEquals("0",page.locator("button").innerText());}
 @Test void privacyDenialReturnsNoTextOrRefs(){page.setContent("<input type=password value='fake-sensitive'><button>Secret</button>");var s=observe();assertEquals("PRIVATE",s.path("status").asText());assertFalse(s.has("refs"));assertFalse(s.has("text"));}
 @Test void unknownSurfaceCannotAttachToAnotherPage(){var s=tools.execute("surface_snapshot",Map.of("surface_id","srf_aaaabbbbccccdddd"),()->true);assertEquals("UNAVAILABLE",s.path("status").asText());assertTrue(ToolCatalog.validOutput("surface_snapshot",s));}
}
