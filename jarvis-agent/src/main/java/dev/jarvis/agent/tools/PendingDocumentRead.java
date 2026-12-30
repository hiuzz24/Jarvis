package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.PendingPublicLink;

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
}
