package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.InputInterruption;
import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Result;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

public final class ToolRunner implements AutoCloseable {

    private static final int MAX_REQUESTS = 10_000;
    private final Map<UUID, Job> seen = new HashMap<>();
    private Job executing; // single worker; guarded by this
    private final java.util.Set<UUID> stoppedTasks=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile Instant stoppedAt;
    private boolean stoppedScope(Execute request) {
        Instant cutoff=stoppedAt;
        if(request.task()!=null&&stoppedTasks.contains(request.task().id()))return true;
        return cutoff!=null&&(request.task()==null||!Instant.parse(request.task().startedAt()).isAfter(cutoff));
    }
    private final com.fasterxml.jackson.databind.ObjectMapper json = AgentProtocol.mapper();
    private final WindowsTools tools;
    private final Function<String,DesktopControlBackend.StopOutcome> stopInput;
    private final java.util.function.BiFunction<Execute, BooleanSupplier, Result> launcher;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), operation -> {
                var thread = new Thread(operation, "jarvis-tool");
                thread.setDaemon(true);
                return thread;
            });

    public java.util.List<String> connectedBrowsers(){return tools==null?java.util.List.of():tools.connectedBrowsers();}
    public boolean pairedBrowser() { return tools != null && tools.pairedBrowser(); }

    public ToolRunner() {
        this.tools = new WindowsTools(this::emergencyStop);
        this.stopInput = tools::emergencyStop;
        this.launcher = null;
    }

    /** Trusted host provisioning must call on this runner's worker, not attach to personal browser pages. */
    public synchronized java.util.concurrent.CompletableFuture<Void> registerOwnedSurface(String id,java.util.function.Supplier<com.microsoft.playwright.Page> factory,BooleanSupplier scope,Runnable cleanup) {
        var done=new java.util.concurrent.CompletableFuture<Void>();
        worker.execute(()->{try{if(tools==null)throw new IllegalStateException("No native tool host");tools.managedSurfaces().register(id,factory,scope,cleanup);done.complete(null);}catch(RuntimeException e){done.completeExceptionally(e);}});return done;
    }
    public java.util.Map<String,Long> pointerDiagnostics(){return tools==null?java.util.Map.of():tools.emergencyStopArbiter().pointerDiagnostics();}
    public synchronized java.util.concurrent.CompletableFuture<Void> restrictNativeProcesses(java.util.Map<Long,Long> identities){
        var copy=java.util.Map.copyOf(identities);var done=new java.util.concurrent.CompletableFuture<Void>();worker.execute(()->{try{if(tools==null)throw new IllegalStateException("No native host");tools.restrictNativeProcesses(copy);done.complete(null);}catch(RuntimeException e){done.completeExceptionally(e);}});return done;
    }
    public java.util.Map<String,Long> pointerOverlayDiagnostics(){return tools==null?java.util.Map.of():tools.pointerOverlayDiagnostics();}
    public boolean inputGuardActive() {
        return tools != null && tools.inputGuardActive();
    }

    public void configureVisionUpload(java.net.http.HttpClient http, int serverPort, java.util.function.Supplier<String> credentialSupplier) {
        if (tools != null) {
            tools.configureVisionUpload(http, serverPort, credentialSupplier);
        }
    }

    public void clearVisionUpload() {
        if (tools != null) {
            tools.clearVisionUpload();
        }
    }

    ToolRunner(Function<UUID, Result> launcher) {
        this((request, permitted) -> launcher.apply(request.requestId()));
    }

    ToolRunner(java.util.function.BiFunction<Execute, BooleanSupplier, Result> launcher) {
        this(launcher,null);
    }

    ToolRunner(java.util.function.BiFunction<Execute, BooleanSupplier, Result> launcher,
               Function<String,DesktopControlBackend.StopOutcome> stopInput) {
        this.launcher = launcher;
        this.tools = null;
        this.stopInput = stopInput;
    }

    public synchronized boolean submit(Execute request, Object route, BooleanSupplier connected, Sender sender) {
        if (seen.containsKey(request.requestId())) {
            return true;
        }
        if (seen.size() >= MAX_REQUESTS) {
            return false;
        }
        var job = new Job(route,request.task()==null?null:request.task().id());
        seen.put(request.requestId(), job);
        try {
            worker.execute(() -> {
                synchronized (this) { executing = job; }
                try { execute(request, job, connected, sender); }
                finally { synchronized (this) { executing = null; } }
            });
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        }
    }

    public synchronized void cancel(UUID id, Object route) {
        if (ToolCatalog.OVERLAY_REVOKE_REQUEST_ID.equals(id)) {
            if (tools != null) tools.revokeOverlay();
            return;
        }
        if (ToolCatalog.POINTER_CLEAR_REQUEST_ID.equals(id)) {
            if (tools != null) tools.clearPointer();
            return;
        }
        var job = seen.get(id);
        long receivedAtMs=System.currentTimeMillis();
        if (job != null && job.route == route && job.cancelReceived && job.cleanStop()) {
            System.out.println("NEXA STOP_CANCEL_DUPLICATE request=" + id + " route=MATCH receivedAtMs=" + receivedAtMs
                    + " priorDrain=QUIESCENT");
            return;
        }
        System.out.println("NEXA STOP_CANCEL_RECEIVED request=" + id + " job=" + (job == null ? "UNKNOWN"
                : job.finished ? "FINISHED" : "RUNNING") + " route=" + (job == null ? "NONE" : job.route == route ? "MATCH" : "OTHER")
                + (job != null && job.finished ? " resultBeforeCancel=" + job.resultCode + " msBeforeCancel="
                        + (System.nanoTime() - job.finishedAtNanos) / 1_000_000 : "") + " receivedAtMs=" + receivedAtMs);
        if (job == null || job.route != route) return;
        // The urgent and durable cancellations may race. Never replay the drain after a clean stop.
        job.ownerYield = false;
        job.cancelReceived = true;
        // Cua cancels the current SDK operation. A late or queued frame for another
        // task must only fence that task, never stop the worker's unrelated input.
        boolean otherTask = executing != null && executing != job
                && (job.task == null || !job.task.equals(executing.task) || job.route != executing.route);
        if (otherTask) {
            job.cancelled = true;
            if (job.task != null) stoppedTasks.add(job.task);
            return;
        }
        if (job.finished) {
            job.cancelled = true;
            if (job.task != null) stoppedTasks.add(job.task); // still fences the rest of the task
            // The action already returned (for example the SDK stopped when the Orb took the foreground).
            // Probe the drain anyway so this Stop has ACK-side evidence tied to the same request.
            if (tools != null) job.applyStopOutcome(tools.cancelActiveInput(id));
            System.out.println("NEXA STOP_WORKER request=" + id + " drained=true finishedBeforeCancel=true result=" + job.resultCode);
            return;
        }
        System.out.println("NEXA input lifecycle cancel request="+id+" task="+job.task);
        job.cancelled = true;
        if (job.cancelledAtNanos == 0) job.cancelledAtNanos = System.nanoTime();
        if (job.task != null) stoppedTasks.add(job.task);
        if (tools != null) {
            try { job.applyStopOutcome(tools.cancelActiveInput(id)); }
            finally { tools.cancelOverlayForRequest(id); }
        } else if (stopInput != null) job.applyStopOutcome(stopInput.apply("CANCEL_REQUEST"));
    }

    public synchronized void emergencyStop(String reason) {
        stoppedAt=Instant.now();
        String why = reason == null ? "" : reason;
        boolean yield = java.util.Set.of("OWNER_KEYBOARD_INTERVENTION","OWNER_POINTER_MOVED",
                "OWNER_MOUSE_INTERVENTION","OWNER_POINTER_INTERVENTION").contains(why);
        String source = yield || java.util.Set.of("OVERLAY_STOP","DOUBLE_ESCAPE_EMERGENCY_STOP").contains(why) ? why : "OTHER";
        System.out.println("NEXA input stop taskFence=ACTIVE source="+source+" at="+stoppedAt);
        long stopNanos = System.nanoTime();
        System.out.println("NEXA STOP_EMERGENCY source=" + source + " runningRequests=" + seen.entrySet().stream()
                .filter(e -> !e.getValue().finished).map(e -> e.getKey().toString()).toList());
        seen.values().forEach(job -> {
            // Never downgrade an explicit Stop, disconnected route or earlier cancellation into a resumable pause.
            if (!yield) job.ownerYield = false;
            else if (!job.cancelled && !job.finished && job.runningDrive) job.ownerYield = true;
            job.cancelled = true;
            if (job.cancelledAtNanos == 0) job.cancelledAtNanos = stopNanos;
            if (job.task != null) stoppedTasks.add(job.task);
        });
        // Let queued jobs emit CANCELLED; clearing the queue loses their terminal receipt.
        if (stopInput != null) {
            var outcome = stopInput.apply(reason);
            seen.values().stream().filter(job -> !job.finished).forEach(job -> job.applyStopOutcome(outcome));
        }
    }

    public void onDisconnected() { onRouteDisconnected(null); }

    public void onRouteDisconnected(Object route) {
        synchronized (this) {
            seen.values().stream().filter(job -> job.route == route).forEach(job -> {
                job.ownerYield = false;
                job.cancelled = true;
            });
        }
        if (tools != null) {
            tools.clearVisionUpload();
            tools.emergencyStop("AGENT_DISCONNECTED");
        }
        try {
            // Queue behind the last old worker. A socket closing cannot prove that worker stopped.
            worker.execute(() -> {
                var halt = tools == null ? null : tools.emergencyStop("AGENT_DISCONNECTED_DRAIN");
                if (tools != null && (halt == null || !halt.quiescent() || halt.operationStillAlive()
                        || !halt.heldInputsAfter().isEmpty())) return;
                synchronized (this) {
                    seen.values().stream().filter(job -> job.route == route).forEach(job -> job.halted = true);
                }
            });
        } catch (RejectedExecutionException busy) {
            System.err.println("NEXA Agent cannot schedule disconnect drain; halt remains unconfirmed");
        }
    }

    public synchronized java.util.List<UUID> reconnectHalts(java.util.Set<UUID> sent) {
        return seen.entrySet().stream().filter(e -> e.getValue().halted && !sent.contains(e.getKey()))
                .map(Map.Entry::getKey).limit(64).toList();
    }

    public synchronized ToolProtocol.Halted haltConfirmation(java.util.List<UUID> ids) {
        var progress=new HashMap<UUID,JsonNode>();
        for (var id:ids) {
            var job=seen.get(id);
            if (job==null || !job.halted) throw new IllegalArgumentException("Unconfirmed halt");
            if (job.interruption!=null) progress.put(id,job.interruption);
        }
        return new ToolProtocol.Halted(ids,progress);
    }

    /** Cancellation is stronger than a late success. Retain only counts for the accepted, bound request. */
    private static JsonNode interruptedProgress(Execute request, Result result, boolean cancelled) {
        if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(request.toolCode())) return null;
        var args=request.arguments();
        if (result.output()==null) return InputInterruption.matches(result.interruption(),args.get("action"),args.get("text"))
                ? result.interruption().deepCopy() : null;
        var data=result.output().data();
        if (data==null || !ToolCatalog.validOutput(request.toolCode(),data)
                || !data.path("bindingId").asText().equals(args.get("binding_id"))
                || !data.path("snapshotId").asText().equals(args.get("snapshot_id"))
                || !data.path("ref").asText().equals(args.get("ref"))
                || !data.path("action").asText().equals(args.get("action"))
                || !data.path("effectClass").asText().equals(args.get("effect_class"))) return null;
        String action=args.get("action"), text=args.getOrDefault("text","");
        var progress=data.get("interruption");
        if (InputInterruption.bound(data,action,text)) return progress.deepCopy();
        if (!cancelled) return null;
        boolean completed=java.util.Set.of("SENT_UNVERIFIED","VERIFIED").contains(data.path("status").asText());
        if (("type".equals(action) || "type_and_submit".equals(action))
                && (completed || "COMPLETE".equals(data.path("typedStatus").asText())))
            return InputInterruption.text(InputEmission.characters(text),true);
        if ("drag".equals(action) && completed)
            return InputInterruption.drag(InputInterruption.Edge.UNKNOWN,InputInterruption.Edge.UNKNOWN);
        return null;
    }

    private void execute(Execute request, Job job, BooleanSupplier connected, Sender sender) {
        if (!connected.getAsBoolean()) {
            return;
        }
        UUID id = request.requestId();
        try {
            Error error = validationError(request, job);
            if (error != null) {
                synchronized (this) {
                    job.finished = true;
                    job.finishedAtNanos = System.nanoTime();
                    job.resultCode = error.name();
                }
                sender.send(new Result(id, null, error));
                return;
            }
            sender.send(new ToolProtocol.Accepted(id));
            if (!connected.getAsBoolean()) {
                return;
            }
            error = validationError(request, job);
            BooleanSupplier permitted = () -> !job.cancelled && !stoppedScope(request) && connected.getAsBoolean()
                    && Instant.now().isBefore(Instant.parse(request.expiresAt())) && !Thread.currentThread().isInterrupted();
            BooleanSupplier sessionActive = () -> connected.getAsBoolean() && !job.cancelled && !stoppedScope(request);
            // Only a new validated, still-authorized job may resume after an emergency stop.
            // Old jobs remain cancelled and old UIA bindings remain invalidated.
            if (tools != null && error == null && permitted.getAsBoolean()
                    && !tools.prepareForApprovedRequest(request.task())) error = Error.STOP_UNQUIESCED;
            synchronized (this) {
                job.runningDrive = error == null && !job.cancelled && ToolCatalog.WINDOW_INPUT_ACTION.equals(request.toolCode())
                        && "DRIVE".equals(request.arguments().get("execution_mode"));
            }
            Result result = error != null ? new Result(id, null, error) : !permitted.getAsBoolean()
                    ? new Result(id, null, Error.CANCELLED) : launcher != null
                    ? launcher.apply(request, permitted) : tools.run(request, permitted, sessionActive);
            if (tools != null) result = ReceiptGuard.check(request, result);
            synchronized (this) {
                job.interruption=interruptedProgress(request,result,job.cancelled);
                if (job.cancelled && job.stopOutcome != null) {
                    if (result.errorCode() == Error.STOP_UNQUIESCED || !job.cleanStop()) {
                        result = new Result(id,null,Error.STOP_UNQUIESCED,job.interruption);
                    } else if (job.ownerYield && job.runningDrive && connected.getAsBoolean()
                            && (result.output()!=null || job.interruption==null)
                            && Instant.now().isBefore(Instant.parse(request.expiresAt()))
                            && !Thread.currentThread().isInterrupted()) {
                        // A real key may have arrived after a partial write. Preserve the effect as unknown,
                        // never replay it, and identify the intervention separately from an Orb/Double-Esc Stop.
                        var data = ReceiptGuard.unknownInputReceipt(request);
                        if (data!=null && job.interruption!=null) {
                            data.set("interruption",job.interruption.deepCopy());
                            var detail=result.output().data();
                            if (detail.has("typedStatus")) data.set("typedStatus",detail.get("typedStatus"));
                            else if (!detail.has("interruption") && job.interruption.has("charactersSent"))
                                data.put("typedStatus","COMPLETE");
                            if (detail.has("submitStatus")) data.set("submitStatus",detail.get("submitStatus"));
                        }
                        result = data == null ? new Result(id,null,Error.CANCELLED,job.interruption)
                                : new Result(id,new ToolProtocol.Output(data.put("reason","OWNER_INPUT_DURING_DISPATCH")),null);
                    } else result = new Result(id,null,Error.CANCELLED,job.interruption);
                }
                if (job.interruption!=null)
                    System.out.println("NEXA INPUT_INTERRUPTED request="+id+" accepted=true verified=false counts="+job.interruption);
                job.runningDrive = false;
                job.finished = true;
                job.finishedAtNanos = System.nanoTime();
                job.resultCode = result.errorCode() != null ? result.errorCode().name()
                        : result.output() != null && result.output().data() != null
                        ? result.output().data().path("status").asText("OUTPUT") : "OUTPUT";
                if (job.cancelled && job.cancelledAtNanos != 0) {
                    // Worker-drain evidence for the Stop gate: the job that was running has returned.
                    System.out.println("NEXA STOP_WORKER request=" + id + " tool=" + request.toolCode()
                            + " drained=true msAfterStop=" + (System.nanoTime() - job.cancelledAtNanos) / 1_000_000
                            + " result=" + (result.errorCode() == null ? "OUTPUT" : result.errorCode()));
                }
            }
            if (connected.getAsBoolean()) {
                if (json.writeValueAsBytes(result).length > AgentProtocol.MAX_MESSAGE_BYTES) {
                    result = new Result(id, null, Error.RESPONSE_TOO_LARGE);
                }
                sender.send(result);
            }
        } catch (IOException disconnected) {
            // The server will reconcile the request if the socket drops before a result arrives.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Error validationError(Execute request, Job job) {
        if (ToolCatalog.get(request.toolCode()) == null) {
            return Error.UNSUPPORTED_TOOL;
        }
        if (!ToolCatalog.valid(request.toolCode(), request.arguments())) {
            return Error.INVALID_ARGUMENTS;
        }
        if (job.cancelled || stoppedScope(request)) {
            return Error.CANCELLED;
        }
        if (!Instant.now().isBefore(Instant.parse(request.expiresAt()))) {
            return Error.DEADLINE_EXCEEDED;
        }
        if (!dev.jarvis.shared.protocol.DesktopInteractionPolicy.allows(request.toolCode())) {
            return Error.UNSUPPORTED_TOOL;
        }
        return null;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (worker.isShutdown()) return;
            seen.values().forEach(job -> { job.ownerYield = false; job.cancelled = true; });
            worker.getQueue().clear();
            if (tools != null) worker.execute(tools::close);
            worker.shutdown();
        }
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    public interface Sender {
        void send(Message message) throws IOException, InterruptedException;
    }

    private static final class Job {
        final Object route;
        volatile boolean cancelled;
        volatile long cancelledAtNanos;
        volatile long finishedAtNanos;
        volatile String resultCode = "";
        boolean halted;
        JsonNode interruption;
        boolean finished;
        boolean runningDrive;
        boolean ownerYield;
        boolean cancelReceived;
        DesktopControlBackend.StopOutcome stopOutcome;

        boolean cleanStop() {
            return stopOutcome != null && stopOutcome.quiescent() && !stopOutcome.operationStillAlive()
                    && stopOutcome.heldInputsAfter().isEmpty();
        }
        void applyStopOutcome(DesktopControlBackend.StopOutcome next) {
            if (stopOutcome == null || cleanStop()) stopOutcome = next;
        }

        final UUID task;
        Job(Object route,UUID task) {
            this.route = route;this.task=task;
        }
    }
}
