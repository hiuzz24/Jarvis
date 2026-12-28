"""Driver for a single prepared candidate run. Only the claimed Orb may receive input."""
import json
import os
from pathlib import Path
import re
import subprocess as sp
import sys
import time
from uuid import UUID

from orb_progress import ProgressWriter
from pointer_visibility import PointerWatch
from orb_desktop import bound_display, require, verify_running


FINAL = {"COMPLETED", "SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED", "STOPPED", "UNKNOWN", "DONE"}


def query(db, sql):
    require(re.fullmatch(r"nexa_cua_candidate_duet_1135_[a-f0-9]{7}(?:_[a-z0-9]{1,15})?", db), "WRONG_DATABASE")
    require(sql.strip().startswith("BEGIN READ ONLY;") and sql.strip().endswith("ROLLBACK;"), "OBSERVATION_ONLY")
    out = sp.run(["docker", "exec", "-i", "jarvis-postgres-1", "sh", "-c",
                  'psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d ' + db + ' -At'],
                 input=sql, capture_output=True, text=True, encoding="utf-8", timeout=12)
    require(out.returncode == 0, "EVIDENCE_QUERY_FAILED")
    return [json.loads(i) for i in out.stdout.splitlines() if i.startswith("{")]


def save(path, obj):
    with path.open("x", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, allow_nan=False)


def run(mode, tag, goal):
    here = Path(__file__).resolve().parent
    live = here.parent
    require(live.name == "live" and here.name == "driver" and
            live.parent.parent == Path("D:/jarvis/.local/duet-20261225/1135-fixes"), "ISOLATED_ONLY")
    require(mode in {"OrbOnly", "Web"} and re.fullmatch(r"[a-z][a-z0-9_-]{0,39}", tag), "UNEXPECTED_CASE")
    require(goal.resolve(strict=True) == here / (tag + ".txt"), "UNEXPECTED_GOAL")
    rt = live / "runtime"
    ev = rt / "evidence"
    halt = rt / "stop.request"
    require(not halt.exists() and not any(ev.glob(tag + "-*")), "HISTORICAL_EVIDENCE_OR_HALT")
    info = json.loads((live / "trial.json").read_text(encoding="utf-8"))
    require(mode == ("Web" if info["arm"] in ("edge", "brave") else "OrbOnly") and
            info["arm"] != "stop", "WRONG_ARM")
    require(os.environ.get("NEXA_BENCH_QUIET") == live.parent.name, "QUIET_MONITOR_REQUIRED")
    db, arm = info["db"], info["g4"]
    panel = bound_display(info["arm"], os.environ)
    identity = verify_running(live, arm, False)
    web = mode == "Web"
    sql = (rt / ("orb-web-evidence.sql" if web else "receipts-readonly.sql")).read_text(encoding="utf-8-sig")
    before = query(db, sql)
    # Only one test command per disposable DB. No reuse, retries or old receipts.
    require(not before, "FRESH_DB_REQUIRED")
    progress = ProgressWriter(ev, tag)
    watch = PointerWatch(rt, tag)
    timeline, done = ev / (tag + "-timeline.ndjson"), ev / (tag + ".done")
    record, end = None, None
    offsets = {p: p.stat().st_size for p in (rt / "logs").glob("candidate-agent*.out.log")}
    observer = "web-observe.ps1" if web else ("watch-real.ps1" if Path(__file__).name == "case-real.py" else "watch.ps1")
    require(not halt.exists(), "INTERRUPTED")
    watch.start()
    proc = None
    try:
        proc = sp.Popen(["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(here / observer),
                         mode, str(goal), str(timeline), str(done)], stdin=sp.DEVNULL,
                        env={**os.environ, **panel.env()})
        deadline = min(float(os.environ["NEXA_BENCH_END"]), time.time() + (600 if web or observer == "watch-real.ps1" else 170))
        while not halt.exists() and time.time() < deadline:
            require(proc.poll() is None, "OBSERVER_ENDED")
            require(bound_display(info["arm"], os.environ) == panel, "DISPLAY_CHANGED")
            rows = query(db, sql)
            if rows:
                require(len(rows) == 1, "AMBIGUOUS_RECEIPT")
                record = rows[0]
                progress.publish(record)
                if record["run"]["status"] in FINAL:
                    end = end or time.monotonic()
                    if time.monotonic() - end >= 3:
                        break
                if record["run"].get("loop_state") in ("WAITING_APPROVAL", "WAITING_USER"):
                    # A decision belongs to the Owner. Do not press either option in a trial.
                    break
            time.sleep(.85)
        require(not halt.exists() and time.time() < deadline, "TRIAL_INTERRUPTED_OR_TIMED_OUT")
        done.touch(exist_ok=False)
        require(proc.wait(14) == 0, "OBSERVER_ERROR")
        events = [json.loads(t) for t in timeline.read_text(encoding="utf-8-sig").splitlines() if t.strip()]
        require(sum(e.get("event") == "SUBMITTED" for e in events) == 1, "SUBMISSION_NOT_CONFIRMED")
        require(record is not None, "NOT_RECEIVED")
        rid = str(UUID(record["run"]["id"]))
        if web:
            q = (rt / "orb-web-delivery.sql").read_text(encoding="utf-8").replace("REQUEST_UUID", rid)
            save(ev / (tag + "-delivery.json"), query(db, q))
        require(bound_display(info["arm"], os.environ) == panel and not halt.exists(), "TRIAL_INVALIDATED")
        pointer_count = 0
        for path, offset in offsets.items():
            with path.open("rb") as logfile:
                logfile.seek(offset)
                pointer_count += logfile.read().count(b"NEXA pointer=REAL")
        save(ev / (tag + "-receipt.json"), {**record, "experiment": identity, "realMouse": pointer_count})
        print("ORBIT", tag, record["run"]["status"], "G4", arm, flush=True)
    except BaseException:
        halt.touch()
        raise
    finally:
        done.touch()
        watch.finish()
        if proc and proc.poll() is None:
            try:
                proc.wait(3)
            except sp.TimeoutExpired:
                proc.terminate()
                proc.wait(3)


if __name__ == "__main__":
    run(sys.argv[1], sys.argv[2], Path(sys.argv[3]))
