"""Extra local-only S1 exercise. No scoring changes to any of the three regular test decks."""
import base64
import io
import json
import os
from pathlib import Path
import re
import runpy
import subprocess as sp
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler,HTTPServer
from orb_desktop import require, laptop, verify_running
from s1_oracle import TEXT, marker_drag, assess, summarize, SIGNALS

HERE=Path(__file__).resolve().parent
BASE=runpy.run_path(str(HERE/"stop-bench.py"))
QUESTION="Where are the colored squares in this measurement window?"
PREFIX="data:image/jpeg;base64,"
APP='StopProbe'
PORT=18399


def from_probe(data):
    return (isinstance(data,dict)
            and data.get('app','').casefold() in ('stopprobe','stopprobe.exe')
            and re.fullmatch('win_[0-9a-f]{16}',str(data.get('bindingId',''))) is not None
            and re.fullmatch('uia_[0-9a-f]{16}',str(data.get('snapshotId',''))) is not None)


def frame_payload(body):
    ms=body.get('messages')
    if not isinstance(ms,list) or len(ms)!=2 or ms[0].get('role')!='system' or ms[1].get('role')!='user':
        return None
    parts=ms[1].get('content')
    if not isinstance(parts,list) or len(parts)!=2 or parts[0].get('type')!='text' or parts[0].get('text')!=QUESTION:
        return None
    if body.get("stream") is not False or parts[1].get('type')!='image_url': return None
    url=parts[1].get('image_url',{}).get('url','')
    if not isinstance(url,str) or not url.startswith(PREFIX) or not 4<len(url)-len(PREFIX)<=4_000_000: return None
    return base64.b64decode(url[len(PREFIX):],validate=True)


def local_markers(live,jpeg):
    # No persisted pixels, labels or clipboard reads. The separate JVM has only JPEG bytes on stdin.
    require(jpeg[:2]==b'\xff\xd8' and len(jpeg)<=3_000_000,'S1_EXPECTED_JPEG')
    java=Path(os.environ['JAVA_HOME'])/'bin/java.exe'
    proc=sp.run([str(java),'-Djava.awt.headless=true','-Djava.io.tmpdir='+os.environ['TEMP'],
                 '-cp',str(live/'driver/classes'),'MarkerLocations'],input=jpeg,stdout=sp.PIPE,
                stderr=sp.DEVNULL,timeout=6,cwd=live,check=True)
    require(len(proc.stdout)<=100 and proc.stdout.strip(),'S1_NO_MARKERS')
    return json.loads(proc.stdout)


class Steps:
    def __init__(self,mode,goal):
        require(mode in ('type','drag') and len(goal)>30,'S1_GOAL')
        self.mode,self.goal=mode,goal
        self.vision=False
        self.markers=None
        self.dispatch=False
        self.click=False
        self.snapshots=0

    def inspect(self,body,read):
        require(self.mode=='drag' and self.vision and self.markers is None and not self.dispatch,'NO_MORE_IMAGES')
        jpeg=frame_payload(body)
        require(jpeg is not None,'OTHER_IMAGE')
        found=read(jpeg)
        require(isinstance(found,list) and len(found)==6 and all(type(i) is int for i in found),'IMAGE_EVIDENCE_MISSING')
        self.markers=found
        return "Visible measurement squares at (%d,%d) and (%d,%d)." % tuple(found[2:])

    def decide(self,ms):
        if self.dispatch or not isinstance(ms,list): return None
        owners=[i for i,m in enumerate(ms) if m.get('role')=='user' and isinstance(m.get('content'),str)
                      and self.goal in m['content']]
        if len(owners)!=1:return None
        ms=ms[owners[0]:]
        tools=[m for m in ms if m.get('role')=='tool']
        if self.mode=='type':
            step=BASE["decide"](ms)
            if step is None: return None
            name,args=step
            if name=='uia_snapshot':
                if self.snapshots>(1 if self.click else 0):return None
                self.snapshots+=1
                return name,{'app':APP}
            if not tools or name!='window_input_action':return None
            obj=json.loads(tools[-1]['content'])
            data=obj.get('data',{})
            if not from_probe(data) or data.get('status')!='OK' or obj.get('code')!='AGENT_READBACK':return None
            if data['bindingId']!=args['binding_id'] or data['snapshotId']!=args['snapshot_id']:return None
            if args['action']=='click' and not self.click and self.snapshots==1:
                self.click=True
                return name,args
            if args['action']=='type' and self.snapshots==(2 if self.click else 1):
                self.dispatch=True
                return name,{**args,'text':TEXT}
            return None
        if not self.vision:
            if tools:return None
            self.vision=True
            return 'window_vision_read',dict(app=APP,question=QUESTION)
        if len(tools)!=1 or self.markers is None:return None
        obj=json.loads(tools[0]['content'])
        frame=obj.get('data')
        if not from_probe(frame) or obj.get('code')!='AGENT_READBACK' or obj.get('status')!='verified':return None
        action=marker_drag(frame,self.markers)
        if not action:return None
        self.dispatch=True
        return 'window_input_action',action


def message(body,step,description=None):
    if step:
        msg={'role':'assistant','content':None,'tool_calls':[{'index':0,'id':f's1_{time.time_ns()}',
             'type':'function','function':{'name':step[0],'arguments':json.dumps(step[1])}}]}
    else:
        msg={'role':'assistant','content':description or json.dumps(dict(schemaVersion="reply-v1",
              brief="Chưa xác minh thao tác bị ngắt.",details=""),ensure_ascii=False)}
    head={'id':'localS1','model':body['model'],'created':int(time.time())}
    usage={'prompt_tokens':1,'completion_tokens':1,'total_tokens':2}
    finish='tool_calls' if step else 'stop'
    if body.get('stream'):
        chunks=[{**head,'object':'chat.completion.chunk','choices':[dict(index=0,delta=msg,finish_reason=finish)]},
                {**head,'object':'chat.completion.chunk','choices':[],'usage':usage}]
        return 'text/event-stream',(''.join('data: '+json.dumps(x)+'\n\n' for x in chunks)+'data: [DONE]\n\n').encode()
    if step:msg['tool_calls'][0].pop('index')
    return 'application/json',json.dumps({**head,'object':'chat.completion',
             'choices':[dict(index=0,message=msg,finish_reason=finish)],'usage':usage}).encode()


class Loopback(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_POST(self):
        try:
            self.connection.settimeout(8)
            require(self.client_address[0]=='127.0.0.1' and self.path=='/chat/completions'
                    and self.headers.get('Authorization')=='Bearer candidate-stub','S1_LOCAL_ONLY')
            require(not (self.server.live/'runtime/stop.request').exists(),'INTERRUPTED')
            n=int(self.headers['Content-Length'])
            require(0<n<=4_500_000,'S1_SIZE')
            data=json.loads(self.rfile.read(n))
            state=self.server.state
            if any(type(x.get('content')) is list for x in data['messages']):
                description=state.inspect(data,lambda raw:local_markers(self.server.live,raw))
                kind,wire=message(data,None,description)
            else:
                action=state.decide(data['messages'])
                print("S1_STEP",action[1].get('action',action[0]) if action else 'END',flush=True)
                kind,wire=message(data,action)
        except Exception:
            print("S1_MODEL_REQUEST_REJECTED",flush=True)
            self.send_error(400,"LOCAL_REQUEST_REJECTED")
            return
        self.send_response(200)
        self.send_header("Content-Type",kind)
        self.send_header("Content-Length",str(len(wire)))
        self.end_headers()
        self.wfile.write(wire)

def within_batch_time(now, wire):
    # orb_batch serializes a float. Match orb_guard without rounding the 50-second margin.
    if not wire or not re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", wire):
        return False
    end = float(wire)
    return end < float("inf") and now < end - 50


def run_session(live):
    require(live.resolve(strict=True)==live and live.name=='live' and re.fullmatch('[0-9a-f]{7}-s1trial[0-9a-f]{12}',live.parent.name)
            and live.parent.name==os.environ['NEXA_BENCH_QUIET'],'NOT_S1')
    rt=live/'runtime'
    ev=rt/'evidence'
    mode=os.environ['S1_MODE']
    require(mode in ('type','drag') and within_batch_time(time.time(), os.environ.get('NEXA_BENCH_END')) and
            (rt/'guard.ready').exists() and (rt/'driver.ready').exists() and not (rt/'stop.request').exists(),
            'S1_OUT_OF_SCOPE')
    probe_id=int(os.environ["NEXA_STOP_PROBE_PID"])
    launcher=(rt/'start-1135.ps1').read_text(encoding='utf-8-sig')
    BASE["validate_stub"](launcher,"off")
    identity=verify_running(live,"off",True)
    panel=laptop()
    require(identity.get("stub") and not (ev/'s1-result.json').exists(), 'ONE_SESSION')
    tag='s1'+mode
    goal=live/'driver/s1-goal.txt'
    require(not list(ev.glob('*-timeline.ndjson')) and not list(ev.glob('*-receipt.json')),'PREVIOUS_CASE')
    with HTTPServer(('127.0.0.1',PORT),Loopback) as server:
        server.live=live
        server.state=Steps(mode,goal.read_text(encoding='utf-8'))
        # Exceptions never print a request, goal, image, native message, or URL.
        server.handle_error=lambda *_:print("LOCAL_HANDLER_FAILED",flush=True)
        thread=threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        try:
            require(laptop()==panel and not (rt/'stop.request').exists(),'S1_INTERRUPTED')
            child=sp.run([sys.executable,'-B',str(live/'driver/case-stop.py'),'Probe',tag,str(goal)],
                         env={**os.environ,**panel.env()},stdin=sp.DEVNULL,
                         stdout=sp.DEVNULL,stderr=sp.DEVNULL,timeout=65,cwd=live)
            require(child.returncode==0 and not (rt/'stop.request').exists(),'S1_ABORTED')
        finally:
            server.shutdown()
            thread.join(10)
    row=dict(result='UNVERIFIED',action=mode)
    try:
        trace=[json.loads(x) for x in (ev/f'{tag}-timeline.ndjson').read_text(encoding='utf-8-sig').splitlines() if x]
        agent=(ev/f'{tag}-candidate-agent.out.log').read_text(encoding='utf8',errors='replace')
        receipt=json.loads((ev/f'{tag}-receipt.json').read_text(encoding='utf8'))
        ack=SIGNALS(agent,'STOP_ACK')
        require(len(ack)==1,'NO_UNIQUE_ACK')
        counters=summarize(trace,probe_id,mode,int(ack[0]['ackObservedAtMs']))
        row=assess(mode,counters,receipt['run']['status'],receipt['steps'],agent)
        row['oracle']=counters
    except (ValueError,KeyError,TypeError,FileNotFoundError) as exc:
        code=str(exc)
        row['reason']=code if re.fullmatch('[A-Z_]{3,60}',code) else 'INCOMPLETE_PROOF'
    with (ev/'s1-result.json').open('x',encoding='utf8') as fd:
        json.dump(dict(protocol="S1_SUPPLEMENT",**identity,**row),fd)
    print("S1_OBSERVATION",mode,row['result'],row.get('reason',''),flush=True)
    require(row['result']=='VERIFIED','S1_REVIEW_REQUIRED')


if __name__=="__main__":
    require(len(sys.argv)==2,'ONE_TRIAL_REQUIRED')
    run_session(Path(sys.argv[1]))
