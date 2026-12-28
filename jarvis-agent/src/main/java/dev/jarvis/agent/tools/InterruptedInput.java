package dev.jarvis.agent.tools;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Single-use, memory-only witness. No replay payload is constructed. A continuation
 * can use the existing draft witness only with a new binding and an exact editor read.
 * Other tasks cannot acquire it. This class owns no permission or input sender.
 */
final class InterruptedInput {
    private static final long LIFETIME=Duration.ofMinutes(15).toNanos();
    private UUID request;
    private long recorded;
    private WindowReaction window;
    private DraftAppend draft;
    private String action;

    void beginning(UUID id,WindowReaction bound,DraftAppend append,String kind,long now) {
        clear();
        if (id==null || bound==null || !("type".equals(kind) || "drag".equals(kind))) return;
        request=id;
        window=bound;
        draft=append==null ? null : append.sealed();
        action=kind;
        recorded=now;
    }

    record Readback(WindowReaction window,DraftAppend draft,String action) {
        boolean sameWindow(WindowReaction now) {
            return now!=null && now.handle()==window.handle() && now.pid()==window.pid()
                    && now.start()==window.start() && now.wasForeground()
                    && !now.snapshot().equals(window.snapshot());
        }

        boolean allows(WindowReaction now,Map<String,String> input) {
            if ("drag".equals(action)) return !"drag".equals(input.get("action"))
                    || sameWindow(now) && "DRIVE".equals(input.get("execution_mode"))
                    && "ROUTINE".equals(input.get("input_policy"));
            if ("type_and_submit".equals(input.get("action"))) return false;
            return !"type".equals(input.get("action")) || draft!=null && sameWindow(now)
                    && window.snapshot().equals(input.get("retry_of"));
        }
    }

    Readback take(UUID interrupted,long epoch,long now) {
        try {
            if (request==null || !request.equals(interrupted) || now-recorded<0 || now-recorded>=LIFETIME) return null;
            return new Readback(window,draft==null?null:draft.resume(epoch),action);
        } finally { clear(); }
    }

    void clear() {
        request=null;
        draft=null;
        window=null;
        action=null;
    }
}
