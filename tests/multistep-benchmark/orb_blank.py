"""Evidence and teardown for a blocked *blank* test browser. No in-run dismissal."""
import ctypes as c
from ctypes import wintypes as wt
import json
import time

from orb_desktop import require

# Never return captions, control values, browser addresses, coordinates or account details.
# No UIA invocation. The modal can only be closed after this trial has already stopped.
READ_BLANK = r"""
Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes
$A=[System.Windows.Automation.AutomationElement]
$CT=[System.Windows.Automation.ControlType]
$PC=[System.Windows.Automation.PropertyCondition]
if(-not $env:WEB_TEST_TIME -or -not $env:WEB_TEST_HWND -or $env:WEB_TEST_BROWSING -cne 'regular' -or $env:NEXA_BENCH_BROWSER -cnotin 'msedge','brave'){throw 'IDENTITY'}
$root=$A::FromHandle([IntPtr][long]$h)
if($root.Current.ProcessId -ne $p.Id -or $root.Current.NativeWindowHandle -ne [long]$h){throw 'HWND_BROKEN'}
$tabs=$root.FindAll('Descendants',$PC::new($A::ControlTypeProperty,$CT::TabItem))
$docs=$root.FindAll('Descendants',$PC::new($A::ControlTypeProperty,$CT::Document))
$tabBlank=($tabs.Count -eq 1 -and $tabs[0].Current.Name -match '^about:blank(\s|$)' )
$docBlank=$docs.Count -eq 0
if($docs.Count -eq 1){
 $v=$null
 if($docs[0].TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$v)){
    $docBlank=([string]$v.Current.Value -ceq 'about:blank')
 }
}
$category='NONE'
$nButtons=0
$nEdits=0
$notice=@()
if($env:WEB_TEST_OWNED_DIALOG -and [long]$env:WEB_TEST_OWNED_DIALOG -ne 0){
 $modal=$A::FromHandle([IntPtr][long]$env:WEB_TEST_OWNED_DIALOG)
 if($modal.Current.ProcessId -ne $p.Id -or $modal.Current.NativeWindowHandle -ne [long]$env:WEB_TEST_OWNED_DIALOG){throw 'POPUP_BROKEN'}
 $category='OWNED_UNKNOWN'
 $nodes=$modal.FindAll('Descendants',[System.Windows.Automation.Condition]::TrueCondition)
 $marks=@($modal.Current.Name)
 foreach($node in $nodes){
  if($node.Current.ControlType -eq $CT::Edit){$nEdits++}
  if($node.Current.ControlType -eq $CT::Button){$nButtons++}
  if($node.Current.IsPassword -or $node.Current.IsOffscreen -or $node.Current.ControlType -notin $CT::Text,$CT::Button,$CT::Window){continue}
  $marks+=$node.Current.Name
 }
 $s=[string]::Join(' ',$marks)
 $d=@{'SIGN_IN'='sign in|sign-in|log in|đăng nhập';'IMPORT'='import|another browser|your browsing|nhập dữ liệu';'FIRST_RUN'='welcome|first.run|get started|chào mừng';'CONSENT'='consent|agree|privacy|accept|đồng ý|riêng tư';'ACCOUNT'='account|profile|sync|hồ sơ|tài khoản';'RESTORE'='restore|khôi phục';'SECURITY'='security|SmartScreen|certificate|warning|bảo mật';'UPDATE'='update|cập nhật';'DEFAULT'='default browser|mặc định'}
 foreach($key in $d.Keys){ if($s -match $d[$key]){$notice+=$key} }
 if($notice.Count -gt 0){$category='CLASSIFIED'}
}
[PSCustomObject]@{enabled=$root.Current.IsEnabled;tabs=$tabs.Count;documents=$docs.Count;blank=$tabBlank -and $docBlank;popup=$category;labels=$notice;buttons=$nButtons;editFields=$nEdits} | ConvertTo-Json -Compress -Depth 2
"""


def disabled_popup(browser):
    def api(name, result, *args):
        fn = getattr(c.WinDLL('user32', use_last_error=True), name)
        fn.restype, fn.argtypes = result, args
        return fn

    visible = api('IsWindowVisible', wt.BOOL, wt.HWND)
    enabled = api('IsWindowEnabled', wt.BOOL, wt.HWND)
    pidfn = api('GetWindowThreadProcessId', wt.DWORD, wt.HWND, c.POINTER(wt.DWORD))
    classname = api('GetClassNameW', c.c_int, wt.HWND, wt.LPWSTR, c.c_int)
    popupfn = api('GetLastActivePopup', wt.HWND, wt.HWND)
    winfn = api('GetWindow', wt.HWND, wt.HWND, wt.UINT)
    main = int(browser.env["WEB_TEST_HWND"])

    def belongs(handle):
        ident = wt.DWORD()
        cls = c.create_unicode_buffer(128)
        return bool(handle and visible(handle) and pidfn(handle, c.byref(ident))
                    and ident.value == browser.proc.pid and classname(handle, cls, len(cls))
                    and cls.value == "Chrome_WidgetWin_1")

    require(belongs(main) and browser.proc.poll() is None, "BROWSER_BINDING_LOST")
    if enabled(main):
        return 0
    dialog = popupfn(main)
    if not dialog or dialog == main:
        dialog = winfn(main, 6)  # GW_ENABLEDPOPUP
    require(dialog != main and belongs(dialog) and enabled(dialog) and winfn(dialog, 4) == main,
            "UNKNOWN_DIALOG_OWNER")
    return dialog


def read_blank(browser, dialog):
    from orb_browser import ps, PROOF
    return json.loads(ps(PROOF + READ_BLANK, dict(browser.env, WEB_TEST_OWNED_DIALOG=str(dialog))))


def close_owned(dialog):
    close = c.WinDLL('user32', use_last_error=True).PostMessageW
    close.argtypes, close.restype = (wt.HWND, wt.UINT, wt.WPARAM, wt.LPARAM), wt.BOOL
    require(close(dialog, 0x10, 0, 0), "DIALOG_NOT_CLOSED")  # WM_CLOSE, never accept an option.


def discard_blank_dialog(browser, *, find=disabled_popup, read=read_blank, close=close_owned):
    rt = browser.live / "runtime"

    def stopped_before_input():
        return (browser.browsing == "regular" and (rt / "stop.request").is_file()
                and not (rt / "driver.ready").exists()
                and not (rt / "evidence/owner-interrupt.json").exists()
                and str(browser.proc.pid) == browser.env.get("WEB_TEST_PID")
                and browser.env.get("WEB_TEST_HWND") and browser.env.get("WEB_TEST_TIME"))

    if not stopped_before_input():
        return
    dialog = find(browser)
    if not dialog:
        return
    browser.check()
    info = read(browser, dialog)
    labels = set(info["labels"])
    require(labels.issubset({"SIGN_IN","IMPORT","FIRST_RUN","CONSENT","ACCOUNT","RESTORE",
                              "SECURITY","UPDATE","DEFAULT"}), "UNKNOWN_MODAL_METADATA")
    print("STARTUP_MODAL", ",".join(sorted(labels)) or "UNKNOWN", "single_blank", info["blank"] is True,
          flush=True)
    require(info["enabled"] is False and info["tabs"] == 1 and info["blank"] is True
            and info["documents"] in (0, 1), "CANNOT_CONFIRM_EMPTY_BROWSER")
    browser.check()
    require(find(browser) == dialog and stopped_before_input(), "DIALOG_CHANGED")
    close(dialog)
    # Teardown only. Do not let a new dialog take the first one's place.
    deadline = time.monotonic() + 3
    while browser.proc.poll() is None:
        current = find(browser)
        if not current:
            state = read(browser, 0)
            require(stopped_before_input() and state["tabs"] == 1 and state["blank"] is True
                    and state["enabled"] is True and not find(browser), "BLANK_CHANGED")
            return
        require(current == dialog and time.monotonic() < deadline, "DIALOG_REMAINS")
        time.sleep(.05)
