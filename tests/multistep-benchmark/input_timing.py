"""Classify physical hook messages separately from the timing diagnostics.

Raw input handles are diagnostic only. A precision touchpad may have a
zero handle. Never infer intent from proximity to an injected event.
"""

from collections import deque


def tick_delta(tick, reference):
    """Signed millisecond distance across a Win32 DWORD wrap."""
    return ((tick - reference + 0x80000000) & 0xffffffff) - 0x80000000


class OwnerInput:
    """Owner policy for ordinary mouse motion, vertical and horizontal scroll."""

    def __init__(self):
        self.stop = False
        # A second hook may arrive between GetLastInputInfo and pumping messages.
        # Retain only exact recent ticks, never keys, button numbers or coordinates.
        self._passive = deque(maxlen=64)

    def record(self, keyboard, message, tick):
        """Called for non-injected input only. Press, key and unknown signals win."""
        if not keyboard and message in (0x0200, 0x020A, 0x020E):
            self._passive.append(tick)
            return False
        self.stop = True
        return True

    def explains(self, tick):
        return not self.stop and tick in self._passive

    def can_restore(self):
        return not self.stop and not self._passive


class InterruptionTiming:
    """Short bounded history. No keys, positions, button values or device IDs."""

    def __init__(self):
        self._recent = deque(maxlen=256)
        self._first = None
        self._nearest = {}
        self._counts = {}

    def _match(self, kind, tick):
        reference, source = self._first
        if not kind.startswith(source + "_"):
            return
        delta = tick_delta(tick, reference)
        if abs(delta) > 50:
            return
        self._counts[kind] = self._counts.get(kind, 0) + 1
        existing = self._nearest.get(kind)
        if existing is None or abs(delta) < abs(existing):
            self._nearest[kind] = delta

    def _sample(self, kind, tick):
        if self._first is None:
            self._recent.append((kind, tick))
        else:
            self._match(kind, tick)

    def raw(self, keyboard, has_handle, tick):
        kind = "keyboard" if keyboard else "pointer"
        self._sample(kind + ("_raw_handle" if has_handle else "_raw_zero"), tick)

    def hook(self, keyboard, injected, tagged, tick):
        kind = "keyboard" if keyboard else "pointer"
        if injected:
            self._sample(kind + ("_injected_tagged" if tagged else "_injected_other"), tick)
        elif self._first is None:
            self._first = (tick, kind)
            for item in self._recent:
                self._match(*item)
            self._recent.clear()

    def report(self):
        if self._first is None:
            return {}
        return {"firstSignal": self._first[1], "nearestDeltaMs": dict(self._nearest),
                "nearbyCounts": dict(self._counts), "origin": "UNDETERMINED"}
