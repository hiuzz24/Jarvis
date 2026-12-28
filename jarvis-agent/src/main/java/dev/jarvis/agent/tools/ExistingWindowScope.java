package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.DesktopInteractionPolicy;
import dev.jarvis.shared.protocol.ToolProtocol;

import java.util.UUID;

/** One ToolRunner task. The first live UIA observation pins the window, never just its process or title. */
final class ExistingWindowScope {
    private final UUID taskId;
    private record Pin(String anchor, long hwnd, int pid, long started) {}
    private volatile Pin pin;
    private final boolean lostPin;
    private final WindowsUiaInspector.WindowSource windows;
    private volatile boolean observedInTask;

    ExistingWindowScope(UUID taskId) { this(taskId, null, false, null); }

    private ExistingWindowScope(UUID taskId, Pin pin, boolean lostPin, WindowsUiaInspector.WindowSource windows) {
        this.windows=windows;
        this.taskId = taskId;
        this.pin = pin;
        this.lostPin = lostPin;
    }

    /** Only a server echo of the exact preceding opaque pin can retain a target across steering.
     * A missing local identity after restart, a different task or a stale pin cannot be reacquired by name. */
    static ExistingWindowScope start(ToolProtocol.ExecutionTask task, ExistingWindowScope previous) {
        return start(task,previous,previous==null ? null : previous.windows);
    }

    static ExistingWindowScope start(ToolProtocol.ExecutionTask task, ExistingWindowScope previous,
                                     WindowsUiaInspector.WindowSource windows) {
        if (task == null || task.windowAnchor() == null) return null;
        if (ToolProtocol.ACQUIRE_WINDOW.equals(task.windowAnchor())) return new ExistingWindowScope(task.id(),null,false,windows);
        Pin prior = previous == null || previous.lostPin ? null : previous.pin;
        if (prior == null || !task.windowAnchor().equals(prior.anchor())) return new ExistingWindowScope(task.id(), null, true, windows);
        return new ExistingWindowScope(task.id(), prior, false, windows);
    }

    boolean accepts(ToolProtocol.Execute request) {
        var task = request.task();
        Pin current = pin;
        String expected = current == null ? ToolProtocol.ACQUIRE_WINDOW : current.anchor();
        return !lostPin && task != null && taskId.equals(task.id()) && expected.equals(task.windowAnchor())
                && (observedInTask || "uia_snapshot".equals(request.toolCode()))
                && DesktopInteractionPolicy.inWindowScope(expected, request.toolCode(), request.arguments().get("app"));
    }

    boolean matches(WindowCandidate window) {
        if (lostPin || window == null || window.hwnd() == 0 || window.pid() <= 0 || window.processStartEpochMs() <= 0) return false;
        Pin current = pin;
        if (current==null) return true;
        if (window.pid()!=current.pid() || window.processStartEpochMs()!=current.started()) return false;
        if (window.hwnd()==current.hwnd()) return true;
        if (windows==null || !window.visible() || window.elevated() || window.iconic()) return false;
        // Re-read both ends and the owner chain. No sibling, equal title, PID alone,
        // destroyed root or unproven out-of-process dialog can extend the pin.
        try {
            var first=ancestry(current,window.hwnd());
            return first!=null && first.equals(ancestry(current,window.hwnd()));
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private java.util.List<Long> ancestry(Pin root,long child) {
        var path=new java.util.ArrayList<Long>();
        while (child!=0 && path.size()<32 && !path.contains(child)) {
            var live=windows.findWindow(child).orElse(null);
            if (live==null || live.hwnd()!=child || live.pid()!=root.pid() || live.processStartEpochMs()!=root.started()
                    || live.elevated() || !live.visible() || live.iconic()
                    || windows.desktopShellIdentity(live)!=WindowsUiaInspector.ShellRole.NONE) return null;
            path.add(child);
            if (child==root.hwnd()) return path;
            child=windows.ownerOrParent(child);
        }
        return null;
    }

    void observe(JsonNode result, DesktopControlBackend backend) {
        if (!"OK".equals(result.path("status").asText())) return;
        String binding = result.path("bindingId").asText(), snapshot = result.path("snapshotId").asText();
        var live = backend.observedWindow(binding, snapshot);
        if (!binding.matches("win_[0-9a-f]{16}") || !snapshot.matches("uia_[0-9a-f]{16}")
                || !matches(live) || !live.visible() || live.iconic() || live.elevated())
            throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        observedInTask = true;
        // Serialized by ToolRunner. The server echoes only this first anchor, never a HWND or a model choice.
        if (pin == null) {
            pin = new Pin(binding, live.hwnd(), live.pid(), live.processStartEpochMs());
            System.out.println("NEXA existing window pinned hwnd=" + live.hwnd() + " pid=" + live.pid());
        }
    }
}
