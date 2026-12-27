package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.PointerByReference;
import dev.jarvis.shared.protocol.AgentProtocol;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Lifecycle-safe JNA transport for Cua Driver v0.84.1 C ABI (cua_driver_sdk.dll, MIT).
 * Enforces the exact Phase 1G/1H lifecycle invariants:
 * - Telemetry strictly disabled inside an isolated profile directory beneath D:\jarvis.
 * - Strong references to native operation handles and callback thunks retained until
 *   native completion AND single mutually-exclusive operation_release_v1 off the callback stack.
 * - Caller timeout keeps the operation tracked and blocks overlapping dispatches.
 * - Explicit stop state machine: IDLE -> STOPPING -> STOPPED | STOP_FAILED.
 *   Cancel ACK is recorded distinctly from input quiescence verification.
 * - close() tracks cua_driver_shutdown_v1 as a first-class operation and calls
 *   cua_driver_destroy_v1 ONLY when closing && shutdownSucceeded && liveOps.isEmpty().
 */
final class CuaSdkTransport implements AutoCloseable {
    static final int STATUS_OK = 0;
    static final int STATUS_CANCELLED = 5;
    static final String TRANSPORT_NAME = "CUA_DRIVER_SDK_C_ABI_V1";
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final int SHUTDOWN_OP_ID = -1;

    record InvokeResult(
            boolean ok,
            boolean cancelled,
            boolean timedOut,
            boolean operationStillAlive,
            boolean refusedOverlap,
            int abiStatus,
            JsonNode resultJson,
            String errorCode,
            String errorMessage,
            long completedNanos) {}

    record CancelResult(
            boolean ok,
            boolean ackValid,
            boolean quiescent,
            boolean operationStillAlive,
            DesktopControlBackend.StopState stopState,
            List<String> heldInputsAfter,
            Long cancelAckNanos,
            Long quiescentNanos,
            int abiStatus,
            String refusalCode) {}

    record CloseResult(
            boolean destroyed,
            boolean alreadyDestroyed,
            boolean shutdownOk,
            Integer shutdownStatus,
            String shutdownError,
            boolean shutdownInFlight,
            int remainingLiveOps) {}

    interface CompletionHandler {
        void onDone(int status, String resultJson, String errorText);
    }

    record StartResult(int rc, Object opHandle, Object callbackRef, String initError) {}

    interface NativeBinding {
        void ensureStarted() throws Exception;
        JsonNode metadata() throws Exception;
        StartResult invokeStart(String toolName, byte[] argumentsJson, CompletionHandler onDone);
        void operationCancel(Object opHandle);
        void operationRelease(Object opHandle);
        StartResult shutdownStart(CompletionHandler onDone);
        void destroy();
    }

    /**
     * Exact Windows x64 C ABI layout for CuaDriverBuffer:
     *   uint8_t *data;   (8 bytes)
     *   size_t len;      (8 bytes — long, NOT NativeLong which is 32-bit on Windows!)
     *   size_t capacity; (8 bytes)
     */
    @Structure.FieldOrder({"data", "len", "capacity"})
    public static class CuaDriverBuffer extends Structure {
        public Pointer data;
        public long len;
        public long capacity;

        public CuaDriverBuffer() {
            super();
        }

        public static class ByValue extends CuaDriverBuffer implements Structure.ByValue {}
        public static class ByReference extends CuaDriverBuffer implements Structure.ByReference {}
    }

    public interface CuaCompletionCallback extends Callback {
        void invoke(Pointer context, int status, CuaDriverBuffer.ByValue result, CuaDriverBuffer.ByValue error);
    }

    public interface CuaDriverLibrary extends Library {
        int cua_driver_create_v1(byte[] optionsJson, long optionsLen, PointerByReference outHandle, CuaDriverBuffer.ByReference outError);
        int cua_driver_metadata_json_v1(Pointer handle, CuaDriverBuffer.ByReference outJson, CuaDriverBuffer.ByReference outError);
        int cua_driver_invoke_v1(
                Pointer handle, byte[] name, long nameLen, byte[] argumentsJson, long argumentsLen,
                CuaCompletionCallback callback, Pointer context,
                PointerByReference outOperation, CuaDriverBuffer.ByReference outError);
        int cua_driver_shutdown_v1(
                Pointer handle, CuaCompletionCallback callback, Pointer context,
                PointerByReference outOperation, CuaDriverBuffer.ByReference outError);
        void cua_driver_operation_cancel_v1(Pointer operation);
        void cua_driver_operation_release_v1(PointerByReference operation);
        void cua_driver_buffer_free_v1(CuaDriverBuffer.ByReference buffer);
        void cua_driver_destroy_v1(PointerByReference handle);
    }

    static final class JnaNativeBinding implements NativeBinding {
        private final Path dllPath;
        private final Path profileDir;
        private CuaDriverLibrary lib;
        private Pointer handle;

        JnaNativeBinding(Path dllPath, Path profileDir) {
            this.dllPath = Objects.requireNonNull(dllPath);
            this.profileDir = Objects.requireNonNull(profileDir);
        }

        private static boolean isNonNull(Pointer p) {
            return p != null && Pointer.nativeValue(p) != 0L;
        }

        @Override
        public synchronized void ensureStarted() throws Exception {
            if (isNonNull(handle)) {
                return;
            }
            if (!Files.isRegularFile(dllPath)) {
                throw new IllegalStateException("CUA_SDK_DLL_MISSING:" + dllPath);
            }
            isolateTelemetryConfig(profileDir);
            if (lib == null) {
                lib = Native.load(dllPath.toAbsolutePath().toString(), CuaDriverLibrary.class);
            }
            byte[] opts = "{}".getBytes(StandardCharsets.UTF_8);
            PointerByReference outHandle = new PointerByReference();
            CuaDriverBuffer.ByReference err = new CuaDriverBuffer.ByReference();
            int rc = lib.cua_driver_create_v1(opts, opts.length, outHandle, err);
            String errTxt = readAndFree(err);
            if (rc != STATUS_OK || !isNonNull(outHandle.getValue())) {
                throw new IllegalStateException("CUA_SDK_CREATE_FAILED:rc=" + rc + ":" + errTxt);
            }
            handle = outHandle.getValue();
        }

        @Override
        public synchronized JsonNode metadata() throws Exception {
            ensureStarted();
            CuaDriverBuffer.ByReference out = new CuaDriverBuffer.ByReference();
            CuaDriverBuffer.ByReference err = new CuaDriverBuffer.ByReference();
            int rc = lib.cua_driver_metadata_json_v1(handle, out, err);
            String txt = readAndFree(out);
            String errTxt = readAndFree(err);
            if (rc != STATUS_OK) {
                throw new IllegalStateException("CUA_SDK_METADATA_FAILED:rc=" + rc + ":" + errTxt);
            }
            return txt.isBlank() ? JSON.createObjectNode() : JSON.readTree(txt);
        }

        @Override
        public StartResult invokeStart(String toolName, byte[] argumentsJson, CompletionHandler onDone) {
            CuaDriverLibrary localLib;
            Pointer localHandle;
            synchronized (this) {
                if (lib == null || handle == null) {
                    return new StartResult(3, null, null, "CUA_SDK_NOT_STARTED");
                }
                localLib = lib;
                localHandle = handle;
            }
            CuaCompletionCallback cb = (ctx, status, resBuf, errBuf) -> {
                String resTxt = readAndFree(localLib, resBuf);
                String errTxt = readAndFree(localLib, errBuf);
                onDone.onDone(status, resTxt, errTxt);
            };
            byte[] nameBytes = toolName.getBytes(StandardCharsets.UTF_8);
            PointerByReference outOp = new PointerByReference();
            CuaDriverBuffer.ByReference initErr = new CuaDriverBuffer.ByReference();
            int rc = localLib.cua_driver_invoke_v1(
                    localHandle, nameBytes, nameBytes.length, argumentsJson, argumentsJson.length,
                    cb, null, outOp, initErr);
            String errTxt = readAndFree(localLib, initErr);
            return new StartResult(rc, outOp.getValue(), cb, errTxt);
        }

        @Override
        public void operationCancel(Object opHandle) {
            CuaDriverLibrary localLib = this.lib;
            if (localLib != null && opHandle instanceof Pointer p && isNonNull(p)) {
                localLib.cua_driver_operation_cancel_v1(p);
            }
        }

        @Override
        public void operationRelease(Object opHandle) {
            CuaDriverLibrary localLib = this.lib;
            if (localLib != null && opHandle instanceof Pointer p && isNonNull(p)) {
                PointerByReference ref = new PointerByReference(p);
                localLib.cua_driver_operation_release_v1(ref);
            }
        }

        @Override
        public StartResult shutdownStart(CompletionHandler onDone) {
            CuaDriverLibrary localLib;
            Pointer localHandle;
            synchronized (this) {
                if (lib == null || !isNonNull(handle)) {
                    return new StartResult(STATUS_OK, null, null, "ALREADY_CLOSED");
                }
                localLib = lib;
                localHandle = handle;
            }
            CuaCompletionCallback cb = (ctx, status, resBuf, errBuf) -> {
                String resTxt = readAndFree(localLib, resBuf);
                String errTxt = readAndFree(localLib, errBuf);
                onDone.onDone(status, resTxt, errTxt);
            };
            PointerByReference outOp = new PointerByReference();
            CuaDriverBuffer.ByReference initErr = new CuaDriverBuffer.ByReference();
            int rc = localLib.cua_driver_shutdown_v1(localHandle, cb, null, outOp, initErr);
            String errTxt = readAndFree(localLib, initErr);
            return new StartResult(rc, outOp.getValue(), cb, errTxt);
        }

        @Override
        public synchronized void destroy() {
            if (lib != null && isNonNull(handle)) {
                PointerByReference ref = new PointerByReference(handle);
                lib.cua_driver_destroy_v1(ref);
                handle = null;
            }
        }

        private String readAndFree(CuaDriverBuffer.ByReference buf) {
            return readAndFree(lib, buf);
        }

        private static String readAndFree(CuaDriverLibrary lib, CuaDriverBuffer buf) {
            CuaDriverBuffer.ByReference freeRef = new CuaDriverBuffer.ByReference();
            freeRef.data = buf.data;
            freeRef.len = buf.len;
            freeRef.capacity = buf.capacity;
            try {
                if (buf.data == null || buf.len <= 0 || buf.len > 64L * 1024L * 1024L) {
                    return "";
                }
                byte[] bytes = buf.data.getByteArray(0, (int) buf.len);
                return new String(bytes, StandardCharsets.UTF_8);
            } finally {
                if (lib != null && freeRef.data != null) {
                    freeRef.write();
                    lib.cua_driver_buffer_free_v1(freeRef);
                }
            }
        }

        static void isolateTelemetryConfig(Path profileDir) throws Exception {
            Files.createDirectories(profileDir);
            Path cfg = profileDir.resolve("config.json");
            if (!Files.exists(cfg)) {
                Files.writeString(cfg, "{\"telemetry\":{\"enabled\":false}}\n", StandardCharsets.UTF_8);
            }
            System.setProperty("CUA_DRIVER_RS_TELEMETRY_ENABLED", "0");
            System.setProperty("CUA_DRIVER_TELEMETRY_HOME", profileDir.toAbsolutePath().toString());
            System.setProperty("CUA_DRIVER_HOME", profileDir.toAbsolutePath().toString());
        }
    }

    private static final class SdkOperation {
        final int opId;
        final String toolName;
        final boolean trackActive;
        final Object lock = new Object();
        final CountDownLatch nativeDone = new CountDownLatch(1);
        Object opHandle;
        Object cbRef; // Strong reference prevents GC until single-release completes!
        boolean handleReady;
        boolean completed;
        boolean callerTimedOut;
        boolean cancelRequested;
        boolean released;
        int abiStatus = -1;
        String resTxt = "";
        String errTxt = "";
        long completedNanos;

        SdkOperation(int opId, String toolName, boolean trackActive) {
            this.opId = opId;
            this.toolName = toolName;
            this.trackActive = trackActive;
        }
    }

    private final NativeBinding nativeBinding;
    private final Supplier<List<String>> heldInputsProbe;
    private final ExecutorService cleanupExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cua-sdk-cleanup");
        t.setDaemon(true);
        return t;
    });
    private final Object stateLock = new Object();
    private final Object cleanupLock = new Object();
    private final Map<Integer, SdkOperation> liveOps = new ConcurrentHashMap<>();
    private final AtomicInteger nextOpId = new AtomicInteger(0);

    private SdkOperation activeTrackedOp;
    private SdkOperation shutdownOp;
    private boolean shutdownStarted;
    private boolean shutdownSucceeded;
    private Integer shutdownAbiStatus;
    private String shutdownError;
    private boolean closing;
    private boolean destroyed;
    private boolean uncleanShutdown;
    private DesktopControlBackend.StopState stopState = DesktopControlBackend.StopState.IDLE;
    private Long lastQuiescentNanos;
    private volatile java.util.function.LongSupplier injectedEventNanos = () -> 0;
    private volatile java.util.function.BooleanSupplier inputProbeAvailable = () -> true;

    private volatile java.util.function.LongSupplier injectedEventCount = () -> -1;
    private volatile java.util.function.LongUnaryOperator injectedCadenceNanos = now -> 0;
    private volatile Long lastQuiescentInjectedCount;
    static final long MIN_QUIET_NANOS = TimeUnit.MILLISECONDS.toNanos(24);
    static final long MAX_QUIET_NANOS = TimeUnit.MILLISECONDS.toNanos(400);

    void observeInputDrain(java.util.function.LongSupplier lastInjected,
            java.util.function.BooleanSupplier available) {
        injectedEventNanos = Objects.requireNonNull(lastInjected);
        inputProbeAvailable = Objects.requireNonNull(available);
    }

    /** Also records the injected-event count at the ACK instant and adapts the quiet window to the typing cadence. */
    void observeInputDrain(java.util.function.LongSupplier lastInjected, java.util.function.BooleanSupplier available,
            java.util.function.LongSupplier count, java.util.function.LongUnaryOperator cadenceNanos) {
        observeInputDrain(lastInjected, available);
        injectedEventCount = Objects.requireNonNull(count);
        injectedCadenceNanos = Objects.requireNonNull(cadenceNanos);
    }

    /** Injected-event count read at the instant the last Stop was declared quiescent, or null. */
    Long lastQuiescentInjectedCount() { return lastQuiescentInjectedCount; }

    List<String> heldInputsNow() { return safeHeldInputs(); }

    /** Quiet window: twice the recent inter-event gap plus 8 ms, kept within 24..400 ms. */
    static long quietNanos(long cadenceNanos) {
        long adaptive = cadenceNanos <= 0 ? 0 : 2 * cadenceNanos + TimeUnit.MILLISECONDS.toNanos(8);
        return Math.max(MIN_QUIET_NANOS, Math.min(MAX_QUIET_NANOS, adaptive));
    }

    CuaSdkTransport(NativeBinding nativeBinding) {
        this(nativeBinding, CuaSdkTransport::probeWin32HeldInputs);
    }

    CuaSdkTransport(NativeBinding nativeBinding, Supplier<List<String>> heldInputsProbe) {
        this.nativeBinding = Objects.requireNonNull(nativeBinding);
        this.heldInputsProbe = heldInputsProbe == null ? List::of : heldInputsProbe;
    }

    static List<String> probeWin32HeldInputs() {
        List<String> held = new ArrayList<>();
        try {
            for (int vk = 1; vk <= 0xfe; vk++) {
                if (vk >= 0x09 && vk <= 0x1f && vk != 0x0d && vk != 0x1b && vk != 0x10 && vk != 0x11 && vk != 0x12) continue;
                if ((User32.INSTANCE.GetAsyncKeyState(vk) & 0x8000) != 0) {
                    held.add("VK_0x" + Integer.toHexString(vk));
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            return List.of("PROBE_ERROR");
        }
        return held;
    }

    void ensureStarted() throws Exception {
        nativeBinding.ensureStarted();
    }

    JsonNode metadata() throws Exception {
        return nativeBinding.metadata();
    }

    DesktopControlBackend.StopState stopState() {
        synchronized (stateLock) {
            return stopState;
        }
    }

    boolean hasLiveOperations() {
        synchronized (stateLock) {
            return !liveOps.isEmpty();
        }
    }

    boolean isDestroyed() {
        synchronized (stateLock) {
            return destroyed;
        }
    }

    boolean isClosingOrUnclean() {
        synchronized (stateLock) {
            return closing || destroyed || uncleanShutdown || shutdownOp != null
                    || stopState == DesktopControlBackend.StopState.STOPPING
                    || stopState == DesktopControlBackend.StopState.STOP_FAILED;
        }
    }

    Long lastQuiescentNanos() {
        synchronized (stateLock) {
            return lastQuiescentNanos;
        }
    }

    void clearStoppedStateIfIdle() {
        synchronized (stateLock) {
            if (stopState == DesktopControlBackend.StopState.STOPPED && liveOps.isEmpty() && !closing && !destroyed) {
                stopState = DesktopControlBackend.StopState.IDLE;
            }
        }
    }

    private void tryDestroyIfReady() {
        synchronized (stateLock) {
            if (destroyed || !closing || !shutdownSucceeded || !liveOps.isEmpty()) {
                return;
            }
            nativeBinding.destroy();
            destroyed = true;
            uncleanShutdown = false;
        }
    }

    private boolean tryRelease(SdkOperation op) {
        boolean releasedNow = false;
        synchronized (op.lock) {
            if (op.released || !op.completed || !op.handleReady) {
                return false;
            }
            Object handle = op.opHandle;
            op.released = true;
            try {
                if (handle != null) {
                    nativeBinding.operationRelease(handle);
                }
            } finally {
                op.opHandle = null;
                op.cbRef = null;
            }
            releasedNow = true;
        }
        if (releasedNow) {
            synchronized (stateLock) {
                liveOps.remove(op.opId);
                if (activeTrackedOp == op) {
                    activeTrackedOp = null;
                }
                if (shutdownOp == op) {
                    shutdownOp = null;
                    shutdownAbiStatus = op.abiStatus;
                    if (op.abiStatus == STATUS_OK) {
                        shutdownSucceeded = true;
                        shutdownError = null;
                    } else {
                        shutdownSucceeded = false;
                        uncleanShutdown = true;
                        shutdownError = (op.errTxt == null || op.errTxt.isBlank())
                                ? "CUA_SHUTDOWN_ERROR:" + op.abiStatus
                                : op.errTxt;
                    }
                }
            }
        }
        return releasedNow;
    }

    private void scheduleAsyncRelease(SdkOperation op) {
        try {
            cleanupExecutor.execute(() -> {
                synchronized (cleanupLock) {
                    tryRelease(op);
                    tryDestroyIfReady();
                }
            });
        } catch (RuntimeException ignored) {
            // Executor shut down; op remains tracked until caller drains.
        }
    }

    InvokeResult invoke(String toolName, Map<String, Object> arguments, long timeoutMillis, boolean trackActive) throws Exception {
        return invoke(toolName,arguments,timeoutMillis,trackActive,()->true);
    }

    InvokeResult invokeInput(String toolName, Map<String, Object> arguments, long timeoutMillis,
                             java.util.function.BooleanSupplier allowed) throws Exception {
        return invoke(toolName,arguments,timeoutMillis,true,Objects.requireNonNull(allowed));
    }

    private InvokeResult invoke(String toolName, Map<String, Object> arguments, long timeoutMillis,
                                boolean trackActive, java.util.function.BooleanSupplier allowed) throws Exception {
        ensureStarted();
        byte[] argsBytes = JSON.writeValueAsBytes(arguments == null ? Map.of() : arguments);
        SdkOperation op;
        int opId;
        synchronized (stateLock) {
            if (closing || destroyed) {
                return new InvokeResult(false, false, false, false, false, -1, null, "TRANSPORT_CLOSING", "TRANSPORT_CLOSING", System.nanoTime());
            }
            if (stopState == DesktopControlBackend.StopState.STOPPING) {
                return new InvokeResult(false, false, false, true, true, -1, null, "STOP_IN_PROGRESS", "STOP_IN_PROGRESS", System.nanoTime());
            }
            if (stopState == DesktopControlBackend.StopState.STOP_FAILED) {
                return new InvokeResult(false, false, false, true, true, -1, null, "STOP_UNQUIESCED", "STOP_UNQUIESCED", System.nanoTime());
            }
            if (trackActive && activeTrackedOp != null && !activeTrackedOp.completed) {
                return new InvokeResult(false, false, false, true, true, -1, null, "ACTIVE_OPERATION_IN_FLIGHT", "ACTIVE_OPERATION_IN_FLIGHT", System.nanoTime());
            }
            // Admission and cancelActive use the same lock. A revoke during pointer feedback, startup or
            // serialization prevents registration. After registration cancelActive can see even a pending handle.
            if (trackActive && (stopState == DesktopControlBackend.StopState.STOPPED || !allowed.getAsBoolean()))
                return new InvokeResult(false,true,false,false,false,-1,null,"INPUT_REVOKED","INPUT_REVOKED",System.nanoTime());
            opId = nextOpId.incrementAndGet();
            op = new SdkOperation(opId, toolName, trackActive);
            liveOps.put(opId, op);
            if (trackActive) {
                activeTrackedOp = op;
            }
        }

        CompletionHandler onDone = (status, resTxt, errTxt) -> {
            long doneNs = System.nanoTime();
            boolean scheduleLate;
            synchronized (op.lock) {
                op.abiStatus = status;
                op.resTxt = resTxt == null ? "" : resTxt;
                op.errTxt = errTxt == null ? "" : errTxt;
                op.completedNanos = doneNs;
                op.completed = true;
                scheduleLate = op.callerTimedOut && op.handleReady && !op.released;
                op.nativeDone.countDown();
            }
            if (scheduleLate) {
                scheduleAsyncRelease(op);
            }
        };

        StartResult started;
        try {
            started = nativeBinding.invokeStart(toolName, argsBytes, onDone);
        } catch (RuntimeException exc) {
            synchronized (stateLock) {
                liveOps.remove(opId);
                if (activeTrackedOp == op) activeTrackedOp = null;
            }
            return new InvokeResult(false, false, false, false, false, -1, null, "SDK_INVOKE_EXCEPTION", exc.getMessage(), System.nanoTime());
        }

        if (started.rc() != STATUS_OK) {
            synchronized (op.lock) {
                op.cbRef = null;
                op.opHandle = null;
            }
            synchronized (stateLock) {
                liveOps.remove(opId);
                if (activeTrackedOp == op) activeTrackedOp = null;
            }
            return new InvokeResult(false, false, false, false, false, started.rc(), null,
                    "SDK_INVOKE_ERROR_" + started.rc(), started.initError(), System.nanoTime());
        }

        boolean scheduleLate;
        synchronized (op.lock) {
            op.opHandle = started.opHandle();
            op.cbRef = started.callbackRef();
            op.handleReady = true;
            if (op.cancelRequested && !op.completed) nativeBinding.operationCancel(op.opHandle);
            scheduleLate = op.completed && op.callerTimedOut && !op.released;
        }
        if (scheduleLate) {
            scheduleAsyncRelease(op);
        }

        boolean finished;
        try {
            finished = op.nativeDone.await(Math.max(10L, timeoutMillis), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            synchronized (op.lock) {
                op.callerTimedOut = true;
                if (op.handleReady && !op.completed) {
                    op.cancelRequested = true;
                    nativeBinding.operationCancel(op.opHandle);
                }
            }
            return new InvokeResult(false, true, true, true, false, -1, null, "INTERRUPTED", "INTERRUPTED", System.nanoTime());
        }

        if (!finished) {
            synchronized (op.lock) {
                if (op.completed) {
                    finished = true;
                } else {
                    op.callerTimedOut = true;
                }
            }
            if (!finished) {
                return new InvokeResult(false, false, true, true, false, -1, null, "TRANSPORT_TIMEOUT", "TRANSPORT_TIMEOUT", System.nanoTime());
            }
        }

        tryRelease(op);
        return formatInvokeResult(op);
    }

    private InvokeResult formatInvokeResult(SdkOperation op) {
        int st = op.abiStatus;
        if (st == STATUS_CANCELLED) {
            return new InvokeResult(false, true, false, false, false, st, null, "OPERATION_CANCELLED", op.errTxt, op.completedNanos);
        }
        if (st != STATUS_OK) {
            return new InvokeResult(false, false, false, false, false, st, null, "CUA_ABI_ERROR_" + st, op.errTxt, op.completedNanos);
        }
        try {
            JsonNode parsed = op.resTxt.isBlank() ? JSON.createObjectNode() : JSON.readTree(op.resTxt);
            return new InvokeResult(true, false, false, false, false, st, parsed, null, null, op.completedNanos);
        } catch (Exception badJson) {
            return new InvokeResult(false, false, false, false, false, st, null, "PARSE_ERROR", badJson.getMessage(), op.completedNanos);
        }
    }

    CancelResult cancelActive(long timeoutMillis) {
        SdkOperation op;
        synchronized (stateLock) {
            op = activeTrackedOp;
            if (op != null) {
                stopState = DesktopControlBackend.StopState.STOPPING;
            }
        }
        if (op == null) {
            // Nothing to cancel (e.g. the SDK already ended the action when the Orb took the foreground).
            // Still measure the drain so the Stop report can show events after this point, but never call it an ACK.
            Long drained = inputProbeAvailable.getAsBoolean() ? awaitInputDrain() : null;
            var held = safeHeldInputs();
            boolean active = hasLiveOperations();
            return new CancelResult(false, false, !active && held.isEmpty(), active, stopState(), held, null, drained, -1, "NO_ACTIVE_OPERATION");
        }
        boolean alreadyDone;
        synchronized (op.lock) {
            if (op.released || op.completed) {
                alreadyDone = true;
            } else if (!op.handleReady) {
                alreadyDone = false;
                op.cancelRequested = true;
            } else {
                alreadyDone = false;
                op.cancelRequested = true;
                nativeBinding.operationCancel(op.opHandle);
            }
        }
        boolean finished;
        try {
            finished = alreadyDone || op.nativeDone.await(Math.max(10L, timeoutMillis), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            synchronized (stateLock) {
                stopState = DesktopControlBackend.StopState.STOP_FAILED;
            }
            return new CancelResult(false, false, false, true, DesktopControlBackend.StopState.STOP_FAILED, List.of(), null, null, -1, "CANCEL_INTERRUPTED");
        }
        if (!finished) {
            synchronized (stateLock) {
                stopState = DesktopControlBackend.StopState.STOP_FAILED;
            }
            return new CancelResult(false, false, false, true, DesktopControlBackend.StopState.STOP_FAILED, List.of(), null, null, -1, "CANCEL_ACK_TIMEOUT");
        }

        tryRelease(op);
        int st = op.abiStatus;
        Long drained = st == STATUS_CANCELLED ? awaitInputDrain() : null;
        List<String> heldAfter = safeHeldInputs();
        boolean liveRemaining = hasLiveOperations();

        if (st == STATUS_CANCELLED) {
            boolean quiescent = drained != null && !liveRemaining && heldAfter.isEmpty();
            Long qNs = quiescent ? drained : null;
            synchronized (stateLock) {
                if (quiescent) {
                    stopState = DesktopControlBackend.StopState.STOPPED;
                    lastQuiescentNanos = qNs;
                } else {
                    stopState = DesktopControlBackend.StopState.STOP_FAILED;
                }
            }
            return new CancelResult(quiescent, quiescent, quiescent, liveRemaining,
                    quiescent ? DesktopControlBackend.StopState.STOPPED : DesktopControlBackend.StopState.STOP_FAILED,
                    heldAfter, qNs, qNs, st, quiescent ? null : "STOP_NOT_QUIESCENT");
        }
        if (st == STATUS_OK) {
            synchronized (stateLock) {
                stopState = (!liveRemaining && heldAfter.isEmpty())
                        ? DesktopControlBackend.StopState.IDLE
                        : DesktopControlBackend.StopState.STOP_FAILED;
            }
            return new CancelResult(false, false, !liveRemaining && heldAfter.isEmpty(), liveRemaining, stopState(), heldAfter, null, null, st, "ACTION_COMPLETED_BEFORE_CANCEL");
        }
        synchronized (stateLock) {
            stopState = DesktopControlBackend.StopState.STOP_FAILED;
        }
        return new CancelResult(false, false, false, liveRemaining, DesktopControlBackend.StopState.STOP_FAILED, heldAfter, null, null, st, "CUA_ABI_ERROR_" + st);
    }

    private Long awaitInputDrain() {
        lastQuiescentInjectedCount = null;
        var start = System.nanoTime();
        // A fixed 24 ms window was shorter than a pause between two keys of a running type_text, so an ACK
        // could be published while the SDK worker still had a key to send (one event 1.87 ms after ACK).
        long quietNanos = quietNanos(injectedCadenceNanos.applyAsLong(start));
        long deadline = start + quietNanos + TimeUnit.MILLISECONDS.toNanos(600);
        while (!Thread.currentThread().isInterrupted() && inputProbeAvailable.getAsBoolean()) {
            long now = System.nanoTime();
            if (now >= deadline) break;
            long last = Math.max(start, injectedEventNanos.getAsLong());
            if (now - last >= quietNanos && !hasLiveOperations() && safeHeldInputs().isEmpty()
                    && injectedEventNanos.getAsLong() <= last) {
                long count = injectedEventCount.getAsLong();
                long ack = System.nanoTime();
                if (injectedEventNanos.getAsLong() > last) continue;
                lastQuiescentInjectedCount = count < 0 ? null : count;
                System.out.println("NEXA STOP_DRAIN quietMs=" + TimeUnit.NANOSECONDS.toMillis(quietNanos)
                        + " waitedMs=" + TimeUnit.NANOSECONDS.toMillis(ack - start) + " injectedCount=" + count);
                return ack;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
        System.out.println("NEXA STOP_DRAIN quietMs=" + TimeUnit.NANOSECONDS.toMillis(quietNanos)
                + " drained=false probe=" + inputProbeAvailable.getAsBoolean());
        return null;
    }

    private List<String> safeHeldInputs() {
        try {
            List<String> held = heldInputsProbe.get();
            return held == null ? List.of() : List.copyOf(held);
        } catch (RuntimeException exc) {
            return List.of("PROBE_ERROR");
        }
    }

    CloseResult closeTransport(long drainTimeoutMillis) {
        List<SdkOperation> actionOps = new ArrayList<>();
        SdkOperation localShutdownOp;
        boolean shouldStartShutdown;
        synchronized (stateLock) {
            if (destroyed) {
                return new CloseResult(true, true, true, shutdownAbiStatus, null, false, 0);
            }
            closing = true;
            for (SdkOperation op : liveOps.values()) {
                if (op.opId != SHUTDOWN_OP_ID) {
                    actionOps.add(op);
                }
            }
            if (!shutdownStarted) {
                shutdownStarted = true;
                localShutdownOp = new SdkOperation(SHUTDOWN_OP_ID, "__shutdown__", false);
                shutdownOp = localShutdownOp;
                liveOps.put(SHUTDOWN_OP_ID, localShutdownOp);
                shouldStartShutdown = true;
            } else {
                localShutdownOp = shutdownOp;
                shouldStartShutdown = false;
            }
        }

        for (SdkOperation op : actionOps) {
            synchronized (op.lock) {
                if (!op.completed && !op.released && op.handleReady) {
                    op.cancelRequested = true;
                    nativeBinding.operationCancel(op.opHandle);
                }
            }
        }

        if (shouldStartShutdown && localShutdownOp != null) {
            final SdkOperation trackedShutdown = localShutdownOp;
            CompletionHandler onShutdown = (status, resTxt, errTxt) -> {
                long doneNs = System.nanoTime();
                boolean scheduleLate;
                synchronized (trackedShutdown.lock) {
                    trackedShutdown.abiStatus = status;
                    trackedShutdown.resTxt = resTxt == null ? "" : resTxt;
                    trackedShutdown.errTxt = errTxt == null ? "" : errTxt;
                    trackedShutdown.completedNanos = doneNs;
                    trackedShutdown.completed = true;
                    scheduleLate = trackedShutdown.callerTimedOut && trackedShutdown.handleReady && !trackedShutdown.released;
                    trackedShutdown.nativeDone.countDown();
                }
                if (scheduleLate) {
                    scheduleAsyncRelease(trackedShutdown);
                }
            };
            StartResult started;
            try {
                started = nativeBinding.shutdownStart(onShutdown);
            } catch (RuntimeException exc) {
                synchronized (localShutdownOp.lock) {
                    localShutdownOp.cbRef = null;
                    localShutdownOp.opHandle = null;
                    localShutdownOp.nativeDone.countDown();
                }
                synchronized (stateLock) {
                    liveOps.remove(SHUTDOWN_OP_ID);
                    shutdownOp = null;
                    shutdownSucceeded = false;
                    uncleanShutdown = true;
                    shutdownError = "SHUTDOWN_INIT_EXCEPTION:" + exc.getMessage();
                }
                localShutdownOp = null;
                started = null;
            }
            if (started != null) {
                if (started.rc() != STATUS_OK) {
                    synchronized (localShutdownOp.lock) {
                        localShutdownOp.cbRef = null;
                        localShutdownOp.opHandle = null;
                        localShutdownOp.nativeDone.countDown();
                    }
                    synchronized (stateLock) {
                        liveOps.remove(SHUTDOWN_OP_ID);
                        shutdownOp = null;
                        shutdownSucceeded = false;
                        uncleanShutdown = true;
                        shutdownError = (started.initError() == null || started.initError().isBlank())
                                ? "SHUTDOWN_INIT_ERROR:" + started.rc()
                                : started.initError();
                    }
                    localShutdownOp = null;
                } else if (started.opHandle() == null) {
                    synchronized (localShutdownOp.lock) {
                        localShutdownOp.cbRef = null;
                        localShutdownOp.opHandle = null;
                        localShutdownOp.completed = true;
                        localShutdownOp.abiStatus = STATUS_OK;
                        localShutdownOp.nativeDone.countDown();
                    }
                    synchronized (stateLock) {
                        liveOps.remove(SHUTDOWN_OP_ID);
                        shutdownOp = null;
                        shutdownSucceeded = true;
                        shutdownAbiStatus = STATUS_OK;
                        shutdownError = null;
                    }
                    localShutdownOp = null;
                } else {
                    boolean scheduleLate;
                    synchronized (localShutdownOp.lock) {
                        localShutdownOp.opHandle = started.opHandle();
                        localShutdownOp.cbRef = started.callbackRef();
                        localShutdownOp.handleReady = true;
                        scheduleLate = localShutdownOp.completed && localShutdownOp.callerTimedOut && !localShutdownOp.released;
                    }
                    if (scheduleLate) {
                        scheduleAsyncRelease(localShutdownOp);
                    }
                }
            }
        }

        long deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(20L, drainTimeoutMillis));
        for (SdkOperation op : actionOps) {
            long remMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime()));
            try {
                op.nativeDone.await(remMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (op.completed) {
                tryRelease(op);
            } else {
                synchronized (op.lock) {
                    if (!op.completed) op.callerTimedOut = true;
                }
                if (op.completed) tryRelease(op);
            }
        }
        if (localShutdownOp != null) {
            long remMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime()));
            boolean done = false;
            try {
                done = localShutdownOp.nativeDone.await(remMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (!done) {
                synchronized (localShutdownOp.lock) {
                    if (localShutdownOp.completed) {
                        done = true;
                    } else {
                        localShutdownOp.callerTimedOut = true;
                    }
                }
            }
            if (done) {
                tryRelease(localShutdownOp);
            }
        }

        synchronized (cleanupLock) {
            tryDestroyIfReady();
        }
        if (isDestroyed()) {
            cleanupExecutor.shutdownNow();
        }

        synchronized (stateLock) {
            if (!destroyed) {
                uncleanShutdown = true;
            }
            return new CloseResult(destroyed, false, shutdownSucceeded, shutdownAbiStatus,
                    shutdownError, liveOps.containsKey(SHUTDOWN_OP_ID), liveOps.size());
        }
    }

    @Override
    public void close() {
        closeTransport(5_000L);
    }

    Map<String, Object> diagnostics() {
        synchronized (stateLock) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("liveOps", liveOps.size());
            m.put("shutdownInFlight", liveOps.containsKey(SHUTDOWN_OP_ID));
            m.put("shutdownOk", shutdownSucceeded);
            m.put("shutdownStatus", shutdownAbiStatus);
            m.put("shutdownError", shutdownError);
            m.put("closing", closing);
            m.put("destroyed", destroyed);
            m.put("uncleanShutdown", uncleanShutdown);
            m.put("stopState", stopState.name());
            m.put("lastQuiescentNanos", lastQuiescentNanos);
            return m;
        }
    }
}
