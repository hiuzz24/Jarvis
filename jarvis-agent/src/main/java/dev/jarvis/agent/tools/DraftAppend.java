package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;

/**
 * Local witness for an append. Never upload the prior value, the caret position
 * within that prior value, or a fingerprint of the Owner's text. Keep only a
 * digest of the baseline and the requested delta until the next action.
 */
final class DraftAppend {
    private final long hwnd, start, inputEpoch;
    private final int pid, length;
    private final String runtime, snapshot, baseline, requested;
    private final int wanted;
    private final String targetDigest;

    private DraftAppend(WindowCandidate window, String runtime, String snapshot, long epoch,
                        String before, String requested) {
        this.hwnd=window.hwnd();
        this.pid=window.pid();
        this.start=window.processStartEpochMs();
        this.runtime=runtime;
        this.snapshot=snapshot;
        this.inputEpoch=epoch;
        this.length=before.length();
        this.baseline=digest(before);
        this.requested=requested;
        this.wanted=requested.length();
        this.targetDigest=digest(requested);
    }

    // Only for the exact request selected by the Server on explicit continuation. Rebind
    // the input epoch, not the baseline, target or focus. Neither this nor a receipt
    // attests the current value. Both the readback and the dispatch must read it again.
    private DraftAppend(DraftAppend prior,long epoch) {
        hwnd=prior.hwnd;
        start=prior.start;
        pid=prior.pid;
        runtime=prior.runtime;
        snapshot=prior.snapshot;
        length=prior.length;
        baseline=prior.baseline;
        // A cross-turn witness retains neither editor text nor the requested delta.
        requested=null;
        wanted=prior.wanted;
        targetDigest=prior.targetDigest;
        inputEpoch=epoch;
    }

    DraftAppend sealed() { return new DraftAppend(this,inputEpoch); }
    DraftAppend resume(long epoch) { return new DraftAppend(this,epoch); }

    private static String digest(String text) {
        return dev.jarvis.shared.protocol.LargePayloadProtocol.sha256Hex(
                text.getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
    }

    private static String readableEnd(WindowInputController.ControlProbe probe) {
        if (probe==null || !probe.enabled() || probe.passwordSurface() || !probe.focused()
                || probe.textValue()==null || probe.textValue().length()>65534 || probe.allSelected()) return null;
        var value=probe.textValue();
        if (value.isEmpty()) return value;
        var position=probe.selection();
        String end=value.length()+":"+value.length();
        return end.equals(position) || ("text:"+end).equals(position) ? value : null;
    }

    static DraftAppend begin(WindowCandidate window,String runtime,Map<String,String> args,long epoch,
                             WindowInputController.ControlProbe probe) {
        if (window==null || window.hwnd()==0 || window.pid()<1 || window.processStartEpochMs()<1
                || window.iconic() || window.elevated() || !window.visible()
                || runtime==null || runtime.isBlank() || !"type".equals(args.get("action"))
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || !args.getOrDefault("snapshot_id","").matches("uia_[0-9a-f]{16}")) return null;
        String value=readableEnd(probe), text=args.get("text");
        if (value==null || text==null || text.isEmpty() || text.length()+value.length()>65534) return null;
        return new DraftAppend(window,runtime,args.get("snapshot_id"),epoch,value,text);
    }

    int appended(WindowCandidate current,String id,long epoch,WindowInputController.ControlProbe probe) {
        if (current==null || !current.visible() || current.elevated() || current.iconic()
                || hwnd!=current.hwnd() || pid!=current.pid() || start!=current.processStartEpochMs()
                || inputEpoch!=epoch || !runtime.equals(id)) return -1;
        String value=readableEnd(probe);
        if (value==null || value.length()<length || value.length()>length+wanted
                || !baseline.equals(digest(value.substring(0,length)))) return -1;
        String tail=value.substring(length);
        // Across a turn boundary this number is only a candidate length. Before
        // dispatch accepts() must match the whole observed tail + proposed suffix.
        if (requested!=null && !requested.startsWith(tail)
                || !tail.isEmpty() && Character.isHighSurrogate(tail.charAt(tail.length()-1))) return -1;
        return tail.length();
    }

    // This second, immediately pre-dispatch read closes the readback-to-permit gap.
    boolean accepts(WindowCandidate window,String id,Map<String,String> next,long epoch,
                    WindowInputController.ControlProbe probe) {
        int n=appended(window,id,epoch,probe);
        String suffix=next.get("text");
        return n>=0 && n<wanted && suffix!=null && suffix.length()==wanted-n
                && snapshot.equals(next.get("retry_of")) && !snapshot.equals(next.get("snapshot_id"))
                && targetDigest.equals(digest(probe.textValue().substring(length)+suffix))
                && "type".equals(next.get("action")) && "ROUTINE".equals(next.get("input_policy"))
                && "DRIVE".equals(next.get("execution_mode"));
    }

    JsonNode observe(JsonNode view,WindowCandidate window,DesktopControlBackend backend,long epoch,
                     BooleanSupplier active) {
        if (!active.getAsBoolean() || !snapshot.equals(view.at("/reactionTo/snapshotId").textValue())
                || !"FOREGROUND".equals(view.at("/reactionTo/relation").asText())) return view;
        String reference=null;
        for (var ref : view.path("refs")) {
            if (!ref.path("f").asBoolean()) continue;
            String id=backend.observedRuntimeId(view.path("bindingId").asText(),view.path("snapshotId").asText(),ref.path("r").asText());
            if (!runtime.equals(id)) continue;
            if (reference!=null) return view;
            reference=ref.path("r").asText();
        }
        if (reference==null) return view;
        var probe=read(window,runtime,active);
        int n=appended(window,runtime,epoch,probe);
        if (n<0 || !active.getAsBoolean()) return view;
        ObjectNode output=view.deepCopy();
        ((ObjectNode)output.get("reactionTo")).put("appendRef",reference).put("appended",n);
        return ToolCatalog.validOutput("uia_snapshot",output)?output:view;
    }

    static WindowInputController.ControlProbe read(WindowCandidate target,String id,BooleanSupplier active) {
        if (id==null || id.isBlank() || target==null || !active.getAsBoolean()) return null;
        try {
            return WindowInputController.readControl(target,id,active).orElse(null);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            // Initial typing keeps its usual focus/permit checks. A retry must have a readable value.
        }
        return null;
    }

    @Override public String toString() { return "[local draft witness]"; }
}
