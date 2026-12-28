package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * A server-bound focus click inside a single text permit. Never accepts a
 * second ref, coordinates, extra permit, retry or independent keyboard action.
 * Both input backends use the same barrier before releasing the first byte.
 */
final class EditorFocus {
    private EditorFocus() {}
    interface Check { String gap() throws Exception; }
    interface Read { ControlProbe read() throws Exception; }
    interface Click { String once(ControlProbe evidence) throws Exception; }

    record Result(ControlProbe control, String refusal, boolean attempted) {
        ObjectNode receipt(Map<String,String> args) {
            String status=switch(refusal) {
                case "PASSWORD_FIELD_VISIBLE" -> "PRIVATE";
                case "DESKTOP_LOCKED_OR_UAC" -> "UAC_SECURE_DESKTOP";
                case "ENTRY_CANCELLED" -> "CANCELLED";
                case "OWNER_YIELD" -> "USER_INTERVENED";
                case "EDITOR_CLICK_UNCERTAIN" -> "UNKNOWN";
                case "EDITOR_WINDOW_CHANGED", "EDITABLE_FOCUS_NOT_VERIFIED", "ENTRY_READ_FAILED" -> "FOCUS_CHANGED";
                default -> "TARGET_MISMATCH";
            };
            // The requested text was not emitted. A failed click transport is
            // uncertain even if its typing and submission legs never started.
            return WindowInputController.result(status,args.get("binding_id"),args.get("snapshot_id"),
                    args.get("ref"),args.get("action"),args.get("effect_class"),
                    status.equals("UNKNOWN") ? "unknown" : "false","NONE",refusal)
                    .put("typedStatus","NOT_SENT").put("submitStatus","NOT_SENT");
        }
    }

    static Result prepare(Map<String,String> args, String kind, BooleanSupplier active,
                          Check binding, Read read, Click click) {
        String guard=args.getOrDefault("editor_guard","");
        String action=args.getOrDefault("action","");
        boolean canClick=guard.startsWith("FOCUS"), document=guard.endsWith("DOCUMENT");
        boolean typed=Set.of("type","type_and_submit").contains(action);
        if (!Set.of("FOCUS","FOCUS_DOCUMENT","DOCUMENT").contains(guard) || kind==null
                || !"DRIVE".equals(args.get("execution_mode")) || args.containsKey("retry_of")
                || args.containsKey("x") || args.containsKey("y") || (canClick && !typed)
                || (document && !dev.jarvis.shared.protocol.PublicNavigation.enter(action,args.getOrDefault("text",""))))
            return new Result(null,"EDITOR_OPERATION_REFUSED",false);
        boolean attempted=false;
        try {
            if (!active.getAsBoolean()) return new Result(null,"ENTRY_CANCELLED",false);
            String gap=binding.gap();
            if (gap!=null) return new Result(null,gap,false);
            ControlProbe before=read.read();
            if (before==null) return new Result(null,"ENTRY_READ_FAILED",false);
            gap=before.editorRefusal(kind,!canClick || before.focused(),document && before.focused());
            if (gap!=null) return new Result(null,gap,false);
            ControlProbe current=before;
            if (!before.focused()) {
                if (!active.getAsBoolean()) return new Result(null,"ENTRY_CANCELLED",false);
                gap=binding.gap();
                if (gap!=null) return new Result(null,gap,false);
                attempted=true;
                gap=click.once(before);
                if (gap!=null) return new Result(null,gap,true);
                if (!active.getAsBoolean()) return new Result(null,"ENTRY_CANCELLED",true);
                gap=binding.gap();
                if (gap!=null) return new Result(null,gap,true);
                current=read.read();
                if (current==null) return new Result(null,"ENTRY_READ_FAILED",true);
                gap=current.editorRefusal(kind,true,document);
                if (gap!=null) return new Result(null,gap,true);
                if ("type".equals(action) && before.textValue()!=null && !before.textValue().isEmpty()
                        && (!before.textValue().equals(current.textValue()) || current.allSelected()))
                    return new Result(null,"DRAFT_READBACK_CHANGED",true);
            }
            if ("type_and_submit".equals(action)) {
                gap=current.entryRefusal(args.get("text"));
                if (gap!=null) return new Result(null,gap,attempted);
            }
            gap=binding.gap();
            if (gap!=null) return new Result(null,gap,attempted);
            if (!active.getAsBoolean() || Thread.currentThread().isInterrupted())
                return new Result(null,"ENTRY_CANCELLED",attempted);
            return new Result(current,null,attempted);
        } catch (Exception | LinkageError unavailable) {
            if (unavailable instanceof ToolFailure failure
                    && failure.code==dev.jarvis.shared.protocol.ToolProtocol.Error.STOP_UNQUIESCED) throw failure;
            if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            return new Result(null,!active.getAsBoolean() || Thread.currentThread().isInterrupted()
                    ? "ENTRY_CANCELLED" : attempted ? "EDITOR_CLICK_UNCERTAIN" : "ENTRY_READ_FAILED",attempted);
        }
    }
}
