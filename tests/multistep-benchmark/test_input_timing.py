"""Offline cases. Does not install hooks, send input or use the network."""
import json
import unittest

from input_timing import InterruptionTiming, tick_delta


class TimingTest(unittest.TestCase):
    def test_late_signal_cannot_erase_the_first_simultaneous_device(self):
        m = InterruptionTiming()
        m.hook(False, False, False, 1000)
        m.raw(False, True, 1002)
        m.raw(False, True, 1180)
        # The old single latest timestamp missed the signal two ms away.
        self.assertGreater(1180 - 1000, 50)
        self.assertEqual({"pointer_raw_handle": 2}, m.report()["nearestDeltaMs"])
        self.assertEqual("UNDETERMINED", m.report()["origin"])

    def test_either_delivery_order_and_zero_handle(self):
        m = InterruptionTiming()
        m.raw(False, False, 988)
        m.hook(False, True, True, 994)
        m.hook(False, False, False, 1000)
        m.raw(False, False, 1001)
        m.hook(False, False, False, 1090)
        m.raw(False, True, 1090)
        self.assertEqual({"pointer_raw_zero": 1, "pointer_injected_tagged": -6},
                         m.report()["nearestDeltaMs"])
        self.assertEqual(2, m.report()["nearbyCounts"]["pointer_raw_zero"])

    def test_source_separation_and_absolute_timestamps_not_exported(self):
        m = InterruptionTiming()
        m.hook(True, False, False, 128000)
        m.raw(False, True, 128000)
        m.hook(True, True, False, 128002)
        m.raw(True, True, 127998)
        self.assertEqual({"keyboard_injected_other": 2, "keyboard_raw_handle": -2},
                         m.report()["nearestDeltaMs"])
        self.assertNotIn("128000", json.dumps(m.report()))

    def test_rollover_and_boundary(self):
        self.assertEqual(-3, tick_delta(0xfffffffe, 1))
        self.assertEqual(3, tick_delta(1, 0xfffffffe))
        m = InterruptionTiming()
        m.hook(False, False, False, 0xfffffff0)
        m.raw(False, True, 34)
        m.raw(False, False, 35)
        self.assertEqual({"pointer_raw_handle": 50}, m.report()["nearestDeltaMs"])

    def test_uninterrupted_runs_do_not_emit_input_history(self):
        m = InterruptionTiming()
        for tick in range(2500):
            m.raw(False, False, tick)
            m.hook(False, True, False, tick)
        self.assertEqual({}, m.report())
        self.assertLessEqual(len(m._recent), 256)


if __name__ == "__main__":
    unittest.main()
