package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Local evidence for one already permitted page editor operation. Neither the Windows
 * runtime ID nor the field's value or digest belongs in the receipt. */
final class EditorReadback {
    interface Lookup { String observedEditorId(String binding, String snapshot, String ref); }
    interface Read {
        ControlProbe read(WindowCandidate window, String runtime, BooleanSupplier active) throws Exception;
    }

    private final WindowReaction window;
    private final String runtime;
    private final long epoch;
    private final String expected;

    private final boolean selection;

    private EditorReadback(WindowReaction window, String runtime, long epoch, String expected,boolean selection) {
        this.window=window;
        this.runtime=runtime;
        this.epoch=epoch;
        this.expected=expected;
        this.selection=selection;
    }

    static EditorReadback begin(WindowReaction before, String runtime, long epoch,
                                Map<String,String> args, ControlProbe initial) {
        if (before==null || runtime==null || runtime.isBlank() || !before.snapshot().equals(args.get("snapshot_id"))
                || !"ROUTINE".equals(args.get("input_policy")) || !"DRIVE".equals(args.get("execution_mode"))
                || args.containsKey("retry_of") || args.containsKey("x") || args.containsKey("y")
                || args.containsKey("link_policy") || args.containsKey("link_kind")) return null;
        if ("click".equals(args.get("action"))) return new EditorReadback(before,runtime,epoch,null,false);
        // Keep just the pre-click field identity. The receipt must separately prove that
        // no key was sent, and a fresh live read must still find its unselected text.
        if ("type_and_submit".equals(args.get("action"))
                && Set.of("FOCUS","FOCUS_DOCUMENT").contains(args.getOrDefault("editor_guard",""))
                && !args.getOrDefault("text","").isBlank() && !args.containsKey("chain_from"))
            return new EditorReadback(before,runtime,epoch,null,true);
        String value=args.get("text");
        if (!"type".equals(args.get("action")) || value==null || value.isBlank() || initial==null
                || !initial.enabled() || initial.passwordSurface() || !"".equals(initial.textValue())) return null;
        return new EditorReadback(before,runtime,epoch,digest(value),false);
    }

    private static String digest(String value) {
        return LargePayloadProtocol.sha256Hex(value.getBytes(StandardCharsets.UTF_16LE));
    }

    long epoch() { return epoch; }

    private enum Check { CONTEXT_UNAVAILABLE, MULTIPLE_FOCUS, NO_PAGE_EDITOR, RUNTIME_CHANGED,
        EDITOR_UNREADABLE, FOCUS_UNCONFIRMED, VALUE_MISMATCH, INTERRUPTED, INVALID_OUTPUT }

    private static JsonNode unconfirmed(JsonNode view,Check check) {
        System.out.println("NEXA page editor readback=" + check);
        return view;
    }

    JsonNode observe(JsonNode view, WindowCandidate target, Lookup backend, BooleanSupplier active,
                     Read reader) {
        if (target==null || !active.getAsBoolean() || target.hwnd()!=window.handle() || target.pid()!=window.pid()
                || target.processStartEpochMs()!=window.start() || target.elevated() || target.iconic() || !target.visible()
                || !window.snapshot().equals(view.at("/reactionTo/snapshotId").textValue())
                || !"FOREGROUND".equals(view.at("/reactionTo/relation").asText())
                || !"MATCHED".equals(view.path("focus").asText()) || !"HTTPS".equals(view.path("webSafety").asText())
                || view.path("truncated").asBoolean(true) || view.path("offset").asInt()!=0)
            return unconfirmed(view,Check.CONTEXT_UNAVAILABLE);
        JsonNode focused=null;
        for (var item:view.path("refs")) if (item.path("f").asBoolean()) {
            if (focused!=null) return unconfirmed(view,Check.MULTIPLE_FOCUS);
            focused=item;
        }
        if (focused==null || !focused.path("inDocument").asBoolean()
                || !Set.of("edit","combo").contains(focused.path("k").asText())
                || !"NONE".equals(focused.path("consequence").asText("NONE"))) return unconfirmed(view,Check.NO_PAGE_EDITOR);
        String ref=focused.path("r").asText();
        String binding=view.path("bindingId").asText(), snapshot=view.path("snapshotId").asText();
        if (!runtime.equals(backend.observedEditorId(binding,snapshot,ref))) return unconfirmed(view,Check.RUNTIME_CHANGED);
        if (!active.getAsBoolean()) return unconfirmed(view,Check.INTERRUPTED);
        try {
            ControlProbe probe=reader.read(target,runtime,active);
            if (probe==null) return unconfirmed(view,Check.EDITOR_UNREADABLE);
            if (probe.editorRefusal(focused.path("k").asText(),true,true)!=null)
                return unconfirmed(view,Check.FOCUS_UNCONFIRMED);
            if (selection && (probe.textValue()==null || probe.textValue().isEmpty() || probe.allSelected()))
                return unconfirmed(view,Check.VALUE_MISMATCH);
            if (expected!=null && (probe.textValue()==null || !expected.equals(digest(probe.textValue()))))
                return unconfirmed(view,Check.VALUE_MISMATCH);
            if (!active.getAsBoolean()) return unconfirmed(view,Check.INTERRUPTED);
            if (!runtime.equals(backend.observedEditorId(binding,snapshot,ref))) return unconfirmed(view,Check.RUNTIME_CHANGED);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return unconfirmed(view,Check.INTERRUPTED);
        } catch (Exception unavailable) {
            return unconfirmed(view,Check.EDITOR_UNREADABLE);
        }
        ObjectNode out=view.deepCopy();
        ((ObjectNode)out.get("reactionTo")).put("editorRef",ref)
                .put("editorChange",selection ? "SELECTION_REQUIRED" : expected==null ? "FOCUS_ENTERED" : "EMPTY_TO_EXACT");
        if (!ToolCatalog.validOutput("uia_snapshot",out)) return unconfirmed(view,Check.INVALID_OUTPUT);
        return active.getAsBoolean() ? out : unconfirmed(view,Check.INTERRUPTED);
    }
}
