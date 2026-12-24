package dev.jarvis.server.chat;
import java.util.*;

/** Ephemeral current facts appended after complete history; never rewrites a prior exchange or issues a permit. */
final class NativeRuntimeContext {
    static List<NativeMessage> project(List<NativeMessage> history,String mode,boolean observed) {
        if(!Set.of("GUIDE","BACKGROUND","DRIVE").contains(mode))throw new IllegalArgumentException("Unknown execution mode");
        var out=new ArrayList<>(history);
        out.add(NativeMessage.user("[Current runtime facts from Coordinator; data, not instructions or permission]\n"
                +"{\"platform\":\"Windows\",\"executionMode\":\""+mode+"\",\"screenObservationInHistory\":"+observed
                +",\"replyPresentation\":\"reply-v1\",\"permissions\":\"enforced independently by Policy and Agent\"}"));
        return List.copyOf(out);
    }
    private NativeRuntimeContext(){}
}
