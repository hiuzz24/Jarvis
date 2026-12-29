"""Verify an isolated browser's direct startup relaunch, before binding any window."""
import ctypes as c
from ctypes import wintypes as wt
import json
import os
from pathlib import Path
import subprocess as sp

from orb_desktop import require


# Restrict the OS query itself to direct children of the launcher. No window names or page text.
CHILDREN = r"""
$children=@(Get-CimInstance Win32_Process -Filter ("ParentProcessId="+[int]$env:WEB_TEST_PID) |
    Where-Object {$_.ExecutablePath -ieq $env:WEB_TEST_EXE -and $_.CommandLine -and
        $_.CommandLine.Contains($env:WEB_TEST_PROFILE) -and $_.CommandLine -notmatch '(?:^|\s)--type='} |
    ForEach-Object {
        $candidate=Get-Process -Id $_.ProcessId -ErrorAction Stop
        if($candidate.Path -ine $env:WEB_TEST_EXE){throw 'BROWSER_EXECUTABLE_CHANGED'}
        [PSCustomObject]@{pid=$candidate.Id;parent=$_.ParentProcessId;path=$candidate.Path;
            created=$candidate.StartTime.ToFileTimeUtc().ToString();line=$_.CommandLine}
    })
ConvertTo-Json -InputObject $children -Depth 2 -Compress
"""


def kernel_fn(name, result, *args):
    fn = getattr(c.WinDLL("kernel32", use_last_error=True), name)
    fn.argtypes, fn.restype = args, result
    return fn


def process_times(handle):
    get = kernel_fn("GetProcessTimes", wt.BOOL, wt.HANDLE, *([c.POINTER(wt.FILETIME)] * 4))
    stamps = [wt.FILETIME() for _ in range(4)]
    require(get(int(handle), *[c.byref(v) for v in stamps]), "BROWSER_TIMES_UNAVAILABLE")
    return tuple((v.dwHighDateTime << 32) + v.dwLowDateTime for v in stamps[:2])


def windows_arguments(line):
    parse = c.WinDLL("shell32", use_last_error=True).CommandLineToArgvW
    parse.argtypes = [wt.LPCWSTR, c.POINTER(c.c_int)]
    parse.restype = c.POINTER(wt.LPWSTR)
    count = c.c_int()
    values = parse(line, c.byref(count))
    require(bool(values), "BROWSER_ARGS_UNAVAILABLE")
    try:
        return list(values[:count.value])
    finally:
        kernel_fn("LocalFree", wt.HANDLE, wt.HANDLE)(values)


def startup_identity(parent, times, expected, candidates, parse=windows_arguments):
    """Never use a profile substring, matching title or app name as proof."""
    require(len(candidates) == 1, "BROWSER_RELAUNCH_NOT_UNIQUE")
    row = candidates[0]
    pid, created = int(row["pid"]), int(row["created"])
    born, exited = times
    require(parent > 0 and pid > 0 and pid != parent and int(row["parent"]) == parent
            and 0 < born <= created <= exited, "BROWSER_RELAUNCH_UNBOUND")
    args = parse(row["line"])
    require(args and Path(row["path"]) == Path(expected[0]) == Path(args[0]), "BROWSER_RELAUNCH_EXECUTABLE")
    # The additional marker is observed, never passed by the harness.
    marker = "--edge-skip-compat-layer-relaunch"
    require(args.count(marker) == 1 and [v for v in args[1:] if v != marker] == expected[1:],
            "BROWSER_RELAUNCH_FLAGS")
    return pid, created


class StartedProcess:
    """Only wait and query on the exact verified process instance. No termination rights."""
    def __init__(self, pid, created):
        self.pid = pid
        self.handle = kernel_fn("OpenProcess", wt.HANDLE, wt.DWORD, wt.BOOL, wt.DWORD)(
            0x00100000 | 0x1000, False, pid)
        require(self.handle, "BROWSER_RELAUNCH_NO_HANDLE")
        try:
            self.wait_once = kernel_fn("WaitForSingleObject", wt.DWORD, wt.HANDLE, wt.DWORD)
            require(process_times(self.handle) == (created, 0) and self.poll() is None,
                    "BROWSER_RELAUNCH_CHANGED")
        except BaseException:
            self.release()
            raise

    def poll(self):
        status = self.wait_once(self.handle, 0)
        require(status in (0, 258), "BROWSER_RELAUNCH_WAIT")
        return None if status == 258 else 0

    def wait(self, timeout):
        status = self.wait_once(self.handle, int(1000 * timeout))
        if status == 258:
            raise sp.TimeoutExpired("isolated browser", timeout)
        require(status == 0, "BROWSER_RELAUNCH_WAIT")

    def release(self):
        if self.handle:
            kernel_fn("CloseHandle", wt.BOOL, wt.HANDLE)(self.handle)
            self.handle = None


def eligible(arm, browsing, env, already):
    return (os.name == "nt" and arm == "edge" and browsing == "regular" and not already
            and not any(k in env for k in ("WEB_TEST_HWND", "WEB_TEST_TIME", "NEXA_BENCH_BOUNDARY")))


def follow_startup(launcher, expected, env, ps):
    require(launcher.poll() is not None and str(launcher.pid) == env["WEB_TEST_PID"],
            "BROWSER_LAUNCHER_STILL_RUNNING")
    times = process_times(launcher._handle)
    rows = json.loads(ps(CHILDREN, env))
    require(isinstance(rows, list), "BROWSER_RELAUNCH_METADATA")
    pid, created = startup_identity(launcher.pid, times, expected, rows)
    return StartedProcess(pid, created), str(created)
