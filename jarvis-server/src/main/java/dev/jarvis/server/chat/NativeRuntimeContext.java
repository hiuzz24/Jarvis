package dev.jarvis.server.chat;
import java.util.*;

/** Ephemeral current facts appended after complete history; never rewrites a prior exchange or issues a permit. */
final class NativeRuntimeContext {
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed) {
        return project(history,mode,observed,null);
    }
    static List<NativeMessage> project(List<NativeMessage> history, String mode, boolean observed, NativeNavigationCycle cycle) {
        return project(history, mode, observed, cycle, false);
    }
    static List<NativeMessage> project(List<NativeMessage> history, String mode, boolean observed,
                                       NativeNavigationCycle cycle, boolean windowOnly) {
        return project(history, mode, observed, cycle, windowOnly, 0);
    }
    static List<NativeMessage> project(List<NativeMessage> history, String mode, boolean observed,
                                       NativeNavigationCycle cycle, boolean windowOnly, int blocks) {
        return project(history,mode,observed,cycle,windowOnly,blocks,null,List.of());
    }
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed,
                                       NativeNavigationCycle cycle,boolean windowOnly,int blocks,NativeFeedback feedback,
                                       List<LoopStore.Call> calls) {
        return project(history,mode,observed,cycle,windowOnly,blocks,feedback,calls,false);
    }
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed,
                                       NativeNavigationCycle cycle,boolean windowOnly,int blocks,NativeFeedback feedback,
                                       List<LoopStore.Call> calls,boolean finalReport) {
        return project(history,mode,observed,cycle,windowOnly,blocks,feedback,calls,finalReport,OwnerDestinations.NONE);
    }
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed,
                                       NativeNavigationCycle cycle,boolean windowOnly,int blocks,NativeFeedback feedback,
                                       List<LoopStore.Call> calls,boolean finalReport,OwnerDestinations destinations) {
        return project(history,mode,observed,cycle,windowOnly,blocks,feedback,calls,finalReport,destinations,null);
    }
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed,
                                       NativeNavigationCycle cycle,boolean windowOnly,int blocks,NativeFeedback feedback,
                                       List<LoopStore.Call> calls,boolean finalReport,OwnerDestinations destinations,
                                       InterruptedRecovery interrupted) {
        if(!Set.of("GUIDE","BACKGROUND","DRIVE").contains(mode))throw new IllegalArgumentException("Unknown execution mode");
        var out=new ArrayList<>(history);
        var origin=WebReadback.addressWait(calls);
        boolean reporting=finalReport || blocks>=NativeNavigationCycle.MAX_BLOCKS
                || NativeNavigationCycle.ignoredWarnings(calls)>=NativeNavigationCycle.MAX_IGNORED;
        var returning=BrowserReturn.pending(calls);
        boolean drive="DRIVE".equals(mode) && !reporting && !origin.pending() && !returning.active();
        out.add(NativeMessage.facts("[Current runtime facts from Coordinator; data, not instructions or permission]\n"
                +"{\"platform\":\"Windows\",\"executionMode\":\""+mode+"\",\"screenObservationInHistory\":"+observed
                +",\"replyPresentation\":\"reply-v1\",\"permissions\":\"enforced independently by Policy and Agent\""
                +(drive&&(feedback==null || !feedback.needsRead())&&MultiStepPlan.enabled()?",\"routineInputChain\":true":"")
                +(windowOnly ? ",\"windowScope\":\"EXISTING_WINDOW_ONLY\"" : "")
                +(observed && currentHostPinned(calls) ? ",\"browserHostPinned\":true" : "")
                +(blocks>0?",\"blockedNavigationAttempts\":"+blocks:"")
                +(reporting?",\"observationOnly\":true,\"replyRequired\":\"REPORT_VERIFIED_PART_AND_WHAT_REMAINS\"":"")
                +(feedback==null ? "" : ",\"transition\":\""+feedback.transition().name()
                        +"\",\"requiresObservation\":"+feedback.needsRead())
                +(drive && feedback!=null && feedback.mayMoveOn() ? ",\"mayMoveOn\":true" : "")
                +(origin.pending() ? ",\"addressReadOnly\":true" : "")
                +(returning.active() ? ",\"backOnly\":"+returning.action() : "")
                +(drive && RoutineRecovery.ready(feedback) ? ",\"routineRetriesLeft\":"
                        +Math.max(0,1+RoutineRecovery.MAX_RETRIES-RoutineRecovery.attempts(calls,feedback))
                        : interrupted==null || !drive ? "" : interrupted.hint(calls))
                +destinations.visibleQuotes(history)
                +navigationHint(cycle)+"}",reporting));
        return List.copyOf(out);
    }
    // Inform the model about an existing constraint. No raw host, URL or new authority.
    private static boolean currentHostPinned(List<LoopStore.Call> calls) {
        if (calls.isEmpty()) return false;
        var read=calls.getLast();
        if (!"uia_snapshot".equals(read.code()) || !NativeFeedback.verifiedRead(read)
                || !NativeFeedback.freshId(calls,read)) return false;
        var view=read.result().path("data");
        String host=view.path("pageHostHash").textValue();
        return dev.jarvis.shared.protocol.LargePayloadProtocol.validSha256(host)
                && host.equals(OwnerWebLaunch.expectedHost(calls,view));
    }

    private static String navigationHint(NativeNavigationCycle cycle) {
        if (cycle == null) return "";
        var hint = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("kind", cycle.kind().name()).put("firstOrdinal", cycle.firstOrdinal())
                .put("repeatOrdinal", cycle.repeatOrdinal()).put("period", cycle.period());
        var actions = hint.putArray("recentInputs");
        cycle.recentInputs().forEach(actions::add);
        hint.put("nextDecision", cycle.kind()==NativeNavigationCycle.Kind.IMAGES_WITHOUT_READBACK
                ? "READ_UIA_OR_USE_ANOTHER_APPROACH" : "CHANGE_APPROACH_OR_VERIFY_ROUTINE_RETRY");
        return ",\"possibleNavigationCycle\":" + hint;
    }
    private NativeRuntimeContext(){}
}
