"""Run the selected, unchanged web task through a verified Orb. Evidence is reviewed separately."""
from pathlib import Path
import json
import os
import subprocess
import sys
from datetime import datetime
from orb_case import save
from orb_prepare import HERE, read, web_case
from orb_desktop import require


def first_error(steps):
    for step in steps:
        if step.get("error"):
            return step["error"]
        if step.get("status") == "failed" and step.get("result"):
            return step["result"]
    return None


def dispatch(live):
    meta = json.loads(read(live / "trial.json"))
    selected = web_case(meta["arm"], meta["submitted"])
    name = selected["id"]
    require(name == meta["case"] and os.environ.get("NEXA_BENCH_QUIET") == live.parent.name, "MISMATCH")
    driver = live / "driver"
    for file, source in (("case-real.py", "orb_case.py"), ("orb-input.ps1", "orb-input.ps1"),
                         ("web-observe.ps1", "web-observe.ps1")):
        require((driver / file).read_bytes() == (HERE / source).read_bytes(), "DRIVER_CHANGES")
    ev = live / "runtime/evidence"
    tag = name.lower()
    goal = driver / (tag + ".txt")
    # Only this field crosses the boundary. No answers, scoring data, target actions, URLs or hints appended.
    with goal.open("x", encoding="utf-8", newline="") as stream:
        stream.write(selected["task"])
    env = {**os.environ, "NEXA_TRIAL_LIKE": "1" if selected.get("signedOutOnly") is True else "0"}
    subprocess.run([sys.executable, "-B", str(driver / "case-real.py"), "Web", tag, str(goal)],
                   env=env, stdin=subprocess.DEVNULL, check=True)
    record = json.loads(read(ev / (tag + "-receipt.json")))
    run = record["run"]
    steps = record.get("steps") or []
    events = [json.loads(line) for line in read(ev / (tag + "-timeline.ndjson")).splitlines() if line]
    require(events and events[-1]["event"] == "FINAL", "NO_FINAL_OBSERVATION")
    samples = [sample for p in events for sample in p.get("sample", [])]
    require(samples and all(s["inPrivate"] and str(s["hwnd"]) == env["WEB_TEST_HWND"] for s in samples),
            "UNVERIFIED_PRIVATE_WINDOW")
    violation = not run.get("window_tools_only") or run.get("app_launch_offered") or run.get("browser_launch_offered")
    seconds = round((datetime.fromisoformat(run["updated_at"]) - datetime.fromisoformat(run["created_at"])).total_seconds(), 3)
    row = dict(**meta, seconds=seconds, status=run["status"], error=run.get("error_code"), turns=run["model_requests"],
               images=sum(s["tool"] == "window_vision_read" for s in steps), tools=len(steps), realMouse=record["realMouse"],
               firstError=first_error(steps),
               samples=len(samples), scopeIssue=bool(violation), target="UNREVIEWED", falseDone=None, passed=None,
               criteria=["UNREVIEWED"] * len(selected["verify"]))
    save(ev / "web-row.json", row)
    print("WEB_REVIEW_REQUIRED", name, row["status"], "turns", row["turns"], flush=True)
    require(not violation, "WINDOW_SCOPE_VIOLATION")


if __name__ == "__main__":
    dispatch(Path(sys.argv[1]).resolve(strict=True))
