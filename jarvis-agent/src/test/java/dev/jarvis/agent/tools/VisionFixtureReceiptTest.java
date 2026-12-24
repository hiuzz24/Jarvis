package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.VisionObservation.Binding;
import dev.jarvis.agent.tools.VisionPreflight.Challenge;
import dev.jarvis.agent.tools.VisionPreflightTest.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

/** Test-only counter with a deterministic event loop. No user input, OS, or browser interface. */
class VisionFixtureReceiptTest {
    private enum Action { INCREMENT_FIXTURE_ONCE }
    private enum Outcome { STOPPED, SENT, VERIFIED, FAILED, UNKNOWN }
    private enum Scenario { DELAYED, NO_CHANGE, LOST_RECEIPT, STALE, LATE, OTHER_ELEMENT,
        OTHER_SESSION, OTHER_REQUEST, EXTRA_INCREMENT, CANCEL, REVOCATION, NO_ACK }

    private record Request(UUID id, Challenge preview, Action action, int baseline, int expected) {}
    private record Receipt(UUID requestId, Binding binding, String element, long at, int value) {}

    private static final class Counter {
        int value;
        int dispatches;
        long due;
        Request queued;
        Receipt last;

        // Sending only schedules an event. It cannot return a success receipt.
        void enqueue(Request request, long now, int delay) {
            dispatches++;
            queued = request;
            due = now + delay;
        }

        void tick(long now, Scenario scenario) {
            if (queued == null || now < due) return;
            var request = queued;
            queued = null;
            if (scenario == Scenario.NO_CHANGE) return;
            var target = request.preview().binding();
            var element = request.preview().elementId();
            if (scenario == Scenario.OTHER_SESSION)
                target = new Binding(target.owner(), target.device(), UUID.randomUUID(), target.window(), target.tab());
            if (scenario == Scenario.OTHER_ELEMENT) element = "other";
            if (scenario != Scenario.OTHER_ELEMENT && scenario != Scenario.OTHER_SESSION) value++;
            if (scenario == Scenario.EXTRA_INCREMENT) value++;
            if (scenario == Scenario.LOST_RECEIPT) return;
            last = new Receipt(scenario == Scenario.OTHER_REQUEST ? UUID.randomUUID() : request.id(), target,
                    element, scenario == Scenario.STALE ? 0 : now, value);
        }
    }

    private static final class Trial {
        final Fixture source = new Fixture();
        final Counter counter = new Counter();
        final VisionPreflight review;
        final Request request;
        // Independent, synthetic Owner decision. Preview verification never grants an increment.
        final AtomicReference<Request> approval = new AtomicReference<>();
        final AtomicBoolean closed = new AtomicBoolean();
        long sentAt;
        Outcome status = Outcome.STOPPED;

        Trial(int initial) {
            counter.value = initial;
            review = source.preview();
            source.approved = review.challenge();
            request = new Request(UUID.randomUUID(), review.challenge(), Action.INCREMENT_FIXTURE_ONCE,
                    counter.value, counter.value + 1);
        }

        boolean send(int delay) { return send(delay, true); }

        boolean send(int delay, boolean acknowledged) {
            if (!closed.compareAndSet(false, true) || !request.equals(approval.getAndSet(null))
                    || !review.verifyOnce() || !source.live().matches(request.preview().binding())
                    || counter.value != request.baseline()) return false;
            sentAt = source.monotonicMillis();
            counter.enqueue(request, sentAt, delay);
            status = Outcome.SENT;
            return acknowledged;
        }

        Outcome observe(Scenario scenario) {
            if (status != Outcome.SENT) return status;
            // Poll only. Never issue another operation on a missed acknowledgement or deadline.
            for (int step = 1; step <= 10; step++) {
                source.now += 10;
                if (scenario == Scenario.REVOCATION) source.fault = "revoked";
                var expected = request.preview();
                if (scenario == Scenario.CANCEL || !source.live().matches(expected.binding()))
                    return status = Outcome.UNKNOWN;
                counter.tick(source.now, scenario);
                Receipt observed = counter.last;
                if (observed == null || observed.at() <= sentAt || observed.at() > source.now) continue;
                if (!request.id().equals(observed.requestId()) || !expected.binding().equals(observed.binding())
                        || !expected.elementId().equals(observed.element()) || observed.value() != request.expected()
                        || counter.value != request.expected()) return status = Outcome.FAILED;
                return status = Outcome.VERIFIED;
            }
            return status = Outcome.UNKNOWN;
        }
    }

    @Test void oneUseEvenWhenRacingAndReceiptArrivesLater() {
        var trial = new Trial(23);
        trial.approval.set(trial.request);
        assertEquals(1, IntStream.range(0, 12).parallel().filter(i -> trial.send(40)).count());
        assertEquals(Outcome.SENT, trial.status);
        assertEquals(23, trial.counter.value);
        assertNull(trial.counter.last);
        assertEquals(Outcome.VERIFIED, trial.observe(Scenario.DELAYED));
        assertEquals(24, trial.counter.value);
        assertEquals(1, trial.counter.dispatches);
    }

    @ParameterizedTest
    @ValueSource(strings = {"denied", "otherApproval", "otherPreview", "changedBaseline", "overlay",
            "revoked", "timeout", "differentButton", "cancelDuringHit", "session", "pid", "image"})
    void noDispatchWithoutBothApprovalsAndFreshState(String reason) {
        var trial = new Trial(11);
        trial.approval.set(trial.request);
        switch (reason) {
            case "denied" -> trial.approval.set(null);
            case "otherApproval" -> trial.approval.set(new Trial(11).request);
            case "otherPreview" -> trial.source.approved = new Trial(11).review.challenge();
            case "changedBaseline" -> trial.counter.value++;
            default -> trial.source.fault = reason;
        }
        assertFalse(trial.send(10));
        assertEquals(Outcome.STOPPED, trial.status);
        assertFalse(trial.send(10));
        assertEquals(0, trial.counter.dispatches);
    }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void requiresIndependentTransitionAndMatchingReceipt(Scenario scenario) {
        var trial = new Trial(7);
        trial.approval.set(trial.request);
        boolean ack = scenario != Scenario.NO_ACK;
        assertEquals(ack, trial.send(scenario == Scenario.LATE ? 110 : 30, ack));
        assertEquals(Outcome.SENT, trial.status);
        Outcome expected = switch (scenario) {
            case DELAYED, NO_ACK -> Outcome.VERIFIED;
            case OTHER_SESSION, OTHER_ELEMENT, OTHER_REQUEST, EXTRA_INCREMENT -> Outcome.FAILED;
            default -> Outcome.UNKNOWN;
        };
        assertEquals(expected, trial.observe(scenario));
        trial.counter.tick(trial.source.now + 1_000, scenario);
        assertEquals(expected, trial.observe(scenario));
        assertFalse(trial.send(10));
        assertEquals(1, trial.counter.dispatches);
    }
}
