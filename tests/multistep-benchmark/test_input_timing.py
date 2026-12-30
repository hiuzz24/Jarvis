"""Offline cases. Does not install hooks, send input or use the network."""
import json
import unittest

from collections import Counter
import ctypes
from pathlib import Path
from types import SimpleNamespace
from input_timing import InterruptionTiming, OwnerInput, tick_delta


class OwnerInputTest(unittest.TestCase):
    def test_startup_move_vertical_and_horizontal_scroll_are_not_takeovers(self):
        state = OwnerInput()
        self.assertTrue(state.can_restore())
        for tick, message in enumerate([0x0200, 0x020A, 0x020E], start=101):
            self.assertFalse(state.record(False, message, tick))
            self.assertTrue(state.explains(tick))
            self.assertFalse(state.stop)
            self.assertFalse(state.can_restore())
        self.assertFalse(state.explains(104))  # unaccounted GetLastInputInfo
        self.assertTrue(state.explains(102))   # another move arrived while pumping

    def test_press_and_keyboard_are_sticky_and_take_precedence_even_in_same_tick(self):
        for keyboard, message in [(True, 0x100), (True, 0x101), (False, 0x201),
                                  (False, 0x204), (False, 0x207), (False, 0x20B),
                                  (False, 0x202), (False, 0x999)]:
            state = OwnerInput()
            self.assertFalse(state.record(False, 0x200, 23))
            self.assertTrue(state.record(keyboard, message, 23))
            self.assertFalse(state.record(False, 0x20A, 23))
            self.assertTrue(state.stop)
            self.assertFalse(state.explains(23))
            self.assertFalse(state.can_restore())

    def test_no_old_or_cross_wrap_tick_and_no_restore_after_passive_input(self):
        state = OwnerInput()
        self.assertFalse(state.explains(0))
        state.record(False, 0x200, 0xFFFFFFFF)
        state.record(False, 0x200, 0)
        self.assertTrue(state.explains(0))
        for tick in range(1, 501):
            state.record(False, 0x200, tick)
        self.assertFalse(state.explains(0))
        self.assertFalse(state.can_restore())
        self.assertFalse(state.stop)


class GuardCallbackTest(unittest.TestCase):
    """Exercise the real callback over in-memory Win32 records, never register a hook."""

    @staticmethod
    def guard():
        state = dict(c=ctypes, hook=lambda f: f, events=0, ours=0,
                     owner=OwnerInput(), timing=InterruptionTiming(), counts=Counter(),
                     u=SimpleNamespace(CallNextHookEx=lambda *ignored: 42))
        code = Path(__file__).with_name("orb_guard.py").read_text(encoding="utf-8-sig")
        exec(code[code.index("def notice("):code.index("hooks=[")],state)
        return state

    @staticmethod
    def deliver(state, message, tick, *, keyboard=False, injected=False):
        record = ctypes.create_string_buffer(32)
        offset = 8 if keyboard else 12
        ctypes.c_uint32.from_buffer(record, offset).value = (16 if keyboard else 1) if injected else 0
        ctypes.c_uint32.from_buffer(record, offset+4).value = tick
        if injected:
            ctypes.c_uint64.from_buffer(record,16 if keyboard else 24).value = 0x4e455841
        callback = state["keyboard" if keyboard else "mouse"]
        assert callback(0,message,ctypes.addressof(record)) == 42

    def test_replay_two_motion_signals_from_i04_then_both_wheels_and_click(self):
        state = self.guard()
        state["timing"].raw(False,True,101)
        for tick, code in enumerate([0x200,0x200,0x20A,0x20E],start=100):
            self.deliver(state,code,tick)
            self.assertTrue(state["owner"].explains(tick))
        self.assertEqual(dict(movement=2,wheel=2),dict(state["counts"]))
        self.assertEqual({},state["timing"].report())
        self.assertFalse(state["owner"].stop)
        self.assertFalse(state["owner"].can_restore())
        self.deliver(state,0x204,155)
        self.deliver(state,0x200,156)
        self.assertTrue(state["owner"].stop)
        self.assertEqual("pointer",state["timing"].report()["firstSignal"])
        self.assertNotIn("pointer_raw_handle",state["timing"].report()["nearestDeltaMs"])

    def test_injected_events_are_not_owner_activity_and_physical_key_always_wins(self):
        state = self.guard()
        self.deliver(state,0x201,500,injected=True)
        self.deliver(state,0x100,501,keyboard=True,injected=True)
        self.assertEqual((2,2),(state["events"],state["ours"]))
        self.assertTrue(state["owner"].can_restore())
        self.assertFalse(state["owner"].explains(501))
        self.deliver(state,0x100,502,keyboard=True)
        self.deliver(state,0x200,502)
        self.assertTrue(state["owner"].stop)
        self.assertEqual("keyboard",state["timing"].report()["firstSignal"])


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
