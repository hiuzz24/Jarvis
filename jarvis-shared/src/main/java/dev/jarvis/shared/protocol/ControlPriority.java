package dev.jarvis.shared.protocol;

import java.util.Comparator;
import java.util.List;

/**
 * The one priority table for signals that can halt or redirect NEXA while it acts. Agent, Server and Orb ask
 * this table instead of deciding on their own (the Orb keeps a TypeScript mirror tested against the same pairs).
 * Lower rank wins: Stop, then the Owner taking over with real mouse/keyboard input, then Pause, then a new
 * command or steering. A weaker signal never downgrades a stronger one; a stronger one always upgrades.
 */
public final class ControlPriority {
    public enum Signal {
        STOP(0, true, false),
        OWNER_TAKEOVER(1, true, false),
        PAUSE(2, true, false),
        NEW_COMMAND(3, false, false),
        STEERING(3, false, false),
        NONE(9, false, true);

        public final int rank;
        /** Input must stop and drain (release keys/buttons) before the signal is acknowledged. */
        public final boolean haltsInput;
        /** Work may continue without a new explicit Owner instruction. */
        public final boolean continuesAutomatically;

        Signal(int rank, boolean haltsInput, boolean continuesAutomatically) {
            this.rank = rank;
            this.haltsInput = haltsInput;
            this.continuesAutomatically = continuesAutomatically;
        }
    }

    private ControlPriority() {}

    /** The signal in force after {@code incoming} arrives while {@code current} holds. Ties keep {@code current}. */
    public static Signal resolve(Signal current, Signal incoming) {
        if (current == null) return incoming == null ? Signal.NONE : incoming;
        if (incoming == null) return current;
        if (incoming.rank < current.rank) return incoming;
        if (incoming.rank > current.rank) return current;
        // Same rank: a later command or steering replaces the earlier one; halting signals stay as they were.
        return current.haltsInput ? current : incoming;
    }

    /** Signals that arrive at the same instant, in any order, resolve to the strongest one (ties by declaration order). */
    public static Signal resolveAll(List<Signal> simultaneous) {
        return simultaneous.stream().filter(java.util.Objects::nonNull)
                .min(Comparator.<Signal>comparingInt(s -> s.rank).thenComparingInt(Enum::ordinal)).orElse(Signal.NONE);
    }

    /** Leaving any halt needs an explicit Owner instruction and a fresh observation; old refs never resume. */
    public static boolean resumeNeedsFreshObservation(Signal from) {
        return from != Signal.NONE;
    }
}
