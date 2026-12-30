package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One execution task only. A host, title, process name or a model-supplied selector is not a window.
 * The Agent never exports a Windows handle, a process identity, or a reusable input capability. */
final class WebWindowKeys {
    private record Window(long hwnd,int pid,long start,long epoch) {}
    private final Map<Window,String> identities=new HashMap<>();

    synchronized void annotate(ObjectNode view, WindowCandidate target, long epoch) {
        if (target==null || target.hwnd()==0 || target.pid()<=0 || target.processStartEpochMs()<=0
                || !target.visible() || target.iconic() || target.elevated() || target.toolWindow()
                || !"OK".equals(view.path("status").textValue())
                || !Set.of("HTTPS","HTTP").contains(view.path("webSafety").asText())
                || !view.path("pageHostHash").asText("-").equals(BrowserDestination.hostDigest(view.path("pageHost").asText())))
            return;
        var key=new Window(target.hwnd(),target.pid(),target.processStartEpochMs(),epoch);
        view.put("webWindowKey",identities.computeIfAbsent(key,ignored -> "ww_"+UUID.randomUUID().toString().replace("-","")));
    }

    synchronized String existing(WindowsUiaInspector.WindowCandidate target,long epoch) {
        if (target==null) return null;
        return identities.get(new Window(target.hwnd(),target.pid(),target.processStartEpochMs(),epoch));
    }
}
