package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.DesktopInteractionPolicy;
import dev.jarvis.shared.protocol.ToolProtocol;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

/** One ToolRunner task. The first live UIA observation pins the window, never just its process or title. */
final class ExistingWindowScope {
    private final UUID taskId;
    private record Pin(String anchor, long hwnd, int pid, long started) {}
    private volatile Pin pin;
    private final boolean lostPin;
    private final WindowsUiaInspector.WindowSource windows;
    private volatile boolean observedInTask;
    // Kept only in this task. Never add selectors or titles to the pin echoed during steering.
    private volatile String firstSelector;

    /** Always filter by the live process and task before resolving the original read selector.
     * If a navigation pushed the product name beyond the redacted title, the pinned root remains
     * a candidate. A competing eligible match must remain ambiguous. Never add a missing root. */
    record Filter(Predicate<WindowCandidate> policy, ExistingWindowScope scope) implements Predicate<WindowCandidate> {
        @Override public boolean test(WindowCandidate w) {
            return policy.test(w) && (scope == null || scope.matches(w));
        }

        List<WindowCandidate> includeRoot(String needle, List<WindowCandidate> eligible, List<WindowCandidate> matches) {
            if (scope == null || needle == null || !needle.equals(scope.firstSelector)) return matches;
            Pin root = scope.pin;
            if (root == null || scope.lostPin || !scope.observedInTask) return List.of();
            for (var w : eligible) {
                if (w.hwnd() != root.hwnd() || w.pid() != root.pid() || w.processStartEpochMs() != root.started()
                        || !w.visible() || w.iconic() || w.elevated() || !test(w)) continue;
                if (matches.contains(w)) return matches;
                if (matches.isEmpty()) return List.of(w);
                var ambiguous = new java.util.ArrayList<>(matches);
                ambiguous.add(w);
                return List.copyOf(ambiguous);
            }
            return List.of();
        }
    }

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
        observe(result, backend, null);
    }

    void observe(JsonNode result, DesktopControlBackend backend, String selector) {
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
            if (DesktopInteractionPolicy.inWindowScope(binding, "uia_snapshot", selector))
                firstSelector = selector.strip().toLowerCase(Locale.ROOT);
            System.out.println("NEXA existing window pinned hwnd=" + live.hwnd() + " pid=" + live.pid());
        }
    }
}
