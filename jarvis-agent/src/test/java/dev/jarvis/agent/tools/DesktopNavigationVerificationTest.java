package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;import java.util.*;import java.util.concurrent.atomic.*;import java.time.*;import java.awt.Point;import java.util.function.BooleanSupplier;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;import dev.jarvis.agent.tools.WindowInputController.*;import dev.jarvis.agent.tools.WindowLayout.Bounds;import static org.junit.jupiter.api.Assertions.*;
class DesktopNavigationVerificationTest {
 @Test void lostTaskbarRefNeedsPositiveOsPostconditionAndUnchangedAuthority()throws Exception{
  for(String variant:List.of("confirmed","delayed","lost_control","missing_os_evidence","unrelated_app","owner_input","revoked")){
   var observations=new AtomicInteger();var sent=new AtomicBoolean();var permit=new AtomicBoolean(true);var arbiter=new EmergencyStopArbiter();
   var window=new WindowCandidate(50,10,100,"unrelated_app".equals(variant)?"C:/Tools/Lab.exe":"C:/Windows/explorer.exe","",true,false,false,false,false);
   var control=new ResolvedControl("win_0123456789abcdef","uia_0123456789abcdef","u1","runtime","button",Set.of("toggle"),window,"Search");
   TargetResolver resolver=new TargetResolver(){public String shellRole(WindowCandidate w){return "unrelated_app".equals(variant)?"NONE":"TASKBAR";}public ResolveResult resolve(String b,String s,String r){return new ResolveResult(sent.get()?ResolveStatus.STALE_TARGET:ResolveStatus.OK,sent.get()?null:control,"SOURCE_CONTEXT_CHANGED");}public void invalidate(String b){}public boolean observesDesktopNavigation(WindowCandidate w,long previous,BooleanSupplier allowed){assertEquals(1000,previous);if("owner_input".equals(variant))arbiter.onKeyEvent(0x41,true,0,false,System.currentTimeMillis());if("revoked".equals(variant))permit.set(false);return !"missing_os_evidence".equals(variant)&&(!"delayed".equals(variant)||observations.incrementAndGet()>=3);}};
   SurfaceProbe probe=new ElementClickTest.ClearSurface(){public boolean desktopUnlocked(){return true;}public long foregroundHwnd(){return sent.get()?2000:1000;}public Point cursorPos(){return new Point(20,20);}public long lastInputTickMs(){return 1;}public long windowAtPoint(int x,int y){return 50;}public Optional<ControlProbe> inspectControl(WindowCandidate w,String id,BooleanSupplier p){if(sent.get()&&"lost_control".equals(variant))return Optional.empty();return Optional.of(new ControlProbe(new Bounds(10,10,20,20),new Bounds(0,0,100,100),true,false,"before","",false));}};
   InputSender sender=new InputSender(){public void clickAt(int x,int y){assertFalse(sent.getAndSet(true));}public void typeUnicode(String t){fail("No typing permitted");}public void sendHotkey(String c){fail("No keyboard permitted");}};
   var input=new WindowInputController(resolver,probe,sender,millis->{},()->{},arbiter);
   var args=Map.of("binding_id",control.bindingId(),"snapshot_id",control.snapshotId(),"ref","u1","action","click","effect_class","LOCAL_UI","text","","permit_id","inp_11111111111111111111111111111111");
   var result=input.execute(args,permit::get);assertTrue(sent.get());assertEquals(Set.of("confirmed","delayed","lost_control").contains(variant)?"VERIFIED":"UNKNOWN",result.path("status").asText(),variant);
  }
 }
 @Test void observedForegroundMustBeNewTrustedOsSurfaceWithStableIdentity()throws Exception{
  var taskbar=new WindowCandidate(50,10,100,"C:/Windows/explorer.exe","",true,false,false,false,false);
  var search=new WindowCandidate(60,20,200,"C:/Windows/SystemApps/SearchHost.exe","Search",true,false,false,false,false);
  for(String variant:List.of("confirmed","same_foreground","untrusted","private","recycled")){
   var changed=new AtomicBoolean();
   WindowSource source=new WindowSource(){public List<WindowCandidate> listTopLevelWindows(){return List.of(taskbar,search);}public Optional<WindowCandidate> findWindow(long id){return id==60?Optional.of(changed.get()?new WindowCandidate(60,21,201,search.exePath(),"",true,false,false,false,false):search):Optional.of(taskbar);}public long foregroundHwnd(){return 60;}public ShellRole desktopShellRole(WindowCandidate w){return w.hwnd()==50?ShellRole.TASKBAR:"untrusted".equals(variant)?ShellRole.NONE:ShellRole.START_OR_SEARCH;}};
   UiaBackend backend=new UiaBackend(){public SnapshotResult readSnapshot(WindowCandidate w,BooleanSupplier p){if("recycled".equals(variant))changed.set(true);return new SnapshotResult("private".equals(variant)?SnapshotState.PRIVATE:SnapshotState.OK,List.of(new RawRef("edit","edit","Search",List.of("value"),true)),false);}public InvokeState invoke(WindowCandidate w,String r,String p,BooleanSupplier allowed){throw new AssertionError("Read-only postcondition");}};
   var inspector=new WindowsUiaInspector(source,backend,()->true,List::of,Clock.systemUTC(),9999);
   assertEquals("confirmed".equals(variant),inspector.observesDesktopNavigation(taskbar,"same_foreground".equals(variant)?60:1000,()->true),variant);
  }
 }
}
