"""Offline receipt transport checks. No browser, desktop or Docker process."""
from pathlib import Path
import queue
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

from orb_case import ReceiptReader, query
from orb_prepare import HERE, read

DB = "nexa_cua_candidate_duet_1135_019bfd6_0123456789ab"
SQL = "BEGIN READ ONLY;\nSELECT 1;\nROLLBACK;"


class Pipe:
    """Duplex test process. One injected packet per requested transaction."""
    def __init__(self, packets):
        self.packets = iter(packets)
        self.stdin = self.stdout = self
        self.lines = queue.Queue()
        self.writes = []
        self.returncode = None

    def write(self, text):
        self.writes.append(text)
        body, sep, tag = text.rstrip().rpartition("\n\\echo ")
        assert sep and body.startswith("BEGIN READ ONLY;") and body.endswith("ROLLBACK;")
        packet = next(self.packets)
        if packet == "EOF":
            self.lines.put(None)
        elif packet != "HANG":
            for line in packet:
                self.lines.put(line + "\n")
            self.lines.put(tag + "\n")

    def __iter__(self):
        return iter(self.lines.get, None)

    def flush(self):
        pass

    def poll(self):
        return self.returncode

    def kill(self):
        self.returncode = 1
        self.lines.put(None)

    def wait(self, timeout):
        return self.returncode

    def close(self):
        if self.returncode is None:
            self.returncode = 0
        self.lines.put(None)


class ReceiptTest(unittest.TestCase):
    def test_one_process_fresh_transaction_and_delimiter_for_every_sample(self):
        pipe = Pipe([[], ['{"sample":1}'], [], ['{"x":4}', '{"x":5}']])
        with patch("orb_case.sp.Popen", return_value=pipe) as launch:
            with ReceiptReader(DB) as session:
                self.assertEqual([], session.read(SQL))
                self.assertEqual([{"sample": 1}], session.read(read(HERE / "orb-web-evidence.sql")))
                self.assertEqual([], session.read(SQL))
                self.assertEqual([{"x": 4}, {"x": 5}], session.read(read(HERE / "orb-web-delivery.sql")))
            session.close()
            self.assertEqual(1, launch.call_count)
            self.assertEqual(4, len(set(w.split("\\echo ")[-1] for w in pipe.writes)))
            self.assertEqual(0, pipe.poll())
            self.assertFalse(session.worker.is_alive())
            cmd = launch.call_args.args[0]
            self.assertEqual(["docker", "exec", "-i", "jarvis-postgres-1"], cmd[:4])
            self.assertIn("default_transaction_read_only=on", cmd[-1])
            self.assertIn("ON_ERROR_STOP=1", cmd[-1])
            self.assertIn(DB, cmd[-1])

    def test_multiline_read_only_cte_is_one_transaction(self):
        pipe = Pipe([['{"n":1}']])
        sql = "BEGIN READ ONLY;\nWITH\n v AS (SELECT 1) SELECT * FROM v;\nROLLBACK;"
        with patch("orb_case.sp.Popen", return_value=pipe):
            self.assertEqual([{"n": 1}], query(DB, sql))
        self.assertEqual(1, len(pipe.writes))

    def test_eof_and_bad_data_do_not_replay_or_leak(self):
        for broken in ("EOF", ["non-json private error"], ["null"], ['{"partial":true}', "bad"]):
            with self.subTest(broken=broken), patch("orb_case.sp.Popen", return_value=Pipe([['{"n":1}'], broken])) as start:
                with ReceiptReader(DB) as session:
                    self.assertEqual([{"n": 1}], session.read(SQL))
                    with self.assertRaisesRegex(ValueError, "^EVIDENCE_QUERY_FAILED$"):
                        session.read(SQL)
                    with self.assertRaisesRegex(ValueError, "^EVIDENCE_READER_CLOSED$"):
                        session.read(SQL)
                start.assert_called_once()

    def test_only_sealed_single_read_only_transactions(self):
        with patch("orb_case.sp.Popen") as start:
            for sql in ("BEGIN READ ONLY; SELECT 1; COMMIT; ROLLBACK;",
                        "BEGIN READ ONLY; SELECT 1;\n\\echo arbitrary\nROLLBACK;",
                        "BEGIN READ ONLY; UPDATE runs SET x=1; ROLLBACK;", "SELECT 1"):
                with self.assertRaises(ValueError):
                    query(DB, sql)
            for db in ("jarvis", "postgres", DB+";extra", "nexa_cua_candidate_other"):
                with self.assertRaises(ValueError):
                    query(db, SQL)
            start.assert_not_called()

    def test_stop_during_read_ends_just_the_reader(self):
        pipe = Pipe(["HANG"])
        flag = Mock()
        flag.exists.side_effect = [False, False, True]
        with patch("orb_case.sp.Popen", return_value=pipe) as launch, ReceiptReader(DB, flag) as session:
            with self.assertRaisesRegex(ValueError, "^INTERRUPTED$"):
                session.read(SQL)
            self.assertTrue(session.closed)
            self.assertFalse(session.worker.is_alive())
            self.assertEqual(1, pipe.poll())
            self.assertEqual(1, len(pipe.writes))
            launch.assert_called_once()

    def test_stop_before_query_starts_no_process(self):
        with TemporaryDirectory() as folder, patch("orb_case.sp.Popen") as start:
            halt = Path(folder) / "stop.request"
            halt.touch()
            with ReceiptReader(DB, halt) as session, self.assertRaisesRegex(ValueError, "^INTERRUPTED$"):
                session.read(SQL)
            start.assert_not_called()

    def test_timeout_cannot_fall_back_to_another_process(self):
        pipe = Pipe(["HANG"])
        with patch("orb_case.sp.Popen", return_value=pipe) as start, ReceiptReader(DB) as session:
            with patch("orb_case.time.monotonic", side_effect=(100., 114.)):
                with self.assertRaisesRegex(ValueError, "^EVIDENCE_QUERY_TIMEOUT$"):
                    session.read(SQL)
            self.assertTrue(session.closed)
            self.assertFalse(session.worker.is_alive())
            start.assert_called_once()

    def test_a_failed_launch_is_not_retried(self):
        with patch("orb_case.sp.Popen", side_effect=OSError(1455, "local failure")) as start:
            with ReceiptReader(DB) as session, self.assertRaises(OSError):
                session.read(SQL)
            self.assertTrue(session.closed)
            start.assert_called_once()
