package dev.jarvis.server.chat;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
class AiWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AiWorker.class);
    private final ChatStore store;
    private final AiTurns turns;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("jarvis-ai").factory());
    private volatile boolean ready;
    private UUID active;
    private Thread running;

    AiWorker(ChatStore store, AiTurns turns) {
        this.store = store;
        this.turns = turns;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        store.running().forEach(id -> turns.fail(id, "SERVER_RESTARTED"));
        ready = true;
    }

    @Scheduled(fixedDelay = 400)
    void tick() {
        if (ready) {
            store.completedTools().forEach(turns::reconcile);
            scheduleNext();
        }
    }

    private synchronized void scheduleNext() {
        if (!ready || active != null) {
            return;
        }
        // A previous worker that lost database access may have left a RUNNING row.
        store.running().forEach(id -> turns.fail(id, "PROCESSING_INTERRUPTED"));
        store.next().ifPresent(id -> {
            active = id;
            executor.execute(() -> process(id));
        });
    }

    synchronized void interrupt(UUID id) {
        if (id.equals(active) && running != null) {
            running.interrupt();
        }
    }

    private void process(UUID id) {
        synchronized (this) {
            running = Thread.currentThread();
        }
        try {
            var work = turns.claim(id);
            if (work != null) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                var reply = turns.respond(work);
                turns.complete(work, reply);
            }
        } catch (InterruptedException cancelled) {
            Thread.interrupted();
            turns.fail(id, "PROCESSING_INTERRUPTED");
        } catch (AiProvider.Failure failure) {
            LOG.info("AI turn {} rejected code={} diagnostic={}", id, failure.code(), failure.diagnostic());
            turns.fail(id, failure.code());
        } catch (RuntimeException failure) {
            LOG.warn("AI turn {} could not complete", id);
            turns.fail(id, "AI_PROCESSING_FAILED");
        } finally {
            synchronized (this) {
                running = null;
                active = null;
            }
        }
    }

    @PreDestroy
    synchronized void stop() {
        ready = false;
        executor.shutdownNow();
    }
}
