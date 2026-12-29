"""Read-only timing of the isolated Agent's pointer window. No screen, keys, or cursor recording.

Window state is evidence about presentation, not proof of input or of a user seeing pixels.
A brief appearance can fall between samples. Never fill a missing interval by interpolation.
"""
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from enum import Enum, auto
import ctypes as c
from ctypes import wintypes as w
import json
import re
import threading
import time


class ObservationGap(Enum):
    """Only these fixed codes can enter the evidence. Never export exception text."""
    AGENT_EXITED = auto()
    PROCESS_CHECK_FAILED = auto()
    CLOCK_REGRESSION = auto()
    INVALID_IDENTITY = auto()
    PROCESS_OPEN_FAILED = auto()
    START_TIME_UNAVAILABLE = auto()
    PROCESS_CHANGED = auto()
    DPI_CONTEXT_UNAVAILABLE = auto()
    WINDOW_OWNER_UNAVAILABLE = auto()
    WINDOW_OWNER_CHANGED = auto()
    WINDOW_CLASS_CHANGED = auto()
    RECTANGLE_UNAVAILABLE = auto()
    NO_HIT_WITNESS = auto()


@dataclass(frozen=True)
class Sample:
    state: str
    passive: bool = False
    topmost: bool = False
    covers_point: bool = False


class Episodes:
    def __init__(self):
        self.events = []
        self.topmost_counts = []
        self.last = None
        self.gap = 0
        self.count = 0
        self.discovered = False
        self.current = None

    def add(self, now, utc, sample):
        if self.last is not None:
            if now < self.last:
                raise ValueError(ObservationGap.CLOCK_REGRESSION)
            self.gap = max(self.gap, now - self.last)
        self.last = now
        self.count += 1
        if sample.state in ("hidden", "visible"):
            self.discovered = True
        if sample.state != "visible":
            self.current = None
            return
        if self.current is None:
            self.current = dict(firstUtc=utc, visibleSamples=0, spanMs=0,
                                passive=True, topmost=True, interceptsPoint=False)
            self.events.append(self.current)
            self.topmost_counts.append(0)
            self.began = now
        event = self.current
        event["visibleSamples"] += 1
        event["spanMs"] = round((now - self.began) * 1000, 3)
        event["passive"] &= sample.passive
        event["topmost"] &= sample.topmost
        self.topmost_counts[-1] += int(sample.topmost)
        event["interceptsPoint"] |= sample.covers_point

    def report(self, outcome):
        return dict(status=outcome, samples=self.count, maxGapMs=round(1000 * self.gap, 3),
                    identified=self.discovered, visibleEpisodes=self.events,
                    topmostSampleCounts=self.topmost_counts)


def agent_identity(runtime):
    meta = json.loads((runtime / "candidate-pids.json").read_text(encoding="utf-8-sig"))
    fields = meta["agentPid"], meta["agentStartMs"]
    if any(type(n) is not int or n <= 0 for n in fields) or fields[0] > 0xffffffff:
        raise ValueError(ObservationGap.INVALID_IDENTITY)
    return fields


def bind(lib, name, result, *params):
    f = getattr(lib, name)
    f.argtypes, f.restype = params, result
    return f


class OwnWindow:
    """Only inspect an exact process epoch and the Agent's display-only native class."""
    def __init__(self, pid, start_ms):
        u = c.WinDLL("user32", use_last_error=True)
        k = c.WinDLL("kernel32", use_last_error=True)
        self.pid = pid
        self.find = bind(u, "FindWindowW", w.HWND, w.LPCWSTR, w.LPCWSTR)
        self.owner = bind(u, "GetWindowThreadProcessId", w.DWORD, w.HWND, c.POINTER(w.DWORD))
        self.kind = bind(u, "GetClassNameW", c.c_int, w.HWND, w.LPWSTR, c.c_int)
        self.visible = bind(u, "IsWindowVisible", w.BOOL, w.HWND)
        self.enabled = bind(u, "IsWindowEnabled", w.BOOL, w.HWND)
        self.style = bind(u, "GetWindowLongW", w.LONG, w.HWND, c.c_int)
        self.foreground = bind(u, "GetForegroundWindow", w.HWND)
        self.hit = bind(u, "WindowFromPoint", w.HWND, w.POINT)
        self.rect = bind(u, "GetWindowRect", w.BOOL, w.HWND, c.POINTER(w.RECT))
        self.dpi = bind(u, "SetThreadDpiAwarenessContext", w.HANDLE, w.HANDLE)
        self.alive = bind(k, "WaitForSingleObject", w.DWORD, w.HANDLE, w.DWORD)
        self.release = bind(k, "CloseHandle", w.BOOL, w.HANDLE)
        start = bind(k, "GetProcessTimes", w.BOOL, w.HANDLE, *([c.POINTER(w.FILETIME)] * 4))
        self.proc = bind(k, "OpenProcess", w.HANDLE, w.DWORD, w.BOOL, w.DWORD)(
            0x1000 | 0x100000, False, pid)  # Query limited information and wait only.
        if not self.proc:
            raise OSError(ObservationGap.PROCESS_OPEN_FAILED)
        self.previous = None
        self.window = None
        try:
            stamps = [w.FILETIME() for _ in range(4)]
            if not start(self.proc, *[c.byref(t) for t in stamps]):
                raise OSError(ObservationGap.START_TIME_UNAVAILABLE)
            ticks = stamps[0].dwLowDateTime + (stamps[0].dwHighDateTime << 32)
            if ticks // 10000 - 11644473600000 != start_ms:
                raise ValueError(ObservationGap.PROCESS_CHANGED)
            self.previous = self.dpi(-4)
            if not self.previous:
                raise OSError(ObservationGap.DPI_CONTEXT_UNAVAILABLE)
        except Exception:
            self.close()
            raise

    def close(self):
        if self.previous:
            self.dpi(self.previous)
        self.release(self.proc)

    def sample(self):
        wait = self.alive(self.proc, 0)
        if wait != 258:  # WAIT_TIMEOUT
            raise OSError(ObservationGap.AGENT_EXITED if wait == 0 else ObservationGap.PROCESS_CHECK_FAILED)
        h = self.window or self.find(None, "NEXA pointer feedback")
        if not h:
            return Sample("absent")
        actual = w.DWORD()
        # A dead handle cannot establish that another process owns the window.
        # In either case stop observing it, never switch to a replacement.
        if not self.owner(h, c.byref(actual)) or not actual.value:
            raise ValueError(ObservationGap.WINDOW_OWNER_UNAVAILABLE)
        if actual.value != self.pid:
            raise ValueError(ObservationGap.WINDOW_OWNER_CHANGED)
        label = c.create_unicode_buffer(64)
        if not self.kind(h, label, len(label)) or not re.fullmatch("NexaPointer_[a-f0-9]{32}", label.value):
            raise ValueError(ObservationGap.WINDOW_CLASS_CHANGED)
        self.window = h
        if not self.visible(h):
            return Sample("hidden")
        b = w.RECT()
        if not self.rect(h, c.byref(b)) or b.right <= b.left or b.bottom <= b.top:
            raise OSError(ObservationGap.RECTANGLE_UNAVAILABLE)
        styles = self.style(h, -20)
        passive = ((styles & 0x080800A0) == 0x080800A0 and not self.enabled(h) and self.foreground() != h)
        hit = self.hit(w.POINT(b.left + 16, b.top + 16))
        if not hit:
            raise OSError(ObservationGap.NO_HIT_WITNESS)
        if not self.visible(h):
            return Sample("hidden")
        return Sample("visible", passive, bool(styles & 8), hit == h)


def regular_identity(runtime):
    """The launcher supplies the exact process epoch and HWND, never a title match."""
    root = Path(runtime)
    ticket = root / "evidence" / "regular-window.json"
    if not ticket.exists():
        return None
    meta = json.loads((root.parent / "trial.json").read_text(encoding="utf-8-sig"))
    proof = json.loads(ticket.read_text(encoding="utf-8-sig"))
    if not (meta.get("browserMode") == proof.get("browserMode") == "regular" and
            proof.get("arm") in ("brave", "edge") and proof["arm"] == meta["arm"] and
            proof.get("mode") == "--profile-directory=Default"):
        raise ValueError(ObservationGap.INVALID_IDENTITY)
    fields = [proof[k] for k in ("pid", "started", "hwnd")]
    if any(not re.fullmatch("[1-9][0-9]{0,18}", str(field)) for field in fields):
        raise ValueError(ObservationGap.INVALID_IDENTITY)
    return tuple(map(int, fields))


def relative_order(marker, browser, ordered):
    """Only compare these two HWNDs. Missing either is not evidence of order."""
    if not marker or not browser or marker == browser:
        return "unknown"
    first = None
    for h in ordered:
        if h in (marker, browser):
            if first is None:
                first = h
            elif first != h:
                return "above" if first == marker else "below"
    return "unknown"


class BrowserOverlap:
    """Count relative Z order while marker and test browser overlap. No image or position log."""
    def __init__(self, identity, observer):
        self.pid, self.created, self.browser = identity
        self.observer = observer
        self.counts = dict(above=0, below=0, outside=0, unknown=0)
        self.next = 0
        self.callback = c.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
        self.windows = bind(c.WinDLL("user32"), "EnumWindows", w.BOOL, self.callback, w.LPARAM)
        kernel = c.WinDLL("kernel32")
        self.times = bind(kernel, "GetProcessTimes", w.BOOL, w.HANDLE, *([c.POINTER(w.FILETIME)] * 4))
        self.handle = bind(kernel, "OpenProcess", w.HANDLE, w.DWORD, w.BOOL, w.DWORD)(
            0x1000 | 0x100000, False, self.pid)

    def close(self):
        if self.handle:
            self.observer.release(self.handle)
            self.handle = None

    def valid_browser(self):
        if not self.handle or self.observer.alive(self.handle, 0) != 258:
            return False
        stamps = [w.FILETIME() for _ in range(4)]
        pid = w.DWORD()
        return (self.times(self.handle, *[c.byref(t) for t in stamps])
                and (stamps[0].dwLowDateTime + (stamps[0].dwHighDateTime << 32)) == self.created
                and self.observer.owner(self.browser, c.byref(pid)) and pid.value == self.pid
                and self.observer.visible(self.browser))

    def compare(self, marker):
        if not self.valid_browser():
            return "unknown"
        a, b = w.RECT(), w.RECT()
        if not self.observer.rect(marker, c.byref(a)) or not self.observer.rect(self.browser, c.byref(b)):
            return "unknown"
        if a.left >= a.right or a.top >= a.bottom or b.left >= b.right or b.top >= b.bottom:
            return "unknown"
        if a.right <= b.left or b.right <= a.left or a.bottom <= b.top or b.bottom <= a.top:
            return "outside"
        pair = []

        @self.callback
        def visit(h, _):
            if h == self.browser or h == marker:
                pair.append(h)
            return len(pair) < 2

        self.windows(visit, 0)
        actual = w.DWORD()
        if not self.valid_browser() or not self.observer.visible(marker) or not (
                self.observer.owner(marker, c.byref(actual)) and actual.value == self.observer.pid):
            return "unknown"
        return relative_order(marker, self.browser, pair)

    def note(self, now):
        if now < self.next:
            return
        self.next = now + .125
        self.counts[self.compare(self.observer.window)] += 1


def monitor(runtime, done, file, reader=OwnWindow):
    """Side-channel observation only. Does not write to the driver's stop or receipt files."""
    obs = Episodes()
    status = "UNAVAILABLE"
    reason = None
    overlap = None
    try:
        source = reader(*agent_identity(runtime))
        try:
            identity = regular_identity(runtime)
            if identity:
                overlap = BrowserOverlap(identity, source)
            while not done.is_set():
                sample = source.sample()
                now = time.perf_counter()
                obs.add(now, datetime.now(timezone.utc).isoformat(), sample)
                if overlap is not None and sample.state == "visible":
                    overlap.note(now)
                if done.wait(.015):
                    break
            status = "OBSERVED" if obs.count else "NO_SAMPLES"
        finally:
            if overlap is not None:
                overlap.close()
            source.close()
    except (ValueError, OSError, KeyError, TypeError) as exc:
        status = "UNAVAILABLE"
        reason = exc.args[0].name if len(exc.args) == 1 and isinstance(exc.args[0], ObservationGap) else "UNCLASSIFIED"
    result = obs.report(status)
    if overlap is not None:
        result["regularBrowserOrder"] = overlap.counts
    if reason is not None:
        result["reason"] = reason
        # Context for teardown races only. A stop file does not identify who stopped the run.
        try:
            result["stopFileAtReport"] = (Path(runtime) / "stop.request").is_file()
        except OSError:
            result["stopFileAtReport"] = None
    with file.open("x", encoding="utf-8") as out:
        json.dump(result, out, allow_nan=False)


class PointerWatch:
    def __init__(self, runtime, case):
        runtime = Path(runtime)
        if not re.fullmatch("[a-z][a-z0-9_-]{0,39}", case):
            raise ValueError("Invalid case identifier")
        path = runtime / "evidence" / (case + "-pointer-windows.json")
        if path.exists():
            raise FileExistsError(path)
        self.done = threading.Event()
        self.thread = threading.Thread(target=monitor, args=(runtime, self.done, path), daemon=True)

    def start(self):
        self.thread.start()

    def finish(self):
        self.done.set()
        self.thread.join(1)
