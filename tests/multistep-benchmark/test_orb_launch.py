"""No launch, desktop input or cloud calls. Synthetic process identity and lifecycle tests."""
import os
from pathlib import Path
import subprocess as sp
import unittest
from unittest.mock import Mock, patch

from orb_batch import verify_profile_check
from orb_browser import ScopedBrowser, browser_args
from orb_launch import eligible, startup_identity, windows_arguments


class StartupRelaunch(unittest.TestCase):
    def setUp(self):
        self.profile = Path("scratch") / "trial-123" / "Edge"
        self.args = browser_args("edge", self.profile, "regular")
        self.marker = "--edge-skip-compat-layer-relaunch"
        self.row = dict(pid=42, parent=20, path=self.args[0], created="111",
                        line=self.args + [self.marker])

    def verify(self, rows, lifetime=(100, 120)):
        return startup_identity(20, lifetime, self.args, rows, parse=lambda tokens: tokens)

    def test_exact_child_and_real_windows_commandline(self):
        self.assertEqual(self.verify([self.row]), (42,111))
        if os.name == "nt":
            row = dict(self.row, line=sp.list2cmdline(self.row["line"]))
            self.assertEqual(startup_identity(20, (100,120), self.args, [row]), (42,111))
            self.assertEqual(windows_arguments(sp.list2cmdline(self.args)), self.args)

    def test_ambiguous_reparented_or_recycled_process_never_adopted(self):
        for rows in ([], [self.row, self.row], [dict(self.row, parent=19)], [dict(self.row, pid=20)],
                     [dict(self.row, pid=0)], [dict(self.row, created="99")], [dict(self.row, created="121")],
                     [dict(self.row, path="other.exe")]):
            with self.assertRaises(ValueError):
                self.verify(rows)
        with self.assertRaises(ValueError):
            self.verify([self.row], lifetime=(100,0))

    def test_equivalent_profile_and_no_other_url_or_mode_allowed(self):
        good = self.row["line"]
        for line in (self.args, good+[self.marker], good+["--guest"], good+["--incognito"], good+["--inprivate"],
                     good+["https://example.org"], good+["--user-data-dir=other"], good+["--disable-web-security"],
                     [a if a != "about:blank" else "https://example.org/" for a in good],
                     [a.replace("trial-123","trial-124") for a in good],
                     [a.replace("=Default","=Personal") for a in good]):
            with self.assertRaises(ValueError):
                self.verify([dict(self.row, line=line)])

    def test_relaunch_is_only_before_first_binding_for_regular_edge(self):
        with patch("orb_launch.os.name", "nt"):
            self.assertTrue(eligible("edge", "regular", {}, False))
            self.assertFalse(eligible("brave", "regular", {}, False))
            self.assertFalse(eligible("edge", "private", {}, False))
            self.assertFalse(eligible("edge", "regular", {}, True))
            for key in ("WEB_TEST_TIME", "WEB_TEST_HWND", "NEXA_BENCH_BOUNDARY"):
                self.assertFalse(eligible("edge","regular",{key:"23"},False))

    def test_process_exits_during_first_probe_new_pid_is_checked_again(self):
        browser = object.__new__(ScopedBrowser)
        browser.proc = Mock()
        browser.proc.poll.side_effect = [None,0]
        browser.env = {}
        browser._follow_once = Mock()
        with patch("orb_browser.ps",side_effect=[ValueError("expired"),"111 222"]) as query:
            self.assertEqual(browser._unbound_window(),("111","222"))
        browser._follow_once.assert_called_once()
        self.assertEqual(query.call_count, 2)

    def test_live_process_identity_failure_never_switches(self):
        browser = object.__new__(ScopedBrowser)
        browser.proc = Mock()
        browser.proc.poll.return_value = None
        browser.env = {}
        browser._follow_once = Mock()
        with patch("orb_browser.ps",side_effect=ValueError("mismatch")):
            with self.assertRaisesRegex(ValueError,"mismatch"):
                browser._unbound_window()
        browser._follow_once.assert_not_called()

    def test_changed_or_modal_browser_stops_without_disclosing_window_details(self):
        for reason in ("BROWSER_HANDLE_CHANGED","BROWSER_WINDOW_MISSING","BROWSER_WINDOW_AMBIGUOUS",
                       "BROWSER_WINDOW_DISABLED"):
            result=sp.CompletedProcess([],2,b"REGULAR_CHECK_ERROR="+reason.encode(),b"private")
            with self.assertRaisesRegex(ValueError,"^REGULAR_PROBE_FAILED_"+reason+"$"):
                verify_profile_check(result,"regular")

    def test_cleanup_does_not_follow_an_exit_after_binding(self):
        browser = object.__new__(ScopedBrowser)
        browser.proc = Mock()
        browser.proc.poll.return_value = 0
        browser.env = {"WEB_TEST_HWND":"10"}
        browser.relaunched = False
        browser._follow_once = Mock()
        browser.close()
        browser._follow_once.assert_not_called()
        browser.proc.wait.assert_not_called()

    def test_failed_close_of_child_is_visible_and_releases_the_process_handle(self):
        browser = object.__new__(ScopedBrowser)
        browser.proc = Mock()
        browser.proc.poll.return_value = None
        browser.relaunched = True
        browser.env = {}
        with patch("orb_browser.ps",return_value="False"):
            with self.assertRaisesRegex(ValueError,"UNCONFIRMED_BROWSER_CLOSE"):
                browser.close()
        browser.proc.release.assert_called_once()
        browser.proc.wait.assert_not_called()
