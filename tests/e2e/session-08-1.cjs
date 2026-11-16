const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('s081', 'JARVIS-S081-TEST');

async function main() {
  let server, agent, streamAbort;
  let cookie;
  const evidence = [];
  try {
    server = h.startServer(1);
    await h.waitHttp(h.base + '/api/v1/health', server);
    async function api(method, path, data, key) {
      const headers = { Origin: h.base, ...(cookie ? { Cookie: cookie } : {}) };
      if (method !== 'GET') {
        const response = await fetch(h.base + '/api/v1/auth/csrf', { headers });
        if (response.headers.get('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0];
        headers.Cookie = cookie;
        const csrf = await response.json();
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      if (data) headers['Content-Type'] = 'application/json';
      const response = await fetch(h.base + '/api/v1' + path, { method, headers, body: data ? JSON.stringify(data) : undefined });
      if (response.headers.get('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0];
      const raw = await response.text();
      return { status: response.status, body: raw ? JSON.parse(raw) : null };
    }
    const credentials = { username: 'session08-owner', password: randomUUID() };
    assert.equal((await api('POST','/setup/owner', credentials)).status, 201);
    assert.equal((await api('POST','/auth/login', credentials)).status, 200);
    const pairing = (await api('POST','/devices/pair/start')).body.code;
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing');
    agent.terminal.write(pairing + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'real Agent');
    const device = (await api('GET','/devices')).body[0].id;
    streamAbort = new AbortController();
    const stream = await fetch(h.base + '/api/v1/devices/events', {
      headers: { Cookie: cookie, Origin: h.base }, signal: streamAbort.signal,
    });
    assert.equal(stream.status, 200);
    const events = new Set();
    const watch = (async () => {
      let pending = '';
      const decoder = new TextDecoder();
      try {
        for await (const chunk of stream.body) {
          pending += decoder.decode(chunk, { stream: true }).replaceAll('\r', '');
          const frames = pending.split('\n\n');
          pending = frames.pop();
          for (const frame of frames) for (const line of frame.split('\n')) {
            if (line.startsWith('event:')) events.add(line.slice(6).trim());
          }
        }
      } catch (error) {
        if (!streamAbort.signal.aborted) throw error;
      }
    })();
    const permission = '/devices/' + device + '/permissions/';
    const trust = async (code, extra) => assert.equal((await api('PUT', permission + code + '/policy',
      { mode: 'TRUSTED_SCOPE', ...extra })).status, 200);
    await trust('get_system_metrics', { scope: {} });
    await trust('browser_open_url', { trustedUrl: 'https://www.youtube.com/' });
    const conversation = (await api('POST','/conversations',{title:'Session 08'})).body.id;
    const messages = '/conversations/' + conversation + '/messages';
    async function send(content, key = randomUUID()) {
      const response = await api('POST', messages, { content, deviceId: device, provider:'mock' }, key);
      assert.equal(response.status, 202);
      return response.body.id;
    }
    async function run(input, decide = 'approve', duplicate = false) {
      const started = performance.now();
      const key = randomUUID();
      const id = await send(input, key);
      if (duplicate) assert.equal(await send(input, key), id);
      let task, turn;
      const decided = new Set();
      await until(async () => {
        turn = (await api('GET', messages)).body.find(t => t.id === id);
        task = (await api('GET', '/ai/tasks/' + id)).body;
        if (turn.tool?.status === 'PENDING_APPROVAL' && !decided.has(turn.tool.id)) {
          decided.add(turn.tool.id);
          if (decide === 'cancel') assert.equal((await api('POST', '/ai/turns/' + id + '/cancel')).status, 200);
          else if (decide === 'restart') {
            await stop(server);
            server = h.startServer(2);
            await h.waitHttp(h.base + '/api/v1/health', server);
            await until(async () => (await api('GET','/devices')).body?.[0]?.status === 'ONLINE', 'Agent reconnect after Server restart');
            const taskAfter = (await api('GET', '/ai/tasks/' + id)).body;
            assert.equal(taskAfter.state, 'WAITING_APPROVAL');
            assert.equal(taskAfter.steps.find(step => step.state === 'WAITING_APPROVAL').requestId, turn.tool.id);
            assert.equal((await api('POST','/approvals/' + turn.tool.approval.id + '/deny')).status, 200);
          }
          else assert.equal((await api('POST','/approvals/' + turn.tool.approval.id + '/' + decide)).status, 200);
        }
        return ['SUCCEEDED','FAILED','CANCELLED'].includes(turn.status);
      }, input, 200000);
      task = (await api('GET', '/ai/tasks/' + id)).body;
      const result = { input, elapsedMs: Math.round(performance.now()-started),
        state: task?.state ?? turn.status, error: turn.errorCode, summary: turn.toolResult ?? turn.reply,
        steps: task?.steps?.map(({code,state,permission,errorCode,verifiedResult})=>({code,state,permission,errorCode,verifiedResult})) };
      evidence.push(result);
      console.log(JSON.stringify(result));
      return { task, turn };
    }
    const cold = process.argv.includes('--cold-browser');
    let first;
    if (cold) {
      first = await run('Mở YouTube ở Edge.', 'approve', true);
      console.log('COLD_EDGE_MS ' + evidence.at(-1).elapsedMs);
      if (process.argv.includes('--cold-only')) return;
    }
    const discoveryStarted = performance.now();
    let snapshot;
    await until(async () => {
      snapshot = (await api('GET', '/devices/' + device + '/applications')).body;
      return snapshot?.applications?.length > 0 && !snapshot.loading;
    }, 'Windows application catalog', 105000);
    console.log('DISCOVERY_MS '+Math.round(performance.now()-discoveryStarted));
    first ??= await run('Mở YouTube ở Edge.', 'approve', true);
    assert.equal(first.task.state, 'SUCCEEDED');
    assert.ok(first.task.steps[0].verifiedResult.launchPid > 0);
    console.log('EDGE_LAUNCH_PID '+first.task.steps[0].verifiedResult.launchPid);
    const scope = first.task.steps[0].arguments;
    await until(()=>events.has('task.status'), 'task SSE');
    streamAbort.abort();
    await watch;
    await trust('browser_open_in', { scope });
    for (let i=0; i<3; i++) {
      const start = performance.now();
      const repeat = await run('Mở YouTube ở Edge.');
      assert.equal(repeat.task.steps[0].permission,'TRUSTED_SCOPE');
      console.log('WARM_EDGE_MS '+Math.round(performance.now()-start));
    }
    const search = await run('Mở YouTube ở Edge và tra Java.');
    assert.equal(search.task.state,'SUCCEEDED');
    assert.equal(search.task.steps[0].permission,'APPROVED');
    assert.equal(search.task.steps.length, 1);
    assert.equal(search.task.steps[0].arguments.mode, 'normal');
    assert.equal(search.task.steps[0].verifiedResult.url, 'https://www.youtube.com/results?search_query=Java');
    assert.equal(search.task.steps[0].verifiedResult.tabId, undefined);
    const vietnamese = await run('Mở YouTube ở Brave và tìm Trực Tiếp Game.', 'approve', true);
    assert.equal(vietnamese.task.state, 'SUCCEEDED');
    assert.equal(vietnamese.task.steps.length, 1);
    assert.equal(vietnamese.task.steps[0].permission, 'APPROVED');
    assert.equal(new URL(vietnamese.task.steps[0].verifiedResult.url).searchParams.get('search_query'), 'Trực Tiếp Game');
    assert.equal(vietnamese.task.steps[0].verifiedResult.browser, 'brave');
    const brave = await run('Mở YouTube bằng Brave.');
    assert.equal(brave.task.steps[0].permission,'APPROVED');
    assert.ok(brave.task.steps[0].verifiedResult.launchPid > 0);
    await stop(server);
    server = h.startServer(2);
    await h.waitHttp(h.base + '/api/v1/health', server);
    await until(async () => (await api('GET','/devices')).body?.[0]?.status === 'ONLINE', 'Agent after Server restart');
    const persisted = await run('Mở YouTube ở Edge.');
    assert.equal(persisted.task.steps[0].permission,'TRUSTED_SCOPE');
    console.log('PERSISTED_TRUST_AFTER_RESTART');
    await api('PUT', permission+'browser_open_in/policy', {mode:'ALWAYS_ASK'});
    const revoked = await run('Mở YouTube ở Edge.', 'deny');
    assert.equal(revoked.task.steps[0].permission,'DENIED');
    const media = await run('Mở YouTube và bật một video bất kỳ.');
    if (media.task.state==='SUCCEEDED') {
      assert.equal((await run('Dừng video đang phát.')).task.state,'SUCCEEDED');
      assert.equal((await run('Tiếp tục phát video.')).task.state,'SUCCEEDED');
    }
    console.log('WINDOWS_081_COMPLETE playback='+media.task.state);
    return;
  } finally {
    streamAbort?.abort();
    if (agent && !agent.ended()) {
      console.log(agent.output().replace(/\x1b\[[0-?]*[ -/]*[@-~]/g, '').split('\n')
        .filter(x => /JARVIS (?:(?:managed )?browser|discovery|media)/.test(x)).join('\n'));
      await stopAgent(agent);
    }
    await stop(server);
  }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
