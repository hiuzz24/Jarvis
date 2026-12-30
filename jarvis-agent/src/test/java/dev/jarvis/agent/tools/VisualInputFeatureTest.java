package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.util.*;import java.util.concurrent.atomic.*;import java.time.*;import java.awt.Point;import java.util.function.BooleanSupplier;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;import dev.jarvis.agent.tools.WindowInputController.*;import dev.jarvis.agent.tools.WindowLayout.Bounds;
import static org.junit.jupiter.api.Assertions.*;
class VisualInputFeatureTest {
 static final class Fixture {
  WindowCandidate a=new WindowCandidate(10,20,30,"C:/Apps/Canvas.exe","Canvas",true,false,false,false,false),z=new WindowCandidate(11,21,31,"C:/Apps/Other.exe","Other",true,false,true,true,false);
  Map<Long,WindowCandidate>windows=new HashMap<>();Map<Long,Bounds>boxes=new HashMap<>();List<String>events=new ArrayList<>();Point cursor=new Point();boolean displaced,focus=true,password=false,ownerOnMove=false;AtomicBoolean allowed=new AtomicBoolean(true);EmergencyStopArbiter arbiter=new EmergencyStopArbiter();WindowsUiaInspector uia;WindowInputController input;String bid,sid;
  Fixture()throws Exception{
   windows.put(10L,a);windows.put(11L,z);boxes.put(10L,new Bounds(0,0,100,100));boxes.put(11L,new Bounds(100,0,100,100));
   WindowSource source=new WindowSource(){public List<WindowCandidate>listTopLevelWindows(){return List.copyOf(windows.values());}public Optional<WindowCandidate>findWindow(long h){return Optional.ofNullable(windows.get(h));}public long foregroundHwnd(){return 10;}public long windowAtPoint(int x,int y){return x<100?10:11;}public Optional<Bounds>windowBounds(WindowCandidate w){return Optional.ofNullable(boxes.get(w.hwnd()));}};
   UiaBackend backend=new UiaBackend(){public SnapshotResult readSnapshot(WindowCandidate w,BooleanSupplier p){throw new AssertionError("UIA must not be required");}public InvokeState invoke(WindowCandidate w,String r,String p,BooleanSupplier b){throw new AssertionError("No UIA mutation");}};
   uia=new WindowsUiaInspector(source,backend,()->true,List::of,Clock.systemUTC(),999);var bounds=new Bounds(0,0,200,100);var mapping=new VisionMapping(new VisionMapping.Display("d",bounds,96),bounds,200,100,1,bounds,200,100,bounds);var binding=uia.bindVisual(a,mapping,true);bid=binding.path("bindingId").asText();sid=binding.path("snapshotId").asText();
   TargetResolver resolver=new TargetResolver(){public ResolveResult resolve(String b,String s,String r){throw new AssertionError("No UIA ref required");}public void invalidate(String b){uia.invalidateBinding(b);}public Optional<VisualTarget>visualTarget(String b,String s,int x,int y){return uia.visualTarget(b,s,x,y);}};
   SurfaceProbe probe=new SurfaceProbe(){public boolean desktopUnlocked(){return true;}public long foregroundHwnd(){return 10;}public Point cursorPos(){return cursor;}public long lastInputTickMs(){return 0;}public long windowAtPoint(int x,int y){return x<100?10:11;}public Optional<ControlProbe>inspectControl(WindowCandidate w,String r,BooleanSupplier b){throw new AssertionError("No UIA control");}public Optional<Bounds>windowGeometry(WindowCandidate w){return source.windowBounds(w);}public boolean textFocusConfirmed(WindowCandidate w){return focus;}public boolean passwordSurface(WindowCandidate w,BooleanSupplier p){return password;}};
   InputSender sender=new InputSender(){public void clickAt(int x,int y){events.add("click");}public void rightClickAt(int x,int y){events.add("right");}public void typeUnicode(String t){events.add(t);}public void sendHotkey(String k){events.add(k);}public void scrollAt(int x,int y,String d){events.add(d);}public void movePointer(int x,int y){events.add("move");cursor=new Point(x+(displaced?10:0),y);if(ownerOnMove)arbiter.onKeyEvent(65,true,0,false,System.currentTimeMillis());}public void pressLeft(){events.add("down");}public boolean releasePointer(){events.add("up");return true;}public void releaseHeldInputs(){events.add("release");}};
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
 @Test void pointerBindingDoesNotNeedAControlRefAndHoverAlsoChecksVisibility()throws Exception{
  for(String action:List.of("click","double_click","right_click","hover","scroll")){
   var f=new Fixture();var args=f.args(action,"scroll".equals(action)?"right":"");
   if ("hover".equals(action)) {
    var port=new MotionPort(f.a,new Point(10,10));
    f.input.hoverPointer(port.pointer);
    args.put("input_policy","ROUTINE");args.put("execution_mode","DRIVE");
    port.afterVirtual=()->{f.events.add("virtual");port.visible=true;};
   } else args.put("steps","3");
   var out=f.input.execute(args,f.allowed::get);assertEquals("SENT_UNVERIFIED",out.path("status").asText(),action);assertFalse(f.events.isEmpty());assertTrue(f.uia.visualTarget(f.bid,f.sid,10,10).isEmpty());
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

    static final class MotionPort implements HoverPointer.Port {
        MotionPort() {}
        MotionPort(WindowCandidate target,Point point) { this.target=target; this.point=point; }
        WindowCandidate target = new WindowCandidate(41,56,72,"c:/sample.exe","Test",true,false,false,false,false);
        Point point = new Point(110,93);
        final Point original = new Point(931,220);
        final List<String> events = new ArrayList<>();
        final AtomicLong epoch = new AtomicLong();
        final AtomicLong motion = new AtomicLong();
        final HoverPointer pointer = new HoverPointer(this,epoch::get,motion::get,()->this.active);
        final ArrayList<Point> destinations = new ArrayList<>();
        boolean front=true, visible, clear=true, held, permit=true, active=true;
        Point cursor=original;
        int reads;
        Runnable afterVirtual=()->{}, afterWindows=()->{}, beforeWindows=()->{};
        HoverPointer.Motion virtualResult=HoverPointer.Motion.DELIVERED;

        @Override public boolean clear(WindowCandidate w,Point at) {
            return w.equals(target) && front && clear && point.equals(at);
        }
        @Override public boolean released() { return !held; }
        @Override public Point cursor() { return cursor; }
        @Override public HoverPointer.Visibility read(WindowCandidate w,Map<String,String> args,
                dev.jarvis.shared.protocol.RevealTarget goal,BooleanSupplier live) {
            reads++;
            assertTrue(live.getAsBoolean());
            events.add("read");
            return visible ? HoverPointer.Visibility.VISIBLE : HoverPointer.Visibility.HIDDEN;
        }
        @Override public HoverPointer.Motion virtualMove(WindowCandidate w,Point at,BooleanSupplier live) {
            if (!live.getAsBoolean()) return HoverPointer.Motion.UNAVAILABLE;
            events.add("virtual");
            afterVirtual.run();
            return virtualResult;
        }
        @Override public HoverPointer.Motion systemMove(Point at,BooleanSupplier live) {
            beforeWindows.run();
            if (!live.getAsBoolean()) return HoverPointer.Motion.UNAVAILABLE;
            events.add("move");
            destinations.add(at);
            cursor=at;
            afterWindows.run();
            return HoverPointer.Motion.DELIVERED;
        }
        Map<String,String> args(int i) {
            return new HashMap<>(Map.of("binding_id","win_%016x".formatted(i),
                    "snapshot_id","uia_%016x".formatted(i),"ref","u1","action","hover","effect_class","LOCAL_UI",
                    "text","slider","input_policy","ROUTINE","execution_mode","DRIVE","permit_id","inp_%032x".formatted(i)));
        }
        String attempt(int i) {
            return pointer.reveal(args(i),target,point,()->permit,()->true).path("reason").asText();
        }
        void miss() { assertEquals("HOVER_VIRTUAL_STILL_HIDDEN",attempt(1)); }
    }

    @Test void virtualFirstImmediateReadNoSystemMotionOnSuccess() {
        var p=new MotionPort();
        p.afterVirtual=()->p.visible=true;
        var receipt=p.pointer.reveal(p.args(1),p.target,p.point,()->true,()->true);
        assertEquals("SENT_UNVERIFIED",receipt.path("status").asText());
        assertEquals("HOVER_VIRTUAL_REVEALED",receipt.path("reason").asText());
        assertEquals(List.of("read","virtual","read"),p.events);
        assertEquals("HOVER_CONTROL_ALREADY_VISIBLE",p.attempt(2));
        assertTrue(p.destinations.isEmpty());
        assertEquals(p.original,p.cursor);
    }

    @Test void freshPermitAndUnsuccessfulVirtualReadBeforeBorrowingThenReturningThePointer() {
        var p=new MotionPort();
        p.miss();
        assertEquals("HOVER_LIMIT_CHANGE_METHOD",p.attempt(1));
        assertTrue(p.destinations.isEmpty());
        p.afterWindows=()->p.visible=true;
        assertEquals("HOVER_WINDOWS_REVEALED",p.attempt(2));
        assertEquals(p.point,p.cursor);
        assertEquals("read",p.events.getLast());
        assertTrue(p.pointer.parked());
        p.pointer.restore(p.target,()->p.permit);
        p.pointer.restore(p.target,()->true);
        assertEquals(List.of(p.point,p.original),p.destinations);
        assertFalse(p.pointer.parked());
    }

    @Test void overlayOrElapsedTimeNeverProvesRevealTwoAttemptsAreTheLimit() {
        var p=new MotionPort();
        p.pointer.observe(e -> p.events.add("draw"));
        p.miss();
        assertEquals("HOVER_WINDOWS_CHANGE_METHOD",p.attempt(2));
        assertEquals("HOVER_LIMIT_CHANGE_METHOD",p.attempt(3));
        assertEquals(List.of(p.point,p.original),p.destinations);
        assertEquals(2,Collections.frequency(p.events,"draw"));
        assertEquals(1,Collections.frequency(p.events,"virtual"));
        assertEquals(p.original,p.cursor);
        p.pointer.reset();
        p.miss();
    }

    @Test void noMotionWhenCoveredInBackgroundOrHeldEvenOnFinalCheck() {
        for (String reason:List.of("covered","background","button","revoked","stop","owner","rebound")) {
            var p=new MotionPort();
            var out=p.pointer.reveal(p.args(1),p.target,p.point,()->p.permit,()->{
                switch(reason) {
                    case "covered" -> p.clear=false;
                    case "background" -> p.front=false;
                    case "button" -> p.held=true;
                    case "revoked" -> p.permit=false;
                    case "stop" -> p.pointer.interrupt();
                    case "owner" -> p.epoch.incrementAndGet();
                }
                return !"rebound".equals(reason);
            });
            assertEquals("false",out.path("effectOccurred").asText(),reason);
            assertEquals(List.of("read"),p.events,reason);
        }
    }

    @Test void noMotionAfterOwnerOrStopDuringFallbackAndNeverTakeThePointerBack() {
        for (String reason:List.of("owner","stop","revoked","cursor","button","background","covered")) {
            var p=new MotionPort();
            p.miss();
            p.afterWindows=()->{
                p.visible=true;
                switch(reason) {
                    case "owner" -> p.epoch.incrementAndGet();
                    case "stop" -> p.pointer.interrupt();
                    case "revoked" -> p.permit=false;
                    case "cursor" -> p.cursor=new Point(711,811);
                    case "button" -> p.held=true;
                    case "background" -> p.front=false;
                    case "covered" -> p.clear=false;
                }
            };
            p.attempt(2);
            p.pointer.restore(p.target,()->p.permit);
            assertEquals(List.of(p.point),p.destinations,reason);
            assertFalse(p.pointer.parked());
        }
    }

    @Test void stopAndOwnerImmediatelyBeforeOsEmissionWinTheRace() {
        for (String reason:List.of("stop","owner","held","covered","focus","permit")) {
            var p=new MotionPort();
            p.miss();
            p.beforeWindows=()->{
                switch (reason) {
                    case "stop" -> p.pointer.interrupt();
                    case "owner" -> p.epoch.incrementAndGet();
                    case "held" -> p.held=true;
                    case "covered" -> p.clear=false;
                    case "focus" -> p.front=false;
                    case "permit" -> p.permit=false;
                }
            };
            p.attempt(2);
            assertEquals(List.of(),p.destinations,reason);
        }
    }

    @Test void oneTaggedWindowsMoveNoDownUpWheelOrClickFlags() {
        var inputs=Win32InputSender.motionInputs(-100,50,new Bounds(-1200,0,3120,1080),1);
        assertEquals(1,inputs.length);
        assertEquals(0x0001|0x4000|0x8000,inputs[0].input.mi.dwFlags.intValue());
        assertNotEquals(0,inputs[0].input.mi.dwExtraInfo.longValue());
        assertNotSame(inputs,Win32InputSender.clickInputs(-100,50,new Bounds(-1200,0,3120,1080)));
    }

    @Test void mustObserveTheRequestedControlAndNotJustAnyScreenChange() {
        var goal=dev.jarvis.shared.protocol.RevealTarget.parse("button:Resume");
        var other=new RawRef("a","button","Stop",List.of());
        var exact=new RawRef("b","button","Resume",List.of());
        var hidden=new SnapshotResult(SnapshotState.OK,List.of(other),false,"",null,null,List.of());
        var visible=new SnapshotResult(SnapshotState.OK,List.of(exact),false,"",null,null,List.of());
        assertEquals(HoverPointer.Visibility.HIDDEN,Win32Hover.visibility(hidden,Map.of(),goal));
        assertEquals(HoverPointer.Visibility.VISIBLE,Win32Hover.visibility(visible,Map.of(),goal));
        var range=dev.jarvis.shared.protocol.RevealTarget.parse("slider");
        assertEquals(HoverPointer.Visibility.HIDDEN,Win32Hover.visibility(visible,Map.of(),range));
        var moved=new SnapshotResult(SnapshotState.OK,List.of(other),false,"",null,null,
                List.of(new Slider("Progress",0,120,75)));
        assertEquals(HoverPointer.Visibility.VISIBLE,Win32Hover.visibility(moved,Map.of(),range));
        assertEquals(HoverPointer.Visibility.UNREADABLE,Win32Hover.visibility(null,Map.of(),goal));
        assertEquals(HoverPointer.Visibility.UNREADABLE,Win32Hover.visibility(
                new SnapshotResult(SnapshotState.OK,List.of(other),true,"",null,null,List.of()), Map.of(),goal));
        assertEquals(HoverPointer.Visibility.PRIVATE,Win32Hover.visibility(
                new SnapshotResult(SnapshotState.PRIVATE,List.of(exact),false,"",null,null,List.of()),Map.of(),goal));
    }

    @Test void virtualMissDoesNotAuthorizeRealMotionOnAnotherPageOrAfterOwnerInput() {
        for (String change : List.of("host","owner","sameSnapshot","mode","permit","policy")) {
            var p=new MotionPort();
            p.miss();
            var next=p.args(2);
            switch(change) {
                case "host" -> next.put("expected_host_hash","other-page");
                case "owner" -> p.epoch.incrementAndGet();
                case "sameSnapshot" -> next.put("snapshot_id",p.args(1).get("snapshot_id"));
                case "mode" -> next.put("execution_mode","BACKGROUND");
                case "permit" -> next.remove("permit_id");
                case "policy" -> next.put("input_policy","REVIEW");
            }
            var ack=p.pointer.reveal(next,p.target,p.point,()->true,()->true);
            assertEquals("false",ack.path("effectOccurred").textValue(),change);
            assertTrue(p.destinations.isEmpty(),change);
        }
    }

    @Test void stoppedWhileInspectingTargetCannotEmitLateOrBlockTheStop() throws Exception {
        var p=new MotionPort();
        p.miss();
        var inspecting=new java.util.concurrent.CountDownLatch(1);
        var finish=new java.util.concurrent.CountDownLatch(1);
        var job=java.util.concurrent.CompletableFuture.supplyAsync(() ->
                p.pointer.reveal(p.args(2),p.target,p.point,()->true,()->{
                    inspecting.countDown();
                    return finish.await(5,java.util.concurrent.TimeUnit.SECONDS);
                }));
        try {
            assertTrue(inspecting.await(3,java.util.concurrent.TimeUnit.SECONDS));
            java.util.concurrent.CompletableFuture.runAsync(p.pointer::interrupt).get(2,java.util.concurrent.TimeUnit.SECONDS);
        } finally { finish.countDown(); }
        assertEquals("CANCELLED",job.get(2,java.util.concurrent.TimeUnit.SECONDS).path("status").textValue());
        assertTrue(p.destinations.isEmpty());
    }

    @Test void systemFallbackDoesNotMoveForAnAlreadyVisibleControlAndCannotSkipVirtual() {
        var p=new MotionPort();
        p.visible=true;
        assertEquals("HOVER_CONTROL_ALREADY_VISIBLE",p.attempt(1));
        assertTrue(p.destinations.isEmpty());
        p.visible=false;
        p.virtualResult=HoverPointer.Motion.UNAVAILABLE;
        var missed=p.pointer.reveal(p.args(2),p.target,p.point,()->true,()->true);
        assertEquals("false",missed.path("effectOccurred").asText());
        assertEquals("HOVER_VIRTUAL_STILL_HIDDEN",missed.path("reason").asText());
        assertEquals(1,Collections.frequency(p.events,"virtual"));
        assertTrue(p.destinations.isEmpty());
        p.visible=true;
        assertEquals("HOVER_CONTROL_ALREADY_VISIBLE",p.attempt(3));
        assertTrue(p.destinations.isEmpty());
    }

    @Test void passiveMotionNeverCancelsTheRunOrReclaimsTheOwnersPointer() {
        for (String when : List.of("between","before","during","parked")) {
            var p = new MotionPort();
            p.miss();
            if ("between".equals(when)) p.motion.incrementAndGet();
            if ("before".equals(when)) p.beforeWindows = p.motion::incrementAndGet;
            p.afterWindows = () -> {
                p.visible = true;
                if ("during".equals(when)) p.motion.incrementAndGet();
            };
            String reason = p.attempt(2);
            assertNotEquals("CANCELLED",reason);
            assertNotEquals("HOVER_INTERRUPTED",reason);
            if ("parked".equals(when)) {
                assertTrue(p.pointer.parked());
                p.motion.incrementAndGet(); // Owner moved away and back to the same point.
            }
            p.pointer.restore(p.target,()->true);
            assertEquals(List.of("between","before").contains(when) ? List.of() : List.of(p.point),p.destinations,when);
            assertFalse(p.pointer.parked());
        }
    }

    @Test void visualDragWillNotPressTheButtonIfTheCursorWasDisplaced() throws Exception {
        var f = new Fixture();
        f.displaced = true;
        var args = f.args("drag","");
        args.put("x2","150");
        args.put("y2","10");
        f.input.execute(args, f.allowed::get);
        assertTrue(f.events.contains("move"));
        assertFalse(f.events.contains("down"));
    }
}
