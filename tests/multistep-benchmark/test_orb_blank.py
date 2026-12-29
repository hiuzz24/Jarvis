"""No UI or input. Check stop-only cleanup with a synthetic process and metadata."""
from pathlib import Path
from types import SimpleNamespace as NS
import unittest
from unittest.mock import Mock, patch

from orb_blank import discard_blank_dialog, prepare_regular_blank, READ_BLANK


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

class EmptyProfileIntro(unittest.TestCase):
    def setUp(self):
        self.files = {"guard.ready"}
        self.browser = NS(proc=Mock(pid=10), env={"WEB_TEST_PID":"10", "WEB_TEST_HWND":"20",
                          "WEB_TEST_TIME":"30","WEB_TEST_BROWSING":"regular"},
                          live=Path("isolated/live"), browsing="regular", check=Mock())
        self.info = dict(enabled=False, tabs=1, documents=1, blank=True, labels=["ACCOUNT"],
                         popup="CLASSIFIED", credential=False, closeButtons=0, editFields=0)
        self.after = dict(self.info, enabled=True, popup="NONE", labels=[])
        self.find = Mock(side_effect=[77, 77, 77, 77, 0, 0])
        self.read = Mock(side_effect=[self.info, self.info, self.after])
        self.close = Mock()
        self.active = Mock()

    def attempt(self):
        def marked(path):
            return path.name in self.files
        with patch.object(Path, "exists", marked), patch.object(Path, "is_file", marked):
            return prepare_regular_blank(self.browser, self.active, find=self.find, read=self.read, close=self.close)

    def test_only_close_the_verified_intro_and_verify_blank_again(self):
        self.assertTrue(self.attempt())
        self.close.assert_called_once_with(77)
        self.assertEqual([call.args[1] for call in self.read.call_args_list], [77, 77, 0])
        self.assertEqual(self.browser.check.call_count, 3)

    def test_no_popup_or_private_browser_needs_an_action(self):
        self.browser.browsing = "private"
        self.assertFalse(self.attempt())
        self.browser.browsing = "regular"
        self.find.side_effect = [0]
        self.assertFalse(self.attempt())
        self.close.assert_not_called()

    def test_no_dismissal_after_input_or_before_quiet_guard(self):
        for flags in (set(), {"driver.ready"}, {"stop.request"}, {"owner-interrupt.json"}):
            self.files = flags if not flags else flags | {"guard.ready"}
            with self.assertRaisesRegex(ValueError, "NOT_IN_BLANK_SETUP"):
                self.attempt()
        self.find.assert_not_called()
        self.close.assert_not_called()

    def test_payment_signin_security_consent_or_unknown_dialog_never_touched(self):
        for v in (["PAYMENT","ACCOUNT"], ["SIGN_IN"], ["SECURITY","ACCOUNT"], ["CONSENT"], ["OTHER"], []):
            self.setUp()
            self.info["labels"] = v
            with self.assertRaisesRegex(ValueError, "STOP_PAYMENT" if "PAYMENT" in v else "NOT_AN_EMPTY_ACCOUNT_INTRO"):
                self.attempt()
            self.close.assert_not_called()

    def test_recheck_before_dismissal_and_stop_if_credential_or_nonblank(self):
        for key,val in (("tabs",2),("documents",2),("enabled",True),("credential",True),
                        ("blank",False),("editFields",1),("popup","OWNED_UNKNOWN"),("closeButtons",1)):
            self.setUp()
            self.read.side_effect = [self.info, dict(self.info, **{key:val})]
            with self.assertRaisesRegex(ValueError, "NOT_AN_EMPTY_ACCOUNT_INTRO"):
                self.attempt()
            self.close.assert_not_called()

    def test_same_pid_and_dialog_including_final_check(self):
        self.browser.env["WEB_TEST_PID"] = "11"
        with self.assertRaisesRegex(ValueError, "NOT_IN_BLANK_SETUP"):
            self.attempt()
        self.browser.env["WEB_TEST_PID"] = "10"
        self.find.side_effect = [77, 77, 77, 78]
        with self.assertRaisesRegex(ValueError, "DIALOG_CHANGED"):
            self.attempt()
        self.close.assert_not_called()

    def test_interruption_during_second_read_cancels_close(self):
        def read(*args):
            if self.read.call_count == 2:
                self.files.add("owner-interrupt.json")
            return self.info
        self.read.side_effect = read
        with self.assertRaisesRegex(ValueError, "NOT_IN_BLANK_SETUP"):
            self.attempt()
        self.close.assert_not_called()

    def test_changed_page_or_another_popup_blocks_driver(self):
        self.after["blank"] = False
        with self.assertRaisesRegex(ValueError, "BLANK_CHANGED"):
            self.attempt()
        self.close.assert_called_once_with(77)
        self.setUp()
        self.find.side_effect = [77, 77, 77, 77, 88]
        with self.assertRaisesRegex(ValueError, "DIALOG_REMAINS"):
            self.attempt()
        self.close.assert_called_once_with(77)
