package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Common desktop observation and control backend contract.
 * Keeps NEXA in sole ownership of Orb/voice, Coordinator, permissions, Approval,
 * Cloud Consent, permit issuance/binding, Stop/takeover, and Quota.
 */
interface DesktopControlBackend extends AutoCloseable {

    enum StopState {
        IDLE,
        STOPPING,
        STOPPED,
        STOP_FAILED
    }

    record StopOutcome(
            String backendId,
            String transport,
            StopState stopState,
            boolean cancelAcked,
            boolean quiescent,
            boolean operationStillAlive,
            List<String> heldInputsAfter,
            Long cancelAckNanos,
            Long quiescentNanos,
            String errorCode,
            Long injectedCountAtAck) {
        public StopOutcome {
            heldInputsAfter = heldInputsAfter == null ? List.of() : List.copyOf(heldInputsAfter);
        }

        public StopOutcome(String backendId, String transport, StopState stopState, boolean cancelAcked, boolean quiescent,
                boolean operationStillAlive, List<String> heldInputsAfter, Long cancelAckNanos, Long quiescentNanos, String errorCode) {
            this(backendId, transport, stopState, cancelAcked, quiescent, operationStillAlive, heldInputsAfter,
                    cancelAckNanos, quiescentNanos, errorCode, null);
        }

        StopOutcome withAckEvidence(String code, Long countAtAck) {
            return new StopOutcome(backendId, transport, stopState, cancelAcked, quiescent, operationStillAlive,
                    heldInputsAfter, cancelAckNanos, quiescentNanos, errorCode == null ? code : errorCode, countAtAck);
        }

        static StopOutcome clean(String backendId, String transport, boolean cancelAcked, Long ackNanos, Long quiescentNanos) {
            return new StopOutcome(backendId, transport, StopState.STOPPED, cancelAcked, true, false, List.of(), ackNanos, quiescentNanos, null);
        }

        static StopOutcome failed(String backendId, String transport, boolean cancelAcked, boolean opAlive, List<String> held, Long ackNanos, String errorCode) {
            return new StopOutcome(backendId, transport, StopState.STOP_FAILED, cancelAcked, false, opAlive, held, ackNanos, null, errorCode);
        }
    }

    String backendId();

    String transportName();

    JsonNode listOpenWindows(BooleanSupplier permitted, java.util.function.Predicate<BrowserWindowActivator.WindowInfo> allow) throws Exception;

    JsonNode uiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted) throws Exception;

    default JsonNode readAfterLink(WindowsUiaInspector.WindowCandidate target,String outgoing,
                                   BooleanSupplier permitted) throws Exception {
        throw new ToolFailure(dev.jarvis.shared.protocol.ToolProtocol.Error.ACCESS_DENIED);
    }
    default JsonNode uiaSnapshot(String app, int offset, int limit, BooleanSupplier permitted, boolean cite) throws Exception {
        return uiaSnapshot(app, offset, limit, permitted);
    }

    JsonNode windowVisionRead(String app, String payloadRef, int observeMs, boolean allowForegroundRecovery, BooleanSupplier permitted) throws Exception;

    JsonNode windowInputAction(Map<String, String> arguments, BooleanSupplier permitted, BooleanSupplier sessionActive) throws Exception;

    StopOutcome cancelActive(UUID requestId, String reason);

    StopOutcome emergencyStop(String reason);

    /** Resolve a fresh UIA pair locally, including process start time. No fallback by title or executable. */
    default WindowsUiaInspector.WindowCandidate observedWindow(String bindingId, String snapshotId) { return null; }
    /** Agent-only lookup. Neither the model nor the server provides a Windows RuntimeId. */
    default String observedRuntimeId(String binding, String snapshot, String ref) { return null; }

    /** Only editable controls can witness focus. This never supplies a link or an input permit. */
    default String observedEditorId(String binding, String snapshot, String ref) { return null; }

    void prepareForApprovedRequest(dev.jarvis.shared.protocol.ToolProtocol.ExecutionTask task);

    void configureVisionUpload(HttpClient http, int serverPort, Supplier<String> credentialSupplier);

    void clearVisionUpload();

    default void restrictNativeProcesses(java.util.function.Predicate<WindowsUiaInspector.WindowCandidate> allow) {
        restrictNativeProcesses(new ExistingWindowScope.Filter(allow, null));
    }

    void restrictNativeProcesses(ExistingWindowScope.Filter allow);

    void markActionOccurred();

    void resetObservationState();

    void pointerObserver(java.util.function.Consumer<NativePointerOverlay.Event> observer);

    @Override
    void close();
}
