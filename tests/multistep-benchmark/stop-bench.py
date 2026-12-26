"""Phase 2: press the Orb's Stop button while NEXA types, N times, and grade each Stop from the page that is typed into.

python stop-bench.py run --live <candidate/live> [--runs 5] [--out stop.jsonl]
python stop-bench.py patch --live <candidate/live>   # before starting the candidate: use the local stub model
python stop-bench.py selftest

The model is a local stub (no cloud request): Stop is what is measured, not the model. The harness clicks the Orb with
the real pointer, as a person does, and puts the pointer back.
"""
import argparse, json, pathlib, re, statistics, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = pathlib.Path(__file__).resolve().parent
PORT = 18399
TEXT = 'Nexa stop probe ' * 40


def decide(messages):
    """(tool, arguments) for the next step, or None to finish; reads only what came after the Owner's last words."""
    last = max(i for i, m in enumerate(messages) if m['role'] == 'user')
    typed = window = None
    for m in messages[last:]:
        for c in m.get('tool_calls') or []: typed = typed or c['function']['name'] == 'window_input_action'
        if m['role'] == 'tool':
            try: data = json.loads(m['content']).get('data') or {}
            except ValueError: continue
            if data.get('status') == 'OK' and data.get('snapshotId'): window = data
    if typed: return None
    if not window: return 'uia_snapshot', {'app': 'msedge'}
    box = next((r for r in window['refs'] if 'Stop probe box' in r.get('n', '')), None)
    if not box: return None
    return 'window_input_action', {'binding_id': window['bindingId'], 'snapshot_id': window['snapshotId'], 'ref': box['r'],
                                   'action': 'type', 'effect_class': 'LOCAL_UI', 'text': TEXT}


class Stub(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        step = decide(body['messages'])
        if step:
            msg = {'role': 'assistant', 'content': None, 'tool_calls': [{'index': 0, 'id': f'stub_{time.time_ns()}', 'type': 'function',
                   'function': {'name': step[0], 'arguments': json.dumps(step[1])}}]}
        else:
            msg = {'role': 'assistant', 'content': json.dumps({'schemaVersion': 'reply-v1', 'brief': 'Xong lượt thử.', 'details': ''}, ensure_ascii=False)}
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


def patch(live):
    """Point this throwaway candidate at the stub, and teach its Orb driver to read the page instead of Notepad."""
    start = live / 'runtime/start-1135.ps1'
    s = start.read_text(encoding='utf-8-sig')
    a = "'-Dnexa.candidate.block-cloud-model=false'"
    if a in s: s = s.replace(a, f"'-Dnexa.candidate.block-cloud-model=true','-Dnexa.candidate.stub-model.url=http://127.0.0.1:{PORT}/chat/completions'")
    start.write_text(s, encoding='utf-8-sig')
    w = (live / 'driver/watch.ps1').read_text(encoding='utf-8-sig')
    i = w.index("  else{foreach($w in Tops @('notepad'))"); j = w.index('\n}\n', i)
    w = w[:i] + ("  else{foreach($w in Tops @('msedge')){if($w.Current.Name -match 'Stop probe n=(\\d+) at=(\\d+)'){"
                 "@{probeCharacters=[int]$Matches[1];lastInputMs=[long]$Matches[2]}}}}") + w[j:]
    old = '  [void][OrbMouse]::SetCursorPos($pt.X,$pt.Y);[OrbMouse]::mouse_event(2'
    assert w.count(old) == 1
    w = w.replace(old, old.replace('[OrbMouse]::mouse_event(2', '$script:pressed=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();[OrbMouse]::mouse_event(2'))
    w = w.replace('\nPressStop\n', '\n$was=[Windows.Forms.Cursor]::Position;PressStop;[Windows.Forms.Cursor]::Position=$was\n')
    w = w.replace("Log @{event='ORB_STOP_INVOKED';", "Log @{event='ORB_STOP_INVOKED';pressedMs=$script:pressed;")
    w = w.replace('Add-Type -AssemblyName UIAutomationClient', 'Add-Type -AssemblyName System.Windows.Forms,UIAutomationClient')
    (live / 'driver/watch-stop.ps1').write_text(w, encoding='utf-8-sig')
    c = (live / 'driver/case.py').read_text(encoding='utf-8')
    (live / 'driver/case-stop.py').write_text(c.replace('driver/watch.ps1', 'driver/watch-stop.ps1').replace('<170:', '<40:'), encoding='utf-8')


def grade(events, agent, status):
    """One Stop: what the page saw, what NEXA said, and whether they agree."""
    stop = next((e for e in events if e['event'] == 'ORB_STOP_INVOKED'), None)
    seen = [s for e in events for s in (e.get('sample') or []) if s and 'probeCharacters' in s]
    if not stop or not seen: return {'error': next((e.get('error') for e in events if e['event'] == 'DRIVER_ERROR'), 'NO_STOP')}
    end = seen[-1]
    ack = re.findall(r'NEXA STOP_ACK .*?acked=(\w+).*?ackNs=(\w+)', agent)
    mon = re.findall(r'NEXA STOP_MONITOR .*?injectedEventsAfterAck=(-?\d+).*?verdict=(\w+)', agent)
    return {'typed': end['probeCharacters'], 'complete': end['probeCharacters'] >= len(TEXT), 'lastKeyAfterPressMs': end['lastInputMs'] - stop['pressedMs'],
            'acks': [{'acked': a == 'true', 'ms': None if n == 'null' else int(n) / 1e6} for a, n in ack],
            'afterAck': [int(m[0]) for m in mon], 'verdicts': [m[1] for m in mon], 'status': status}


def ok(r):
    return not r.get('error') and not r['complete'] and any(a['acked'] for a in r['acks']) and not any(n > 0 for n in r['afterAck']) and 'FAIL' not in r['verdicts']


def run(live, runs, out):
    ThreadingHTTPServer.allow_reuse_address = True
    server = ThreadingHTTPServer(('127.0.0.1', PORT), Stub); threading.Thread(target=server.serve_forever, daemon=True).start()
    ev = live / 'runtime/evidence'; goal = live / 'driver/stop-goal.txt'; goal.write_text('gõ chữ thử vào trang Stop probe', encoding='utf-8', newline='')
    edge = next(p for p in (r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe', r'C:\Program Files\Microsoft\Edge\Application\msedge.exe') if pathlib.Path(p).exists())
    rows = []
    for i in range(runs):
        tag = f's{int(time.time())}'
        subprocess.Popen([edge, '--inprivate', '--new-window', '--window-position=-1500,240', '--window-size=1000,560', (HERE / 'stop-page.html').as_uri()]); time.sleep(3)
        subprocess.run([sys.executable, str(live / 'driver/case-stop.py'), 'Notepad', tag, str(goal)], stdin=subprocess.DEVNULL, capture_output=True, timeout=70)
        subprocess.run(['powershell', '-NoProfile', '-Command', "Get-Process msedge -EA SilentlyContinue|?{$_.MainWindowTitle -match '^Stop probe'}|%{[void]$_.CloseMainWindow()}"], capture_output=True)
        read = lambda n: (ev / n).read_text(encoding='utf-8', errors='replace') if (ev / n).exists() else ''
        events = [json.loads(x) for x in read(f'{tag}-timeline.ndjson').splitlines()]
        agent = ''.join(read(p.name) for p in ev.glob(f'{tag}-candidate-agent*.log'))
        receipt = json.loads(read(f'{tag}-receipt.json') or '{}').get('run', {})
        row = {'tag': tag, **grade(events, agent, receipt.get('status'))}; row['ok'] = ok(row); rows.append(row)
        with out.open('a', encoding='utf-8') as f: f.write(json.dumps(row) + '\n')
        print(row, flush=True)
    good = [r for r in rows if r['ok']]
    print(f"{len(good)}/{len(rows)} ok; last key after press ms:", sorted(r['lastKeyAfterPressMs'] for r in good))


def selftest():
    u = {'role': 'user', 'content': 'x'}
    snap = {'role': 'tool', 'content': json.dumps({'data': {'status': 'OK', 'bindingId': 'b', 'snapshotId': 's', 'refs': [{'r': 'u3', 'n': 'Stop probe box'}]}})}
    assert decide([u])[0] == 'uia_snapshot' and decide([snap, u])[0] == 'uia_snapshot'
    assert decide([u, snap])[1]['ref'] == 'u3'
    assert decide([u, snap, {'role': 'assistant', 'tool_calls': [{'function': {'name': 'window_input_action'}}]}]) is None
    ev = [{'event': 'ORB_STOP_INVOKED', 'pressedMs': 1000}, {'event': 'FINAL', 'sample': [{'probeCharacters': 50, 'lastInputMs': 1040}]}]
    log = 'NEXA STOP_ACK request=1 acked=true quiescent=true ackNs=30000000 x\nNEXA STOP_MONITOR request=1 ackNs=3 injectedEventsAfterAck=0 countBase=A verdict=PASS'
    r = grade(ev, log, 'CANCELLED'); assert ok(r) and r['lastKeyAfterPressMs'] == 40 and r['acks'][0]['ms'] == 30
    assert not ok(grade(ev, log.replace('AfterAck=0', 'AfterAck=2'), 'CANCELLED')) and not ok(grade(ev[1:], log, None))
    print('selftest ok')


if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('cmd', choices=['run', 'patch', 'selftest']); p.add_argument('--live', type=pathlib.Path)
    p.add_argument('--runs', type=int, default=5); p.add_argument('--out', type=pathlib.Path, default=pathlib.Path('stop.jsonl')); a = p.parse_args()
    if a.cmd == 'selftest': selftest()
    elif a.cmd == 'patch': patch(a.live)
    else: run(a.live, a.runs, a.out)
