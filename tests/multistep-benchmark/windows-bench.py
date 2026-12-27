#!/usr/bin/env python3
"""Runs windows-cases.json through the real Orb of an isolated candidate and scores what is really on screen.

python windows-bench.py run --live <candidate live dir> --db <throwaway db> [--runs 3] [--only id,id] [--heldout]
python windows-bench.py score results.jsonl
python windows-bench.py selftest
The candidate, its Orb driver (driver/case.py, driver/case-real.py) and its database are never the production ones.
"""
import argparse, json, pathlib, re, subprocess, sys, time

HERE = pathlib.Path(__file__).resolve().parent
READS = {'uia_snapshot', 'window_vision_read', 'screen_annotate', 'browser_snapshot', 'browser_read_page'}
CLAIMS_DONE = {'SUCCEEDED', 'COMPLETED', 'DONE'}


def windows(text_of=''):
    r = subprocess.run(['powershell', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', str(HERE / 'window-text.ps1'),
                        '-TextOf', text_of], capture_output=True, text=True, encoding='utf-8', timeout=60)
    return json.loads(r.stdout or '[]')


def meets(want, apps, seen, before, nonce):
    """One expectation: a window of that app, new or changed since before the command, with the title and text asked for."""
    app = apps[want['app']]
    for w in seen:
        if not re.fullmatch(app['process'], w['process'], re.I) or not re.search(app['title'], w['title'], re.I): continue
        old = before.get(w['hwnd'])
        if old is not None and old == w['title'] and 'text' not in want: continue
        fill = lambda p: p.replace('{nonce}', nonce)
        if 'title' in want and not re.search(fill(want['title']), w['title'], re.I): continue
        if 'text' in want and not re.search(fill(want['text']), w['text'], re.M): continue
        if 'visible' in want and want['visible'] != w.get('onscreen', '').split('\n')[0]: continue
        return True
    return False


def judge(case, apps, seen, before, tools, nonce):
    if case['group'] == 'negative':
        return not any(t not in READS for t in tools) and not any(w['hwnd'] not in before and ours(w, apps) for w in seen)
    return all(meets(e, apps, seen, before, nonce) for e in case['expect'])


def ours(w, apps):
    return any(re.fullmatch(a['process'], w['process'], re.I) and re.search(a['title'], w['title'], re.I) for a in apps.values())


def median(xs):
    xs = sorted(x for x in xs if x is not None)
    return None if not xs else (xs[(len(xs) - 1) // 2] + xs[len(xs) // 2]) / 2


def score(rows):
    table = {}
    for r in rows:
        if r.get('skipped'): continue
        for key in (('heldout ' if r['heldout'] else '') + r['group'], 'ALL heldout' if r['heldout'] else 'ALL'):
            table.setdefault(key, []).append(r)
    return {k: {'runs': len(v), 'passed': sum(r['passed'] for r in v), 'rate': round(sum(r['passed'] for r in v) / len(v), 2),
                'falseDone': sum(r['falseDone'] for r in v), 'medianSeconds': median(r['seconds'] for r in v),
                'medianTurns': median(r['turns'] for r in v), 'medianInputTokens': median(r['inputTokens'] for r in v),
                'medianCacheHit': median(r['cacheHitTokens'] for r in v), 'images': sum(r['images'] for r in v),
                'realMouse': sum(r['realMouse'] for r in v)} for k, v in table.items()}


def sql(db, q):
    r = subprocess.run(['docker', 'exec', '-i', 'jarvis-postgres-1', 'sh', '-c', f'psql -qU "$POSTGRES_USER" -d {db} -At'],
                       input=q, capture_output=True, text=True, encoding='utf-8', timeout=20)
    return r.stdout.strip()


def close(hwnds):
    if not hwnds: return
    subprocess.run(['powershell', '-NoProfile', '-Command', "Add-Type 'using System;using System.Runtime.InteropServices;public class C{"
                    '[DllImport("user32.dll")]public static extern bool PostMessage(IntPtr h,uint m,IntPtr w,IntPtr l);}\'; '
                    + ';'.join(f'[void][C]::PostMessage([IntPtr]{int(h)},0x10,0,0)' for h in hwnds)], timeout=30)


def one(case, spec, live, db, n, out):
    apps, ev = spec['apps'], live / 'runtime/evidence'
    used = [e['app'] for e in case.get('expect', [])]
    base = {'id': case['id'], 'group': case['group'], 'heldout': bool(case.get('heldout')), 'run': n}
    # shortcut: apps whose window is not known to open on the laptop are skipped; set "laptop" once each has been placed there.
    if any(not apps[a]['laptop'] for a in used): return {**base, 'skipped': 'WINDOW_PLACE_UNKNOWN'}
    nonce, tag = f'NX{int(time.time()) % 1000000}', f"b-{case['id']}-{n}"
    if case.get('page'):
        edge = r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
        subprocess.Popen([edge, '--inprivate', '--new-window', '--window-position=-1800,40', '--window-size=1200,800',
                          (HERE / case['page']).as_uri()]); time.sleep(6)
    first = windows(); before = {w['hwnd']: w['title'] for w in first}
    goal = live / 'driver' / f'{tag}.txt'; goal.write_text(case['say'].replace('{nonce}', nonce), encoding='utf-8', newline='')
    for old in ev.glob(f'{tag}-*'): old.unlink()
    start = sql(db, 'select clock_timestamp()')
    driver = 'case.py' if case['group'] in ('open', 'negative') else 'case-real.py'
    subprocess.run([sys.executable, str(orb_driver(live, driver)), 'OrbOnly', tag, str(goal)], stdin=subprocess.DEVNULL,
                   stdout=(ev / f'{tag}-driver.txt').open('w', encoding='utf-8'), stderr=subprocess.STDOUT, env={**__import__('os').environ, 'PYTHONIOENCODING': 'utf-8'})
    seen = windows('|'.join(apps[a]['process'] for a in used)) if used else windows()
    for e in case.get('expect', []):
        if 'visible' in e: seen = onscreen(seen, e['visible'])
    receipt = ev / f'{tag}-receipt.json'
    run = json.loads(receipt.read_text(encoding='utf-8')) if receipt.exists() else None
    tools = [s['tool'] for s in (run or {}).get('steps') or []]
    tokens = (sql(db, f"select coalesce(sum(input_tokens),0),coalesce(sum(output_tokens),0),coalesce(sum(cache_hit_tokens),0) from ai_usage where created_at>='{start}'") or '||').split('|')
    agent = ''.join(p.read_text(encoding='utf-8', errors='replace') for p in ev.glob(f'{tag}-candidate-agent*.log'))
    row = None if run else {**base, 'skipped': 'NOT_RECEIVED', 'driver': (ev / f'{tag}-driver.txt').read_text(encoding='utf-8', errors='replace')[-300:]}
    passed = bool(run) and judge(case, apps, seen, before, tools, nonce)
    claimed = bool(run) and run['run']['status'] in CLAIMS_DONE
    secs = None
    if run: secs = round((stamp(run['run']['updated_at']) - stamp(run['run']['created_at'])).total_seconds(), 1)
    row = row or {**base, 'passed': passed, 'status': run and run['run']['status'], 'error': run and run['run']['error_code'],
           'falseDone': claimed and not passed, 'seconds': secs, 'turns': run and run['run']['model_requests'],
           'inputTokens': int(tokens[0] or 0), 'outputTokens': int(tokens[1] or 0), 'cacheHitTokens': int(tokens[2] or 0),
           'images': tools.count('window_vision_read'), 'realMouse': agent.count('NEXA pointer=REAL'), 'tools': len(tools),
           'unexpected': [w['title'][:60] for w in seen if w['hwnd'] not in before and w['process'] != 'nexa' and not
                          any(re.fullmatch(apps[a]['process'], w['process'], re.I) for a in used) and 'NEXA' not in w['title']],
           'offLaptop': [w['title'][:60] for w in seen if w['hwnd'] not in before and w['x'] > -400]}
    if case.get('page'): row['title'] = next((w['title'] for w in seen if 'Moving target' in w['title']), None)
    # Close only windows that appeared during this case and belong to an app the case may open.
    close([w['hwnd'] for w in seen if (w['hwnd'] not in before or (case.get('page') and 'Moving target' in w['title'])) and ours(w, {a: apps[a] for a in used or apps})])
    time.sleep(3)
    with out.open('a', encoding='utf-8') as f: f.write(json.dumps(row, ensure_ascii=False) + '\n')
    return row


def stamp(s):
    import datetime
    return datetime.datetime.fromisoformat(s)


def onscreen(seen, heading):
    r = subprocess.run(['powershell', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', str(HERE / 'window-text.ps1'), '-Heading', heading],
                       capture_output=True, text=True, encoding='utf-8', timeout=60)
    found = {w['hwnd']: w.get('onscreen', '') for w in json.loads(r.stdout or '[]')}
    return [{**w, 'onscreen': found.get(w['hwnd'], '')} for w in seen]


def select_cases(spec, only, heldout):
    # The reaction probe is a separate experiment, never a 24th Windows task.
    allowed = [c for c in spec['cases'] if bool(c.get('heldout')) == heldout
               and (c['group'] == 'reaction') == (only == {'moving-target'})]
    if only - {c['id'] for c in allowed}:
        raise ValueError('Unknown case, wrong heldout group or reaction mixed with Windows-23.')
    return [c for c in allowed if not only or c['id'] in only]


def orb_driver(live, driver):
    # Legacy watcher falls back to reading an unrelated editor for an unrecognized mode.
    # Keep only the Orb interaction. The independent windows() grader stays unchanged.
    root = live / 'driver'
    code = (root / driver).read_text(encoding='utf-8-sig')
    watch = 'watch.ps1' if driver == 'case.py' else 'watch-real.ps1'
    observer = (root / watch).read_text(encoding='utf-8-sig')
    if observer.count('function Sample{') != 1 or code.count('driver/' + watch) != 1:
        raise ValueError('Unknown Orb driver layout')
    start = observer.index('function Sample{')
    end = observer.index('\n}\n', start)
    observer = observer[:start] + 'function Sample{ return @()' + observer[end:]
    for name, body, codec in [('orb-only-'+watch,observer,'utf-8-sig'),
                              ('orb-only-'+driver,code.replace('driver/'+watch,'driver/orb-only-'+watch),'utf-8')]:
        path = root / name
        if path.exists():
            if path.read_text(encoding=codec) != body: raise ValueError('Orb adapter changed')
        else:
            with path.open('x', encoding=codec) as f: f.write(body)
    return root / ('orb-only-' + driver)


def selftest():
    spec = json.loads((HERE / 'windows-cases.json').read_text(encoding='utf-8')); apps = spec['apps']; cases = {c['id']: c for c in spec['cases']}
    real = [c for c in spec['cases'] if c['group'] != 'reaction']
    assert len(real) == 23 and sum(bool(c.get('heldout')) for c in real) == 8 and len(cases) == len(spec['cases'])
    assert len(select_cases(spec, set(), False)) == 15
    assert len(select_cases(spec, set(), True)) == 8
    assert select_cases(spec, {'moving-target'}, False) == [cases['moving-target']]
    for invalid in ({'unknown-case'}, {'moving-target','open-paint'}):
        try: select_cases(spec, invalid, False)
        except ValueError: pass
        else: raise AssertionError('mixed or unknown selection')
    paint = {'hwnd': 1, 'process': 'mspaint', 'title': 'Untitled - Paint', 'text': 'Value 122', 'x': -9}
    assert judge(cases['open-paint'], apps, [paint], {}, [], 'N')
    assert not judge(cases['open-paint'], apps, [paint], {1: paint['title']}, [], 'N'), 'a window left open is not a pass'
    number = {'app':'Paint', 'text':r'\b122\b'}
    assert meets(number, apps, [paint], {}, 'N')
    assert not meets(number, apps, [{**paint, 'text':'Value 1122'}], {}, 'N')
    note = {'hwnd': 2, 'process': 'Notepad', 'title': 'x - Notepad', 'text': 'old NX1', 'x': -9}
    assert not judge(cases['notepad-type'], apps, [note], {}, [], 'NX2'), 'text of an earlier run is not a pass'
    assert judge(cases['no-notepad'], apps, [], {}, ['uia_snapshot'], 'N')
    assert not judge(cases['no-notepad'], apps, [], {}, ['window_input_action'], 'N')
    assert not judge(cases['no-notepad'], apps, [paint], {}, [], 'N')
    row = dict(heldout=False, group='open', passed=True, falseDone=False, seconds=4, turns=2, inputTokens=1, cacheHitTokens=0, images=0, realMouse=1)
    s = score([row, {**row, 'passed': False, 'falseDone': True, 'seconds': 8}, {'skipped': 'X'}])
    assert s['ALL']['rate'] == .5 and s['ALL']['falseDone'] == 1 and s['open']['medianSeconds'] == 6
    print('selftest ok')


def main():
    p = argparse.ArgumentParser(); p.add_argument('mode', choices=['run', 'score', 'selftest']); p.add_argument('file', nargs='?')
    p.add_argument('--live'); p.add_argument('--db'); p.add_argument('--runs', type=int, default=3)
    p.add_argument('--only', default=''); p.add_argument('--heldout', action='store_true'); p.add_argument('--out', default='bench-results.jsonl')
    a = p.parse_args(); sys.stdout.reconfigure(encoding='utf-8')
    if a.mode == 'selftest': return selftest()
    if a.mode == 'score': rows = [json.loads(x) for x in open(a.file, encoding='utf-8') if x.strip()]
    else:
        if not a.live or not a.db or not a.db.startswith('nexa_cua_candidate_'): p.error('--live and a throwaway --db nexa_cua_candidate_* are required')
        spec = json.loads((HERE / 'windows-cases.json').read_text(encoding='utf-8')); only = set(filter(None, a.only.split(',')))
        try: cases = select_cases(spec, only, a.heldout)
        except ValueError as problem: p.error(str(problem))
        rows = []
        for n in range(1, a.runs + 1):
            for c in cases:
                for _ in range(2):  # a command that never reached NEXA says nothing about NEXA: type it once more, then report it
                    r = one(c, spec, pathlib.Path(a.live), a.db, n, pathlib.Path(a.out)); rows.append(r)
                    if r.get('skipped') != 'NOT_RECEIVED': break
                print({k: v for k, v in r.items() if v not in (None, [], '')}, flush=True)
    spec = json.loads((HERE / 'windows-cases.json').read_text(encoding='utf-8'))
    category = {c['id']: (c['group'],bool(c.get('heldout'))) for c in spec['cases']}
    if any(category.get(r.get('id')) != (r.get('group'),r.get('heldout')) for r in rows):
        p.error('Not a Windows-23 evidence set. Use the original revision for historical results.')
    if any(r['group']=='reaction' for r in rows) and any(r['group']!='reaction' for r in rows):
        p.error('Report the reaction probe separately.')
    print('REACTION' if rows and rows[0]['group']=='reaction' else 'WINDOWS-23 (15 ordinary, 8 heldout)')
    for k, v in score(rows).items(): print(k, v)
    print('not scored', [(r['id'], r['skipped']) for r in rows if r.get('skipped')])


if __name__ == '__main__': main()
