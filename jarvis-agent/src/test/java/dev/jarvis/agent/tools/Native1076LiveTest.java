package dev.jarvis.agent.tools;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.WinDef.*;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfSystemProperty(named="nexa.native1076.live",matches="true")
class Native1076LiveTest {
    static final Path DIR=Path.of("D:/jarvis/.local/repair1076-mcp-20261217");
    static final String EXE=System.getProperty("nexa.native1076.fixture","D:/jarvis/.local/repair1076-mcp-20261217/fixture/NexaContinuationFixture.exe");
    static JsonNode call(WindowsTools tools,String tool,Map<String,String> args) {
        var r=tools.run(new ToolProtocol.Execute(UUID.randomUUID(),tool,args,Instant.now().plusSeconds(90).toString()),()->true);
        assertNull(r.errorCode(),tool+" "+r.errorCode()); assertNotNull(r.output());
        assertTrue(ToolCatalog.validOutput(tool,r.output().data()),tool+" wire contract"); return r.output().data();
    }
    static String ref(JsonNode snapshot,String kind,String prefix) {
        for(var r:snapshot.path("refs"))if(kind.equals(r.path("k").asText())&&r.path("n").asText().startsWith(prefix))return r.path("r").asText();
        throw new AssertionError("Missing synthetic control "+kind+" "+prefix);
    }
    static JsonNode action(WindowsTools t,JsonNode snap,String ref,String action,String text,String mode) {
        var a=new HashMap<String,String>(); a.put("binding_id",snap.path("bindingId").asText());a.put("snapshot_id",snap.path("snapshotId").asText());a.put("ref",ref);a.put("action",action);a.put("text",text);a.put("effect_class",action.equals("type")?"SUBMIT_OR_WRITE":"LOCAL_UI");a.put("execution_mode",mode);a.put("permit_id","inp_"+UUID.randomUUID().toString().replace("-",""));
        var out=call(t,"window_input_action",a); System.out.println("NATIVE1076 "+mode+" "+action+" "+out); if("false".equals(out.path("effectOccurred").asText()) && Set.of("USER_INTERVENED","FOCUS_CHANGED","CANCELLED").contains(out.path("status").asText())) Assumptions.abort("Fixture precondition interrupted by Owner input; no retry and no effect reported"); return out;
    }
    interface Hit extends com.sun.jna.win32.StdCallLibrary { Hit API=com.sun.jna.Native.load("user32",Hit.class); HWND WindowFromPoint(POINT.ByValue point); boolean GetPhysicalCursorPos(POINT point); Pointer GetThreadDpiAwarenessContext(); int GetAwarenessFromDpiAwarenessContext(Pointer value); }
    static class MouseSpy implements AutoCloseable {
        volatile int tid;
        final Thread thread;
        final java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(1);
        MouseSpy() throws Exception {
            thread=new Thread(()->{
                tid=Kernel32.INSTANCE.GetCurrentThreadId();
                var holder=new com.sun.jna.platform.win32.WinUser.HHOOK[1];
                Win32InputGuard.LowLevelMouseProc callback=(code,wp,info)->{
                    if(code>=0&&info!=null&&info.dwExtraInfo!=null&&info.dwExtraInfo.longValue()==EmergencyStopArbiter.NEXA_INJECTED_TAG)
                        System.out.println("NATIVE1076_SPY msg="+wp.intValue()+" pt="+info.pt.x+","+info.pt.y+" flags="+info.flags);
                    var next=User32.INSTANCE.CallNextHookEx(holder[0],code,wp,new LPARAM(info==null?0:Pointer.nativeValue(info.getPointer()))); if(code>=0&&info!=null&&info.dwExtraInfo!=null&&info.dwExtraInfo.longValue()==EmergencyStopArbiter.NEXA_INJECTED_TAG)System.out.println("NATIVE1076_SPY nextResult="+next.longValue()); return next;
                };
                holder[0]=User32.INSTANCE.SetWindowsHookEx(WinUser.WH_MOUSE_LL,callback,Kernel32.INSTANCE.GetModuleHandle(null),0);
                ready.countDown();
                try {var m=new WinUser.MSG();while(User32.INSTANCE.GetMessage(m,null,0,0)>0){User32.INSTANCE.TranslateMessage(m);User32.INSTANCE.DispatchMessage(m);}}
                finally{if(holder[0]!=null)User32.INSTANCE.UnhookWindowsHookEx(holder[0]);}
            });thread.setDaemon(true);thread.start();ready.await(1,java.util.concurrent.TimeUnit.SECONDS);
        }
        public void close() throws Exception {User32.INSTANCE.PostThreadMessage(tid,0x12,new WPARAM(),new LPARAM());thread.join(1000);}
    }
    @Test void realDriveFixtureAndVision() throws Exception { verifyFixture(false); }
    @Test void realVisionOnStaticFixture() throws Exception { verifyFixture(true); }
    private void verifyFixture(boolean visionOnly) throws Exception {
        Files.createDirectories(DIR.resolve("native-state"));
        var fixtureArgs=new ArrayList<String>(List.of(EXE,"--state-dir",DIR.resolve("native-state").toString(),"--ttl-ms","120000"));if(visionOnly)fixtureArgs.add("--static");
        Process fixture=new ProcessBuilder(fixtureArgs).start();
        try(var spy=new MouseSpy();var tools=new WindowsTools(reason->System.out.println("NATIVE1076_STOP="+reason))) {
            BrowserWindowActivator.WindowInfo target=null;
            var source=new BrowserWindowActivator.Win32NativeWindows();
            for(int i=0;i<50&&target==null;i++){target=source.listTopLevelWindows().stream().filter(w->w.pid()==fixture.pid()&&w.visible()&&!w.toolWindow()&&!w.owned()).findFirst().orElse(null);if(target==null)Thread.sleep(100);}
            assertNotNull(target,"Fixture appeared");
            boolean activated=BrowserWindowActivator.INSTANCE.activate(target,()->true);
            var hwnd=new HWND(Pointer.createConstant(target.hwnd()));
            User32.INSTANCE.SetWindowPos(hwnd,new HWND(Pointer.createConstant(-1)),120,100,520,420,WinUser.SWP_NOACTIVATE | WinUser.SWP_NOMOVE | WinUser.SWP_NOSIZE);
            if (!activated) {
                // Fixture setup only, not Agent acceptance evidence. Hit-test its title bar before one focus click.
                var rect=new RECT(); assertTrue(User32.INSTANCE.GetWindowRect(hwnd,rect));
                var point=new POINT.ByValue();point.x=rect.left+120;point.y=rect.top+12;
                HWND hit=Hit.API.WindowFromPoint(point);
                assertNotNull(hit);assertEquals(target.hwnd(),Pointer.nativeValue(User32.INSTANCE.GetAncestor(hit,WinUser.GA_ROOT).getPointer()));
                new WindowInputController.Win32InputSender().clickAt(point.x,point.y);
                System.out.println("NATIVE1076_HARNESS fixture title-bar focus setup; excluded from Agent result");
            }
            Thread.sleep(400);
            assertEquals(target.hwnd(),Pointer.nativeValue(User32.INSTANCE.GetForegroundWindow().getPointer()),"Fixture focus");
            if (!visionOnly) {
            var snap=call(tools,"uia_snapshot",Map.of("app","NexaContinuationFixture.exe"));assertEquals("OK",snap.path("status").asText());
            var field=WindowsTools.class.getDeclaredField("uia");field.setAccessible(true);var inspector=(WindowsUiaInspector)field.get(tools);
            var resolved=inspector.resolveForInput(snap.path("bindingId").asText(),snap.path("snapshotId").asText(),ref(snap,"button","Count"));
            var probe=WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(resolved.control().window(),"probe_control",resolved.control().runtimeId(),null,null,null,()->true,5);
            var logicalCursor=new POINT();var physicalCursor=new POINT();User32.INSTANCE.GetCursorPos(logicalCursor);Hit.API.GetPhysicalCursorPos(physicalCursor);
            var windowRect=new RECT();User32.INSTANCE.GetWindowRect(hwnd,windowRect);System.out.println("NATIVE1076_ROOT rect="+windowRect.left+","+windowRect.top+","+windowRect.right+","+windowRect.bottom);
            var geometry=AgentProtocol.mapper().readTree(probe.stdout());
            assertEquals(windowRect.left,geometry.path("cl").asInt(),"UIA and native physical left");
            assertEquals(windowRect.top,geometry.path("ct").asInt(),"UIA and native physical top");
            System.out.println("NATIVE1076_DIAG uia="+probe.stdout()+" desktop="+User32.INSTANCE.GetSystemMetrics(76)+","+User32.INSTANCE.GetSystemMetrics(77)+","+User32.INSTANCE.GetSystemMetrics(78)+","+User32.INSTANCE.GetSystemMetrics(79)+" dpiMode="+Hit.API.GetAwarenessFromDpiAwarenessContext(Hit.API.GetThreadDpiAwarenessContext())+" cursor="+logicalCursor.x+","+logicalCursor.y+" physical="+physicalCursor.x+","+physicalCursor.y);

            var click=action(tools,snap,ref(snap,"button","Count"),"click","","DRIVE");
            System.out.println("NATIVE1076 actualCount="+Files.readString(DIR.resolve("native-state/count.txt")));
            User32.INSTANCE.GetCursorPos(logicalCursor);Hit.API.GetPhysicalCursorPos(physicalCursor);System.out.println("NATIVE1076_POST cursor="+logicalCursor.x+","+logicalCursor.y+" physical="+physicalCursor.x+","+physicalCursor.y);
            assertEquals("1",Files.readString(DIR.resolve("native-state/count.txt")),"Actual native click effect");
            assertEquals("VERIFIED",click.path("status").asText());
            snap=call(tools,"uia_snapshot",Map.of("app","NexaContinuationFixture.exe"));
            action(tools,snap,ref(snap,"edit","Input Field"),"click","","DRIVE");
            var typed=action(tools,snap,ref(snap,"edit","Input Field"),"type","NEXA-1076-test","DRIVE");
            System.out.println("NATIVE1076 actualText="+Files.readString(DIR.resolve("native-state/text.txt")));
            assertEquals("NEXA-1076-test",Files.readString(DIR.resolve("native-state/text.txt")));
            assertEquals("VERIFIED",typed.path("status").asText());
            var key=action(tools,snap,ref(snap,"edit","Input Field"),"hotkey","enter","DRIVE");
            assertEquals("enter",Files.readString(DIR.resolve("native-state/hotkey.txt")));assertEquals("VERIFIED",key.path("status").asText());
            // Remove the blinking edit caret and allow native hover/focus animation to settle.
            snap=call(tools,"uia_snapshot",Map.of("app","NexaContinuationFixture.exe"));
            assertEquals("VERIFIED",action(tools,snap,ref(snap,"button","Count"),"click","","DRIVE").path("status").asText());
            Thread.sleep(500);
            }
            // Synthetic local uploader validates and measures capture without any cloud request.
            var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            var sizes=new ArrayList<Integer>();
            server.createContext("/",e->{byte[] b=e.getRequestBody().readAllBytes();sizes.add(b.length);String path=e.getRequestURI().getPath();String id=path.substring(path.lastIndexOf('/')+1);var d=new LargePayloadProtocol.Descriptor(id,LargePayloadProtocol.Kind.IMAGE,"image/jpeg",b.length,LargePayloadProtocol.sha256Hex(b),Instant.now().plusSeconds(120).toString());byte[] body=AgentProtocol.mapper().writeValueAsBytes(d);e.sendResponseHeaders(200,body.length);e.getResponseBody().write(body);e.close();});server.start();
            try {
                tools.visionCapture().configureUpload(server.getAddress().getPort(),()->"A".repeat(43));
                var first=call(tools,"window_vision_read",Map.of("app","NexaContinuationFixture.exe","payload_ref","pl_"+UUID.randomUUID().toString().replace("-","")));
                var second=call(tools,"window_vision_read",Map.of("app","NexaContinuationFixture.exe","payload_ref","pl_"+UUID.randomUUID().toString().replace("-","")));
                System.out.println("NATIVE1076 VISION first="+first+" second="+second+" metrics="+tools.visionCapture().metrics()+" uploadedBytes="+sizes);
                assertEquals("CAPTURED",first.path("status").asText());assertEquals("CAPTURED",second.path("status").asText());
                assertEquals(2,tools.visionCapture().metrics().capturedFrames());
                if (visionOnly) assertEquals(1,tools.visionCapture().metrics().deduplicatedFrames(),"Unchanged static fixture must reuse JPEG");
            }finally{server.stop(0);}
        }finally{fixture.destroyForcibly();fixture.waitFor();}
    }
}