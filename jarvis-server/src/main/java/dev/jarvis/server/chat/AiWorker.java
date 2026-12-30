package dev.jarvis.server.chat;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
class AiWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AiWorker.class);
    private LoopCoordinator loop;
    @org.springframework.beans.factory.annotation.Autowired void nativeLoop(LoopCoordinator loop) { this.loop=loop; }
    private final ChatStore store;
    private final AiTurns turns;
    private final Lane regular = new Lane("jarvis-ai", false);
    private final Lane control = new Lane("jarvis-ai-control", true);
    private volatile boolean ready;

    private static final class Lane {
        final ExecutorService executor;
        final boolean controls;
        UUID active;
        Thread running;

        Lane(String threadName, boolean controls) {
            this.controls = controls;
            this.executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name(threadName).factory());
        }
    }

    AiWorker(ChatStore store, AiTurns turns) {
        this.store = store;
        this.turns = turns;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        for (Lane lane : List.of(regular, control))
            store.running(lane.controls).stream().filter(id -> loop==null||!loop.handles(id)).forEach(id -> turns.fail(id, "SERVER_RESTARTED"));
        if(loop!=null)loop.recover();
        ready = true;
    }

    @Scheduled(fixedDelay = 100) // each model turn waits for this once or twice
    void tick() {
        if (ready) {
            if(loop!=null)loop.reconcile();
            scheduleNext(regular);
            scheduleNext(control);
        }
    }

    private synchronized void scheduleNext(Lane lane) {
        if (!ready || lane.active != null) return;
        store.running(lane.controls).stream().filter(id -> loop==null||!loop.handles(id)).forEach(id -> turns.fail(id, "PROCESSING_INTERRUPTED"));
        store.next(lane.controls).ifPresent(id -> {
            lane.active = id;
            lane.executor.execute(() -> process(lane, id));
        });
    }

    synchronized void interrupt(UUID id) {
        for (Lane lane : List.of(regular, control)) {
            if (id.equals(lane.active) && lane.running != null) lane.running.interrupt();
        }
    }

    @TransactionalEventListener
    void controlCancelled(AiTurns.ControlCancelled event) {
        interrupt(event.id());
    }

    private void process(Lane lane, UUID id) {
        synchronized (this) {
            lane.running = Thread.currentThread();
        }
        try {
            if(loop!=null&&loop.handles(id)){loop.process(id);return;}
            var work = turns.claim(id);
            if (work != null) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                var reply = turns.respond(work);
                turns.complete(work, reply);
            }
        } catch (InterruptedException cancelled) {
            Thread.interrupted();
            if(loop!=null&&loop.handles(id))loop.fail(id,MustStop.NATIVE_INTERRUPTED);
            else turns.fail(id, "PROCESSING_INTERRUPTED");
        } catch (AiProvider.Failure failure) {
            String diagnostic = failure.diagnostic();
            if (diagnostic != null && (diagnostic.length() > 140
                    || !diagnostic.matches("[A-Z][A-Z0-9_]{0,63}(?:@/[A-Za-z0-9_/-]{1,100})?")
                    || ChatText.containsCredential(diagnostic) || dev.jarvis.shared.protocol.ToolCatalog.sensitive(diagnostic)))
                diagnostic = "<redacted>";
            // Use the launcher's persisted diagnostic-event prefix; never persist provider text.
            LOG.info("Semantic turn {} validation code={} diagnostic={}", id, failure.code(), diagnostic);
            if(loop!=null&&loop.handles(id))loop.interruptedStep(id,failure,NativeRecovery.Site.WORKER);
            else turns.fail(id, failure.code(), failure.diagnostic());
        } catch (RuntimeException failure) {
            LOG.warn("AI turn {} could not complete", id);
            if(loop!=null&&loop.handles(id))loop.interruptedStep(id,failure,NativeRecovery.Site.WORKER);
            else turns.fail(id, "AI_PROCESSING_FAILED");
        } finally {
            synchronized (this) {
                lane.running = null;
                lane.active = null;
            }
        }
    }

    @PreDestroy
    synchronized void stop() {
        ready = false;
        regular.executor.shutdownNow();
        control.executor.shutdownNow();
    }
}
