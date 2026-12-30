package dev.jarvis.agent.tools;
import dev.jarvis.agent.tools.WindowInputController.*;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import org.junit.jupiter.api.Test;
import java.awt.Point;import java.util.*;import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
class WindowDragControllerTest {
 static class Fixture implements TargetResolver,SurfaceProbe,InputSender,Sleeper {
  WindowCandidate window=new WindowCandidate(42,9001,123,"D:/fixture/Lab.exe","Native Fixture",true,false,false,false,false);
  Bounds geometry=new Bounds(0,0,1000,600);Bounds start=new Bounds(100,100,100,50),end=new Bounds(500,300,100,50);Point cursor=new Point(0,0);boolean authorized=true,blocked=false,changed=true,foreignDestination=false,releaseSucceeds=true;long foreground=42;int moves,downs,releases,sleeps;Runnable onStep=()->{};final EmergencyStopArbiter arbiter=new EmergencyStopArbiter();
  ControlProbe control(Bounds b,String fp){return new ControlProbe(b,geometry,true,false,fp,"",true);}
  public ResolveResult resolve(String b,String s,String ref){var target=foreignDestination&&ref.equals("u2")?new WindowCandidate(43,9002,124,"D:/fixture/Other.exe","Other",true,false,false,false,false):window;return new ResolveResult(ResolveStatus.OK,new ResolvedControl(b,s,ref,ref,"button",Set.of("invoke"),target),null);}
  public void invalidate(String binding){}
  public boolean desktopUnlocked(){return true;}public long foregroundHwnd(){return foreground;}public Point cursorPos(){return cursor;}public long lastInputTickMs(){return 5000;}public long windowAtPoint(int x,int y){return blocked?99:42;}public Optional<Bounds> windowGeometry(WindowCandidate w){return Optional.of(geometry);}
  public Optional<ControlProbe> inspectControl(WindowCandidate w,String ref,BooleanSupplier permit){return Optional.of(control(ref.equals("u1")?start:end,ref));}
  public void clickAt(int x,int y){fail("No click macro");}public void typeUnicode(String text){fail("No keyboard input");}public void sendHotkey(String key){fail("No keyboard input");}
  public boolean releasePointer(){releaseHeldInputs();return releaseSucceeds;}
  public void movePointer(int x,int y){moves++;cursor=new Point(x,y);}public void pressLeft(){downs++;}public void releaseHeldInputs(){releases++;if(changed&&moves==17)start=new Bounds(500,300,100,50);}
  public void sleepMillis(long ms){sleeps++;onStep.run();}
  com.fasterxml.jackson.databind.JsonNode run()throws Exception{return new WindowDragController(this,this,this,this,arbiter).execute("win_1111222233334444","uia_1111222233334444","u1","u2","LOCAL_UI",window,resolve("win","uia","u1").control(),control(start,"u1"),()->authorized,InputBaseline.read(arbiter,this,arbiter.physicalInputEpoch()));}
 }
 @Test void boundedNativeGestureHasOnePressOneReleaseAndReadback()throws Exception{var f=new Fixture();var out=f.run();assertEquals("VERIFIED",out.path("status").asText());assertEquals(17,f.moves);assertEquals(1,f.downs);assertEquals(1,f.releases);assertEquals(new Point(550,325),f.cursor);}
 @Test void stopDuringHoldReleasesAndNeverMovesAgain()throws Exception{var f=new Fixture();f.onStep=()->{if(f.sleeps==2)f.authorized=false;};var out=f.run();assertEquals("UNKNOWN",out.path("status").asText());assertEquals(3,f.moves);assertEquals(1,f.releases);}
 @Test void ownerTakeoverDuringHoldWins()throws Exception{var f=new Fixture();f.onStep=()->{if(f.sleeps==2)f.arbiter.onMouseEvent(EmergencyStopArbiter.MouseKind.BUTTON_DOWN,1,1,0,false,10000);};assertEquals("UNKNOWN",f.run().path("status").asText());assertEquals(3,f.moves);assertEquals(1,f.releases);}
 @Test void geometryChangeStopsBeforeNextMovement()throws Exception{var f=new Fixture();f.onStep=()->f.geometry=new Bounds(10,0,1000,600);assertEquals("UNKNOWN",f.run().path("status").asText());assertEquals(2,f.moves);assertEquals(1,f.releases);}
 @Test void foregroundChangeDoesNotFightForControl()throws Exception{var f=new Fixture();f.onStep=()->f.foreground=99;assertEquals("UNKNOWN",f.run().path("status").asText());assertEquals(2,f.moves);assertEquals(1,f.releases);}
 @Test void foreignDestinationAndOcclusionNeverEmitInput()throws Exception{var f=new Fixture();f.foreignDestination=true;assertEquals("STALE_TARGET",f.run().path("status").asText());assertEquals(0,f.moves);var g=new Fixture();g.blocked=true;assertEquals("TARGET_MISMATCH",g.run().path("status").asText());assertEquals(0,g.moves);}
 @Test void completedDispatchWithoutChangedStateDoesNotClaimSuccess()throws Exception{var f=new Fixture();f.changed=false;var out=f.run();assertEquals("SENT_UNVERIFIED",out.path("status").asText());assertEquals("unknown",out.path("effectOccurred").asText());assertEquals(1,f.releases);}
 @Test void unconfirmedReleaseCannotBeVerifiedEvenIfGeometryChanged()throws Exception{var f=new Fixture();f.releaseSucceeds=false;assertEquals("UNKNOWN",f.run().path("status").asText());assertTrue(f.releases>0);}

 @Test void fivePartialDragsReportTheActualCleanupAndNeverRestart() throws Exception {
  for (int cut : List.of(1,3,7,11,15)) {
   var f=new Fixture();
   f.onStep=()->{if(f.sleeps==cut)f.authorized=false;};
   var out=f.run();
   assertEquals(1,f.downs);
   assertEquals(1,f.releases);
   assertEquals(cut+1,f.moves);
   assertEquals("UNKNOWN",out.path("status").asText());
   assertEquals("YES",out.at("/interruption/buttonPressed").asText());
   assertEquals("YES",out.at("/interruption/buttonReleased").asText());
   assertTrue(dev.jarvis.shared.protocol.ToolCatalog.validOutput("window_input_action",out));
  }
 }

 @Test void passiveMotionDoesNotPressAtAnUnverifiedDragStart() throws Exception {
  var f=new Fixture(){
   @Override public void movePointer(int x,int y){
    super.movePointer(x,y);
    cursor=new Point(x+40,y);
    arbiter.onMouseEvent(EmergencyStopArbiter.MouseKind.MOVE,x+40,y,0,false,5000);
   }
  };
  f.run();
  assertEquals(0,f.downs);
  assertFalse(f.arbiter.isStopped());
 }
}
