"""Offline profile and immutable task checks. No window, input, profile, network or database."""
import json
import os
from pathlib import Path
import runpy
import subprocess
import unittest

from orb_batch import verify_profile_check
from orb_browser import APPS, PROOF, browser_args
from orb_desktop import verify_window_boundary
from orb_prepare import HERE, read, web_case, browser_mode

WEB = runpy.run_path(str(HERE / "web-bench.py"))


class RegularWindow(unittest.TestCase):
    def test_both_profiles_keep_all_16_tasks_limits_and_oracles(self):
        spec = json.loads(read(HERE / "web-rotation.json"))
        for arm, label in (("edge", "Microsoft Edge"), ("brave", "Brave")):
            for index in range(16):
                legacy = web_case(arm, index)
                current = web_case(arm, index, "regular")
                raw = spec["cases"][index]
                self.assertEqual(web_case(arm, index, "private"), legacy)
                self.assertEqual(dict(current, task=legacy["task"]), legacy)
                self.assertEqual(current["task"], spec["scope"].replace("Microsoft Edge InPrivate", label, 1)
                                 + raw["task"] + spec["limits"])
                self.assertEqual(current["verify"], raw["verify"])
                self.assertNotIn("Private", current["task"])
                self.assertNotIn("InPrivate", current["task"])

    def test_mode_is_explicit_and_bound_to_browser_trials_only(self):
        self.assertEqual("private", browser_mode({"arm":"edge"}))
        self.assertEqual("regular", browser_mode({"arm":"brave","browserMode":"regular"}))
        for arm, mode in (("windows","regular"),("stop","private"),("edge",None),("edge","normal"),
                          ("other","regular"),("brave",""),("edge",True)):
            with self.assertRaises(ValueError):
                browser_mode(dict(arm=arm,browserMode=mode))
        with self.assertRaises(ValueError):
            web_case("edge", 0, "profile")
        with self.assertRaises(ValueError):
            web_case("brave", True, "regular")

    def test_blank_new_profile_only_without_incognito_or_browser_automation(self):
        for arm, (exe, flag, _) in APPS.items():
            folder = Path("test") / ("trial-" + "a"*12) / APPS[arm][2]
            legacy = browser_args(arm,folder,"private")
            current = browser_args(arm,folder,"regular")
            self.assertEqual(Path(current[0]),exe)
            self.assertEqual(current[-1],"about:blank")
            self.assertEqual(current.count("--user-data-dir="+str(folder)),1)
            self.assertEqual(current,["--profile-directory=Default" if f==flag else f for f in legacy])
            self.assertEqual(current.count("--profile-directory=Default"),1)
            for banned in ("--guest","--inprivate","--incognito","--disable-features","--disable-web-security",
                           "--enable-automation","--remote-debugging-port","--disable-background-networking"):
                self.assertNotIn(banned, " ".join(current))
        with self.assertRaises(ValueError):
            browser_args("edge",Path("test"),"bad")

    def test_profile_cannot_be_confused_in_powershell_status_or_samples(self):
        for mode, other in (("regular","private"),("private","regular")):
            success = ("VERIFIED_"+mode.upper()+"_WINDOW").encode()
            verify_profile_check(subprocess.CompletedProcess([],0,success+b"\r\n",b""),mode)
            for code, data in ((1,success),(0,success+b" suffix"),(0,b""),(0,success)):
                with self.assertRaises(ValueError):
                    verify_profile_check(subprocess.CompletedProcess([],code,data,b"secret"),
                                         other if code==0 and data==success else mode)
            one = dict(hwnd=11,inPrivate=mode=="private",browserMode=mode)
            verify = WEB["verify_samples"]
            verify([one],mode,"11")
            for wrong in ({},dict(one,hwnd=13),dict(one,inPrivate=mode!="private"),dict(one,browserMode=other),
                          dict(one,inPrivate=int(mode=="private"))):
                with self.assertRaises(ValueError):
                    verify([one,wrong],mode,"11")
            with self.assertRaises(ValueError):
                verify([],mode,"11")

    def test_browser_epoch_and_mode_must_match_agent_boundary(self):
        for arm in APPS:
            for mode in ("regular","private"):
                meta = dict(protocol="DESKTOP_GUI_N10",arm=arm,browserMode=mode)
                env = dict(WEB_TEST_PID="23",WEB_TEST_TIME="116444736100000000",WEB_TEST_HWND="43",
                           WEB_TEST_BROWSING=mode,NEXA_BENCH_BOUNDARY="23:10000:43")
                verify_window_boundary(meta,"off",False,env)
                for key in env:
                    with self.assertRaises(ValueError, msg=key):
                        verify_window_boundary(meta,"off",False,{**env,key:"99"})
                with self.assertRaises(ValueError):
                    verify_window_boundary(meta,"off",True,env)

    @unittest.skipUnless(os.name == "nt", "Windows PowerShell contract")
    def test_profile_token_conflicts_and_fake_page_cannot_pass(self):
        # Test only pure predicates, never look up a process or UI.
        check = PROOF[PROOF.index("function Test-LaunchProfile"):PROOF.index("$p=Get-Process")]
        source = read(HERE / "web-observe.ps1")
        check += source[source.index("function Test-ObservedMode"):source.index("function Get-TestBrowser")]
        check += r"""
$ErrorActionPreference='Stop'
$p='D:\test\trial-123\Brave'
$a=@('brave.exe',('--user-data-dir='+$p),'--profile-directory=Default','--new-window','about:blank')
if(-not (Test-LaunchProfile $a $p 'regular' 'brave')){exit 1}
foreach($bad in @('--inprivate','--incognito','--guest','--incognito=1','-inprivate','--profile-directory=Bob','--user-data-dir=D:\else','--profile-directory=Default')){
 if(Test-LaunchProfile ($a+@($bad)) $p 'regular' 'brave'){exit 2}
}
$b=@('msedge.exe',('--user-data-dir='+$p),'--inprivate','--new-window','about:blank')
if(-not (Test-LaunchProfile $b $p 'private' 'msedge')){exit 3}
if(Test-LaunchProfile $b $p 'private' 'brave'){exit 4}
if(Test-LaunchProfile $a $p 'private' 'brave'){exit 5}
if(Test-LaunchProfile $b $p 'regular' 'msedge'){exit 6}
if(Test-LaunchProfile $a 'D:\user' 'regular' 'brave'){exit 7}
if(Test-LaunchProfile $a $p 'regular' 'unknown'){exit 8}
if(Test-LaunchProfile ($a[0..3]) $p 'regular' 'brave'){exit 9}
if(Test-ObservedMode 'regular' $true $true){exit 10}
if(Test-ObservedMode 'regular' $false $false){exit 11}
if(-not (Test-ObservedMode 'regular' $true $false)){exit 12}
if(Test-ObservedMode 'private' $true $false){exit 13}
if(-not (Test-ObservedMode 'private' $true $true)){exit 14}
if(Test-ObservedMode 'unknown' $true $false){exit 15}
"""
        subprocess.run(["powershell.exe","-NoProfile","-NonInteractive","-Command",check],
                       check=True,capture_output=True,stdin=subprocess.DEVNULL,timeout=15)

    @unittest.skipUnless(os.name == "nt", "Windows PowerShell contract")
    def test_real_observer_header_rejects_stale_or_swapped_profile_before_uia(self):
        # Only exercise the evidence header on generated metadata, no browser or input.
        from tempfile import TemporaryDirectory
        source = read(HERE / "web-observe.ps1")
        header = source[source.index("$trial=Get-Content"):source.index("function Is(")]
        with TemporaryDirectory() as root:
            test = Path(root).resolve() / "abcdef0-trial1234567890ab"
            live = test / "live"
            evidence = live / "runtime/evidence"
            evidence.mkdir(parents=True)
            for arm, name, mode, flag in (("brave", "Brave", "regular", "--profile-directory=Default"),
                                          ("edge", "Edge", "private", "--inprivate")):
                folder = test / "trial-1234567890ab" / name
                folder.mkdir(parents=True)
                (live / "trial.json").write_text(json.dumps(dict(arm=arm,browserMode=mode)),encoding="utf-8")
                proof = dict(pid=321,hwnd="456",started="116444736100000000",arm=arm,mode=flag,browserMode=mode)
                (evidence / (mode+"-window.json")).write_text(json.dumps(proof),encoding="utf-8")
                env = dict(os.environ, T_LIVE=str(live),T_CASE="Check"+mode.title(),
                           WEB_TEST_PID="321",WEB_TEST_HWND="456",WEB_TEST_TIME=proof["started"],
                           WEB_TEST_PROFILE=str(folder),WEB_TEST_MODE=flag,WEB_TEST_BROWSING=mode)
                check = r"""
$ErrorActionPreference='Stop'
$L=$env:T_LIVE
$Case=$env:T_CASE
function Verify {
""" + header + r"""
}
Verify
foreach($key in @("WEB_TEST_PID","WEB_TEST_TIME","WEB_TEST_HWND","WEB_TEST_PROFILE","WEB_TEST_MODE","WEB_TEST_BROWSING")){
    $original=[Environment]::GetEnvironmentVariable($key)
    [Environment]::SetEnvironmentVariable($key, ($original+'X'))
    try{Verify;exit 1}
    catch{if($_.Exception.Message -notin 'MODE_MISMATCH','BROWSER_IDENTITY_CHANGED'){exit 2}}
    finally{[Environment]::SetEnvironmentVariable($key,$original)}
}
$Case=if($Case -ceq 'CheckPrivate'){'CheckRegular'}else{'CheckPrivate'}
try{Verify;exit 3}catch{if($_.Exception.Message -ne 'MODE_MISMATCH'){exit 4}}
$Case='Web'
Verify
"""
                done = subprocess.run(["powershell.exe","-NoProfile","-NonInteractive","-Command",check],
                                      capture_output=True,stdin=subprocess.DEVNULL,timeout=15,env=env)
                self.assertEqual(done.returncode,0,done.stderr[:350])


if __name__ == "__main__":
    unittest.main()
