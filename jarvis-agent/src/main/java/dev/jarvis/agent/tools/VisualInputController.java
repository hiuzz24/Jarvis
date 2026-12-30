package dev.jarvis.agent.tools;
import java.util.*;
import java.util.function.BooleanSupplier;
import dev.jarvis.agent.tools.WindowInputController.*;
import dev.jarvis.agent.tools.WindowsUiaInspector.VisualTarget;
import com.fasterxml.jackson.databind.JsonNode;
/** Input against a fresh image observation. No UIA element is needed. Never replays an uncertain effect. */
final class VisualInputController {
 private final TargetResolver resolver;private final SurfaceProbe probe;private final InputSender sender;private final Sleeper sleeper;private final Runnable clear;private final EmergencyStopArbiter arbiter;
 VisualInputController(TargetResolver r,SurfaceProbe p,InputSender s,Sleeper sleep,Runnable clear,EmergencyStopArbiter a){resolver=r;probe=p;sender=s;sleeper=sleep;this.clear=clear;arbiter=a;}
 JsonNode execute(Map<String,String> args,BooleanSupplier permit)throws Exception{return execute(args,permit,null);}
 JsonNode execute(Map<String,String> args,BooleanSupplier permit,HoverPointer hoverPointer)throws Exception{
  String b=args.get("binding_id"),s=args.get("snapshot_id"),ref=args.getOrDefault("ref","u1"),action=args.get("action"),effect=args.get("effect_class"),text=args.getOrDefault("text","");
  if("ROUTINE".equals(args.get("input_policy"))
   &&(dev.jarvis.shared.protocol.WindowInputSafety.requiresReview(args.getOrDefault("consequence",""))
    ||dev.jarvis.shared.protocol.WindowInputSafety.mechanicalConsequence(action,text)
     !=dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE))
   return out(args,"TARGET_MISMATCH",false,"CONSEQUENCE_REQUIRES_REVIEW");
  int x=Integer.parseInt(args.get("x")),y=Integer.parseInt(args.get("y"));
  var first=resolver.visualTarget(b,s,x,y).orElse(null);
  if(first==null)return out(args,"STALE_TARGET",false,"VISUAL_OBSERVATION_STALE");
  int x2=Integer.parseInt(args.getOrDefault("x2",Integer.toString(x))),y2=Integer.parseInt(args.getOrDefault("y2",Integer.toString(y)));
  var last="drag".equals(action)?resolver.visualTarget(b,s,x2,y2).orElse(null):first;
  if(last==null)return out(args,"STALE_TARGET",false,"VISUAL_DESTINATION_STALE");
  long epoch=arbiter.physicalInputEpoch();
  var firstGeometry=probe.windowGeometry(first.window());var lastGeometry=probe.windowGeometry(last.window());
  if(firstGeometry.isEmpty()||lastGeometry.isEmpty())return out(args,"STALE_TARGET",false,"GEOMETRY_UNAVAILABLE");
  BooleanSupplier live=()->{
   if(!permit.getAsBoolean()||arbiter.isStopped()||arbiter.physicalInputEpoch()!=epoch||!probe.desktopUnlocked())return false;
   var a=resolver.visualTarget(b,s,x,y).orElse(null);var z="drag".equals(action)?resolver.visualTarget(b,s,x2,y2).orElse(null):a;
   return same(first,a)&&same(last,z)&&probe.windowGeometry(first.window()).equals(firstGeometry)&&probe.windowGeometry(last.window()).equals(lastGeometry);
  };
  if(!live.getAsBoolean())return out(args,"CANCELLED",false,"AUTHORITY_OR_TARGET_CHANGED");
  if(probe.passwordSurface(first.window(),permit)||probe.passwordSurface(last.window(),permit))return out(args,"PRIVATE",false,"PASSWORD_FIELD_VISIBLE");
  // A pixel and a caret cannot prove which edit owns a value. Re-observe a UIA ref before sending any text.
  if("type_and_submit".equals(action))return out(args,"TARGET_MISMATCH",false,"ENTRY_UIA_REQUIRED");
  if("type".equals(action)&&!probe.textFocusConfirmed(first.window()))return out(args,"FOCUS_CHANGED",false,"TEXT_FOCUS_REQUIRED");
  var emission=new InputEmission();
  clear.run();boolean sent=false;arbiter.beginSession(ExecutionMode.DRIVE,probe.cursorPos());arbiter.beginInjection();
  try{
   if(!live.getAsBoolean())return out(args,"CANCELLED",false,"AUTHORITY_OR_TARGET_CHANGED");
   sent=true;var point=first.point();
   switch(action){
    case "click" -> sender.clickAt(point.x,point.y);
    case "right_click" -> sender.rightClickAt(point.x,point.y);
    case "double_click" -> {sender.clickAt(point.x,point.y);check(live);sender.clickAt(point.x,point.y);}
    case "hover" -> {
     if(hoverPointer==null)return HoverPointer.refused(args,"HOVER_BOUND_WINDOW_REQUIRED");
     return hoverPointer.reveal(args,first.window(),point,live,live::getAsBoolean);
    }
    case "scroll" -> {for(int i=0;i<Integer.parseInt(args.getOrDefault("steps","1"));i++){check(live);sender.scrollAt(point.x,point.y,text);}}
    case "hotkey" -> sender.sendHotkey(text);
    case "type" -> {
     BooleanSupplier typing=()->live.getAsBoolean()&&probe.textFocusConfirmed(first.window());
     sender.typeTracked(text,typing,emission);
    }
    case "drag" -> {
     sender.movePointer(point.x,point.y);check(live);
     if (!point.equals(probe.cursorPos())) throw new IllegalStateException("DRAG_START_DISPLACED");
     emission.press(sender);
     for(int i=1;i<=32;i++){check(live);sender.movePointer(point.x+(last.point().x-point.x)*i/32,point.y+(last.point().y-point.y)*i/32);sleeper.sleepMillis(12);}
     check(live);
     if (!last.point().equals(probe.cursorPos())) throw new IllegalStateException("DRAG_END_DISPLACED");
     if(!emission.release(sender))throw new IllegalStateException("RELEASE_UNCONFIRMED");
    }
    default -> {sent=false;return out(args,"STALE_TARGET",false,"UNSUPPORTED_ACTION");}
   }
   check(live);
   return out(args,"SENT_UNVERIFIED",true,"OBSERVE_AFTER_INPUT");
  }catch(RuntimeException|InterruptedException failure){
   if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
   var receipt=out(args,sent?"UNKNOWN":"CANCELLED",sent,"INPUT_INTERRUPTED");
   if(sent && "drag".equals(action)){
    try{emission.release(sender);}catch(RuntimeException ignored){/* No evidence of button-up. */}
    return emission.interrupted(receipt,"");
   }
   return sent && "type".equals(action) ? emission.interrupted(receipt,text) : receipt;
  }
  finally{try{sender.releaseHeldInputs();}finally{arbiter.endInjection(System.currentTimeMillis());arbiter.endSession();resolver.invalidate(b);}}
 }
 private static boolean same(VisualTarget a,VisualTarget b){return b!=null&&a.window().hwnd()==b.window().hwnd()&&a.window().pid()==b.window().pid()&&a.window().processStartEpochMs()==b.window().processStartEpochMs()&&a.point().equals(b.point());}
 private static void check(BooleanSupplier live){if(!live.getAsBoolean())throw new IllegalStateException("INTERRUPTED");}
 private static JsonNode out(Map<String,String>a,String status,boolean emitted,String reason){return WindowInputController.result(status,a.get("binding_id"),a.get("snapshot_id"),a.getOrDefault("ref","u1"),a.get("action"),a.get("effect_class"),emitted?"unknown":"false","SENT_UNVERIFIED".equals(status)?"UNVERIFIED":"NONE",reason);}
}
