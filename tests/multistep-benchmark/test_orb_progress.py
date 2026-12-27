"""Real file handles, no GUI, network, sleep, database or input."""
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from orb_progress import ProgressWriter, latest_progress


class ProgressTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.ev = Path(work.name)
        self.writer = ProgressWriter(self.ev, "v07")
        self.folder = self.ev / "v07-progress"

    def read(self):
        return latest_progress(self.ev, "v07")

    @unittest.skipUnless(os.name == "nt", "Windows sharing semantics")
    def test_replacing_the_original_path_fails_with_an_open_reader(self):
        prior = self.ev / "legacy.json"
        new = self.ev / "legacy.tmp"
        prior.write_bytes(b"{}")
        new.write_bytes(b"[]")
        with prior.open("rb") as handle:
            with self.assertRaises(PermissionError) as error:
                new.replace(prior)
            self.assertIn(error.exception.winerror, (5, 32))
            self.assertEqual(handle.read(), b"{}")
        new.replace(prior)
        self.assertEqual(prior.read_bytes(), b"[]")

    def test_continue_publishing_with_the_first_reader_still_open(self):
        first = {"n": 0, "state": "đang đọc"}
        self.writer.publish(first)
        with next(self.folder.glob("*.json")).open("rb") as handle:
            with ThreadPoolExecutor(max_workers=1) as pool:
                for n in range(1, 101):
                    snapshot = {"n": n, "state": "đang đọc"}
                    pool.submit(self.writer.publish, snapshot).result(timeout=5)
                    self.assertEqual(self.read(), snapshot)
            self.assertEqual(json.load(handle), first)
        self.assertEqual(len(list(self.folder.glob("*.json"))), 101)
        self.assertFalse(list(self.ev.glob("*-receipt.json")))

    def test_ignore_unpublished_files_and_isolate_trials(self):
        other = ProgressWriter(self.ev, "i07")
        other.publish({"n": 1})
        self.assertIsNone(self.read())
        self.writer.publish({"n": 2})
        (self.folder / "00000003.tmp").write_bytes(b"{")
        (self.folder / "other.json").write_bytes(b"{")
        self.assertEqual(self.read(), {"n": 2})
        self.assertEqual(latest_progress(self.ev, "i07"), {"n": 1})

    def test_corrupt_published_snapshot_is_not_silently_replaced_by_older_one(self):
        self.writer.publish({"n": 1})
        (self.folder / "00000002.json").write_bytes(b"{")
        with self.assertRaises(json.JSONDecodeError):
            self.read()

    def test_no_duplicate_snapshot_and_no_reuse(self):
        state = {"steps": []}
        self.writer.publish(state)
        self.writer.publish(state)
        state["steps"].append(1)
        self.writer.publish(state)
        self.assertEqual(self.read(), state)
        self.assertEqual(len(list(self.folder.iterdir())), 2)
        with self.assertRaises(FileExistsError):
            ProgressWriter(self.ev, "v07")

    def test_no_untrusted_path(self):
        for tag in ("", "../old", "a/b", "a:b", r"a\b", "*", "v07.json"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                ProgressWriter(self.ev, tag)
            with self.assertRaises(ValueError):
                latest_progress(self.ev, tag)

    def test_publish_failure_propagates_without_mutating_prior_evidence(self):
        self.writer.publish({"n": 1})
        with patch.object(Path, "rename", side_effect=PermissionError("denied")):
            with self.assertRaises(PermissionError):
                self.writer.publish({"n": 2})
        self.assertEqual(self.read(), {"n": 1})
        self.assertEqual(len(list(self.folder.glob("*.tmp"))), 1)
        with self.assertRaises(FileExistsError):
            self.writer.publish({"n": 3})


if __name__ == "__main__":
    unittest.main()
