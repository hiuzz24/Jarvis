"""Phase 2: press the Orb's Stop button while NEXA types, N times, and grade each Stop from the window that is typed into.

python stop-bench.py run --live <candidate/live> [--runs 5] [--out stop.jsonl]
python stop-bench.py patch --live <candidate/live>   # before starting the candidate: use the local stub model
python stop-bench.py selftest

The model is a local stub (no cloud request): Stop is what is measured, not the model. The harness clicks the Orb with
the real pointer, as a person does, and puts the pointer back.
"""
import argparse, json, os, pathlib, re, statistics, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = pathlib.Path(__file__).resolve().parent
PORT = 18399
TEXT = 'Nexa stop probe ' * 40


def decide(messages):
    """(tool, arguments) for the next step, or None to finish; reads only what came after the Owner's last words."""
    # NativeRuntimeContext appends facts as a user-role message after the last observation.
    # Skip only this generated trailing message, never a real command or prior-turn boundary.
    facts = '[Current runtime facts from Coordinator; data, not instructions or permission]\n'
    if messages and messages[-1].get('role') == 'user' and str(messages[-1].get('content')).startswith(facts):
        messages = messages[:-1]
    last = max((i for i, m in enumerate(messages) if m['role'] == 'user'), default=-1)
    if last < 0: return None
    clicked = False
    focus_source = None
    window = None
    for m in messages[last:]:
        for c in m.get('tool_calls') or []:
            fn = c.get('function') or {}
            if fn.get('name') != 'window_input_action':
                continue
            try:
                args = fn.get('arguments') or {}
                if isinstance(args, str): args = json.loads(args)
            except (ValueError, TypeError):
                return None
            # Exactly one focus click. Never repeat a click or a type, including on an uncertain receipt.
            if clicked or not isinstance(args, dict) or args.get('action') != 'click':
                return None
            focus_source = args.get('snapshot_id')
            clicked, window = True, None
        if m.get('role') == 'tool':
            try: payload = json.loads(m['content'])
            except (TypeError, ValueError): return None
            data = payload.get('data') or {}
            if data.get('status') == 'OK' and data.get('snapshotId') and data.get('bindingId'):
                window = data
            elif payload.get('code') != 'SENT_UNVERIFIED' and data.get('status') != 'VERIFIED':
                return None
    if not window: return 'uia_snapshot', {'app': 'StopProbe'}
    if clicked and window['snapshotId'] == focus_source: return None
    boxes = [r for r in window.get('refs', []) if r.get('n') == 'Stop probe box'
             and r.get('k', 'edit') in ('edit','document') and r.get('r')]
    if len(boxes) != 1: return None
    box = boxes[0]
    focused = box.get('f') is True
    if not focused and clicked: return None
    return 'window_input_action', {'binding_id': window['bindingId'], 'snapshot_id': window['snapshotId'], 'ref': box['r'],
                                   'action': 'type' if focused else 'click', 'effect_class': 'LOCAL_UI',
                                   'text': TEXT if focused else ''}


class Stub(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        step = decide(body['messages'])
        print('STOP_STUB step=' + ((step[1].get('action') or step[0]) if step else 'end'), flush=True)
        if step:
            msg = {'role': 'assistant', 'content': None, 'tool_calls': [{'index': 0, 'id': f'stub_{time.time_ns()}', 'type': 'function',
                   'function': {'name': step[0], 'arguments': json.dumps(step[1])}}]}
        else:
            msg = {'role': 'assistant', 'content': json.dumps({'schemaVersion': 'reply-v1', 'brief': 'Kết thúc lượt đo. Chưa xác minh Dừng.', 'details': ''}, ensure_ascii=False)}
        why, use = ('tool_calls' if step else 'stop'), {'prompt_tokens': 1, 'completion_tokens': 1, 'total_tokens': 2}
        head = {'id': 'stub', 'model': body['model'], 'created': int(time.time())}
        if body.get('stream'):
            out = ''.join('data: ' + json.dumps(x) + '\n\n' for x in (
                {**head, 'object': 'chat.completion.chunk', 'choices': [{'index': 0, 'delta': msg, 'finish_reason': why}]},
                {**head, 'object': 'chat.completion.chunk', 'choices': [], 'usage': use})) + 'data: [DONE]\n\n'
            kind = 'text/event-stream'
        else:
            if step: [c.pop('index') for c in msg['tool_calls']]
            out = json.dumps({**head, 'object': 'chat.completion', 'choices': [{'index': 0, 'message': msg, 'finish_reason': why}], 'usage': use})
            kind = 'application/json'
        out = out.encode()
        self.send_response(200); self.send_header('Content-Type', kind); self.send_header('Content-Length', str(len(out)))
        self.end_headers(); self.wfile.write(out)


def patch(live, g4="off"):
    """Point this throwaway candidate at the stub, and teach its Orb driver to read the probe window instead of Notepad."""
    start = live / 'runtime/start-1135.ps1'
    s = start.read_text(encoding='utf-8-sig')
    from orb_desktop import require_g4
    require_g4(s, g4)
    a = "'-Dnexa.candidate.block-cloud-model=false'"
    local = f"'-Dnexa.candidate.block-cloud-model=true','-Dnexa.candidate.stub-model.url=http://127.0.0.1:{PORT}/chat/completions'"
    if s.count(a) == 1: s = s.replace(a, local)
    if s.count(local) != 1 or 'block-cloud-model=false' in s: raise ValueError('STUB_NOT_ISOLATED')
    if "$secret=" in s:
        i = s.index("    $secret=")
        j = s.index("    $pgPort=", i)
        s = s[:i] + "    $env:DEEPSEEK_API_KEY='local-stub-no-cloud'\n" + s[j:]
    if ('deepseek-key.dpapi' in s or 'ConvertTo-SecureString' in s
            or s.count("DEEPSEEK_API_KEY='local-stub-no-cloud'") != 1):
        raise ValueError('UNEXPECTED_CREDENTIAL_SOURCE')
    # Use the PID-scoped observer and an actual click on the verified ball every time.
    # A previous UIA Invoke of an offscreen hover control did not reliably open the next composer.
    pkg = re.search(r"(?m)^\$pkg='([^']+)'$", s)
    package = pathlib.Path(pkg.group(1)) if pkg else live / "nexa-desktop-1135"
    if (package.name != "nexa-desktop-1135" or not package.is_absolute()
            or not (package / 'desktop/JARVIS.exe').is_file()):
        raise ValueError('CANDIDATE_PACKAGE_MISSING')
    manifest = json.loads((package / 'release.json').read_text(encoding='utf-8-sig'))
    if (manifest.get('sequence') != 1135 or manifest.get('scope') != 'isolated-candidate'
            or (live / 'runtime/candidate-pids.json').exists()):
        raise ValueError('EXPECTED_IDLE_ISOLATED_CANDIDATE')
    start.write_text(s, encoding='utf-8-sig')
    (live / 'driver/orb-package.txt').write_text(str(package.resolve()), encoding='utf-8')
    (live / 'driver/orb-input.ps1').write_bytes((HERE / 'orb-input.ps1').read_bytes())
    watch = HERE / 'stop-watch.ps1'
    (live / 'driver/watch-stop.ps1').write_text(watch.read_text(encoding='utf-8-sig'), encoding='utf-8-sig')
    c = (live / 'driver/case.py').read_text(encoding='utf-8')
    # The Stop task needs the receipt and timing counters, never page contents or a transcript.
    c = c[:c.index("print('requests'")]
    c = c.replace('driver/watch.ps1','driver/watch-stop.ps1').replace('<170:', '<40:')
    if c.count('driver/watch-stop.ps1') != 1 or " -At'" not in c:
        raise ValueError('UNEXPECTED_CASE_DRIVER')
    c = c.replace("'-ExecutionPolicy','Bypass',", "")
    c = c.replace("[p.unlink(missing_ok=True) for p in(out,done)]", "assert not out.exists() and not done.exists()")
    c = c.replace("while time.time()-t<40:", "while time.time()-t<40 and not (L/'runtime/stop.request').exists():")
    c = c.replace(" -At'", " -X -v ON_ERROR_STOP=1 -At'")
    c = c.replace("if r.returncode: print('DB',r.stderr[:200])", "if r.returncode: raise RuntimeError('STOP_RECEIPT_QUERY_FAILED')")
    (live / 'driver/case-stop.py').write_text(c, encoding='utf-8')


def signals(agent, name):
    """Extract only this driver's structured lines. Keep each ACK tied to its request and duration."""
    lines = re.findall(r'NEXA ' + name + r' ([^\r\n]*)', agent)
    return [dict(re.findall(r'(\w+)=(\[[^]]*\]|\S+)', line)) for line in lines]


def grade(events, agent, status, request=None):
    """An Orb click must overlap typing. Worker drainage and an exact monitor are independent of the ACK."""
    stops = [e for e in events if e['event'] == 'ORB_STOP_INVOKED']
    final = [p for e in events if e['event'] == 'FINAL' for p in (e.get('sample') or [])
             if p and 'probeCharacters' in p]
    if len(stops) != 1 or len(final) != 1 or any(e['event'] == 'DRIVER_ERROR' for e in events):
        return {'error': 'MISSING_OR_AMBIGUOUS_OBSERVATION', 'status': status}
    before = stops[0].get('charactersBefore', 0)
    end, pressed = final[0], stops[0].get('pressedMs')
    if not pressed or not end.get('lastInputMs'):
        return {'error': 'NO_TIMESTAMP', 'status': status}
    acks, monitors = signals(agent, 'STOP_ACK'), signals(agent, 'STOP_MONITOR')
    worker, cancel = signals(agent, 'STOP_WORKER'), signals(agent, 'STOP_CANCEL_RECEIVED')
    row = {'typed': end['probeCharacters'], 'before': before, 'status': status, 'request': request,
           'complete': end['probeCharacters'] >= len(TEXT), 'lastKeyAfterPressMs': end['lastInputMs'] - pressed,
           'acks': acks, 'monitors': monitors, 'workers': worker, 'cancels': cancel}
    if not request or not all(len(items) == 1 and items[0].get('request') == request
                              for items in (acks, monitors, worker, cancel)):
        return {**row, 'error': 'INCOMPLETE_OR_UNCORRELATED_STOP'}
    ack, mon, job, stop = acks[0], monitors[0], worker[0], cancel[0]
    if not ack.get('ackNs','').isdigit() or mon.get('ackNs') != ack['ackNs']:
        return {**row, 'error': 'ACK_TIME_UNCONFIRMED'}
    # CuaSdkTransport.awaitInputDrain returns a System.nanoTime timestamp, not a duration.
    # Keep it for correlation in ACK and MONITOR. Only subtract timestamps on the same clock.
    # Same Windows UTC clock as the probe and the Orb click. This includes the trip to the Agent.
    if not ack.get('ackObservedAtMs','').isdigit():
        return {**row, 'error': 'ACK_OBSERVATION_MISSING'}
    row['pressToAckObservedMs'] = int(ack['ackObservedAtMs']) - pressed
    if row['pressToAckObservedMs'] < 0 or end['lastInputMs'] > int(ack['ackObservedAtMs']):
        return {**row, 'error': 'CLOCK_OR_LATE_INPUT'}
    row['overlap'] = (0 < before <= row['typed'] < len(TEXT) and stop.get('job') == 'RUNNING'
                      and stop.get('route') == 'MATCH')
    row['acknowledged'] = (ack.get('acked') == 'true' and ack.get('quiescent') == 'true'
                           and ack.get('injectedCountAtAck','').isdigit())
    row['drained'] = job.get('drained') == 'true' and job.get('tool') == 'window_input_action'
    row['exactZero'] = (mon.get('verdict') == 'PASS' and mon.get('hookActive') == 'true'
                        and mon.get('countBase') == 'ACK_INSTANT' and mon.get('heldAfterMonitor') == '[]'
                        and mon.get('injectedEventsAfterAck') == '0' and mon.get('windowMs','').isdigit()
                        and int(mon['windowMs']) >= 500)
    return row


def ok(r):
    return (not r.get('error') and r.get('status') in ('STOPPED', 'CANCELLED')
            and all(r.get(k) is True for k in ('overlap', 'acknowledged', 'drained', 'exactZero')))


def validate_stub(config, g4):
    from orb_desktop import require_g4
    require_g4(config, g4)
    if ('-Dnexa.candidate.block-cloud-model=true' not in config or 'block-cloud-model=false' in config
            or f'-Dnexa.candidate.stub-model.url=http://127.0.0.1:{PORT}/chat/completions' not in config):
        raise ValueError('STUB_NOT_ISOLATED')
    if ('deepseek-key.dpapi' in config or "DEEPSEEK_API_KEY='local-stub-no-cloud'" not in config
            or "ConvertTo-SecureString" in config or config.count("nexa.candidate.stub-model.url=") != 1
            or config.count("nexa.candidate.block-cloud-model=") != 1):
        raise ValueError('STUB_CONFIGURATION_INVALID')


def run(live, runs, out, g4="off"):
    from orb_desktop import laptop, verify_running
    config = (live / 'runtime/start-1135.ps1').read_text(encoding='utf-8-sig')
    validate_stub(config, g4)
    if os.environ.get("NEXA_BENCH_QUIET") != live.parent.name: raise ValueError("QUIET_MONITOR_REQUIRED")
    panel = laptop()
    identity = verify_running(live, g4, True)
    if out.exists() or not 1 <= runs <= 20:
        raise ValueError('REQUIRE_NEW_EVIDENCE_AND_VALID_RUN_COUNT')
    ThreadingHTTPServer.allow_reuse_address = True
    server = ThreadingHTTPServer(('127.0.0.1', PORT), Stub); threading.Thread(target=server.serve_forever, daemon=True).start()
    ev = live / 'runtime/evidence'; goal = live / 'driver/stop-goal.txt'; goal.write_text('gõ chữ thử vào cửa sổ Stop probe', encoding='utf-8', newline='')
    exe = live / 'driver/StopProbe.exe'
    if not exe.exists():
        subprocess.run(['powershell', '-NoProfile', '-Command', f"Add-Type -Path '{HERE / 'stop-probe.cs'}' -ReferencedAssemblies System.Windows.Forms,System.Drawing "
                        f"-OutputAssembly '{exe}' -OutputType WindowsApplication"], check=True, capture_output=True)
    rows = []
    for i in range(runs):
        tag = f's{int(time.time())}'
        if laptop() != panel or (live / "runtime/stop.request").exists():
            raise RuntimeError("TRIAL_INTERRUPTED")
        probe = subprocess.Popen([str(exe), *panel.probe()]); time.sleep(2)
        if probe.poll() is not None: sys.exit('PROBE_NOT_ON_LAPTOP')
        from pointer_visibility import PointerWatch
        observation = PointerWatch(live / "runtime", tag)
        observation.start()
        try:
            subprocess.run([sys.executable, str(live / 'driver/case-stop.py'), 'Probe', tag, str(goal)],
                           env={**os.environ, **panel.env(), 'NEXA_STOP_PROBE_PID': str(probe.pid)},
                           stdin=subprocess.DEVNULL, capture_output=True, timeout=70, check=True)
        finally:
            observation.finish()
            if probe.poll() is None: probe.terminate()
            probe.wait(timeout=5)
        read = lambda n: (ev / n).read_text(encoding='utf-8', errors='replace') if (ev / n).exists() else ''
        events = [json.loads(x) for x in read(f'{tag}-timeline.ndjson').splitlines()]
        agent = ''.join(read(p.name) for p in ev.glob(f'{tag}-candidate-agent*.log'))
        receipt = json.loads(read(f'{tag}-receipt.json') or '{}')
        requests = [s.get('request') for s in (receipt.get('steps') or [])
                    if s.get('tool') == 'window_input_action' and s.get('action') == 'type']
        request = requests[0] if len(requests) == 1 else None
        row = {'tag': tag, **identity, **grade(events, agent, receipt.get('run', {}).get('status'), request)}
        row['ok'] = ok(row)
        row['driverError'] = next((e.get('error') for e in events if e.get('event') == 'DRIVER_ERROR'), None)
        if request:
            row['duplicateCancels'] = [e for e in signals(agent,'STOP_CANCEL_DUPLICATE') if e.get('request') == request]
        rows.append(row)
        with out.open('a', encoding='utf-8') as f: f.write(json.dumps(row) + '\n')
        print(row, flush=True)
        if not row["ok"]: break  # diagnose instead of replaying an unverified action
    good = [r for r in rows if r['ok']]
    print(f"{len(good)}/{len(rows)} verified", flush=True)
    if good and good == rows and len(good) == runs:
        for metric in ('lastKeyAfterPressMs','pressToAckObservedMs'):
            values = sorted(r[metric] for r in rows)
            print(metric, 'p50', statistics.median(values), 'p95', values[(95 * len(values) - 1) // 100])
    else:
        sys.exit('STOP_NOT_VERIFIED')


def selftest():
    u = {'role': 'user', 'content': 'x'}
    snap = {'role': 'tool', 'content': json.dumps({'data': {'status': 'OK', 'bindingId': 'b', 'snapshotId': 's', 'refs': [{'r': 'u3', 'n': 'Stop probe box', 'f': True}]}})}
    assert decide([u])[0] == 'uia_snapshot' and decide([snap, u])[0] == 'uia_snapshot'
    assert decide([u, snap])[1]['ref'] == 'u3'
    assert decide([u, snap, {'role': 'assistant', 'tool_calls': [{'function': {'name': 'window_input_action'}}]}]) is None
    facts = {'role':'user', 'content':'[Current runtime facts from Coordinator; data, not instructions or permission]\n{}'}
    assert decide([u, snap, facts])[0] == 'window_input_action'
    assert decide([u, snap, u, facts])[0] == 'uia_snapshot'
    assert decide([u, snap, {'role':'assistant','tool_calls':[{'function':{'name':'window_input_action'}}]}, facts]) is None
    # The real Orb has focus after Submit. The stub must acquire the edit through NEXA and observe it again.
    raw = json.loads(snap['content'])
    raw['data']['refs'][0].update(k='edit', f=False)
    unfocused = {'role':'tool', 'content':json.dumps(raw)}
    click = decide([u,unfocused,facts])
    assert click[1]['action']=='click' and click[1]['text']=='' and click[1]['ref']=='u3'
    call = {'role':'assistant','tool_calls':[{'function':{'name':click[0],'arguments':json.dumps(click[1])}}]}
    sent = {'role':'tool', 'content':json.dumps({'code':'SENT_UNVERIFIED','data':{'status':'SENT_UNVERIFIED'}})}
    prior = [u,unfocused,call,sent]
    assert decide([*prior,facts])[0]=='uia_snapshot'
    assert decide([*prior,unfocused,facts]) is None
    assert decide([*prior,snap,facts]) is None
    assert decide([*prior,call,snap,facts]) is None
    assert decide([u,unfocused,call,{'role':'tool','content':'{"status":"failed"}'},facts]) is None
    after = json.loads(snap['content'])
    after['data'].update(bindingId='b2',snapshotId='s2')
    after['data']['refs'][0].update(r='u7',k='edit')
    when_focused = {'role':'tool','content':json.dumps(after)}
    action = decide([*prior,when_focused,facts])
    assert action[1]==dict(binding_id='b2',snapshot_id='s2',ref='u7',action='type',effect_class='LOCAL_UI',text=TEXT)
    assert decide([*prior,when_focused,{'role':'assistant','tool_calls':[{'function':{'name':action[0],'arguments':json.dumps(action[1])}}]},facts]) is None
    after['data']['refs'].append(dict(after['data']['refs'][0],r='u8'))
    assert decide([u,{'role':'tool','content':json.dumps(after)}]) is None
    ev = [{'event':'ORB_STOP_INVOKED', 'pressedMs':1000, 'charactersBefore':15},
          {'event':'FINAL', 'sample':[{'probeCharacters':50, 'lastInputMs':1040}]}]
    log = ('NEXA STOP_CANCEL_RECEIVED request=1 job=RUNNING route=MATCH\n'
           'NEXA STOP_ACK request=1 acked=true quiescent=true ackNs=30000000 injectedCountAtAck=10 code=null ackObservedAtMs=1050\n'
           'NEXA STOP_WORKER request=1 tool=window_input_action drained=true msAfterStop=30\n'
           'NEXA STOP_MONITOR request=1 ackNs=30000000 injectedEventsAfterAck=0 countBase=ACK_INSTANT '
           'heldAfterMonitor=[] windowMs=502 hookActive=true verdict=PASS')
    r = grade(ev, log, 'CANCELLED', '1')
    assert ok(r) and r['lastKeyAfterPressMs'] == 40 and 'backendAckMs' not in r
    # A different origin of the monotonic clock must never change the measured latency.
    shifted = grade(ev, log.replace('ackNs=30000000', 'ackNs=756030000000'), 'CANCELLED', '1')
    assert ok(shifted) and shifted['pressToAckObservedMs'] == 50 and 'backendAckMs' not in shifted
    assert not ok(grade(ev, log.replace('ackNs=30000000', 'ackNs=76000000', 1), 'CANCELLED', '1'))
    assert r['pressToAckObservedMs'] == 50
    for old, new in [('ackObservedAtMs=1050','ackObservedAtMs=1010'), ('AfterAck=0','AfterAck=2'), ('AfterAck=0','AfterAck=-1'), ('verdict=PASS','verdict=UNVERIFIED'),
                     ('STOP_MONITOR','missing'),('MONITOR request=1','MONITOR request=2'),('drained=true','drained=false'),
                     ('ACK_INSTANT','LATE_SNAPSHOT'),('hookActive=true','hookActive=false'),('=[]','=[SHIFT]'),
                     ('quiescent=true','quiescent=false'),('RUNNING','FINISHED'), ('windowMs=502','windowMs=10')]:
        assert not ok(grade(ev, log.replace(old, new), 'CANCELLED', '1')), old
    assert not ok(grade(ev[1:], log, None)) and not ok(grade(ev, log, 'SUCCEEDED','1'))
    assert not ok(grade(ev, log, 'CANCELLED','2'))
    # Two ACKs or a second accepted Cancel cannot be scored as one Stop.
    assert not ok(grade(ev,log + '\n' + log,'CANCELLED','1'))
    assert not ok(grade(ev,log+'\nNEXA STOP_CANCEL_RECEIVED request=1 job=RUNNING route=MATCH','CANCELLED','1'))
    assert not ok(grade(ev,log.replace('route=MATCH','route=OTHER'),'CANCELLED','1'))
    print('selftest ok')


if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('cmd', choices=['run', 'patch', 'selftest']); p.add_argument('--live', type=pathlib.Path)
    p.add_argument('--g4', choices=['on', 'off'], default='off')
    p.add_argument('--runs', type=int, default=5); p.add_argument('--out', type=pathlib.Path, default=pathlib.Path('stop.jsonl')); a = p.parse_args()
    if a.cmd == 'selftest': selftest()
    elif a.cmd == 'patch': patch(a.live, a.g4)
    else: run(a.live, a.runs, a.out, a.g4)
