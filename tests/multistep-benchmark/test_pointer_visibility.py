"""Synthetic state and timing checks. No windows, mouse, keyboard, or model."""
from pathlib import Path
import json
import tempfile
import threading
import unittest

from pointer_visibility import Episodes, Sample, PointerWatch, monitor


class VisibilityTest(unittest.TestCase):
    def test_browser_order_needs_both_exact_windows(self):
        from pointer_visibility import relative_order
        self.assertEqual("above", relative_order(65, 19, [75, 65, 11, 19, 31]))
        self.assertEqual("below", relative_order(65, 19, [19, 37, 65]))
        for windows in ([], [19], [65], [19, 19], [55, 69]):
            self.assertEqual("unknown", relative_order(65, 19, windows))
        self.assertEqual("unknown", relative_order(65, 65, [65, 65]))

    def test_regular_browser_never_substitutes_for_owner_or_private_windows(self):
        from pointer_visibility import regular_identity
        rt = self.temp / "runtime"
        folder = rt / "evidence"
        folder.mkdir(parents=True)
        self.assertIsNone(regular_identity(rt))
        meta = dict(browserMode="regular", arm="brave")
        (self.temp/"trial.json").write_text(json.dumps(meta))
        current = dict(meta, pid=15, started="116444736200000000", hwnd="27", mode="--profile-directory=Default")
        proof = folder / "regular-window.json"
        proof.write_text(json.dumps(current))
        self.assertEqual((15,116444736200000000,27), regular_identity(rt))
        for k, value in (("arm","edge"), ("browserMode","private"), ("mode","--incognito"),
                         ("pid",False),("hwnd",0),("started",-1)):
            proof.write_text(json.dumps({**current,k:value}))
            with self.assertRaises(ValueError):
                regular_identity(rt)

    def test_single_event_is_not_a_duration_or_input_receipt(self):
        a = Episodes()
        a.add(0., "t0", Sample("absent"))
        a.add(.020, "t1", Sample("visible", True, True, False))
        a.add(.041, "t2", Sample("hidden"))
        out = a.report("OBSERVED")
        self.assertEqual(21., out["maxGapMs"])
        self.assertEqual(0., out["visibleEpisodes"][0]["spanMs"])
        self.assertEqual(1, out["visibleEpisodes"][0]["visibleSamples"])
        self.assertNotIn("input", json.dumps(out))

    def test_topmost_samples_do_not_promote_a_mixed_episode(self):
        a = Episodes()
        for i, bit in enumerate((True, False, True, False)):
            a.add(i * .020, str(i), Sample("visible", True, bit, False))
        a.add(.100, "4", Sample("hidden"))
        a.add(.120, "5", Sample("visible", True, True, False))
        out = a.report("OBSERVED")
        self.assertEqual([2, 1], out["topmostSampleCounts"])
        self.assertEqual([False, True], [v["topmost"] for v in out["visibleEpisodes"]])
        self.assertEqual([4, 1], [v["visibleSamples"] for v in out["visibleEpisodes"]])
        self.assertTrue(all(v["passive"] and not v["interceptsPoint"] for v in out["visibleEpisodes"]))

    def test_missing_thread_and_foreign_window_both_end_observation(self):
        import ctypes
        from ctypes import wintypes
        from pointer_visibility import OwnWindow

        class Ends:
            sample = OwnWindow.sample
            window = 37
            def __init__(self, pid, birth):
                self.proc = self.pid = pid
            def alive(self, proc, delay):
                return 258
            def owner(self, window, slot):
                ctypes.cast(slot, ctypes.POINTER(wintypes.DWORD))[0] = actual
                return thread
            def close(self):
                pass

        for index, (thread, actual, cause) in enumerate((
                (0, 0, "WINDOW_OWNER_UNAVAILABLE"),
                (0, 23, "WINDOW_OWNER_UNAVAILABLE"),
                (9, 0, "WINDOW_OWNER_UNAVAILABLE"),
                (9, 31, "WINDOW_OWNER_CHANGED"))):
            path = self.path.with_name(f"owner-{index}.json")
            if index == 3:
                (self.temp / "stop.request").touch()
            monitor(self.temp, self.done, path, Ends)
            result = json.loads(path.read_text())
            self.assertEqual(cause, result["reason"])
            self.assertEqual(index == 3, result["stopFileAtReport"])
            self.assertEqual("UNAVAILABLE", result["status"])
            self.assertEqual(0, result["samples"])
            self.assertEqual([], result["topmostSampleCounts"])
            self.assertNotIn("pid", path.read_text().lower())
            self.assertEqual(index == 3, (self.temp / "stop.request").exists())

    def test_two_appearances_do_not_count_the_gap(self):
        a = Episodes()
        for i, state in enumerate(("hidden", "visible", "visible", "hidden", "visible", "hidden")):
            a.add(.015 * i, str(i), Sample(state, i != 2, True, i == 2))
        one, two = a.report("OBSERVED")["visibleEpisodes"]
        self.assertEqual(15, one["spanMs"])
        self.assertFalse(one["passive"])
        self.assertTrue(one["interceptsPoint"])
        self.assertTrue(two["passive"])
        self.assertFalse(two["interceptsPoint"])
        self.assertEqual(0, two["spanMs"])
        with self.assertRaises(ValueError):
            a.add(.012, "old", Sample("hidden"))

    def test_only_hidden_and_never_discovered_are_different(self):
        a = Episodes()
        a.add(0., "0", Sample("absent"))
        self.assertFalse(a.report("OBSERVED")["identified"])
        a.add(.1, "1", Sample("hidden"))
        self.assertTrue(a.report("OBSERVED")["identified"])
        self.assertEqual([], a.events)

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.temp = Path(tmp.name)
        (self.temp/"evidence").mkdir()
        self.path = self.temp/"evidence"/"v08-pointer-windows.json"
        self.done = threading.Event()
        self.meta = self.temp/"candidate-pids.json"
        self.meta.write_text('{"agentPid":23,"agentStartMs":101}', encoding="utf-8-sig")

    def test_refuses_invalid_identity_before_opening_a_window(self):
        self.meta.write_text('{"agentPid":true,"agentStartMs":101}', encoding="utf-8")
        monitor(self.temp, self.done, self.path, lambda *args: self.fail("touched window"))
        data = json.loads(self.path.read_text())
        self.assertEqual("UNAVAILABLE", data["status"])
        self.assertEqual("INVALID_IDENTITY", data["reason"])

    def test_changed_identity_stops_sampling_and_preserves_prior_evidence(self):
        class Wrong:
            def __init__(self, pid, birth):
                if (pid, birth) != (23,101):
                    raise AssertionError("different task")
                raise ValueError("private error not for export")
        monitor(self.temp, self.done, self.path, Wrong)
        data = self.path.read_bytes()
        self.assertEqual("UNAVAILABLE", json.loads(data)["status"])
        self.assertEqual("UNCLASSIFIED", json.loads(data)["reason"])
        self.assertNotIn(b"private", data)
        with self.assertRaises(FileExistsError):
            PointerWatch(self.temp, "v08")
        with self.assertRaises(ValueError):
            PointerWatch(self.temp, "../other")
        self.assertEqual(data, self.path.read_bytes())

    def test_closed_agent_and_failed_handle_check_are_not_the_same_reason(self):
        from pointer_visibility import OwnWindow

        class Ends:
            sample = OwnWindow.sample

            def __init__(self, pid, birth):
                self.proc = pid

            def alive(self, proc, delay):
                return wait_status

            def close(self):
                pass

        for wait_status, reason in ((0, "AGENT_EXITED"), (0xffffffff, "PROCESS_CHECK_FAILED")):
            path = self.path.with_name(f"probe-{wait_status}.json")
            monitor(self.temp, self.done, path, Ends)
            data = json.loads(path.read_text())
            self.assertEqual("UNAVAILABLE", data["status"])
            self.assertEqual(reason, data["reason"])
            self.assertEqual(0, data["samples"])

    def test_lost_witness_preserves_observed_samples_and_never_stops_the_run(self):
        from pointer_visibility import ObservationGap

        class Lost:
            count = 0

            def __init__(self, pid, birth):
                pass

            def sample(self):
                self.count += 1
                if self.count == 1:
                    return Sample("visible", True, True, False)
                raise OSError(ObservationGap.NO_HIT_WITNESS)

            def close(self):
                pass

        monitor(self.temp, self.done, self.path, Lost)
        data = json.loads(self.path.read_text())
        self.assertEqual(("UNAVAILABLE", "NO_HIT_WITNESS"), (data["status"], data["reason"]))
        self.assertEqual(1, data["samples"])
        self.assertEqual(1, data["visibleEpisodes"][0]["visibleSamples"])
        self.assertFalse((self.temp / "stop.request").exists())

    def test_missing_stop_file_access_does_not_erase_the_original_gap(self):
        from unittest.mock import patch
        from pointer_visibility import ObservationGap

        def gone(pid, birth):
            raise ValueError(ObservationGap.WINDOW_OWNER_UNAVAILABLE)

        with patch.object(Path, "is_file", side_effect=PermissionError("private info")):
            monitor(self.temp, self.done, self.path, gone)
        report = json.loads(self.path.read_text())
        self.assertEqual("UNAVAILABLE", report["status"])
        self.assertEqual("WINDOW_OWNER_UNAVAILABLE", report["reason"])
        self.assertIsNone(report["stopFileAtReport"])
        self.assertNotIn("private info", self.path.read_text())

    def test_read_only_observer_does_not_write_coordinates_or_stop(self):
        stopped = self.done
        class Window:
            closed = False

            def __init__(self, pid, birth):
                self.pid = pid

            def sample(self):
                stopped.set()
                return Sample("visible", True, True, False)

            def close(self):
                Window.closed = True

        monitor(self.temp, self.done, self.path, Window)
        data = json.loads(self.path.read_text())
        self.assertEqual("OBSERVED", data["status"])
        self.assertNotIn("reason", data)
        self.assertEqual(1, data["samples"])
        self.assertEqual({"firstUtc","visibleSamples","spanMs","passive","topmost","interceptsPoint"},
                         set(data["visibleEpisodes"][0]))
        self.assertEqual([self.path], list(self.path.parent.iterdir()))
        self.assertFalse((self.temp/"stop.request").exists())
        self.assertTrue(Window.closed)


if __name__ == "__main__":
    unittest.main()
