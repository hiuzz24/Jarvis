"""Start or close only the selected blank window in a fresh profile. All navigation belongs to the real Agent."""
import json
import os
from pathlib import Path
import subprocess as sp
import time

from orb_desktop import bound_display, require
from orb_prepare import ROOT
from orb_smartscreen import check


APPS = {
    "edge": (Path("C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"), "--inprivate", "Edge"),
    "brave": (Path("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe"), "--incognito", "Brave"),
}


def browser_args(arm, profile, browsing):
    require(arm in APPS and browsing in ("private", "regular"), "BAD_BROWSER")
    exe, flag, _ = APPS[arm]
    return [str(exe), "--user-data-dir=" + str(profile), "--no-first-run", "--no-default-browser-check",
            flag if browsing == "private" else "--profile-directory=Default", "--window-position=88,112",
            "--window-size=1304,672", "--disable-background-mode", "--new-window", "about:blank"]


def ps(script, env):
    r = sp.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "$ErrorActionPreference='Stop'\n" + script], capture_output=True, text=True, timeout=12, env=env)
    require(r.returncode == 0, "BROWSER_IDENTITY_CHECK_FAILED")
    return r.stdout.strip()


# Only look up the PID returned to our launcher. Never enumerate the user's profiles or web pages.
PROOF = r"""
function Test-LaunchProfile([string[]]$tokens,[string]$profile,[string]$browsing,[string]$app) {
    if($app -cnotin 'brave','msedge' -or -not $profile -or
       $tokens -cnotcontains '--new-window' -or $tokens -cnotcontains 'about:blank'){return $false}
    $roots=@($tokens|Where-Object {$_ -match '^(?:--?|/)user-data-dir(?:=|$)'})
    if($roots.Count -ne 1 -or $roots[0] -cne ('--user-data-dir='+$profile)){return $false}
    $modes=@($tokens|Where-Object {$_ -match '^(?:--?|/)(?:inprivate|incognito|private|guest|profile-directory|app|app-id)(?:=|$)'})
    if($modes.Count -ne 1){return $false}
    if($browsing -ceq 'regular'){return $modes[0] -ceq '--profile-directory=Default'}
    if($browsing -cne 'private'){return $false}
    if($app -ceq 'msedge'){return $modes[0] -ceq '--inprivate'}
    return $modes[0] -ceq '--incognito'
}
$p=Get-Process -Id ([int]$env:WEB_TEST_PID) -ErrorAction Stop
if($p.Path -ne $env:WEB_TEST_EXE){throw 'EXE'}
$c=(Get-CimInstance Win32_Process -Filter ("ProcessId="+$p.Id)).CommandLine
$tokens=$c.Replace('"','').Split(' ')
if(-not (Test-LaunchProfile $tokens $env:WEB_TEST_PROFILE $env:WEB_TEST_BROWSING $env:NEXA_BENCH_BROWSER)){throw 'PROFILE'}
$t=$p.StartTime.ToFileTimeUtc().ToString()
$h=$p.MainWindowHandle.ToInt64().ToString()
if($env:WEB_TEST_TIME -and $env:WEB_TEST_TIME -ne $t){throw 'START'}
if($env:WEB_TEST_HWND -and $env:WEB_TEST_HWND -ne $h){throw 'HWND'}
"""


class ScopedBrowser:
    def __init__(self, live, arm, env, browsing):
        require(arm in APPS and live.parent.parent == ROOT and live == live.resolve(strict=True), "BROWSER_ARM")
        require(browsing in ("regular", "private"), "UNSUPPORTED_BROWSER_MODE")
        self.browsing = browsing
        self.relaunched = False
        exe, private_flag, name = APPS[arm]
        mode = private_flag if browsing == "private" else "--profile-directory=Default"
        require(exe.resolve(strict=True) == exe, "UNEXPECTED_APP_PATH")
        folder = live.parent / ("trial-" + live.parent.name[-12:])
        folder.mkdir()
        require(folder.resolve(strict=True) == folder, "UNEXPECTED_PROFILE_PARENT")
        self.profile = folder / name
        self.arm, self.env, self.live, self.proc = arm, env, live, None
        env.update(WEB_TEST_EXE=str(exe), WEB_TEST_PROFILE=str(self.profile), WEB_TEST_MODE=mode,
                   NEXA_BENCH_BROWSER=exe.stem, WEB_TEST_BROWSING=browsing)

    def _launch(self):
        args = browser_args(self.arm, self.profile, self.browsing)
        self.proc = sp.Popen(args, stdin=sp.DEVNULL, stdout=sp.DEVNULL, stderr=sp.DEVNULL,
                             cwd=self.live, env=self.env)
        self.env["WEB_TEST_PID"] = str(self.proc.pid)

    def _follow_once(self):
        from orb_launch import eligible, follow_startup
        require(eligible(self.arm, self.browsing, self.env, self.relaunched), "BROWSER_EXITED_BEFORE_BIND")
        require(self.profile.resolve() == self.profile, "PROFILE_CHANGED")
        args = browser_args(self.arm, self.profile, self.browsing)
        self.proc, stamp = follow_startup(self.proc, args, self.env, ps)
        self.relaunched = True
        self.env.update(WEB_TEST_PID=str(self.proc.pid), WEB_TEST_TIME=stamp)
        print("VERIFIED_STARTUP_RELAUNCH", flush=True)

    def _unbound_window(self):
        if self.proc.poll() is not None:
            self._follow_once()
        try:
            stamp, handle = ps(PROOF + '"$t $h"', self.env).split()
        except ValueError:
            if self.proc.poll() is None:
                raise
            self._follow_once()
            stamp, handle = ps(PROOF + '"$t $h"', self.env).split()
        require(stamp.isdecimal() and handle.isdecimal() and int(stamp) > 0, "BROWSER_WINDOW_UNAVAILABLE")
        return stamp, handle

    def open(self):
        panel = bound_display(self.arm, self.env)
        require(panel.contains(88, 112, 1304, 672), "EMPTY_BROWSER_WOULD_NOT_FIT")
        require(not os.path.lexists(self.profile) and self.profile.resolve() == self.profile
                and not (self.live / "runtime/stop.request").exists(), "USED_PROFILE")
        self._launch()
        timeout = time.monotonic() + 28
        while time.monotonic() < timeout:
            require(not (self.live / "runtime/stop.request").exists(), "INTERRUPTED")
            stamp, handle = self._unbound_window()
            if int(handle) > 0:
                self.env.update(WEB_TEST_TIME=stamp, WEB_TEST_HWND=handle,
                                NEXA_BENCH_BOUNDARY=f"{self.proc.pid}:{int(stamp)//10000 - 11644473600000}:{handle}")
                break
            time.sleep(.25)
        require(self.env.get("WEB_TEST_HWND") and bound_display(self.arm, self.env) == panel, "BROWSER_WINDOW_UNAVAILABLE")
        if self.arm == "edge":
            state = "UNCONFIRMED"
            while time.monotonic() < timeout:
                require(not (self.live / "runtime/stop.request").exists(), "INTERRUPTED")
                if self.profile.is_dir():
                    state = check(self.profile)
                if state != "UNCONFIRMED":
                    break
                time.sleep(.25)
            print("TRIAL_EDGE_SMARTSCREEN", state, flush=True)
            require(state == "ENABLED", "SMARTSCREEN_" + state)
        proof = {"pid": self.proc.pid, "started": stamp, "hwnd": handle, "mode": self.env["WEB_TEST_MODE"],
                 "browserMode": self.browsing, "startupRelaunch": self.relaunched,
                 "arm": self.arm, "smartScreen": state if self.arm == "edge" else "NOT_EDGE"}
        self.check()
        filename = self.browsing + "-window.json"
        with (self.live / "runtime/evidence" / filename).open("x", encoding="utf-8") as stream:
            json.dump(proof, stream)

    def check(self):
        require(self.proc and self.proc.poll() is None, "BROWSER_WINDOW_EXITED")
        require(self.profile.is_dir() and self.profile.resolve(strict=True) == self.profile
                and str(self.profile) == self.env["WEB_TEST_PROFILE"] and self.browsing == self.env["WEB_TEST_BROWSING"],
                "PROFILE_CHANGED")
        require(ps(PROOF + "'VERIFIED'", self.env) == "VERIFIED", "BROWSER_OWNERSHIP_LOST")
        if self.arm == "edge":
            require(check(self.profile) == "ENABLED", "SMARTSCREEN_CHANGED")

    def close(self):
        if self.proc is None:
            return
        try:
            if not self.relaunched and self.proc.poll() is not None and "WEB_TEST_HWND" not in self.env:
                from orb_launch import eligible
                if eligible(self.arm, self.browsing, self.env, self.relaunched):
                    self._follow_once()
            if self.proc.poll() is None and "WEB_TEST_HWND" in self.env and self.browsing == "regular":
                from orb_blank import discard_blank_dialog
                discard_blank_dialog(self)
            if self.proc.poll() is None:
                # Only the verified profile, window and process. No termination or automatic dialog choices.
                result = ps(PROOF + 'if($h -eq "0"){throw "NO_WINDOW"}; $p.CloseMainWindow()', self.env)
                require(result == "True", "UNCONFIRMED_BROWSER_CLOSE")
                self.proc.wait(timeout=12)
        finally:
            if self.relaunched:
                self.proc.release()


class PrivateBrowser(ScopedBrowser):
    """Compatibility entry for read-only private-window diagnostics."""
    def __init__(self, live, arm, env):
        super().__init__(live, arm, env, "private")
