package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowInputController.*;
import dev.jarvis.agent.tools.WindowsUiaInspector.*;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import java.awt.Point;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/** One bounded native gesture, with fresh endpoints, continuous Stop/identity/geometry gates and no replay. */
final class WindowDragController {
    private final TargetResolver resolver;
    private final SurfaceProbe probe;
    private final InputSender sender;
    private final Sleeper sleeper;
    private final EmergencyStopArbiter arbiter;
    WindowDragController(TargetResolver resolver,SurfaceProbe probe,InputSender sender,Sleeper sleeper,EmergencyStopArbiter arbiter){this.resolver=resolver;this.probe=probe;this.sender=sender;this.sleeper=sleeper;this.arbiter=arbiter;}
    JsonNode execute(String binding,String snapshot,String source,String destination,String effect,WindowCandidate window,ResolvedControl from,ControlProbe sourceBefore,BooleanSupplier permit,InputBaseline baseline)throws Exception{
        long ownerEpoch=baseline.ownerEpoch();
        Point initialCursor=baseline.cursor();
        if(destination==null||!destination.matches("u[1-9][0-9]?")||destination.equals(source))return result("STALE_TARGET",binding,snapshot,source,effect,false,"DRAG_DESTINATION_REQUIRED");
        var resolved=resolver.resolve(binding,snapshot,destination);
        if(!same(resolved,window))return result("STALE_TARGET",binding,snapshot,source,effect,false,"DRAG_DESTINATION_CHANGED");
        var to=resolved.control();var destinationBefore=probe.inspectControl(window,to.runtimeId(),permit);
        var refreshedSource=probe.inspectControl(window,from.runtimeId(),permit);
        if(destinationBefore.isEmpty()||refreshedSource.isEmpty())return result("STALE_TARGET",binding,snapshot,source,effect,false,"DRAG_ENDPOINT_MISSING");
        var pre=refreshedSource.get();var target=destinationBefore.get();
        if(pre.passwordSurface()||target.passwordSurface())return result("PRIVATE",binding,snapshot,source,effect,false,"PASSWORD_FIELD_VISIBLE");
        Point start=center(pre),end=center(target);var geometry=probe.windowGeometry(window);
        if(!pre.enabled()||!target.enabled()||start==null||end==null||geometry.isEmpty()||!pre.physicalBox().equals(sourceBefore.physicalBox()))return result("STALE_TARGET",binding,snapshot,source,effect,false,"DRAG_GEOMETRY_CHANGED");
        var obscuredStart = WindowInputController.findObscuringWindow(probe, window, start.x, start.y);
        if (obscuredStart.isPresent()) {
            return WindowInputController.withObscuredHit(
                    result("TARGET_MISMATCH",binding,snapshot,source,effect,false,"TARGET_OBSCURED"),
                    obscuredStart.get());
        }
        var obscuredEnd = WindowInputController.findObscuringWindow(probe, window, end.x, end.y);
        if (obscuredEnd.isPresent()) {
            return WindowInputController.withObscuredHit(
                    result("TARGET_MISMATCH",binding,snapshot,source,effect,false,"TARGET_OBSCURED"),
                    obscuredEnd.get());
        }
        if(initialCursor==null || probe.cursorPos()==null || baseline.intervened(arbiter,probe))return result("USER_INTERVENED",binding,snapshot,source,effect,false,"USER_INPUT_DETECTED");
        if(!live(binding,snapshot,source,destination,window,geometry.get(),ownerEpoch,permit))return result("CANCELLED",binding,snapshot,source,effect,false,"DRAG_PRECONDITION_CHANGED");
        var gesture=new InputEmission();
        boolean emitted=false, released=false, interrupted=false;
        arbiter.beginSession(ExecutionMode.DRIVE,initialCursor);arbiter.beginInjection();
        try{
            emitted=true;sender.movePointer(start.x,start.y);
            if(!live(binding,snapshot,source,destination,window,geometry.get(),ownerEpoch,permit))throw new IllegalStateException("DRAG_INTERRUPTED");
            // Motion alone is not a takeover. Never press at a displaced location.
            if (!start.equals(probe.cursorPos()) || !clear(window,start))
                throw new IllegalStateException("DRAG_START_DISPLACED");
            gesture.press(sender);
            for(int i=1;i<=16;i++){
                if(!live(binding,snapshot,source,destination,window,geometry.get(),ownerEpoch,permit))throw new IllegalStateException("DRAG_INTERRUPTED");
                Point point=new Point((int)Math.round(start.x+(end.x-start.x)*i/16.0),(int)Math.round(start.y+(end.y-start.y)*i/16.0));
                if(!clear(window,point))throw new IllegalStateException("DRAG_OCCLUDED");
                sender.movePointer(point.x,point.y);sleeper.sleepMillis(25);
            }
            if(!live(binding,snapshot,source,destination,window,geometry.get(),ownerEpoch,permit))throw new IllegalStateException("DRAG_INTERRUPTED");
            if (!end.equals(probe.cursorPos()) || !clear(window,end))
                throw new IllegalStateException("DRAG_END_DISPLACED");
            if(!gesture.release(sender)) throw new IllegalStateException("DRAG_RELEASE_UNCONFIRMED");
            released=true;
        } catch(RuntimeException | InterruptedException failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            interrupted=true;
        } finally {
            try { if(!released) gesture.release(sender); }
            catch (RuntimeException releaseUnknown) { interrupted=true; }
            finally { arbiter.endInjection(System.currentTimeMillis()); arbiter.endSession(); }
        }
        if (interrupted) return gesture.interrupted(
                result("UNKNOWN",binding,snapshot,source,effect,emitted,"DRAG_INTERRUPTED"),"");
        if(!live(binding,snapshot,source,destination,window,geometry.get(),ownerEpoch,permit))return gesture.interrupted(result("UNKNOWN",binding,snapshot,source,effect,true,"DRAG_TARGET_CHANGED_AFTER_DISPATCH"),"");
        var sourceAfter=probe.inspectControl(window,from.runtimeId(),permit);var targetAfter=probe.inspectControl(window,to.runtimeId(),permit);
        if(arbiter.physicalInputEpoch()!=ownerEpoch||arbiter.isStopped()||!permit.getAsBoolean()||!probe.desktopUnlocked()||probe.foregroundHwnd()!=window.hwnd())return gesture.interrupted(result("UNKNOWN",binding,snapshot,source,effect,true,"OWNER_INPUT_DURING_VERIFICATION"),"");
        if(sourceAfter.isEmpty()||targetAfter.isEmpty()||sourceAfter.get().passwordSurface()||targetAfter.get().passwordSurface())return gesture.interrupted(result("UNKNOWN",binding,snapshot,source,effect,true,"EVIDENCE_LOST_AFTER_DISPATCH"),"");
        if(changed(pre,sourceAfter.get())||changed(target,targetAfter.get()))return WindowInputController.result("VERIFIED",binding,snapshot,source,"drag",effect,"true","UIA_STATE_CHANGED",null);
        return WindowInputController.result("SENT_UNVERIFIED",binding,snapshot,source,"drag",effect,"unknown","UNVERIFIED","NO_UIA_STATE_CHANGE");
    }
    private boolean live(String binding,String snapshot,String source,String destination,WindowCandidate window,Bounds geometry,long ownerEpoch,BooleanSupplier permit){
        return permit.getAsBoolean()&&!arbiter.isStopped()&&arbiter.physicalInputEpoch()==ownerEpoch&&probe.desktopUnlocked()&&probe.foregroundHwnd()==window.hwnd()&&probe.windowGeometry(window).filter(geometry::equals).isPresent()&&same(resolver.resolve(binding,snapshot,source),window)&&same(resolver.resolve(binding,snapshot,destination),window);
    }
    private static boolean same(ResolveResult r,WindowCandidate w){return r!=null&&r.status()==ResolveStatus.OK&&r.control()!=null&&r.control().window().hwnd()==w.hwnd()&&r.control().window().pid()==w.pid()&&r.control().window().processStartEpochMs()==w.processStartEpochMs()&&r.control().window().exePath().equals(w.exePath());}
    private boolean clear(WindowCandidate w,Point p){return WindowInputController.hitClearOrLog(probe,w,p.x,p.y);}
    private static Point center(ControlProbe c){var b=c.physicalBox();var client=c.clientBox();if(b==null||client==null||b.width()<=0||b.height()<=0||!VisionMapping.contains(client,b))return null;return new Point(b.left()+b.width()/2,b.top()+b.height()/2);}
    private static boolean changed(ControlProbe a,ControlProbe b){return !a.physicalBox().equals(b.physicalBox())||!java.util.Objects.equals(a.stateFingerprint(),b.stateFingerprint());}
    private static ObjectNode result(String status,String b,String s,String ref,String effect,boolean emitted,String reason){return WindowInputController.result(status,b,s,ref,"drag",effect,emitted?"unknown":"false","NONE",reason);}
}
