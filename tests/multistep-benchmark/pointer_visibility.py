"""Read-only timing of the isolated Agent's pointer window. No screen, keys, or cursor recording.

Window state is evidence about presentation, not proof of input or of a user seeing pixels.
A brief appearance can fall between samples. Never fill a missing interval by interpolation.
"""
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
import ctypes as c
from ctypes import wintypes as w
import json
import re
import threading
import time


@dataclass(frozen=True)
class Sample:
    state: str
    passive: bool = False
    topmost: bool = False
    covers_point: bool = False


class Episodes:
    def __init__(self):
        self.events = []
        self.last = None
        self.gap = 0
        self.count = 0
        self.discovered = False
        self.current = None

    def add(self, now, utc, sample):
        if self.last is not None:
            if now < self.last:
                raise ValueError("Clock went backwards")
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
            self.began = now
        event = self.current
        event["visibleSamples"] += 1
        event["spanMs"] = round((now - self.began) * 1000, 3)
        event["passive"] &= sample.passive
        event["topmost"] &= sample.topmost
        event["interceptsPoint"] |= sample.covers_point

    def report(self, outcome):
        return dict(status=outcome, samples=self.count, maxGapMs=round(1000 * self.gap, 3),
                    identified=self.discovered, visibleEpisodes=self.events)


def agent_identity(runtime):
    meta = json.loads((runtime / "candidate-pids.json").read_text(encoding="utf-8-sig"))
    fields = meta["agentPid"], meta["agentStartMs"]
    if any(type(n) is not int or n <= 0 for n in fields) or fields[0] > 0xffffffff:
        raise ValueError("Agent identity unavailable")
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
            raise OSError("No candidate")
        self.previous = None
        self.window = None
        try:
            stamps = [w.FILETIME() for _ in range(4)]
            if not start(self.proc, *[c.byref(t) for t in stamps]):
                raise OSError("Cannot identify Agent")
            ticks = stamps[0].dwLowDateTime + (stamps[0].dwHighDateTime << 32)
            if ticks // 10000 - 11644473600000 != start_ms:
                raise ValueError("Process changed")
            self.previous = self.dpi(-4)
            if not self.previous:
                raise OSError("DPI context unavailable")
        except Exception:
            self.close()
            raise

    def close(self):
        if self.previous:
            self.dpi(self.previous)
        self.release(self.proc)

    def sample(self):
        if self.alive(self.proc, 0) != 258:  # WAIT_TIMEOUT
            raise OSError("Agent ended")
        h = self.window or self.find(None, "NEXA pointer feedback")
        if not h:
            return Sample("absent")
        actual = w.DWORD()
        if not self.owner(h, c.byref(actual)) or actual.value != self.pid:
            raise ValueError("Different window process")
        label = c.create_unicode_buffer(64)
        if not self.kind(h, label, len(label)) or not re.fullmatch("NexaPointer_[a-f0-9]{32}", label.value):
            raise ValueError("Different window class")
        self.window = h
        if not self.visible(h):
            return Sample("hidden")
        b = w.RECT()
        if not self.rect(h, c.byref(b)) or b.right <= b.left or b.bottom <= b.top:
            raise OSError("No rectangle")
        styles = self.style(h, -20)
        passive = ((styles & 0x080800A0) == 0x080800A0 and not self.enabled(h) and self.foreground() != h)
        hit = self.hit(w.POINT(b.left + 16, b.top + 16))
        if not hit:
            raise OSError("No hit witness")
        if not self.visible(h):
            return Sample("hidden")
        return Sample("visible", passive, bool(styles & 8), hit == h)


def monitor(runtime, done, file, reader=OwnWindow):
    """Side-channel observation only. Does not write to the driver's stop or receipt files."""
    obs = Episodes()
    status = "UNAVAILABLE"
    try:
        source = reader(*agent_identity(runtime))
        try:
            while not done.is_set():
                sample = source.sample()
                obs.add(time.perf_counter(), datetime.now(timezone.utc).isoformat(), sample)
                if done.wait(.015):
                    break
            status = "OBSERVED" if obs.count else "NO_SAMPLES"
        finally:
            source.close()
    except (ValueError, OSError, KeyError, TypeError):
        status = "UNAVAILABLE"
    with file.open("x", encoding="utf-8") as out:
        json.dump(obs.report(status), out, allow_nan=False)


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
