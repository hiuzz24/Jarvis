"""Yield on physical presses or keys. Do not reclaim a moved pointer."""
import ctypes as c,ctypes.wintypes as w,sys,pathlib,time,datetime,json,os
u=c.WinDLL('user32',use_last_error=True)
u.SetThreadDpiAwarenessContext(c.c_void_p(-4))
# Observe only injected flag and NEXA tag. No keys, cursor paths or button data.
if c.sizeof(c.c_void_p)!=8:sys.exit('x64 only')

class Header(c.Structure):
    _fields_=[('type',w.DWORD),('size',w.DWORD),('device',w.HANDLE),('param',w.WPARAM)]
class Reg(c.Structure):
    _fields_=[('page',w.USHORT),('usage',w.USHORT),('flags',w.DWORD),('target',w.HWND)]
u.CreateWindowExW.restype=w.HWND
u.CreateWindowExW.argtypes=[w.DWORD,w.LPCWSTR,w.LPCWSTR,w.DWORD,c.c_int,c.c_int,c.c_int,c.c_int,w.HWND,w.HMENU,w.HINSTANCE,c.c_void_p]
sink=u.CreateWindowExW(0,'STATIC','',0,0,0,0,0,w.HWND(-3),None,None,None)
if not sink or not u.RegisterRawInputDevices((Reg*2)(Reg(1,2,256,sink),Reg(1,6,256,sink)),2,c.sizeof(Reg)):raise c.WinError(c.get_last_error())
from collections import Counter
from input_timing import InterruptionTiming, OwnerInput
timing=InterruptionTiming()
counts=Counter()
def header(data,tick):
    head=Header();size=w.UINT(c.sizeof(head))
    n=u.GetRawInputData(w.HANDLE(data),0x10000005,c.byref(head),c.byref(size),c.sizeof(head))
    if n!=c.sizeof(head): counts["headerError"]+=1
    else:
        k='raw_'+{0:'pointer',1:'keyboard'}.get(head.type,'other')+('_handle' if head.device else '_zero')
        if head.type in (0,1):timing.raw(head.type==1,bool(head.device),tick)
        counts[k]+=1

events=0; ours=0; owner=OwnerInput()
hook=c.WINFUNCTYPE(c.c_ssize_t,c.c_int,w.WPARAM,w.LPARAM)
u.CallNextHookEx.restype=c.c_ssize_t
u.CallNextHookEx.argtypes=[w.HHOOK,c.c_int,w.WPARAM,w.LPARAM]
u.SetWindowsHookExW.restype=w.HHOOK
u.SetWindowsHookExW.argtypes=[c.c_int,hook,w.HINSTANCE,w.DWORD]
def notice(mask,offset,tag):
    @hook
    def callback(n,code,ptr):
        global events,ours,owner
        if n==0:
            if not c.c_uint32.from_address(ptr+offset).value & mask:
                tick=c.c_uint32.from_address(ptr+offset+4).value
                if owner.record(mask==16,code,tick):
                    timing.hook(mask==16,False,False,tick)
                    counts["key_signal" if mask==16 else "pointer_signal"]+=1
                else:
                    counts["movement" if code==0x0200 else "wheel"]+=1
            else:
                events+=1
                tagged=c.c_uint64.from_address(ptr+tag).value==0x4e455841
                if tagged:ours+=1
                timing.hook(mask==16,True,tagged,c.c_uint32.from_address(ptr+offset+4).value)
        return u.CallNextHookEx(None,n,code,ptr)
    return callback
mouse=notice(1,12,24); keyboard=notice(16,8,16)
hooks=[u.SetWindowsHookExW(i,f,None,0) for i,f in ((14,mouse),(13,keyboard))]
if not all(hooks):raise c.WinError(c.get_last_error())
msg=w.MSG()
def active():
    while u.PeekMessageW(c.byref(msg),None,0,0,1):
        if msg.message==255:header(msg.lParam,msg.time)
    return owner.stop
p=w.POINT()
assert u.GetCursorPos(c.byref(p))
d=pathlib.Path(sys.argv[1]).resolve(); assert d.parent.parent==pathlib.Path('D:/jarvis/.local/duet-20261225/1135-fixes') and d.name=='live'
assert not (d/'runtime/stop.request').exists()
flag=d/'runtime/evidence/owner-interrupt.json'
if flag.exists():sys.exit('OWNER_ACTION_PENDING')
from input_timing import tick_delta
from orb_desktop import bound_display,require

def last():
    fields=(w.DWORD*2)(8,0)
    if not u.GetLastInputInfo(c.byref(fields)):raise c.WinError(c.get_last_error())
    return fields[1]

def now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat()

def wait_for_quiet():
    global events,ours,owner,timing
    deadline=time.monotonic()+35
    since=time.monotonic()
    start=last()
    while time.monotonic()<deadline:
        activity=active()
        val=last()
        if activity or events or counts or start!=val:
            since=time.monotonic()
            start=val
            events=ours=0
            owner=OwnerInput()
            counts.clear()
            timing=InterruptionTiming()
        if time.monotonic()-since>=3:
            return val
        time.sleep(.006)
    raise TimeoutError('NO_QUIET_WINDOW')

def interrupt(reason):
    halt.touch()
    if not flag.exists():
        flag.write_text(json.dumps(dict(at=now(),result=reason)),encoding='utf-8')

rt=d/'runtime'
ev=rt/'evidence'
halt=rt/'stop.request'
ready=rt/'guard.ready'
done=rt/'guard.finish'
driver=rt/'driver.ready'
until=float(os.environ['NEXA_BENCH_END'])
began=now()
restored=False
stamp=0
phase='before-launch'
try:
    require(len(sys.argv)==2 and os.environ.get('NEXA_BENCH_QUIET')==d.parent.name,'UNEXPECTED_TRIAL')
    require(not any(i.exists() for i in (ready,done,driver,halt,flag)), 'USED_TRIAL')
    arm=json.loads((d/"trial.json").read_text(encoding="utf-8-sig"))["arm"]
    panel=bound_display(arm,os.environ)
    stamp=wait_for_quiet()
    require(u.GetCursorPos(c.byref(p)), 'CURSOR_STATE_UNAVAILABLE')
    ready.touch(exist_ok=False)
    phase='startup'
    next_check=time.monotonic()
    while not done.exists():
        if active():
            interrupt('NOT_SCORED_INPUT_SIGNAL')
            break
        if phase=='startup':
            if driver.exists():
                phase='orb'
            else:
                current=last()
                if current!=stamp:
                    # Drain queued hooks as well. A concurrent press cannot be
                    # masked by a later move or by the same DWORD time stamp.
                    if active() or not owner.explains(current):
                        interrupt('NOT_SCORED_STARTUP_INPUT')
                        break
                    stamp=current
        if time.time()>=until:
            interrupt('QUIET_INTERVAL_EXPIRED')
            break
        if time.monotonic()>=next_check:
            require(bound_display(arm,os.environ)==panel, 'DISPLAY_CHANGED')
            next_check=time.monotonic()+.25
        time.sleep(.006)
    if active():interrupt('NOT_SCORED_INPUT_SIGNAL')
    # No cursor restoration after passive motion, scrolling, a takeover or a desktop change.
    if not flag.exists() and phase=='orb' and done.exists() and bound_display(arm,os.environ)==panel and not active() and owner.can_restore():
        restored=bool(u.SetCursorPos(p.x,p.y))
except BaseException:
    interrupt('GUARD_UNAVAILABLE')
    raise
finally:
    for h in hooks:u.UnhookWindowsHookEx(w.HHOOK(h))
    with (ev/'guard-result.json').open('x',encoding='utf-8') as record:
        json.dump(dict(began=began,ended=now(),phase=phase,sourceCounters=dict(counts),
                       injected=events,nexaTagged=ours,first=timing.report(),restored=restored,
                       startupTickChange=tick_delta(last(),stamp) if stamp and phase=='startup' else None),record)
if flag.exists():raise SystemExit(2)
