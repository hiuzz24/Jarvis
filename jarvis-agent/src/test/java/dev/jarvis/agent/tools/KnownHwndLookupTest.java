package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.time.Clock;
import static org.junit.jupiter.api.Assertions.*;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;
import dev.jarvis.agent.tools.BrowserWindowActivator.*;
class KnownHwndLookupTest {
 @Test void boundHandleSurvivesEnumerationGapButNotClosureOrRecycling()throws Exception{
  for(String variant:List.of("enumeration_gap","closed","recycled")){
   int pid=(int)ProcessHandle.current().pid();
   var info=new WindowInfo(41,pid,true,false,false,false,"C:/Tools/Viewer.exe","Test");
   var gap=new AtomicBoolean();var lookups=new AtomicInteger();
   NativeWindows natives=(NativeWindows)Proxy.newProxyInstance(NativeWindows.class.getClassLoader(),new Class<?>[]{NativeWindows.class},(proxy,method,args)->{
    if(method.getName().equals("foregroundWindow"))return 41L;
    if(method.getName().equals("listTopLevelWindows"))return gap.get()?List.of():List.of(info);
    if(method.getName().equals("windowInfo")){lookups.incrementAndGet();assertEquals(41L,args[0]);return gap.get()&&"closed".equals(variant)?Optional.empty():Optional.of(gap.get()&&"recycled".equals(variant)?new WindowInfo(41,pid,true,false,false,false,"C:/Tools/Other.exe","Other"):info);}
    throw new AssertionError("Unexpected native operation "+method.getName());
   });
   UiaBackend backend=new UiaBackend(){public SnapshotResult readSnapshot(WindowCandidate w,java.util.function.BooleanSupplier p){return new SnapshotResult(SnapshotState.OK,List.of(new RawRef("r1","button","Test",List.of("invoke"))),false);}public InvokeState invoke(WindowCandidate w,String r,String p,java.util.function.BooleanSupplier a){throw new AssertionError("No input");}};
   var source=new Win32WindowSource(natives);var inspector=new WindowsUiaInspector(source,backend,()->true,List::of,Clock.systemUTC(),0);
   var snap=inspector.snapshot("Viewer",()->true);assertEquals("OK",snap.path("status").asText());gap.set(true);
   var resolved=inspector.resolveForInput(snap.path("bindingId").asText(),snap.path("snapshotId").asText(),"u1");
   assertTrue(lookups.get()>0);assertEquals("enumeration_gap".equals(variant)?ResolveStatus.OK:ResolveStatus.STALE_TARGET,resolved.status(),variant);
   if("closed".equals(variant))assertEquals("WINDOW_CLOSED",resolved.reason());
  }
 }
}
