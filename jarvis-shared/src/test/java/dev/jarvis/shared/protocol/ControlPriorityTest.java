package dev.jarvis.shared.protocol;

import dev.jarvis.shared.protocol.ControlPriority.Signal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ControlPriorityTest {
    @Test
    void everyOrderedPairResolvesToTheStrongerSignal() {
        for (var current : Signal.values()) {
            for (var incoming : Signal.values()) {
                var winner = ControlPriority.resolve(current, incoming);
                assertTrue(winner.rank <= Math.min(current.rank, incoming.rank), current + "+" + incoming);
                if (current.rank != incoming.rank) {
                    assertEquals(current.rank < incoming.rank ? current : incoming, winner, current + "+" + incoming);
                }
            }
        }
        assertEquals(Signal.STOP, ControlPriority.resolve(Signal.OWNER_TAKEOVER, Signal.STOP), "an Orb Stop after a click upgrades the yield");
        assertEquals(Signal.STOP, ControlPriority.resolve(Signal.STOP, Signal.OWNER_TAKEOVER), "a later click never downgrades Stop");
        assertEquals(Signal.PAUSE, ControlPriority.resolve(Signal.PAUSE, Signal.NEW_COMMAND), "a new command does not end a pause");
        assertEquals(Signal.STEERING, ControlPriority.resolve(Signal.NEW_COMMAND, Signal.STEERING), "later steering replaces a command");
    }

    @Test
    void simultaneousSignalsIgnoreArrivalOrder() {
        var all = new ArrayList<>(List.of(Signal.values()));
        for (int i = 0; i < 20; i++) {
            Collections.shuffle(all);
            assertEquals(Signal.STOP, ControlPriority.resolveAll(all));
            for (int a = 0; a < all.size(); a++)
                for (int b = 0; b < all.size(); b++) {
                    var pair = List.of(all.get(a), all.get(b));
                    assertEquals(ControlPriority.resolveAll(pair), ControlPriority.resolveAll(List.of(pair.get(1), pair.get(0))));
                }
        }
        assertEquals(Signal.NONE, ControlPriority.resolveAll(List.of()));
    }

    @Test
    void haltsNeverResumeOnTheirOwn() {
        for (var s : Signal.values()) {
            if (s.haltsInput) assertFalse(s.continuesAutomatically, s.name());
            assertEquals(s != Signal.NONE, ControlPriority.resumeNeedsFreshObservation(s));
        }
    }
}
