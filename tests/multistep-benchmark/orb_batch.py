"""A single fresh, owner-confirmed desktop trial. Live entry point, not a scheduler."""
from pathlib import Path
import argparse
import datetime
import json
import os
import subprocess as sp
import sys
import time

from orb_case import save
from orb_desktop import display, require, EXTERNAL_PRIMARY
from orb_prepare import HERE, ROOT, verify_trial, package_for, windows_case, read, supplementary, browser_mode

LEDGER = Path("D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson")
PS = ["powershell.exe", "-NoProfile", "-NonInteractive"]


def latest(path=LEDGER):
    rr = [json.loads(x) for x in path.read_bytes().splitlines()]
    auth = next(x for x in reversed(rr) if x.get("kind") == "authorization_extension")
    require(auth.get("totalCap") == 8000 and auth.get("usedAtAuthorization") == 3462, "UNEXPECTED_LEDGER")
    seq = [row["ordinal"] for row in rr if "ordinal" in row and row["ordinal"] >= 3462]
    require(seq and seq[-1] <= 4662 and seq == list(range(3462, seq[-1]+1)), "BROKEN_QUOTA_SEQUENCE")
    return seq[-1]


def database():
    cmd = ["docker", "inspect", "--format",
           '{{.State.Running}} {{index .Config.Labels "com.docker.compose.project"}} '
           '{{index .Config.Labels "com.docker.compose.service"}} {{json .NetworkSettings.Ports}}',
           "jarvis-postgres-1"]
    proof = sp.run(cmd, capture_output=True, timeout=16, check=True, text=True).stdout.strip().split(" ", 3)
    require(proof[:3] == ["true", "jarvis", "postgres"] and
            json.loads(proof[3]).get("5432/tcp") == [{"HostIp": "127.0.0.1", "HostPort": "15432"}], "WRONG_DB_SERVICE")


def child_environment(live, panel, deadline):
    env = {k: v for k, v in os.environ.items() if not k.startswith(("NEXA_BENCH_", "WEB_TEST_", "SPRING_DATASOURCE"))
           and k not in {"DEEPSEEK_API_KEY", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"}}
    win = Path(env["SYSTEMROOT"]) / "System32/WindowsPowerShell/v1.0/Modules"
    require((win / "Microsoft.PowerShell.Utility/Microsoft.PowerShell.Utility.psd1").is_file(), "PS_MODULES")
    tmp = str(live / "runtime/tmp")
    env.update(panel.env(), NEXA_BENCH_QUIET=live.parent.name, NEXA_BENCH_END=str(deadline),
               PSModulePath=str(win), PYTHONIOENCODING="utf-8", PYTHONDONTWRITEBYTECODE="1",
               TEMP=tmp, TMP=tmp, TMPDIR=tmp)
    return env


def command(live, meta):
    arm = meta["arm"]
    base = [sys.executable, "-B"]
    ev = live / "runtime/evidence"
    if supplementary(meta):
        return base + [str(HERE / "s1_session.py"), str(live)]
    if arm == "stop":
        return base + [str(HERE / "stop-bench.py"), "run", "--live", str(live), "--g4", meta["g4"],
                       "--runs", "1", "--out", str(ev / "stop-row.jsonl")]
    if arm == "windows":
        case = windows_case(meta["case"])
        return base + [str(HERE / "windows-bench.py"), "run", "--live", str(live), "--db", meta["db"],
                       "--only", case["id"], "--runs", "1", "--out", str(ev / "windows-row.jsonl")
                       ] + (["--heldout"] if case.get("heldout") else [])
    require(arm in ("edge", "brave"), "BAD_BROWSER")
    return base + [str(HERE / "web-bench.py"), str(live)]


def verify_profile_check(result, mode):
    require(mode in ("regular", "private"), "UNSUPPORTED_BROWSER_MODE")
    label = mode.upper()
    # Keep a closed set of diagnostic codes. Never put window text / stderr in the proof.
    if result.returncode == 0 and result.stdout.strip() == f"VERIFIED_{label}_WINDOW".encode("ascii"):
        return
    for reason in ("UNEXPECTED_BROWSER", "BROWSER_IDENTITY_CHANGED", "BROWSER_HANDLE_CHANGED",
                   "BROWSER_WINDOW_MISSING", "BROWSER_WINDOW_AMBIGUOUS", "BROWSER_WINDOW_DISABLED",
                   "PRIVATE_CHROME_NOT_CONFIRMED", "REGULAR_CHROME_NOT_CONFIRMED", "MODE_MISMATCH",
                   "OUTSIDE_LAPTOP", "DISPLAY_CHANGED", "UIA_OBSERVER_ERROR"):
        if result.stdout.strip() == (label + "_CHECK_ERROR=" + reason).encode("ascii"):
            raise ValueError(label + "_PROBE_FAILED_" + reason)
    # The PowerShell host can exit before the script returns a recognised
    # status. Keep only the exit code and byte counts, never the text.
    print(label + "_PROBE_EXIT", result.returncode, "stdoutBytes", len(result.stdout),
          "stderrBytes", len(result.stderr or b""), flush=True)
    raise ValueError(label + "_PROBE_FAILED")


def verify_private_check(result):
    verify_profile_check(result, "private")


def booted(log):
    return log.exists() and b"CANDIDATE_1135_READY" in log.read_bytes()


def run(live, until, acknowledged, web_display="laptop"):
    require(acknowledged == "máy yên", "WAIT_FOR_OWNER")
    require(105 < until - time.time() <= 3600, "CONFIRMED_TIME_REQUIRED")
    meta = verify_trial(live)
    s1 = supplementary(meta)
    require(not s1 or web_display == "laptop", "S1_REQUIRES_LAPTOP_AND_STUB")
    arm = meta["arm"]
    _, release = package_for(meta["tag"])
    require(meta["source"] == release["source"], "SOURCE_CHANGED")
    rt = live / "runtime"
    ev = rt / "evidence"
    halt = rt / "stop.request"
    flag = ev / "owner-interrupt.json"
    bootlog = ev / "boot.log"
    panel = display(arm, web_display)
    panel.probe()
    end = until - 25
    env = child_environment(live, panel, end)
    start_count = latest()
    require(arm == "stop" or start_count < 4662, "BUDGET_EXHAUSTED")
    if arm == "windows":
        case = windows_case(meta["case"])
        # The desktop deck launches apps itself; do not prepare the target or read existing documents.
        if any(x["app"] == "Edge" for x in case.get("expect", [])):
            from orb_smartscreen import check_desktop
            require(check_desktop() == "ENABLED", "SMARTSCREEN_NOT_CONFIRMED")
    database()
    check = sp.run(PS + ["-Command", "if(Get-Process -Name JARVIS -EA SilentlyContinue){exit 1};exit 0"],
                   capture_output=True, timeout=8, env=env)
    require(check.returncode == 0, "OTHER_ORB_RUNNING")
    print("BEGIN_5S_THEN_QUIET", live.parent.name, arm, meta["case"], meta["g4"], start_count, flush=True)
    time.sleep(5)
    guard = starter = worker = browser = probe = None
    cleanup = []
    worker_ok = False

    def active():
        require(guard.poll() is None and not halt.exists() and not flag.exists() and time.time() < end, "TRIAL_STOPPED")
        require(starter is None or starter.poll() is None, "RUNTIME_ENDED")

    try:
        with (ev / "guard.log").open("xb") as log:
            guard = sp.Popen([sys.executable, "-B", str(HERE / "orb_guard.py"), str(live)], env=env,
                             stdin=sp.DEVNULL, stdout=log, stderr=sp.STDOUT, cwd=live)
        limit = time.monotonic() + 39
        while not (rt / "guard.ready").is_file():
            active()
            require(time.monotonic() < limit, "QUIET_NOT_CONFIRMED")
            time.sleep(.09)
        active()
        if s1:
            from s1_owned import OwnedProbe
            probe = OwnedProbe(live, meta["case"][3:], env)
            probe.open()
            active()
        if arm in ("brave", "edge"):
            from orb_browser import ScopedBrowser
            browser = ScopedBrowser(live, arm, env, browser_mode(meta))
            browser.open()
        active()
        require(display(arm, web_display) == panel and latest() == start_count, "PRECONDITION_CHANGED")
        with bootlog.open("xb") as log:
            starter = sp.Popen(PS + ["-File", str(rt / "start-1135.ps1")], env=env, cwd=rt,
                               stdin=sp.DEVNULL, stdout=log, stderr=sp.STDOUT)
        limit = time.monotonic() + 110
        while not booted(bootlog):
            active()
            require(time.monotonic() < limit, "STARTUP_TIMEOUT")
            time.sleep(.25)
        for _ in range(50):
            active()
            time.sleep(.1)
        if browser:
            browser.check()
            if browser.browsing == "regular":
                from orb_blank import prepare_regular_blank
                prepare_regular_blank(browser, active)
                active()
            probe_mode = "CheckRegular" if browser.browsing == "regular" else "CheckPrivate"
            check = sp.run(PS + ["-File", str(live / "driver/web-observe.ps1"), probe_mode],
                           capture_output=True, env=env, cwd=live, timeout=20)
            verify_profile_check(check, browser.browsing)
        require(time.time() < end - 50 and display(arm, web_display) == panel and latest() == start_count, "NOT_READY_FOR_INPUT")
        active()
        if probe:
            probe.check()
            active()
        (rt / "driver.ready").touch(exist_ok=False)
        print("ORB_READY", meta["case"], "G4", meta["g4"], flush=True)
        with (ev / "driver.log").open("xb") as log:
            worker = sp.Popen(command(live, meta), env=env, stdin=sp.DEVNULL, stdout=log, stderr=sp.STDOUT, cwd=live)
        while worker.poll() is None:
            active()
            require(not browser or browser.proc.poll() is None, "BROWSER_WINDOW_LOST")
            require(not probe or probe.proc.poll() is None, "PROBE_LOST")
            time.sleep(.1)
        active()
        require(worker.returncode == 0, "MEASUREMENT_FAILED")
        if browser:
            browser.check()
        worker_ok = True
    finally:
        halt.touch()
        if worker and worker.poll() is None:
            try:
                worker.wait(timeout=10)
            except sp.TimeoutExpired:
                # Only the measurement child, never a by-name process or the user's app.
                worker.terminate()
                worker.wait(timeout=5)
        if starter:
            try:
                starter.wait(timeout=47)
                log = bootlog.read_bytes()
                if b"NEW_TRIAL_DATABASE_CREATED" in log and b"NEW_TRIAL_DATABASE_REMOVED" not in log:
                    cleanup.append("DB_NOT_CONFIRMED_DROPPED")
                if b"CANDIDATE_1135_TEARDOWN_DONE" not in log:
                    cleanup.append("TEARDOWN_NOT_CONFIRMED")
            except sp.TimeoutExpired:
                cleanup.append("TEARDOWN_PENDING")
        if browser:
            try:
                browser.close()
            except Exception as issue:
                cleanup.append("BROWSER_CLOSE_" + type(issue).__name__)
        if probe:
            try:
                probe.close()
            except Exception as issue:
                cleanup.append("S1_PROBE_CLOSE_" + type(issue).__name__)
        if guard:
            (rt / "guard.finish").touch()
            guard.wait(timeout=8)
            if guard.returncode != 0:
                cleanup.append("INTERRUPTED")
        final_count = latest()
        sent = 0
        for path in ev.glob("*-timeline.ndjson"):
            sent += sum(1 for row in read(path).splitlines() if row and json.loads(row).get("event") == "SUBMITTED")
        summary = dict(**meta, submittedCommands=sent, ordinalBefore=start_count, ordinalAfter=final_count,
                       requests=final_count-start_count, bRemaining=4662-final_count, cleanup=cleanup,
                       observerReturned=worker_ok, display=web_display, interrupted=flag.exists(), ended=datetime.datetime.now(datetime.timezone.utc).isoformat())
        save(ev / "trial-end.json", summary)
        print("END", arm, meta["case"], "submitted", sent, "observer", worker_ok, "cleanup", cleanup,
              "usage", start_count, "->", final_count, flush=True)
        require(arm != "stop" or final_count == start_count, "UNEXPECTED_STUB_USAGE")
        require(not cleanup and not flag.exists(), "INTERRUPTION_OR_CLEANUP_REQUIRED")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live", type=Path, required=True)
    parser.add_argument("--until", type=float, required=True, help="end of the current Owner-confirmed interval (unix seconds)")
    parser.add_argument("--owner-confirmation", required=True)
    parser.add_argument("--web-display", choices=("laptop", EXTERNAL_PRIMARY), default="laptop",
                        help="Owner-approved external primary for an isolated browser trial only")
    args = parser.parse_args()
    run(args.live, args.until, args.owner_confirmation, args.web_display)
