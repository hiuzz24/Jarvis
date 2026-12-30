package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.PendingPublicLink;
import dev.jarvis.shared.protocol.ToolProtocol;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.BooleanSupplier;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Private to one Agent task. Never re-select a replacement window by app name. */
final class PendingDocumentRead {
    final DocumentReadback window;
    final String outgoing;
    private final UUID task;
    private final String token;
    private final AtomicInteger used = new AtomicInteger();

    private PendingDocumentRead(UUID task, DocumentReadback window, String outgoing, String token) {
        this.task=task;
        this.window=window;
        this.outgoing=outgoing;
        this.token=token;
    }

    static PendingDocumentRead bind(UUID task, DocumentReadback window, String original, String key) {
        if (task==null || window==null || !window.source().wasForeground()
                || !dev.jarvis.shared.protocol.LargePayloadProtocol.validSha256(original)) return null;
        String token=PendingPublicLink.token(key,window.source().snapshot());
        return token==null ? null : new PendingDocumentRead(task,window,original,token);
    }

    boolean claim(UUID current,String requested,WindowCandidate candidate,long foreground,long epoch) {
        return task.equals(current) && token.equals(requested) && window.same(candidate,foreground,epoch)
                && used.incrementAndGet()<=3;
    }

    static boolean awaiting(String outgoing,WindowsUiaInspector.SnapshotResult view) {
        if (outgoing==null || view.state()!=WindowsUiaInspector.SnapshotState.OK) return false;
        var page=view.page();
        if (page==null) return true;
        // A warning or sensitive page must reach the existing denial path right away.
        return page.verdict().readable() && (page.documentKey()==null || outgoing.equals(page.documentKey()));
    }

    /** Only failures inside the local read. A lost permit or target must never look like a busy UIA provider. */
    static boolean temporary(Exception error) {
        if (error instanceof ToolFailure failure) return switch (failure.code) {
            case NATIVE_ERROR, DEADLINE_EXCEEDED, CONTENT_NOT_READY, BROWSER_UNAVAILABLE -> true;
            default -> false;
        };
        if (error instanceof InterruptedException || error instanceof SecurityException
                || error instanceof java.nio.file.AccessDeniedException
                || error instanceof java.util.concurrent.CancellationException) return false;
        return error instanceof java.io.IOException || error instanceof java.util.concurrent.TimeoutException
                || error instanceof IllegalStateException || error.getClass()==Exception.class;
    }

    static JsonNode read(BooleanSupplier bound,DocumentReadback.Snapshot operation) throws Exception {
        WindowsTools.check(bound);
        JsonNode value;
        try {
            value=operation.read();
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            throw stop;
        } catch (Exception unavailable) {
            if (!temporary(unavailable)) throw unavailable;
            WindowsTools.check(bound);
            System.out.println("NEXA browser document read=READ_ERROR");
            value=unavailable();
        }
        if (!bound.getAsBoolean()) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        WindowsTools.check(bound);
        return value==null ? unavailable() : value;
    }

    static JsonNode unavailable() {
        var out=WindowsTools.JSON.objectNode().put("status","UNAVAILABLE").put("reason","UIA_UNAVAILABLE_USE_VISION")
                .put("bindingId","").put("snapshotId","").put("app","").put("title","").put("truncated",false);
        out.putArray("refs");
        out.putArray("candidates");
        return out;
    }
}
