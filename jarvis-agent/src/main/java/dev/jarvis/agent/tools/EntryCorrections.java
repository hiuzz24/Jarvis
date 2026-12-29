package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Per execution task. Only the originating snapshot may leave the Agent. A label, ref number or
 * position is never field identity. No entered text, expected value or Windows identifier is logged. */
final class EntryCorrections {
    record Field(long hwnd, int pid, long start, String runtime) {}
    private record State(String origin,long epoch,boolean spent,boolean pending) {}
    private final Map<Field,State> fields=new HashMap<>();

    static Field field(WindowReaction window,String runtime) {
        return window==null || runtime==null || runtime.isBlank() || window.handle()==0 || window.pid()<=0
                || window.start()<=0 ? null : new Field(window.handle(),window.pid(),window.start(),runtime);
    }

    /** Recheck the local identity even though the Server already checked the observation. */
    synchronized boolean admit(Field field, Map<String,String> args,long epoch) {
        var state=fields.get(field);
        if (state==null || !state.pending) return true;
        String action=args.getOrDefault("action","");
        String key=args.getOrDefault("text","");
        if (action.equals("type") || action.equals("hotkey") && PublicNavigation.enter(action,key)) return false;
        boolean select=action.equals("hotkey") && KeyboardChord.isSelectAll(key);
        if (!select && !action.equals("type_and_submit")) return true;
        if (state.spent || state.epoch!=epoch || state.origin.equals(args.get("snapshot_id"))
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || args.containsKey("chain_from")) return false;
        if (select) return true;
        if (!EntryVerification.routine(args)) return false;
        // Claim before dispatch, so neither timeout nor a lost receipt can grant another write.
        fields.put(field,new State(state.origin,epoch,true,true));
        return true;
    }

    synchronized void finish(Field field, Map<String,String> args, JsonNode result, long epoch) {
        if (field==null || result==null || !EntryVerification.routine(args)
                || !result.path("snapshotId").asText("-").equals(args.get("snapshot_id"))
                || !result.path("bindingId").asText("-").equals(args.get("binding_id"))
                || !result.path("ref").asText("-").equals(args.get("ref"))) return;
        var state=fields.get(field);
        if (WindowTransition.withheldEntry(result)) {
            fields.put(field,new State(args.get("snapshot_id"),epoch,state!=null && state.spent,true));
        } else if (state!=null && state.pending) {
            // A field that needed selection was not typed into. Do not spend its one actual correction.
            if (WindowTransition.unselectedEntry(result) || WindowTransition.occluded(result))
                fields.put(field,new State(state.origin,state.epoch,false,true));
            else if ("SENT".equals(result.path("submitStatus").textValue())
                    && "COMPLETE".equals(result.path("typedStatus").textValue())
                    && Set.of("VERIFIED","SENT_UNVERIFIED").contains(result.path("status").asText()))
                fields.put(field,new State(state.origin,state.epoch,true,false));
        }
    }

    synchronized void annotate(ObjectNode view, WindowCandidate win, EditorReadback.Lookup lookup,long epoch) {
        if (fields.isEmpty() || win==null || !win.visible() || win.iconic() || win.elevated()
                || !"OK".equals(view.path("status").textValue())) return;
        String binding=view.path("bindingId").asText(), snapshot=view.path("snapshotId").asText();
        for (var node:view.path("refs")) {
            if (!(node instanceof ObjectNode ref) || !Set.of("edit","combo","document").contains(ref.path("k").asText())) continue;
            String runtime=lookup.observedEditorId(binding,snapshot,ref.path("r").asText());
            if (runtime==null || runtime.isBlank()) continue;
            var state=fields.get(new Field(win.hwnd(),win.pid(),win.processStartEpochMs(),runtime));
            if (state!=null && state.pending && !state.origin.equals(snapshot))
                ref.put("repairOf",state.origin).put("repairSpent",state.spent || state.epoch!=epoch);
        }
    }
}
