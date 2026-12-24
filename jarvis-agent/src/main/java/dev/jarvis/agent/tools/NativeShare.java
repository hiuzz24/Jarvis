package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.tools.VisionObservation.Binding;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** A local, revocable lease for one native inspection. Never infer an HWND from a MediaStream label. */
final class NativeShare implements AutoCloseable {
    private final WindowInfo selected;
    private final WindowObservation original;
    private final BooleanSupplier permitted;
    private Binding binding;
    private boolean closed;

    static NativeShare open(WindowInfo selected, BooleanSupplier permitted) {
        if (selected == null || permitted == null || !permitted.getAsBoolean()) throw denied();
        var share = new NativeShare(selected, permitted);
        share.verify();
        return share;
    }

    private NativeShare(WindowInfo selected, BooleanSupplier permitted) {
        this.selected = selected;
        this.permitted = permitted;
        original = WindowObservation.read(selected);
    }

    synchronized void verify() {
        try {
            if (closed || !permitted.getAsBoolean()) throw denied();
            if (!original.equals(WindowObservation.read(selected))) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
            if (!permitted.getAsBoolean()) throw denied();
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    // For native surfaces only. This does not attest a browser tab or grant capture or input privileges.
    synchronized Binding bind(UUID owner, UUID device) {
        verify();
        if (owner == null || device == null || binding != null &&
                (!owner.equals(binding.owner()) || !device.equals(binding.device()))) {
            close();
            throw denied();
        }
        if (binding == null) binding = new Binding(owner, device, UUID.randomUUID(), original, "native");
        return binding;
    }

    @Override public synchronized void close() {
        closed = true;
        binding = null;
    }

    private static ToolFailure denied() { return new ToolFailure(Error.ACCESS_DENIED); }
}
