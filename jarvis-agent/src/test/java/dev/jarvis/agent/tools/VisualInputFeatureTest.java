package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.util.*;import java.util.concurrent.atomic.*;import java.time.*;import java.awt.Point;import java.util.function.BooleanSupplier;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;import dev.jarvis.agent.tools.WindowInputController.*;import dev.jarvis.agent.tools.WindowLayout.Bounds;
import static org.junit.jupiter.api.Assertions.*;
class VisualInputFeatureTest {
 static final class Fixture {
  WindowCandidate a=new WindowCandidate(10,20,30,"C:/Apps/Canvas.exe","Canvas",true,false,false,false,false),z=new WindowCandidate(11,21,31,"C:/Apps/Other.exe","Other",true,false,true,true,false);
  Map<Long,WindowCandidate>windows=new HashMap<>();Map<Long,Bounds>boxes=new HashMap<>();List<String>events=new ArrayList<>();boolean focus=true,password=false,ownerOnMove=false;AtomicBoolean allowed=new AtomicBoolean(true);EmergencyStopArbiter arbiter=new EmergencyStopArbiter();WindowsUiaInspector uia;WindowInputController input;String bid,sid;
  Fixture()throws Exception{
   windows.put(10L,a);windows.put(11L,z);boxes.put(10L,new Bounds(0,0,100,100));boxes.put(11L,new Bounds(100,0,100,100));
   WindowSource source=new WindowSource(){public List<WindowCandidate>listTopLevelWindows(){return List.copyOf(windows.values());}public Optional<WindowCandidate>findWindow(long h){return Optional.ofNullable(windows.get(h));}public long foregroundHwnd(){return 10;}public long windowAtPoint(int x,int y){return x<100?10:11;}public Optional<Bounds>windowBounds(WindowCandidate w){return Optional.ofNullable(boxes.get(w.hwnd()));}};
   UiaBackend backend=new UiaBackend(){public SnapshotResult readSnapshot(WindowCandidate w,BooleanSupplier p){throw new AssertionError("UIA must not be required");}public InvokeState invoke(WindowCandidate w,String r,String p,BooleanSupplier b){throw new AssertionError("No UIA mutation");}};
   uia=new WindowsUiaInspector(source,backend,()->true,List::of,Clock.systemUTC(),999);var bounds=new Bounds(0,0,200,100);var mapping=new VisionMapping(new VisionMapping.Display("d",bounds,96),bounds,200,100,1,bounds,200,100,bounds);var binding=uia.bindVisual(a,mapping,true);bid=binding.path("bindingId").asText();sid=binding.path("snapshotId").asText();
   TargetResolver resolver=new TargetResolver(){public ResolveResult resolve(String b,String s,String r){throw new AssertionError("No UIA ref required");}public void invalidate(String b){uia.invalidateBinding(b);}public Optional<VisualTarget>visualTarget(String b,String s,int x,int y){return uia.visualTarget(b,s,x,y);}};
   SurfaceProbe probe=new SurfaceProbe(){public boolean desktopUnlocked(){return true;}public long foregroundHwnd(){return 10;}public Point cursorPos(){return new Point(0,0);}public long lastInputTickMs(){return 0;}public long windowAtPoint(int x,int y){return x<100?10:11;}public Optional<ControlProbe>inspectControl(WindowCandidate w,String r,BooleanSupplier b){throw new AssertionError("No UIA control");}public Optional<Bounds>windowGeometry(WindowCandidate w){return source.windowBounds(w);}public boolean textFocusConfirmed(WindowCandidate w){return focus;}public boolean passwordSurface(WindowCandidate w,BooleanSupplier p){return password;}};
   InputSender sender=new InputSender(){public void clickAt(int x,int y){events.add("click");}public void rightClickAt(int x,int y){events.add("right");}public void typeUnicode(String t){events.add(t);}public void sendHotkey(String k){events.add(k);}public void scrollAt(int x,int y,String d){events.add(d);}public void movePointer(int x,int y){events.add("move");if(ownerOnMove)arbiter.onKeyEvent(65,true,0,false,System.currentTimeMillis());}public void pressLeft(){events.add("down");}public boolean releasePointer(){events.add("up");return true;}public void releaseHeldInputs(){events.add("release");}};
   input=new WindowInputController(resolver,probe,sender,millis->{},()->{},arbiter);
  }
  Map<String,String>args(String action,String text){return new HashMap<>(Map.of("binding_id",bid,"snapshot_id",sid,"ref","u1","action",action,"effect_class","LOCAL_UI","text",text,"x","10","y","10","permit_id","inp_11111111111111111111111111111111"));}
 }
 @Test void submitRequiresReadableControlBeforeTypingButADraftStillTypes()throws Exception{
  var f=new Fixture();
  var receipt=f.input.execute(f.args("type_and_submit","query"),f.allowed::get);
  assertEquals("ENTRY_UIA_REQUIRED",receipt.path("reason").asText());
  assertTrue(f.events.isEmpty());
  var draft=new Fixture();
  draft.input.execute(draft.args("type","note"),draft.allowed::get);
  assertTrue(draft.events.contains("note"));
  assertFalse(draft.events.contains("enter"));
 }
 @Test void allPointerActionsUseVisualObservationWithoutUia()throws Exception{
  for(String action:List.of("click","double_click","right_click","hover","scroll")){
   var f=new Fixture();var args=f.args(action,"scroll".equals(action)?"right":"");args.put("steps","3");var out=f.input.execute(args,f.allowed::get);assertEquals("SENT_UNVERIFIED",out.path("status").asText(),action);assertFalse(f.events.isEmpty());assertTrue(f.uia.visualTarget(f.bid,f.sid,10,10).isEmpty());
  }
 }
 @Test void dragCanCrossObservedWindowsAndAlwaysReleases()throws Exception{var f=new Fixture();var args=f.args("drag","");args.put("x2","150");args.put("y2","10");assertEquals("SENT_UNVERIFIED",f.input.execute(args,()->true).path("status").asText());assertTrue(f.events.contains("down"));assertTrue(f.events.contains("up"));assertEquals("release",f.events.getLast());}
 @Test void movedRecycledOrUnobservedTargetsEmitNothing()throws Exception{
  for(String reason:List.of("move","recycle","outside","snapshot")){var f=new Fixture();var args=f.args("click","");if(reason.equals("move"))f.boxes.put(10L,new Bounds(5,0,100,100));if(reason.equals("recycle"))f.windows.put(10L,new WindowCandidate(10,22,99,f.a.exePath(),"",true,false,false,false,false));if(reason.equals("outside"))args.put("x","201");if(reason.equals("snapshot"))args.put("snapshot_id","uia_0000000000000000");assertEquals("STALE_TARGET",f.input.execute(args,()->true).path("status").asText());assertTrue(f.events.isEmpty(),reason);}
 }
 @Test void ownerTakeoverInterruptsDragAndCannotReplay()throws Exception{var f=new Fixture();f.ownerOnMove=true;var args=f.args("drag","");args.put("x2","150");args.put("y2","10");assertEquals("UNKNOWN",f.input.execute(args,()->true).path("status").asText());assertFalse(f.events.contains("down"));int before=f.events.size();assertEquals("STALE_TARGET",f.input.execute(args,()->true).path("status").asText());assertEquals(before,f.events.size());}
 @Test void textNeedsActualFocusAndKnownPasswordBlocks()throws Exception{
  var unfocused=new Fixture();unfocused.focus=false;assertEquals("FOCUS_CHANGED",unfocused.input.execute(unfocused.args("type","a\nb"),()->true).path("status").asText());assertTrue(unfocused.events.isEmpty());
  var password=new Fixture();password.password=true;assertEquals("PRIVATE",password.input.execute(password.args("click",""),()->true).path("status").asText());assertTrue(password.events.isEmpty());
  var normal=new Fixture();String text="a".repeat(300)+"\nnext";assertEquals("SENT_UNVERIFIED",normal.input.execute(normal.args("type",text),()->true).path("status").asText());assertTrue(normal.events.contains(text));
 }
 @Test void visualPathRejectsRoutineForConsequentialOrShiftDelete()throws Exception{
  for(String risk:List.of("DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","DANGEROUS_SYSTEM")){
   var f=new Fixture();var a=f.args("click","");a.put("input_policy","ROUTINE");a.put("consequence",risk);
   var out=f.input.execute(a,()->true);
   assertEquals("TARGET_MISMATCH",out.path("status").asText());
   assertEquals("CONSEQUENCE_REQUIRES_REVIEW",out.path("reason").asText());
   assertTrue(f.events.isEmpty());
  }
  var f=new Fixture();var shiftDel=f.args("hotkey","shift+delete");shiftDel.put("input_policy","ROUTINE");shiftDel.put("consequence","NONE");
  var out=f.input.execute(shiftDel,()->true);
  assertEquals("TARGET_MISMATCH",out.path("status").asText());
  assertEquals("CONSEQUENCE_REQUIRES_REVIEW",out.path("reason").asText());
  assertTrue(f.events.isEmpty());
 }
}
