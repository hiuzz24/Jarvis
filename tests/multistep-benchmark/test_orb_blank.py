"""No UI or input. Check stop-only cleanup with a synthetic process and metadata."""
from pathlib import Path
from types import SimpleNamespace as NS
import unittest
from unittest.mock import Mock, patch

from orb_blank import discard_blank_dialog, READ_BLANK


class AbortedStartup(unittest.TestCase):
    def setUp(self):
        self.files = {"stop.request"}
        self.browser = NS(proc=Mock(pid=10), env={"WEB_TEST_PID":"10", "WEB_TEST_HWND":"20",
                           "WEB_TEST_TIME":"30"}, live=Path("isolated/live"), browsing="regular", check=Mock())
        self.browser.proc.poll.return_value = None
        self.info = dict(enabled=False, tabs=1, documents=0, blank=True, labels=["FIRST_RUN"])
        self.find = Mock(side_effect=[77, 77, 0, 0])
        self.read = Mock(side_effect=[self.info, dict(self.info, enabled=True)])
        self.close = Mock()

    def attempt(self):
        def marked(path):
            return path.name in self.files
        with patch.object(Path, "exists", marked), patch.object(Path, "is_file", marked):
            discard_blank_dialog(self.browser, find=self.find, read=self.read, close=self.close)

    def test_stop_only_teardown_of_disabled_blank(self):
        self.attempt()
        self.close.assert_called_once_with(77)
        self.assertEqual(self.browser.check.call_count, 2)
        self.assertEqual(self.read.call_count, 2)

    def test_no_operation_before_stop_after_driver_or_after_owner(self):
        for flags in (set(), {"stop.request","driver.ready"}, {"stop.request","owner-interrupt.json"}):
            self.files = flags
            self.attempt()
        self.close.assert_not_called()
        self.find.assert_not_called()
        self.read.assert_not_called()

    def test_bound_pid_stamp_and_regular_session_required(self):
        for key in ("WEB_TEST_PID","WEB_TEST_HWND","WEB_TEST_TIME"):
            saved = self.browser.env.pop(key)
            self.attempt()
            self.browser.env[key] = saved
        self.browser.env["WEB_TEST_PID"] = "11"
        self.attempt()
        self.browser.env["WEB_TEST_PID"] = "10"
        self.browser.browsing = "private"
        self.attempt()
        self.find.assert_not_called()
        self.close.assert_not_called()

    def test_already_enabled_root_is_ignored(self):
        self.find.side_effect = [0]
        self.attempt()
        self.read.assert_not_called()
        self.close.assert_not_called()

    def test_tab_change_nonblank_or_other_dialog_cannot_close(self):
        for k, v in (("tabs",2),("blank",False),("documents",2),("enabled",True),("labels",["UNEXPECTED"])):
            self.find.side_effect = [77]
            self.read.side_effect = [dict(self.info, **{k:v})]
            with self.assertRaises(ValueError):
                self.attempt()
        self.find.side_effect = [77,78]
        self.read.side_effect = [self.info]
        with self.assertRaisesRegex(ValueError, "DIALOG_CHANGED"):
            self.attempt()
        self.close.assert_not_called()

    def test_late_owner_signal_stops_before_close(self):
        def changed(*args):
            self.files.add("owner-interrupt.json")
            return self.info
        self.read.side_effect = changed
        with self.assertRaisesRegex(ValueError, "DIALOG_CHANGED"):
            self.attempt()
        self.close.assert_not_called()

    def test_no_second_close_if_replaced(self):
        self.find.side_effect = [77,77,78]
        with self.assertRaisesRegex(ValueError, "DIALOG_REMAINS"):
            self.attempt()
        self.close.assert_called_once_with(77)

    def test_no_invocation_or_mutation_of_controls(self):
        for op in ("InvokePattern", "SetValue(", "SendKeys", "SendInput", "SelectionItemPattern", ".Click("):
            self.assertNotIn(op, READ_BLANK)
        self.assertIn("about:blank",READ_BLANK)
