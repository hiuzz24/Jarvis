"""Driver for a single prepared candidate run. Only the claimed Orb may receive input."""
import json
import os
from pathlib import Path
import re
import subprocess as sp
import sys
import time
from uuid import UUID, uuid4
import queue
import threading

from orb_progress import ProgressWriter
from pointer_visibility import PointerWatch
from orb_desktop import bound_display, require, verify_running


FINAL = {"COMPLETED", "SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED", "STOPPED", "UNKNOWN", "DONE"}


def _command(db):
    require(re.fullmatch(r"nexa_cua_candidate_duet_1135_[a-f0-9]{7}(?:_[a-z0-9]{1,15})?", db), "WRONG_DATABASE")
    return ["docker", "exec", "-i", "jarvis-postgres-1", "sh", "-c",
            "export PGCLIENTENCODING=UTF8 PGOPTIONS='-c default_transaction_read_only=on "
            "-c statement_timeout=10500 -c idle_session_timeout=30000'; "
            'exec psql -X -q -w -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d ' + db + ' -At']


def _validate(sql):
    # Only the sealed single SELECT/WITH transaction. No psql commands in the input.
    statement = sql.strip()
    require(statement.startswith("BEGIN READ ONLY;") and statement.endswith("ROLLBACK;")
            and statement.count(";") == 3 and "\\" not in statement.replace(r"\)", "")
            and "\x00" not in statement, "OBSERVATION_ONLY")
    body = statement[len("BEGIN READ ONLY;"):-len("ROLLBACK;")].strip()
    require(re.match(r"(?:SELECT|WITH)\s", body) and body.endswith(";"), "OBSERVATION_ONLY")


class ReceiptReader:
    """One read-only psql session per trial. Each poll gets a fresh transaction.

    Windows can refuse CreateProcess with error 1455 during page loads. Keep the
    Docker CLI open rather than starting one for every sample. Never reconnect
    or reuse a result after an error, timeout, EOF or interruption.
    """
    def __init__(self, db, halt=None):
        self.command = _command(db)
        self.halt = halt
        self.process = self.worker = None
        self.requests = queue.SimpleQueue()
        self.replies = queue.SimpleQueue()
        self.closed = False

    def __enter__(self):
        return self

    def _exchange(self):
        proc = self.process
        try:
            while (task := self.requests.get()) is not None:
                sql, marker = task
                proc.stdin.write(sql + "\n\\echo " + marker + "\n")
                proc.stdin.flush()
                rows = []
                for line in proc.stdout:
                    if line.rstrip("\r\n") == marker:
                        self.replies.put(rows)
                        break
                    if line.strip():
                        row = json.loads(line)
                        require(isinstance(row, dict), "INVALID_EVIDENCE_ROW")
                        rows.append(row)
                else:
                    break
        except (OSError, ValueError):
            # Do not forward SQL, row contents, psql output or exception text.
            pass
        finally:
            self.replies.put(None)

    def read(self, sql):
        _validate(sql)
        require(not self.closed, "EVIDENCE_READER_CLOSED")
        try:
            self._active()
            if self.process is None:
                self.process = sp.Popen(self.command, stdin=sp.PIPE, stdout=sp.PIPE, stderr=sp.DEVNULL,
                                        text=True, encoding="utf-8")
                self.worker = threading.Thread(target=self._exchange, daemon=True)
                self.worker.start()
            require(self.process.poll() is None, "EVIDENCE_SESSION_ENDED")
            deadline = time.monotonic() + 12
            self.requests.put((sql.strip(), "end_" + uuid4().hex))
            while True:
                self._active()
                remaining = deadline - time.monotonic()
                require(remaining > 0, "EVIDENCE_QUERY_TIMEOUT")
                try:
                    answer = self.replies.get(timeout=min(remaining, .1))
                except queue.Empty:
                    continue
                require(answer is not None, "EVIDENCE_QUERY_FAILED")
                self._active()
                return answer
        except BaseException:
            self.close()
            raise

    def _active(self):
        require(self.halt is None or not self.halt.exists(), "INTERRUPTED")

    def close(self):
        if self.closed:
            return
        self.closed = True
        if self.process is None:
            return
        self.requests.put(None)
        proc = self.process
        if self.worker and self.worker.ident is not None:
            self.worker.join(.25)
            if self.worker.is_alive():
                if proc.poll() is None:
                    proc.kill()
                self.worker.join(2)
        try:
            proc.stdin.close()
        except OSError:
            pass
        try:
            proc.wait(timeout=2)
        except sp.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=2)
        finally:
            proc.stdout.close()

    def __exit__(self, *_):
        self.close()


def query(db, sql):
    """One transaction for standalone read-only diagnostics."""
    with ReceiptReader(db) as reader:
        return reader.read(sql)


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
    with ReceiptReader(db, halt) as reader:
        before = reader.read(sql)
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
                rows = reader.read(sql)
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
                save(ev / (tag + "-delivery.json"), reader.read(q))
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
