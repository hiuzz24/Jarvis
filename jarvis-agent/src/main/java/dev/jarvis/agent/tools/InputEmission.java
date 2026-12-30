package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.InputInterruption;
import dev.jarvis.shared.protocol.InputInterruption.Edge;

import java.util.function.BooleanSupplier;

/** One dispatch. No text, key values, screen coordinates or editable values retained. */
final class InputEmission {
    private int confirmed;
    private boolean uncertain;
    private Edge down=Edge.NO, up=Edge.NO;
    private String buttonScope;

    void buttonScope(String scope) { buttonScope=scope; }

    JsonNode decorateClick(JsonNode result) {
        if (result instanceof ObjectNode out && "click".equals(out.path("action").textValue())
                && ("BROWSER".equals(buttonScope) || "DOCUMENT".equals(buttonScope))
                && ("VERIFIED".equals(out.path("status").textValue()) || "SENT_UNVERIFIED".equals(out.path("status").textValue())))
            out.put("buttonScope",buttonScope);
        return result;
    }

    void type(String text, WindowInputController.InputSender sender, BooleanSupplier allowed) {
        // Treat CRLF as one input. Never split a surrogate pair.
        String normalized=text.replace("\r\n","\n").replace('\r','\n');
        int start=0;
        for (int i=0;i<=normalized.length();i++) {
            if (i!=normalized.length() && normalized.charAt(i)!='\n') continue;
            WindowInputController.typeChunks(normalized.substring(start,i),allowed,part -> send(part,sender,allowed));
            if (i<normalized.length()) send("\n",sender,allowed);
            start=i+1;
        }
    }

    /** No characters in exceptions, even on a partially inserted SendInput batch. */
    static final class ShortWrite extends IllegalStateException {
        private final int sent;
        private final boolean split;
        ShortWrite(String text,int units) {
            super("TYPE_SENDINPUT_FAILED");
            split=units>0 && Character.isHighSurrogate(text.charAt(units-1));
            sent=text.codePointCount(0,split ? units-1 : units);
        }
    }

    void send(String part, WindowInputController.InputSender sender, BooleanSupplier allowed) {
        uncertain=true;
        try {
            sender.typeUnicodeInterruptibly(part,allowed);
        } catch (ShortWrite shortWrite) {
            confirmed+=shortWrite.sent;
            uncertain=shortWrite.split;
            throw shortWrite;
        }
        confirmed+=characters(part);
        uncertain=false;
    }

    void press(WindowInputController.InputSender sender) {
        down=up=Edge.UNKNOWN;
        sender.pressLeft();
        down=Edge.YES;
    }

    boolean release(WindowInputController.InputSender sender) {
        if (up==Edge.YES) return true;
        if (!sender.releasePointer()) return false;
        if (down==Edge.YES) up=Edge.YES;
        return true;
    }

    /** Only the completed SDK calls are certain. A cancelled native call may have emitted a prefix. */
    void sdkText(int completed, boolean inFlight) {
        confirmed=completed;
        uncertain=inFlight;
    }
    void sdkGesture(boolean pressed, boolean released) {
        down=pressed ? Edge.YES : Edge.UNKNOWN;
        up=pressed && released ? Edge.YES : Edge.UNKNOWN;
    }

    boolean mayHaveTyped() { return confirmed>0 || uncertain; }

    ObjectNode interrupted(JsonNode raw, String requested) {
        ObjectNode out = (ObjectNode) raw.deepCopy();
        out.put("status","UNKNOWN").put("effectOccurred","unknown").put("verification","NONE");
        out.remove(java.util.List.of("errorDetail","targetState","transition","linkTransition","entryDifference"));
        if ("drag".equals(out.path("action").asText())) {
            out.set("interruption",InputInterruption.drag(down,up));
        } else {
            out.set("interruption",InputInterruption.text(confirmed,!uncertain));
            if (confirmed==0 && uncertain) out.remove("typedStatus");
            else out.put("typedStatus",confirmed==0 ? "NOT_SENT"
                    : !uncertain && confirmed==characters(requested) ? "COMPLETE" : "PARTIAL");
            if ("type_and_submit".equals(out.path("action").asText()) && !out.has("submitStatus"))
                out.put("submitStatus","NOT_SENT");
        }
        return out;
    }

    static int characters(String text) {
        return InputInterruption.characters(text);
    }
}
