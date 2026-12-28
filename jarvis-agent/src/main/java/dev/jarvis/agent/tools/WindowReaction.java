package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowSource;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.Set;

/** One local before/after witness. No title, HWND, PID or process start is sent to the model. */
record WindowReaction(String snapshot, long handle, int pid, long start, boolean wasForeground) {
    static WindowReaction begin(String snapshot, WindowCandidate target, WindowSource windows) {
        if (target == null || target.hwnd()==0 || target.pid()<=0 || target.elevated() || !target.visible()
                || target.iconic() || target.processStartEpochMs()<=0 || snapshot==null) return null;
        return new WindowReaction(snapshot,target.hwnd(),target.pid(),target.processStartEpochMs(),
                windows.foregroundHwnd()==target.hwnd());
    }

    private boolean sameProcess(WindowCandidate window) {
        return pid==window.pid() && start==window.processStartEpochMs();
    }

    String state(WindowSource windows) {
        if (windows.destroyed(handle)) return "GONE";
        var live=windows.findWindow(handle).orElse(null);
        if (live==null || live.hwnd()!=handle || live.pid()<=0 || live.processStartEpochMs()<=0) return "UNAVAILABLE";
        if (!sameProcess(live)) return "GONE";
        if (live.elevated()) return "UNAVAILABLE";
        long front=windows.foregroundHwnd();
        if (front==0) return "UNAVAILABLE";
        if (front!=handle && windows.ownedModal(handle,front,pid)) return "OWNED_MODAL";
        if (front!=handle && wasForeground) return "LOST_FOREGROUND";
        return "TRACKED";
    }

    static JsonNode receipt(JsonNode raw, String state) {
        if (!(raw instanceof ObjectNode result) || !Set.of("VERIFIED","SENT_UNVERIFIED","FOCUS_CHANGED",
                "STALE_TARGET","TARGET_MISMATCH","UNKNOWN").contains(result.path("status").asText())) return raw;
        var out=result.deepCopy();
        if (state!=null && Set.of("VERIFIED","SENT_UNVERIFIED").contains(out.path("status").asText()))
            out.put("targetState",state);
        out.put("transition",WindowTransition.receipt(out).name());
        // A diagnostic cannot turn a valid bounded receipt into an invalid or oversized one.
        return ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,out) ? out : raw;
    }

    /** The proof is tied to the consumed observation. It never authorizes an action. */
    JsonNode readback(ObjectNode view, WindowCandidate target, WindowSource windows) {
        if (!"OK".equals(view.path("status").asText()) || target==null || target.elevated()
                || target.iconic() || !target.visible() || target.processStartEpochMs()<=0) return view;
        var front=windows.foregroundHwnd();
        String relation;
        if (target.hwnd()==handle && sameProcess(target))
            relation=front==0 ? "UNKNOWN" : front==handle ? "FOREGROUND" : "BACKGROUND";
        else if (front==target.hwnd() && sameProcess(target) && "OWNED_MODAL".equals(state(windows)))
            relation="OWNED_MODAL";
        else relation="DIFFERENT";
        var out=view.deepCopy();
        out.putObject("reactionTo").put("snapshotId",snapshot).put("relation",relation);
        return ToolCatalog.validOutput("uia_snapshot",out) ? out : view;
    }

    /** Agent-only continuity across independently permitted G4 actions. */
    record ChainWitness(WindowReaction previous,long inputEpoch) {
        boolean continues(String snapshot, WindowReaction fresh,long epoch) {
            return previous!=null && fresh!=null && fresh.wasForeground && inputEpoch==epoch
                    && previous.snapshot.equals(snapshot) && !fresh.snapshot.equals(snapshot)
                    && previous.handle==fresh.handle && previous.pid==fresh.pid && previous.start==fresh.start;
        }
    }
}
