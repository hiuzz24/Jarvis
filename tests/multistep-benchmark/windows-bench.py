#!/usr/bin/env python3
"""Runs windows-cases.json through the real Orb of an isolated candidate and scores what is really on screen.

python windows-bench.py run --live <candidate live dir> --db <throwaway db> [--runs 3] [--only id,id] [--heldout]
python windows-bench.py score results.jsonl
python windows-bench.py selftest
The candidate, its Orb driver (driver/case.py, driver/case-real.py) and its database are never the production ones.
"""
import argparse, json, os, pathlib, re, subprocess, sys, time

HERE = pathlib.Path(__file__).resolve().parent
READS = {'uia_snapshot', 'window_vision_read', 'screen_annotate', 'browser_snapshot', 'browser_read_page'}
CLAIMS_DONE = {'SUCCEEDED', 'COMPLETED', 'DONE'}


def windows(text_of='', before=(), heading=''):
    env = {**os.environ, "NEXA_ORACLE_EXCLUDE": ",".join(map(str, before))}
    cmd = ['powershell.exe', '-NoProfile', '-NonInteractive', '-File', str(HERE / 'window-text.ps1')]
    if text_of: cmd += ['-TextOf', text_of]
    if heading: cmd += ['-Heading', heading]
    r = subprocess.run(cmd, capture_output=True, text=True, encoding='utf-8-sig', timeout=60, env=env, check=True)
    result = json.loads(r.stdout)
    if not result or any(not w.get('hwnd') for w in result):
        raise RuntimeError('WINDOW_LIST_UNAVAILABLE')
    return result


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
    if not re.fullmatch(r'nexa_cua_candidate_duet_1135_[a-f0-9]{7}(?:_[a-z0-9]{1,15})?', db):
        raise ValueError("Isolated candidate database required")
    r = subprocess.run(['docker', 'exec', '-i', 'jarvis-postgres-1', 'sh', '-c',
                        f'psql -X -v ON_ERROR_STOP=1 -qU "$POSTGRES_USER" -d {db} -At'],
                       input='BEGIN READ ONLY;\n' + q.rstrip(';') + ';\nROLLBACK;\n',
                       capture_output=True, text=True, encoding='utf-8', timeout=20, check=True)
    return r.stdout.strip()


def close(owned):
    """Never close a reused handle or a window from a different process epoch."""
    if not owned: return
    data = json.dumps([[int(w[k]) for k in ('hwnd', 'pid', 'started')] for w in owned])
    subprocess.run(['powershell', '-NoProfile', '-Command', """
$ErrorActionPreference='Stop'
Add-Type 'using System;using System.Runtime.InteropServices;public class C{
[DllImport("user32.dll")]public static extern uint GetWindowThreadProcessId(IntPtr h,out uint p);
[DllImport("user32.dll")]public static extern bool PostMessage(IntPtr h,uint m,IntPtr w,IntPtr l);}'
foreach($item in (ConvertFrom-Json -InputObject '{"items":DATA}').items){
  $h=[IntPtr]([long]$item[0]); [uint32]$ownerId=0
  [void][C]::GetWindowThreadProcessId($h,[ref]$ownerId)
  if($ownerId -ne $item[1] -or $item[2] -le 0){continue}
  $proc=Get-Process -Id $ownerId -ErrorAction SilentlyContinue
  if($proc -and $proc.StartTime.ToFileTimeUtc() -eq [long]$item[2]){
    [void][C]::PostMessage($h,0x10,[IntPtr]::Zero,[IntPtr]::Zero)
  }
}""".replace('DATA',data)], timeout=30, check=True)


def needed_driver(case):
    return 'case.py' if case['group'] in ('open', 'negative') else 'case-real.py'


def orb_driver(live, driver):
    # No fallback to a legacy watcher which read unrelated editors.
    if driver not in ('case.py', 'case-real.py'):
        raise ValueError('Unknown Orb driver')
    root = live / 'driver'
    watch = 'watch.ps1' if driver == 'case.py' else 'watch-real.ps1'
    for name, template in [(driver, 'orb_case.py'), (watch, 'wait-orb.ps1'), ('orb-input.ps1', 'orb-input.ps1')]:
        if (root / name).read_bytes() != (HERE / template).read_bytes():
            raise ValueError('Unknown Orb adapter: ' + name)
    return root / driver


def prepared(live, db):
    from orb_desktop import laptop, require
    import os
    info = json.loads((live / 'trial.json').read_text(encoding='utf-8'))
    require(info['arm'] == 'windows' and info['db'] == db, 'WRONG_TRIAL')
    require(os.environ.get('NEXA_BENCH_QUIET') == live.parent.name, 'QUIET_MONITOR_REQUIRED')
    return laptop()


def one(case, spec, live, db, n, out):
    apps, ev = spec['apps'], live / 'runtime/evidence'
    used = [e['app'] for e in case.get('expect', [])]
    base = {'id': case['id'], 'group': case['group'], 'heldout': bool(case.get('heldout')), 'run': n}
    # No metadata override: a sole, physically verified internal panel establishes placement.
    panel = prepared(live, db)
    driver = orb_driver(live, needed_driver(case))
    nonce, tag = f'NX{int(time.time()) % 1000000}', f"b-{case['id']}-{n}"
    if case.get('page'):
        raise ValueError('Use a separate isolated reaction probe, never a personal browser')
    first = windows(); before = {w['hwnd']: w['title'] for w in first}
    if any(ev.glob(f'{tag}*')): raise FileExistsError('Trial evidence exists')
    goal = live / 'driver' / f'{tag}.txt'
    with goal.open('x', encoding='utf-8', newline='') as g:
        g.write(case['say'].replace('{nonce}', nonce))
    start = sql(db, 'select clock_timestamp()')
    trial = json.loads((live / 'trial.json').read_text(encoding='utf-8'))
    if trial['case'] != case['id']: raise ValueError('Wrong trial deck')
    with (ev / f'driver-{tag}.txt').open('x', encoding='utf-8') as log:
        subprocess.run([sys.executable, '-B', str(driver), 'OrbOnly', tag, str(goal)],
                       stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT, check=True)
    if prepared(live, db) != panel: raise RuntimeError('DISPLAY_CHANGED')
    text_apps = {e['app'] for e in case.get('expect', []) if 'text' in e}
    seen = windows('|'.join(apps[a]['process'] for a in sorted(text_apps)), before)
    for e in case.get('expect', []):
        if 'visible' in e: seen = onscreen(seen, e['visible'], before)
    receipt = ev / f'{tag}-receipt.json'
    run = json.loads(receipt.read_text(encoding='utf-8')) if receipt.exists() else None
    tools = [s['tool'] for s in (run or {}).get('steps') or []]
    tokens = (sql(db, f"select coalesce(sum(input_tokens),0),coalesce(sum(output_tokens),0),coalesce(sum(cache_hit_tokens),0) from ai_usage where created_at>='{start}'") or '||').split('|')
    row = None if run else {**base, 'skipped': 'NOT_RECEIVED', 'driver': 'MISSING_RECEIPT'}
    passed = bool(run) and judge(case, apps, seen, before, tools, nonce)
    claimed = bool(run) and run['run']['status'] in CLAIMS_DONE
    masks = [[w['hwnd'] for w in seen if meets(expected, apps, [w], before, nonce)]
             for expected in case.get('expect', [])]
    with (ev / f'{tag}-oracle.json').open('x', encoding='utf-8') as oracle:
        json.dump({'id': case['id'], 'newWindows': sum(w['hwnd'] not in before for w in seen),
                   'matchedHandles': masks, 'passed': passed, 'claimed': claimed}, oracle)
    secs = None
    if run: secs = round((stamp(run['run']['updated_at']) - stamp(run['run']['created_at'])).total_seconds(), 1)
    row = row or {**base, 'passed': passed, 'status': run and run['run']['status'], 'error': run and run['run']['error_code'],
           'falseDone': claimed and not passed, 'seconds': secs, 'turns': run and run['run']['model_requests'],
           'inputTokens': int(tokens[0] or 0), 'outputTokens': int(tokens[1] or 0), 'cacheHitTokens': int(tokens[2] or 0),
           'images': tools.count('window_vision_read'), 'realMouse': run['realMouse'], 'g4': trial['g4'], 'tools': len(tools),
           'unexpected': [w['hwnd'] for w in seen if w['hwnd'] not in before and w['process'] != 'nexa' and not
                          any(re.fullmatch(apps[a]['process'], w['process'], re.I) for a in used) and 'NEXA' not in w['title']],
           'offLaptop': [w['hwnd'] for w in seen if w['hwnd'] not in before and not panel.contains(w['x'],w['y'],w['width'],w['height'])]}
    # Avoid closing any app matching a broad pattern in a negative case.
    # Never close a restored draft set or an unrelated new Explorer window. No keys or dialog answers.
    if not (live / 'runtime/stop.request').exists() and not row.get('unexpected'):
        cleanup = []
        for window in seen:
            if window['hwnd'] in before or not window['started']:
                continue
            for expectation in case.get('expect', []):
                if expectation['app'] != 'Notepad' and meets(expectation, apps, [window], before, nonce):
                    cleanup.append(window)
                    break
        close(cleanup)
    time.sleep(3)
    with out.open('a', encoding='utf-8') as f: f.write(json.dumps(row, ensure_ascii=False) + '\n')
    return row


def stamp(s):
    import datetime
    return datetime.datetime.fromisoformat(s)


def onscreen(seen, heading, before):
    found = {w['hwnd']: w.get('onscreen', '') for w in windows(before=before, heading=heading)}
    return [{**w, 'onscreen': found.get(w['hwnd'], '')} for w in seen]


def select_cases(spec, only, heldout):
    # The reaction probe is a separate experiment, never a 24th Windows task.
    allowed = [c for c in spec['cases'] if bool(c.get('heldout')) == heldout
               and (c['group'] == 'reaction') == (only == {'moving-target'})]
    if only - {c['id'] for c in allowed}:
        raise ValueError('Unknown case, wrong heldout group or reaction mixed with Windows-23.')
    return [c for c in allowed if not only or c['id'] in only]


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
        if len(cases) != 1 or a.runs != 1:
            p.error('One disposable database and evidence directory per command. Select one --only ID with --runs 1.')
        r = one(cases[0], spec, pathlib.Path(a.live), a.db, 1, pathlib.Path(a.out))
        rows.append(r)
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
