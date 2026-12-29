package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;

import java.util.Map;
import java.util.function.BooleanSupplier;

/** One consumed vertical scroll. A provider may publish its range only after
 * layout. The exact RuntimeId and the immediate sample stay inside the Agent. */
final class ScrollReadback {
    interface Lookup { String observedRuntimeId(String binding,String snapshot,String ref); }
    final WindowReaction window;
    final long epoch;
    private final String runtime;
    private final boolean down;
    private double from=Double.NaN;

    private ScrollReadback(WindowReaction window,long epoch,String runtime,boolean down) {
        this.window=window;
        this.epoch=epoch;
        this.runtime=runtime;
        this.down=down;
    }

    static ScrollReadback begin(WindowReaction window,long epoch,Map<String,String> args,Lookup lookup) {
        if (window==null || !window.wasForeground() || !window.snapshot().equals(args.get("snapshot_id"))
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || !"scroll".equals(args.get("action")) || !"LOCAL_UI".equals(args.get("effect_class"))
                || !("up".equals(args.get("text")) || "down".equals(args.get("text")))
                || args.containsKey("x") || args.containsKey("y") || args.containsKey("link_policy")
                || args.get("binding_id")==null || args.get("ref")==null) return null;
        String rid;
        try {
            rid=lookup.observedRuntimeId(args.get("binding_id"),window.snapshot(),args.get("ref"));
        } catch (RuntimeException | LinkageError unavailable) {
            return null;  // Optional readback cannot stand in for the normal dispatch checks.
        }
        return rid==null || rid.isBlank() || rid.startsWith("@") ? null
                : new ScrollReadback(window,epoch,rid,"down".equals(args.get("text")));
    }

    // Only the native helper can report this pair. Read it on the dispatch
    // thread before publishing the witness, never from tool arguments.
    void measure(String ref,JsonNode sample) {
        from=Double.NaN;
        if (!runtime.equals(ref) || sample==null || sample.size()!=3 || !"VERIFIED".equals(sample.path("status").textValue())
                || !sample.path("verticalFrom").isNumber() || !sample.path("verticalTo").isNumber()) return;
        double start=sample.path("verticalFrom").asDouble(), end=sample.path("verticalTo").asDouble();
        if (start>=0 && start<=100 && end>=0 && end<=100 && (down ? end-start : start-end)>0.01) from=start;
    }

    boolean measured() { return Double.isFinite(from); }

    JsonNode observe(JsonNode view,WindowCandidate target,Lookup lookup,BooleanSupplier active) {
        var proof=view.path("reactionTo");
        if (!measured() || target==null || target.hwnd()!=window.handle() || target.pid()!=window.pid()
                || target.processStartEpochMs()!=window.start() || target.elevated() || target.iconic() || !target.visible()
                || !active.getAsBoolean() || !"FOREGROUND".equals(proof.path("relation").textValue())
                || !window.snapshot().equals(proof.path("snapshotId").textValue()) || proof.size()!=2) return view;
        var binding=view.path("bindingId").textValue();
        var snapshot=view.path("snapshotId").textValue();
        if (binding==null || snapshot==null || window.snapshot().equals(snapshot)) return view;
        for (var row:view.path("refs")) {
            if (!row.path("f").asBoolean()) continue;
            var ref=row.path("r").textValue();
            if (WindowTransition.focusedDocument(view,ref)==null) return view;
            var now=row.at("/scroll/verticalPercent");
            double distance=down ? now.asDouble()-from : from-now.asDouble();
            if (!now.isNumber() || !Double.isFinite(distance) || distance<=0.01
                    || !runtime.equals(lookup.observedRuntimeId(binding,snapshot,ref))) return view;
            ObjectNode out=view.deepCopy();
            ((ObjectNode)out.get("reactionTo")).put("scrollRef",ref).put("verticalFrom",from);
            if (!ToolCatalog.validOutput("uia_snapshot",out) || !active.getAsBoolean()) return view;
            return out;
        }
        return view;
    }
}
