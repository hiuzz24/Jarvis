"""Read-only display and startup checks shared by the isolated Windows and Stop runs."""
import ctypes as c
import json
import hashlib
import os
import re
import struct
from pathlib import Path
import subprocess
from dataclasses import dataclass

if os.name == "nt":
    u = c.WinDLL("user32", use_last_error=True)


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def capture():
    for _ in range(4):
        n,m=c.c_uint(),c.c_uint()
        require(u.GetDisplayConfigBufferSizes(2,c.byref(n),c.byref(m))==0,'sizes')
        p,q=c.create_string_buffer(72*n.value),c.create_string_buffer(64*m.value)
        rc=u.QueryDisplayConfig(2,c.byref(n),p,c.byref(m),q,None)
        if rc==122:continue
        require(rc==0,('query',rc))
        return p.raw[:n.value*72],q.raw[:m.value*64]
    raise RuntimeError('unstable display')
def describe(data):
    p,q=data
    rows=[]
    for i in range(0,len(p),72):
        x=p[i:i+72]
        src,mid,target,kind,rot,scale,num,den=(struct.unpack_from('<II',x,8)+(struct.unpack_from('<I',x,28)+struct.unpack_from('<IIIII',x,36)))
        require(mid<len(q)//64,'bad source')
        info=q[mid*64:(mid+1)*64]
        require(info[:4]==b'\1\0\0\0' and info[8:16]==x[:8] and info[4:8]==x[8:12],'wrong mode')
        width,height,fmt,left,top=struct.unpack_from('<IIIii',info,16)
        name=c.create_string_buffer(84)
        name[:20]=struct.pack('<II',1,84)+x[:12]
        require(u.DisplayConfigGetDeviceInfo(name)==0,'source name')
        screen=name.raw[20:].decode('utf-16le').split('\x00')[0]
        rows.append((screen,kind,left,top,width,height,rot,scale,num,den,fmt,src,target))
    return sorted(rows)


@dataclass(frozen=True)
class Laptop:
    left: int
    top: int
    width: int
    height: int

    def contains(self, left, top, width, height):
        return (width > 0 and height > 0 and self.left <= left and self.top <= top
                and left + width <= self.left + self.width and top + height <= self.top + self.height)

    def env(self):
        return {"NEXA_BENCH_DISPLAY": ",".join(map(str, (self.left, self.top, self.width, self.height)))}

    def probe(self):
        # The position is a property of the test window, not an input coordinate.
        x, y = self.left + (self.width - 1000) // 2, self.top + (self.height - 520) // 2
        require(self.contains(x, y, 1000, 520), "PROBE_DOES_NOT_FIT")
        return [str(x), str(y), str(self.left), str(self.top), str(self.width), str(self.height)]


def sole_panel(rows):
    # DISPLAYCONFIG_OUTPUT_TECHNOLOGY_INTERNAL, embedded DisplayPort / UDI or LVDS.
    # A cloned source may have multiple targets even if the desktop reports one monitor.
    require(len(rows) == 1, "WINDOW_PLACE_UNKNOWN")
    name, kind, x, y, width, height = rows[0][:6]
    require(name and kind in INTERNAL and width > 0 and height > 0,
            "WINDOW_PLACE_UNKNOWN")
    return Laptop(x, y, width, height)


INTERNAL = (0x80000000, 11, 13, 6)
EXTERNAL_PRIMARY = "external-primary"
DISPLAY_KEY = "NEXA_BENCH_WEB_LAYOUT"


@dataclass(frozen=True)
class ExternalWebPanel(Laptop):
    name: str
    other: tuple
    layout: str

    def env(self):
        return {**super().env(), DISPLAY_KEY: self.layout, "NEXA_BENCH_PRIMARY": self.name,
                "NEXA_BENCH_INTERNAL": ",".join(map(str, self.other))}


def external_web_panel(rows, arm):
    # Only an explicit web trial on one internal panel and one extended primary
    # HDMI / external DisplayPort panel. Coordinates are physical and never remapped.
    require(arm in ("edge", "brave") and len(rows) == 2, "EXTERNAL_WEB_ONLY")
    external = [r for r in rows if r[1] in (5, 10)]
    internal = [r for r in rows if r[1] in INTERNAL]
    require(len(external) == len(internal) == 1, "UNKNOWN_DISPLAY_PAIR")
    name, _, left, top, width, height = external[0][:6]
    laptop_name, _, x, y, w, h = internal[0][:6]
    require(name and laptop_name and name != laptop_name and left == top == 0
            and min(width, height, w, h) > 0, "EXTERNAL_NOT_PRIMARY")
    require(x + w <= 0 or y + h <= 0 or x >= width or y >= height, "OVERLAPPING_DISPLAYS")
    digest = hashlib.sha256(json.dumps(sorted(rows), separators=(",", ":")).encode("utf8")).hexdigest()
    return ExternalWebPanel(left, top, width, height, name, (laptop_name, x, y, w, h), digest)


def display(arm, selection="laptop"):
    require(selection in ("laptop", EXTERNAL_PRIMARY), "BAD_DISPLAY_CHOICE")
    if selection == "laptop":
        return laptop()
    require(os.name == "nt" and u.SetThreadDpiAwarenessContext(c.c_void_p(-4)), "DPI_CONTEXT_UNAVAILABLE")
    first = describe(capture())
    panel = external_web_panel(first, arm)
    require(first == describe(capture()), "DISPLAY_CHANGED")
    return panel


def bound_display(arm, env):
    if DISPLAY_KEY not in env:
        require(not env.get("NEXA_BENCH_PRIMARY") and not env.get("NEXA_BENCH_INTERNAL"), "MISSING_DISPLAY_KEY")
        return laptop()
    panel = display(arm, EXTERNAL_PRIMARY)
    require(all(env.get(key) == value for key, value in panel.env().items()), "DISPLAY_CHANGED")
    return panel


def laptop():
    require(os.name == "nt", "WINDOW_PLACE_UNKNOWN")
    require(u.SetThreadDpiAwarenessContext(c.c_void_p(-4)), "DPI_CONTEXT_UNAVAILABLE")
    first = describe(capture())
    panel = sole_panel(first)
    require(first == describe(capture()), "DISPLAY_CHANGED")
    return panel


def require_g4(text, expected):
    require(expected in ("on", "off"), "EXPLICIT_G4_REQUIRED")
    value = "true" if expected == "on" else "false"
    env = re.findall(r"(?im)^\s*\$env:NEXA_NATIVE_MULTISTEP\s*=\s*'([^']*)'\s*$", text)
    jvm = re.findall(r"(?i)-Dnexa\.native\.multistep=([a-z0-9]+)", text)
    require(env == [value] and jvm == [value] and text.lower().count("nexa_native_multistep") == 1
            and text.lower().count("nexa.native.multistep") == 1, "G4_FLAG_MISMATCH")


def verify_window_boundary(meta, expected, stub, env):
    if meta.get("protocol") == "S1_SUPPLEMENT":
        require(stub and expected == meta["g4"] == "off" and meta["arm"] == "stop"
                and env.get("S1_MODE") in ("type", "drag")
                and meta["case"] == "s1-" + env["S1_MODE"], "WRONG_START_MODE")
        fields = ["NEXA_STOP_PROBE_PID", "S1_TIME", "S1_HWND"]
    elif meta["arm"] in ("edge", "brave"):
        mode = meta.get("browserMode", "private")
        require(not stub and mode in ("regular", "private") and mode == env.get("WEB_TEST_BROWSING"),
                "WRONG_BROWSER_MODE")
        fields = ["WEB_TEST_PID", "WEB_TEST_TIME", "WEB_TEST_HWND"]
    else:
        require(not env.get("NEXA_BENCH_BOUNDARY"), "WRONG_WINDOW_LIMIT")
        return
    require(all(re.fullmatch(r"[0-9]+", env.get(field, "")) for field in fields), "WRONG_WINDOW_LIMIT")
    pid, stamp, hwnd = (int(env[field]) for field in fields)
    started = stamp // 10000 - 11644473600000
    require(min(pid, started, hwnd) > 0 and env.get("NEXA_BENCH_BOUNDARY") == f"{pid}:{started}:{hwnd}",
            "WRONG_WINDOW_LIMIT")


def verify_running(live, expected, stub):
    """Bind measurements to the started JVM, not a claim in release.json or an edited script."""
    rt = live / "runtime"
    pid = json.loads((rt / "candidate-pids.json").read_text(encoding="utf-8-sig"))
    server_id, started = int(pid["serverPid"]), int(pid["serverStartMs"])
    require(server_id > 0 and started > 0, "BAD_SERVER_IDENTITY")
    expected_config = "true" if expected == "on" else "false"
    cloud_guard = "true" if stub else "false"
    # Return only a boolean. Do not persist a JVM command line.
    command = r"""
$ErrorActionPreference='Stop'
$p=Get-Process -Id ([int]$env:BENCH_SERVER_PID)
if (([DateTimeOffset]$p.StartTime.ToUniversalTime()).ToUnixTimeMilliseconds() -ne [long]$env:BENCH_SERVER_START) {exit 1}
$a=(Get-CimInstance Win32_Process -Filter ("ProcessId="+$p.Id)).CommandLine
foreach ($pair in @(("nexa.native.multistep="+$env:BENCH_G4),("nexa.candidate.block-cloud-model="+$env:BENCH_LOCAL))) {
    $key=$pair.Split("=")[0]
    $values=[regex]::Matches($a, ('-D'+[regex]::Escape($key)+'=[^\s"]+'))
    if ($values.Count -ne 1 -or $values[0].Value -cne ("-D"+$pair)) {exit 2}
}
if ($a.Replace("\","/") -notlike ("*"+$env:BENCH_JAR+"*")) {exit 3}
if ($env:BENCH_LOCAL -eq 'true' -and $a -notmatch 'nexa\.candidate\.stub-model\.url=http://127\.0\.0\.1:18399/chat/completions(?:\s|$)') {exit 4}
if($env:NEXA_BENCH_BOUNDARY) {
    $ids=Get-Content -Raw -LiteralPath $env:NEXA_BENCH_IDENTITIES | ConvertFrom-Json
    $ag=Get-Process -Id $ids.agentPid
    if (([DateTimeOffset]$ag.StartTime.ToUniversalTime()).ToUnixTimeMilliseconds() -ne [long]$ids.agentStartMs){exit 5}
    $command=(Get-CimInstance Win32_Process -Filter ("ProcessId="+$ag.Id)).CommandLine
    $flag=[regex]::Matches($command,'-Dnexa\.candidate\.window=[^\s"]+')
    if ($flag.Count -ne 1 -or $flag[0].Value -cne ('-Dnexa.candidate.window='+$env:NEXA_BENCH_BOUNDARY)){exit 6}
}
'IDENTITY_OK'
"""
    meta = json.loads((live / "trial.json").read_text(encoding="utf-8"))
    tag = meta["tag"]
    require(re.fullmatch("[a-f0-9]{7}", tag) and meta["g4"] == expected
            and (meta["arm"] == "stop") == stub, "WRONG_START_MODE")
    package = Path((live / "driver/orb-package.txt").read_text(encoding="utf-8")).resolve(strict=True)
    require(package == live.parent.parent / tag / "live/nexa-desktop-1135", "WRONG_PACKAGE")
    jar = (package / "jarvis-server-0.0.1.jar").resolve(strict=True)
    require(jar.parent == package, "PACKAGE_REDIRECT")
    verify_window_boundary(meta, expected, stub, os.environ)
    result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command],
                            timeout=15, capture_output=True, text=True,
                            env={**os.environ, "NEXA_BENCH_IDENTITIES": str(rt / "candidate-pids.json"),
                                 "BENCH_G4": expected_config, "BENCH_LOCAL": cloud_guard,
                                 "BENCH_JAR": jar.as_posix(), "BENCH_SERVER_START": str(started),
                                 "BENCH_SERVER_PID": str(server_id)})
    require(result.returncode == 0 and result.stdout.strip() == "IDENTITY_OK", "RUNNING_FLAG_MISMATCH")
    return {"g4": expected, "stub": stub, "serverPid": server_id, "serverStartMs": started}
