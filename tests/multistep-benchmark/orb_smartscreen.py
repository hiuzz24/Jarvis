"""Read only the SmartScreen setting. Never print or persist profile contents or change a policy."""
import json,sys,time,winreg
from pathlib import Path
BASE=Path("D:/jarvis/.local/duet-20261225/1135-fixes").resolve()
def check(profile):
    profile=Path(profile).resolve(strict=True)
    if not profile.is_relative_to(BASE) or profile.name!="Edge" or not profile.parent.name.startswith('trial'):raise ValueError("not an isolated trial")
    return _state(profile)


def check_desktop():
    # The Windows deck asks the Agent to launch the installed browser. The Owner authorized
    # using the existing desktop session; the web rotation always uses check() above instead.
    import os
    root = Path(os.environ["LOCALAPPDATA"]) / "Microsoft/Edge/User Data"
    if not root.is_dir() or root.resolve() != root:
        return "UNCONFIRMED"
    return _state(root)


def _state(profile):
    state=profile/"Local State"
    if state.resolve()!=state:raise ValueError("profile redirection")
    if not state.is_file():return "UNCONFIRMED"
    for hive in (winreg.HKEY_CURRENT_USER,winreg.HKEY_LOCAL_MACHINE):
        for sub in ("",r"\Recommended"):
            try:
                with winreg.OpenKey(hive,r"SOFTWARE\Policies\Microsoft\Edge"+sub) as key:
                    n,typ=winreg.QueryValueEx(key,"SmartScreenEnabled")
                    if typ!=winreg.REG_DWORD or n!=1:return "DISABLED_OR_INVALID_POLICY"
            except FileNotFoundError:pass
    try:
        enabled=json.loads(state.read_bytes()).get("smartscreen",{}).get("enabled")
    except (OSError,ValueError):return "UNCONFIRMED"
    return "ENABLED" if enabled is True else "DISABLED" if enabled is False else "UNCONFIRMED"
if __name__=="__main__":
    result="UNCONFIRMED"
    for _ in range(30):
        result=check(sys.argv[1])
        if result!="UNCONFIRMED":break
        time.sleep(.2)
    print("TRIAL_EDGE_SMARTSCREEN",result)
    sys.exit(0 if result=="ENABLED" else 1)
