package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolProtocol;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Default backend wrapping NEXA's native UIA, DXGI/Win32 capture, and Win32 SendInput controllers.
 * Preserves 100% of existing production behavior and serves as the rollback/comparison target.
 */
final class NexaNativeDesktopBackend implements DesktopControlBackend {
    static final String ID = "nexa_native";
    static final String TRANSPORT = "NEXA_NATIVE_WIN32_UIA";

    private final WindowsUiaInspector uia;
    private final WindowsVisionCapture vision;
    private final WindowInputController windowInput;
    private final NexaCursorController cursorController;

    NexaNativeDesktopBackend(
            WindowsUiaInspector uia,
            WindowsVisionCapture vision,
            WindowInputController windowInput,
            NexaCursorController cursorController) {
        this.uia = uia;
        this.vision = vision;
        this.windowInput = windowInput;
        this.cursorController = cursorController;
    }

    @Override
    public String backendId() {
        return ID;
    }

    @Override
    public String transportName() {
        return TRANSPORT;
    }

    @Override
    public JsonNode listOpenWindows(BooleanSupplier permitted, Predicate<BrowserWindowActivator.WindowInfo> allow) throws Exception {
        return WindowTools.INSTANCE.list(permitted, allow);
    }

    @Override
    public JsonNode readAfterLink(WindowsUiaInspector.WindowCandidate target,String outgoing,
                                  BooleanSupplier permitted) throws Exception {
        return uia.readAfterLink(target,outgoing,permitted);
    }

    @Override
    public JsonNode uiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted) throws Exception {
        return uia.snapshot(app, offset, limit, permitted);
    }

    @Override
    public JsonNode windowVisionRead(String app, String payloadRef, int observeMs, boolean allowForegroundRecovery, BooleanSupplier permitted) throws Exception {
        return vision.capture(app, payloadRef, permitted, observeMs, allowForegroundRecovery);
    }

    @Override
    public JsonNode windowInputAction(Map<String, String> arguments, BooleanSupplier permitted, BooleanSupplier sessionActive) throws Exception {
        try {
            if (arguments.containsKey("expected_host_hash")) {
                var refused = uia.beforeBrowserInput(arguments,
                        () -> permitted.getAsBoolean() && (sessionActive == null || sessionActive.getAsBoolean()));
                if (refused != null) return refused;
            }
            var out=cursorController.executeByMode(arguments, permitted, sessionActive);
            if (windowInput.hasHeldInputs()) {
                windowInput.releaseHeldInputs();
                if (windowInput.hasHeldInputs()) throw new WindowsTools.UnconfirmedRelease(out);
            }
            return out;
        } finally {
            uia.invalidateAll("AFTER_ACTION_FINALLY");
        }
    }

    @Override
    public StopOutcome cancelActive(UUID requestId, String reason) {
        windowInput.releaseHeldInputs();
        uia.invalidateAll(reason == null ? "CANCEL_REQUEST" : reason);
        vision.resetObservationState(ObservationEventBuffer.Health.READY);
        if (windowInput.hasHeldInputs()) return StopOutcome.failed(ID,TRANSPORT,false,false,
                java.util.List.of("INPUT_RELEASE_UNCONFIRMED"),null,"INPUT_RELEASE_UNCONFIRMED");
        long now = System.nanoTime();
        return StopOutcome.clean(ID, TRANSPORT, true, now, now);
    }

    @Override
    public StopOutcome emergencyStop(String reason) {
        windowInput.releaseHeldInputs();
        uia.invalidateAll(reason == null ? "EMERGENCY_STOP" : reason);
        vision.resetObservationState(ObservationEventBuffer.Health.READY);
        if (windowInput.hasHeldInputs()) return StopOutcome.failed(ID,TRANSPORT,false,false,
                java.util.List.of("INPUT_RELEASE_UNCONFIRMED"),null,"INPUT_RELEASE_UNCONFIRMED");
        long now = System.nanoTime();
        return StopOutcome.clean(ID, TRANSPORT, true, now, now);
    }

    @Override
    public String observedEditorId(String binding, String snapshot, String ref) {
        return uia.observedEditorId(binding,snapshot,ref);
    }

    @Override
    public String observedRuntimeId(String binding, String snapshot, String ref) {
        return uia.observedLinkId(binding, snapshot, ref);
    }

    @Override
    public WindowsUiaInspector.WindowCandidate observedWindow(String bindingId, String snapshotId) {
        var resolved = uia.resolveWindowForAnnotate(bindingId, snapshotId);
        return resolved.status() == WindowsUiaInspector.ResolveStatus.OK ? resolved.window() : null;
    }

    @Override
    public void prepareForApprovedRequest(ToolProtocol.ExecutionTask task) {
        // Vision state reset is managed by WindowsTools task tracking.
    }

    @Override
    public void configureVisionUpload(HttpClient http, int serverPort, Supplier<String> credentialSupplier) {
        vision.configureUpload(http, serverPort, credentialSupplier);
    }

    @Override
    public void clearVisionUpload() {
        vision.clearUpload();
    }

    @Override
    public void restrictNativeProcesses(ExistingWindowScope.Filter allow) {
        uia.restrictWindows(new ExistingWindowScope.Filter(w ->
                !"true".equalsIgnoreCase(System.getenv("NEXA_UIA_MANAGED_ONLY")) && allow.policy().test(w), allow.scope()));
        vision.restrictWindows(allow);
    }

    @Override
    public void markActionOccurred() {
        vision.markActionOccurred();
    }

    @Override
    public void resetObservationState() {
        vision.resetObservationState(ObservationEventBuffer.Health.READY);
    }

    @Override
    public void pointerObserver(Consumer<NativePointerOverlay.Event> observer) {
        windowInput.pointerObserver(observer);
    }

    @Override
    public void close() {
        windowInput.releaseHeldInputs();
        vision.clearUpload();
        vision.close();
    }
}
