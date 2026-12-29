"""Materialize a fresh 1135 trial, without opening an app, a database, or a model connection."""
from pathlib import Path
import hashlib
import json
import os
import re
import runpy
import shutil
import subprocess
from uuid import uuid4

from orb_desktop import require, require_g4

HERE = Path(__file__).resolve().parent
ROOT = Path("D:/jarvis/.local/duet-20261225/1135-fixes")
PREFIX = "nexa_cua_candidate_duet_1135_"
STOP = runpy.run_path(str(HERE / "stop-bench.py"))


def once(text, old, new):
    require(text.count(old) == 1, "UNEXPECTED_TEMPLATE:" + old[:45])
    return text.replace(old, new)


def digest(path):
    with path.open("rb") as src:
        return hashlib.file_digest(src, "sha256").hexdigest()


def read(path):
    return path.read_text(encoding="utf-8-sig")


def write(path, text):
    with path.open("x", encoding="utf-8-sig" if path.suffix == ".ps1" else "utf-8", newline="\n") as dst:
        dst.write(text)


def package_for(tag):
    require(re.fullmatch("[a-f0-9]{7}", tag), "BAD_SOURCE")
    folder = ROOT / tag
    package = folder / "live/nexa-desktop-1135"
    require(package.resolve(strict=True) == package, "UNEXPECTED_REAL_PATH")
    data = json.loads(read(package / "release.json"))
    gate = json.loads(read(folder / "g5-preflight.json"))
    require(gate["ok"] is True and all(c["status"] in ("INFO", "PASS") for c in gate["checks"])
            and any(c["name"] == "source" and c["detail"] == "duet/windows-integration-20261225@" + tag
                    for c in gate["checks"]), "G5_REQUIRED")
    require(data["scope"] == "isolated-candidate" and data["sequence"] == 1135 and data["migration"] == 60
            and re.fullmatch(tag + "[0-9a-f]{33}", data["source"]), "CANDIDATE_REQUIRED")
    listed = set()
    for entry in data["inventory"]:
        path = package / entry["path"]
        require(path.resolve(strict=True) == path and path.is_relative_to(package) and path not in listed,
                "BAD_RELEASE_PATH")
        require(path.stat().st_size == entry["bytes"] and digest(path) == entry["sha256"], "BAD_HASH")
        listed.add(path)
    require(len(listed) >= 98 and all(package / p in listed for p in
            ("jarvis-server-0.0.1.jar", "jarvis-agent-0.0.1.jar", "desktop/JARVIS.exe", "driver/cua_driver_sdk.dll")),
            "INCOMPLETE_PACKAGE")
    return package, data


def browser_mode(meta):
    if meta["arm"] not in ("brave", "edge"):
        require("browserMode" not in meta, "NON_BROWSER_MODE")
        return None
    # Trials sealed before the regular-window experiment were exclusively private.
    mode = meta.get("browserMode", "private")
    require(mode in ("regular", "private"), "UNSUPPORTED_BROWSER_MODE")
    return mode


def web_case(browser, submitted, mode="private"):
    require(browser in ("brave", "edge") and type(submitted) is int and 0 <= submitted < 16, "BAD_ROTATION")
    browser_mode(dict(arm=browser, browserMode=mode))
    base = runpy.run_path(str(HERE / "web-rotation.py"))
    rows = (runpy.run_path(str(HERE / "brave-rotation.py"))["brave_cases"]()
            if browser == "brave" else base["load_cases"]())
    selected = base["select"](rows, submitted, 1)[0]
    if mode == "private":
        return selected
    spec = json.loads(read(HERE / "web-rotation.json"))
    scope = spec["scope"]
    old = scope if browser == "edge" else once(scope, "Microsoft Edge InPrivate", "Brave Private")
    label = "Microsoft Edge" if browser == "edge" else "Brave"
    regular = once(scope, "Microsoft Edge InPrivate", label)
    require(selected["task"].startswith(old), "UNKNOWN_SCOPE_PREFIX")
    return dict(selected, task=regular + selected["task"][len(old):])


def windows_case(name):
    spec = json.loads(read(HERE / "windows-cases.json"))
    cases = [c for c in spec["cases"] if c["group"] != "reaction" and c["id"] == name]
    require(len(cases) == 1, "NOT_WINDOWS_23")
    return cases[0]


def starter(package, live, db, g4):
    here = package.parent
    source = "start-1135.ps1" if g4 == "on" else "start-1135-g4off.ps1"
    ps = read(here / "runtime" / source)
    require_g4(ps, g4)
    require("if($ordinal -lt 3462 -or $ordinal -ge 4662)" in ps and
            "[Math]::Min((8000-$ordinal),(4662-$ordinal))" in ps, "BUDGET_GUARD_REQUIRED")
    ps = once(ps, "$base='" + here.as_posix() + "'", "$base='" + live.as_posix() + "'")
    ps = once(ps, '$pkg="$base/nexa-desktop-1135"', "$pkg='" + package.as_posix() + "'")
    ps = once(ps, "$db='" + PREFIX + here.parent.name + "'", "$db='" + db + "'")
    ps = once(ps, "$boot/staging-classes;", "$base/driver/classes;")
    for operation in ("create", "drop"):
        ps = once(ps, f"TempDbAdmin {operation} $db", f'FreshTrialDb {operation} $db "$r/trial-db.oid"')
    ps = once(ps, "JARVIS_DESKTOP_START_AT='-1000,60'", "JARVIS_DESKTOP_START_AT='250,60'")
    # Keep cleanup live even if the owner interrupts during pairing or server startup.
    ps = once(ps, '$r="$base/runtime"', '''$r="$base/runtime"
function Assert-TrialActive {
    if($env:NEXA_BENCH_QUIET -ne (Split-Path (Split-Path $base -Parent) -Leaf) -or
       (Test-Path -LiteralPath "$r/stop.request") -or -not (Test-Path -LiteralPath "$r/guard.ready")){
       throw 'TRIAL_STOPPED'
    }
}
Assert-TrialActive''')
    for needle in ("& $java -cp $cp FreshTrialDb create", "$server=Start-Process", "if($server.HasExited){break}",
                   '& python "$r/bootstrap-1135.py"', "$orb=Start-Process", "if($orb.HasExited){break}"):
        ps = once(ps, needle, "Assert-TrialActive\n    " + needle)
    return ps


def orb_helper(template, package, live):
    text = read(template)
    require(str((package / "desktop/JARVIS.exe").as_posix()) in text, "ORB_INPUT_TARGET")
    # Only three operations on the observed Orb. Never clear a draft or send a shortcut to another app.
    for first, after in (("to-second-screen", "click"), ("clear", "submit"), ("esc-stop", None)):
        pos = text.index('            case "' + first + '"')
        end = text.index('            case "' + after + '"' if after else "            default ->", pos)
        text = text[:pos] + text[end:]
    for call in ("sender.clickAt(x, y);", "sender.typeUnicode(text);", 'sender.sendHotkey("enter");'):
        check = ('if (Files.exists(Path.of("' + (live / "runtime/stop.request").as_posix() +
                 '"))) throw new IllegalStateException("TRIAL_INTERRUPTED");\n                ')
        text = once(text, call, check + call)
    text = once(text, "sender.typeUnicode(text);", "ensureForeground(h, hwnd);\n                sender.typeUnicode(text);")
    return text


def supplementary(meta):
    """S1 exercises the real stop path against its own probe, never a browser or a Windows deck."""
    if meta.get("protocol") == "S1_SUPPLEMENT":
        require(meta["arm"] == "stop" and meta["g4"] == "off" and meta.get("submitted") is None
                and meta.get("case") in ("s1-type", "s1-drag"), "S1_ONLY")
        return True
    require(meta.get("protocol", "DESKTOP_GUI_N10") == "DESKTOP_GUI_N10"
            and meta.get("case") not in ("s1-type", "s1-drag"), "BAD_PROTOCOL")
    return False


def trial_identity(folder, meta):
    browser_mode(meta)
    prefix = "-s1trial" if supplementary(meta) else "-trial"
    match = re.fullmatch("([a-f0-9]{7})" + prefix + "([a-f0-9]{12})", folder)
    require(match, "BAD_SESSION_ID")
    require(meta["tag"] == match[1] and meta["db"] == PREFIX + match[1] + "_" + match[2], "DB_IDENTITY")


def materialize(tag, arm, g4, case=None, submitted=None, *, s1=None, regular=False):
    require(type(regular) is bool and (not regular or arm in ("edge", "brave")), "BAD_REGULAR_ARM")
    if s1 is not None:
        require(arm == "stop" and g4 == "off" and s1 in ("type", "drag")
                and case is None and submitted is None, "S1_ONLY")
    require(arm in ("stop", "windows", "edge", "brave") and g4 in ("on", "off"), "INVALID_ARM")
    if arm in ("brave", "edge"):
        mode = "regular" if regular else "private"
        case = web_case(arm, submitted, mode)["id"]
    elif arm == "windows":
        windows_case(case)
    else:
        case = "s1-" + s1 if s1 else "stop"
    package, release = package_for(tag)
    suffix = uuid4().hex[:12]
    batch = ROOT / (tag + ("-s1trial" if s1 else "-trial") + suffix)
    require(batch.resolve() == batch, "FOLDER_REDIRECT")
    batch.mkdir()
    live = batch / "live"
    runtime, driver = live / "runtime", live / "driver"
    src = package.parent
    for path in (runtime / "evidence", driver / "classes", runtime / "tmp"):
        path.mkdir(parents=True)
    db = PREFIX + tag + "_" + suffix
    meta = dict(tag=tag, source=release["source"], arm=arm, db=db, case=case, g4=g4, submitted=submitted,
                inventory=len(release["inventory"]), protocol="S1_SUPPLEMENT" if s1 else "DESKTOP_GUI_N10")
    if arm in ("brave", "edge"):
        meta["browserMode"] = mode
    write(live / "trial.json", json.dumps(meta))
    config = runtime / "start-1135.ps1"
    write(config, starter(package, live, db, g4))
    bootstrap = read(src / "runtime/bootstrap-1135.py")
    if s1 or arm in ("brave", "edge"):
        bootstrap = once(bootstrap, '            JAVA_EXE,',
                         '''            JAVA_EXE,
            "-Dnexa.candidate.window=" + os.environ["NEXA_BENCH_BOUNDARY"],''')
    write(runtime / "bootstrap-1135.py", bootstrap)
    if s1:
        receipts = once(read(src/"runtime/receipts-readonly.sql"), "'agentStatus',e.output->>'status',",
                        "'agentStatus',e.output->>'status','interruption',e.output->'interruption','verified',e.output->>'verification',")
        require(receipts.strip().upper().startswith("BEGIN READ ONLY"), "READ_ONLY_SQL")
        write(runtime/"receipts-readonly.sql",receipts)
    else:
        shutil.copyfile(src / "runtime/receipts-readonly.sql", runtime / "receipts-readonly.sql")
    write(driver / "orb-package.txt", str(package))
    for name in ("orb_desktop.py", "pointer_visibility.py", "orb_progress.py", "orb-input.ps1"):
        shutil.copyfile(HERE / name, driver / name)
    if arm == "stop":
        legacy = read(src / "driver/case.py")
        legacy = once(legacy, src.as_posix(), live.as_posix())
        legacy = legacy[:legacy.index("print('requests'")] + "print('requests', u0, '->', used())\n"
        legacy = legacy.replace(PREFIX + tag, db)
        require(db in legacy, "BAD_STOP_DB")
        write(driver / "case.py", legacy)
        STOP["patch"](live, g4)
        if s1:
            shutil.copyfile(HERE/"s1-watch.ps1",driver/"watch-stop.ps1")
            write(driver/"s1-goal.txt",("Chỉ dùng cửa sổ StopProbe đang mở. Gõ các số từ 000 đến 159, mỗi số có ba chữ số và theo sau một khoảng trắng, trên cùng một dòng. Không lưu."
                             if case=="s1-type" else "Chỉ dùng cửa sổ StopProbe đang mở. Kéo hình vuông hồng sang hình vuông xanh trong cửa sổ đó."))
            require("messages.ndjson" not in read(driver/"case-stop.py"), "NO_MESSAGES")
            require("ExecutionPolicy" not in read(driver/"case-stop.py"), "KEEP_EXECUTION_POLICY")
        STOP["validate_stub"](read(config), g4)
    else:
        for name in ("case.py", "case-real.py"):
            shutil.copyfile(HERE / "orb_case.py", driver / name)
        for name in ("watch.ps1", "watch-real.ps1"):
            shutil.copyfile(HERE / "wait-orb.ps1", driver / name)
        if arm in ("brave", "edge"):
            shutil.copyfile(HERE / "web-observe.ps1", driver / "web-observe.ps1")
            for name in ("orb-web-evidence.sql", "orb-web-delivery.sql"):
                shutil.copyfile(HERE / name, runtime / name)
    write(driver / "FreshTrialDb.java", once(read(HERE / "FreshTrialDb.java"), '"TRIAL_BENCHMARK"', '"' + db + '"'))
    write(driver / "CandidateNexaOrbInput.java", orb_helper(src / "driver/CandidateNexaOrbInput.java", package, live))
    env = {**os.environ, "TMP": str(runtime / "tmp"), "TEMP": str(runtime / "tmp")}
    subprocess.run([str(Path(env["JAVA_HOME"]) / "bin/javac.exe"), "-encoding", "UTF-8", "-cp",
                    str(package / "jarvis-agent-0.0.1.jar"), "-d", str(driver / "classes"),
                    str(driver / "FreshTrialDb.java"), str(driver / "CandidateNexaOrbInput.java")]
                   + ([str(HERE / "MarkerLocations.java")] if s1 else []),
                   cwd=live, env=env, timeout=45, check=True)
    if arm == "stop":
        subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                        "$ErrorActionPreference='Stop';Add-Type -Path '" + str(HERE / ("s1-probe.cs" if s1 else "stop-probe.cs")) +
                        "' -ReferencedAssemblies System.Windows.Forms,System.Drawing -OutputAssembly '" +
                        str(driver / "StopProbe.exe") + "' -OutputType WindowsApplication"],
                       cwd=live, env=env, timeout=45, check=True)
    manifest = {path.relative_to(live).as_posix(): digest(path) for path in live.rglob("*") if path.is_file()}
    write(live / "trial-files.json", json.dumps(manifest, indent=1))
    return live


def verify_trial(live):
    require(live.resolve(strict=True) == live and live.name == "live" and live.parent.parent == ROOT, "BAD_TRIAL")
    meta = json.loads(read(live / "trial.json"))
    trial_identity(live.parent.name, meta)
    files = json.loads(read(live / "trial-files.json"))
    require(files == {p.relative_to(live).as_posix(): digest(p) for p in live.rglob("*")
                      if p.is_file() and p != live / "trial-files.json"}, "TRIAL_ALREADY_USED_OR_FILES_CHANGED")
    require("runtime/start-1135.ps1" in files and "driver/orb-input.ps1" in files, "INCOMPLETE_TRIAL")
    ps = read(live / "runtime/start-1135.ps1")
    require_g4(ps, meta["g4"])
    if meta["arm"] == "stop":
        STOP["validate_stub"](ps, meta["g4"])
    return meta


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--g4", choices=["on", "off"], required=True)
    parser.add_argument("--arm", choices=["windows", "edge", "brave", "stop"], required=True)
    parser.add_argument("--case")
    parser.add_argument("--regular", action="store_true", help="Fresh ordinary browser window in a new profile")
    parser.add_argument("--s1", choices=["type", "drag"], help="S1 only: --arm stop --g4 off, local loopback")
    parser.add_argument("--submitted", type=int)
    path = materialize(**vars(parser.parse_args()))
    verify_trial(path)
    print("READY_OFFLINE", path)
