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
    private volatile boolean observedInTask;

    ExistingWindowScope(UUID taskId) { this(taskId, null, false); }

    private ExistingWindowScope(UUID taskId, Pin pin, boolean lostPin) {
        this.taskId = taskId;
        this.pin = pin;
        this.lostPin = lostPin;
    }

    /** Only a server echo of the exact preceding opaque pin can retain a target across steering.
     * A missing local identity after restart, a different task or a stale pin cannot be reacquired by name. */
    static ExistingWindowScope start(ToolProtocol.ExecutionTask task, ExistingWindowScope previous) {
        if (task == null || task.windowAnchor() == null) return null;
        if (ToolProtocol.ACQUIRE_WINDOW.equals(task.windowAnchor())) return new ExistingWindowScope(task.id());
        Pin prior = previous == null || previous.lostPin ? null : previous.pin;
        if (prior == null || !task.windowAnchor().equals(prior.anchor())) return new ExistingWindowScope(task.id(), null, true);
        return new ExistingWindowScope(task.id(), prior, false);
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
        return current == null || current.hwnd() == window.hwnd() && current.pid() == window.pid()
                && current.started() == window.processStartEpochMs();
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
