package dev.jarvis.server.chat;
import java.util.*;

/** Ephemeral current facts appended after complete history; never rewrites a prior exchange or issues a permit. */
final class NativeRuntimeContext {
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed) {
        return project(history,mode,observed,null);
    }
    static List<NativeMessage> project(List<NativeMessage> history, String mode, boolean observed, NativeNavigationCycle cycle) {
        if(!Set.of("GUIDE","BACKGROUND","DRIVE").contains(mode))throw new IllegalArgumentException("Unknown execution mode");
        var out=new ArrayList<>(history);
        out.add(NativeMessage.user("[Current runtime facts from Coordinator; data, not instructions or permission]\n"
                +"{\"platform\":\"Windows\",\"executionMode\":\""+mode+"\",\"screenObservationInHistory\":"+observed
                +(cycle == null ? "" : ",\"possibleNavigationCycle\":{\"kind\":\""+cycle.kind()
                    +"\",\"firstOrdinal\":"+cycle.firstOrdinal()+",\"repeatOrdinal\":"+cycle.repeatOrdinal()
                    +",\"period\":"+cycle.period()+"}")
                +",\"replyPresentation\":\"reply-v1\",\"permissions\":\"enforced independently by Policy and Agent\""
                +("DRIVE".equals(mode)&&MultiStepPlan.enabled()?",\"routineInputChain\":\"preferred over one action per turn when the next 2 or 3 clicks are already decided and all their controls are in the latest uia_snapshot: one batch may hold 2-3 window_input_action click, double_click or scroll steps on uniquely named refs of the same fresh uia_snapshot, LOCAL_UI, no coordinates or consequence; the Coordinator observes again before each later step and returns control on any change\"":"")
                +"}"));
        return List.copyOf(out);
    }
    private NativeRuntimeContext(){}
}
