"""S1-only target process. Lifecycle owned by the harness, no input sent here."""
import subprocess as sp
import time
from orb_browser import ps
from orb_desktop import laptop,require

PROOF=r"""
$p=Get-Process -Id ([int]$env:NEXA_STOP_PROBE_PID) -ErrorAction Stop
if($p.Path -ine $env:S1_EXE){throw 'S1_WRONG_EXE'}
$ts=$p.StartTime.ToFileTimeUtc().ToString()
$h=$p.MainWindowHandle.ToInt64().ToString()
if($env:S1_TIME -and $ts -cne $env:S1_TIME){throw 'S1_PROCESS_CHANGED'}
if($env:S1_HWND -and $env:S1_HWND -cne $h){throw 'S1_WINDOW_CHANGED'}
"$ts $h"
"""


class OwnedProbe:
    def __init__(self,live,mode,env):
        require(mode in ('drag','type'),"S1_ONLY")
        self.live=live
        self.env=env
        self.mode=mode
        self.proc=None
        self.panel=laptop()

    def open(self):
        exe=self.live/'driver/StopProbe.exe'
        require(exe.resolve(strict=True)==exe and laptop()==self.panel and not (self.live/'runtime/stop.request').exists(),
                'PROBE_NOT_ON_LAPTOP')
        self.env.update(S1_MODE=self.mode,S1_EXE=str(exe))
        for key in ('S1_TIME','S1_HWND','NEXA_STOP_PROBE_PID','NEXA_BENCH_BOUNDARY'):
            self.env.pop(key,None)
        self.proc=sp.Popen([str(exe),*self.panel.probe(),self.mode],cwd=self.live,env=self.env,
                           stdin=sp.DEVNULL,stdout=sp.DEVNULL,stderr=sp.DEVNULL)
        self.env['NEXA_STOP_PROBE_PID']=str(self.proc.pid)
        limit=time.monotonic()+10
        while time.monotonic()<limit and self.proc.poll() is None:
            require(not (self.live/'runtime/stop.request').exists(),'INTERRUPTED')
            stamp, hwnd=ps(PROOF,self.env).split()
            if int(hwnd)>0:
                self.env.update(S1_TIME=stamp,S1_HWND=hwnd,
                    NEXA_BENCH_BOUNDARY=f"{self.proc.pid}:{int(stamp)//10000-11644473600000}:{hwnd}")
                self.check()
                return
            time.sleep(.12)
        raise RuntimeError("S1_WINDOW_MISSING")

    def check(self):
        require(laptop()==self.panel and self.proc.poll() is None,'PROBE_LOST')
        require(ps(PROOF,self.env).split()==[self.env['S1_TIME'],self.env['S1_HWND']],'PROBE_IDENTITY')

    def close(self):
        if self.proc is None:return
        if self.proc.poll() is None:
            self.proc.terminate() # the synthetic process handle returned by our own Popen only
        self.proc.wait(5)