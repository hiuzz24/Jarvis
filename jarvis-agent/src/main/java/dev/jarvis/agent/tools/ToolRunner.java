package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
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
    private final com.fasterxml.jackson.databind.ObjectMapper json = AgentProtocol.mapper();
    private final WindowsTools tools;
    private final Function<UUID, Result> launcher;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), operation -> {
                var thread = new Thread(operation, "jarvis-tool");
                thread.setDaemon(true);
                return thread;
            });

    public ToolRunner() {
        this.tools = new WindowsTools();
        this.launcher = null;
    }

    ToolRunner(Function<UUID, Result> launcher) {
        this.launcher = launcher;
        this.tools = null;
    }

    public synchronized boolean submit(Execute request, Object route, BooleanSupplier connected, Sender sender) {
        if (seen.containsKey(request.requestId())) {
            return true;
        }
        if (seen.size() >= MAX_REQUESTS) {
            return false;
        }
        var job = new Job(route);
        seen.put(request.requestId(), job);
        try {
            worker.execute(() -> execute(request, job, connected, sender));
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        }
    }

    public synchronized void cancel(UUID id, Object route) {
        var job = seen.get(id);
        if (job != null && job.route == route) {
            job.cancelled = true;
        }
    }

    private void execute(Execute request, Job job, BooleanSupplier connected, Sender sender) {
        if (!connected.getAsBoolean()) {
            return;
        }
        UUID id = request.requestId();
        try {
            Error error = validationError(request, job);
            if (error != null) {
                sender.send(new Result(id, null, error));
                return;
            }
            sender.send(new ToolProtocol.Accepted(id));
            if (!connected.getAsBoolean()) {
                return;
            }
            error = validationError(request, job);
            Result result = error != null ? new Result(id, null, error) : launcher != null
                    ? launcher.apply(id) : tools.run(request, () -> !job.cancelled && connected.getAsBoolean()
                            && Instant.now().isBefore(Instant.parse(request.expiresAt())));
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

    private static Error validationError(Execute request, Job job) {
        if (ToolCatalog.get(request.toolCode()) == null) {
            return Error.UNSUPPORTED_TOOL;
        }
        if (!ToolCatalog.valid(request.toolCode(), request.arguments())) {
            return Error.INVALID_ARGUMENTS;
        }
        if (job.cancelled) {
            return Error.CANCELLED;
        }
        if (!Instant.now().isBefore(Instant.parse(request.expiresAt()))) {
            return Error.DEADLINE_EXCEEDED;
        }
        return null;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (worker.isShutdown()) return;
            seen.values().forEach(job -> job.cancelled = true);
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

        Job(Object route) {
            this.route = route;
        }
    }
}
