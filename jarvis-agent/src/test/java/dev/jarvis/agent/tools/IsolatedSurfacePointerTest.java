package dev.jarvis.agent.tools;

import com.microsoft.playwright.*;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.POINT;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.jarvis.agent.tools.IsolatedSurfacePointer.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named="NEXA_ISOLATED_POINTER_TEST", matches="1")
class IsolatedSurfacePointerTest {
    Playwright playwright; Browser browser; Page page;
    @BeforeEach void open() {
        playwright=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
        browser=playwright.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe")).setHeadless(true));
        page=browser.newPage(new Browser.NewPageOptions().setViewportSize(640,400));
        page.setContent("""
            <body style='margin:0'><button id='click' style='position:absolute;left:40px;top:30px'>Increment</button>
            <div id='drag' style='position:absolute;left:70px;top:110px;width:40px;height:40px;background:cyan'></div>
            <script>window.count=0;window.downs=0;window.ups=0;window.moves=0;window.lastX=0;
            document.querySelector('#click').onclick=()=>count++;
            const box=document.querySelector('#drag');
            box.onpointerdown=e=>{downs++;box.setPointerCapture(e.pointerId)};
            box.onpointermove=e=>{if(e.buttons===1){moves++;lastX=e.clientX;box.style.left=(e.clientX-20)+'px'}};
            box.onpointerup=e=>{ups++;box.releasePointerCapture(e.pointerId)};</script>
            """);
    }
    @AfterEach void close(){if(browser!=null)browser.close();if(playwright!=null)playwright.close();}
    Point center(String selector){var b=page.locator(selector).boundingBox();return new Point(b.x+b.width/2,b.y+b.height/2);}
    List<Point> path(){var a=center("#drag");return List.of(a,new Point(a.x()+40,a.y()),new Point(a.x()+100,a.y()));}
    int value(String name){return ((Number)page.evaluate(name)).intValue();}
    @Test void clickStaysInOwnedPageAndDoesNotMoveSystemMouseOrForeground(){
        var other=browser.newPage();other.setContent("<script>window.count=0;document.onclick=()=>count++</script>");
        var monitor=new EmergencyStopArbiter();try(var hook=new Win32InputGuard(monitor)){assertTrue(hook.start());var baseline=monitor.pointerDiagnostics();var cursor=new POINT();assertTrue(User32.INSTANCE.GetCursorPos(cursor));var foreground=User32.INSTANCE.GetForegroundWindow();
        var engine=new IsolatedSurfacePointer(page,()->1,()->true);
        var result=engine.click(engine.observe(),center("#click"));
        assertEquals(Status.DISPATCHED_UNVERIFIED,result.status());assertTrue(result.released());assertEquals(1,value("count"));assertEquals(0,((Number)other.evaluate("count")).intValue());
        var after=new POINT();assertTrue(User32.INSTANCE.GetCursorPos(after));var diagnostics=monitor.pointerDiagnostics();assertEquals(baseline.get("injected"),diagnostics.get("injected"),"No host injected pointer event is permitted");if(baseline.get("physical").equals(diagnostics.get("physical"))){assertEquals(cursor.x,after.x);assertEquals(cursor.y,after.y);assertEquals(foreground,User32.INSTANCE.GetForegroundWindow());}}
    }
    @Test void dragDeliversOnePressMotionAndReleaseWithoutSystemInput(){
        var engine=new IsolatedSurfacePointer(page,()->1,()->true);var path=path();
        var result=engine.drag(engine.observe(),path);
        assertEquals(Status.DISPATCHED_UNVERIFIED,result.status());assertEquals(3,result.moves());assertTrue(result.released());
        assertEquals(1,value("downs"));assertEquals(1,value("ups"));assertEquals(2,value("moves"));assertEquals((int)path.getLast().x(),value("lastX"));
    }
    @Test void stopDuringHeldDragReleasesButtonAndNeverResumes(){
        var ref=new AtomicReference<IsolatedSurfacePointer>();
        var engine=new IsolatedSurfacePointer(page,()->1,()->{if(value("downs")>0)ref.get().stop();return true;});ref.set(engine);
        var result=engine.drag(engine.observe(),path());
        assertEquals(Status.CANCELLED,result.status());assertTrue(result.released());assertEquals(1,value("downs"));assertEquals(1,value("ups"));assertEquals(0,value("moves"));
        assertThrows(IllegalStateException.class,engine::observe);
    }
    @Test void epochChangeBeforeDispatchDoesNotPress(){
        var epoch=new AtomicLong(1);var engine=new IsolatedSurfacePointer(page,epoch::get,()->true);var observation=engine.observe();epoch.incrementAndGet();
        assertEquals(Status.STALE_SURFACE,engine.drag(observation,path()).status());assertEquals(0,value("downs"));
    }
    @Test void staleGeometryAndInvalidCoordinatesNeverPress(){
        var engine=new IsolatedSurfacePointer(page,()->1,()->true);var observation=engine.observe();page.setViewportSize(600,400);
        assertEquals(Status.STALE_SURFACE,engine.drag(observation,path()).status());
        assertEquals(Status.INVALID_PATH,engine.drag(engine.observe(),List.of(new Point(1,1),new Point(Double.NaN,2))).status());assertEquals(0,value("downs"));
    }
    @Test void permitWithdrawalDuringDragReleasesAndDoesNotComplete(){
        var engine=new IsolatedSurfacePointer(page,()->1,()->value("downs")==0);
        var result=engine.drag(engine.observe(),path());assertEquals(Status.CANCELLED,result.status());assertTrue(result.released());assertEquals(0,value("moves"));assertEquals(1,value("ups"));
    }
    @Test void observationFromAnotherSurfaceCannotAuthorizeInput(){
        var first=new IsolatedSurfacePointer(page,()->1,()->true);
        var second=new IsolatedSurfacePointer(page,()->1,()->true);
        assertEquals(Status.STALE_SURFACE,second.click(first.observe(),center("#click")).status());assertEquals(0,value("count"));
    }
    @Test void navigationInvalidatesObservationEvenWithSameViewport(){
        var engine=new IsolatedSurfacePointer(page,()->1,()->true);var observation=engine.observe();page.navigate("about:blank#new-document");
        assertEquals(Status.STALE_SURFACE,engine.click(observation,new Point(5,5)).status());
    }
}
