const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('s08', 'JARVIS-S08-TEST');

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
      const result = { input, state: task?.state ?? turn.status, error: turn.errorCode, summary: turn.toolResult ?? turn.reply,
        steps: task?.steps?.map(({code,state,permission,errorCode,verifiedResult})=>({code,state,permission,errorCode,verifiedResult})) };
      evidence.push(result);
      console.log(JSON.stringify(result));
      return { task, turn };
    }
    let snapshot;
    await until(async () => {
      snapshot = (await api('GET', '/devices/' + device + '/applications')).body;
      return snapshot?.applications?.length > 0 && !snapshot.loading;
    }, 'Windows application catalog', 105000);
    await trust('open_application');
    if (process.argv.includes('--playback-only')) {
      const media = await run('Mở YouTube và bật một video bất kỳ.');
      if (media.task?.state === 'SUCCEEDED') {
        assert.equal(media.task.steps.at(-1).verifiedResult.state, 'PLAYING_VERIFIED');
        await run('Dừng video đang phát.');
        await run('Tiếp tục phát video.');
      }
      return;
    }
    const browser = await run('Mở YouTube bằng Brave.', 'approve', true);
    if (snapshot.applications.some(app => app.available && /Brave/i.test(app.name))) {
      assert.equal(browser.task.steps[0].code, 'browser_open_in');
      assert.equal(browser.task.steps[0].arguments.browser, 'brave');
      assert.equal(browser.task.state, 'SUCCEEDED');
      assert.equal(browser.task.steps[0].verifiedResult.url, 'https://www.youtube.com/');
    }
    await until(() => events.has('task.status') && events.has('chat.status') && events.has('tool.status'), 'task events on existing SSE');
    streamAbort.abort();
    await watch;
    const search = await run('Mở Brave, vào YouTube và tìm video Java.');
    if (browser.task?.state === 'SUCCEEDED') {
      assert.equal(search.task.steps[0].verifiedResult.browser, 'brave');
      assert.match(search.task.steps[1].verifiedResult?.url ?? '', /^https:\/\/www\.youtube\.com\/watch\?v=[A-Za-z0-9_-]{11}$/);
    }
    const media = await run('Mở YouTube và bật một video bất kỳ.');
    if (media.task?.state === 'SUCCEEDED') {
      assert.equal(media.task.steps.at(-1).verifiedResult.state, 'PLAYING_VERIFIED');
      assert.ok(media.task.steps.at(-1).verifiedResult.advancedMs >= 250);
      await run('Dừng video đang phát.');
      await run('Tiếp tục phát video.');
    }
    console.log(agent.output().split('\n').filter(x => /JARVIS (?:managed )?browser/.test(x)).join('\n'));
    const compound = await run('Mở IntelliJ rồi kiểm tra RAM.', 'approve', true);
    assert.deepEqual(compound.task.steps.map(s => s.code), ['open_application','get_system_metrics']);
    assert.equal(compound.task.state, 'SUCCEEDED');
    const denied = await run('Kiểm tra RAM rồi mở YouTube bằng Brave.', 'deny');
    assert.equal(denied.task.state, 'PARTIALLY_SUCCEEDED');
    const cancelled = await run('Mở YouTube bằng Brave.', 'cancel');
    assert.equal(cancelled.task.state, 'CANCELLED');
    assert.equal(cancelled.turn.tool.execution, null);
    const restarted = await run('Kiểm tra RAM rồi mở YouTube bằng Brave.', 'restart');
    assert.equal(restarted.task.state, 'PARTIALLY_SUCCEEDED');
    assert.equal(restarted.task.steps[0].state, 'SUCCEEDED');
    await stopAgent(agent);
    const offline = await run('Mở YouTube bằng Brave.');
    assert.equal(offline.turn.errorCode, 'AGENT_OFFLINE');
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'DPAPI reconnect');
    console.log('WINDOWS_AGENT_EVIDENCE ' + JSON.stringify({ scenarios:evidence.length, logs:agent.output().split('\n').filter(x=>x.includes('JARVIS browser')) }));
  } finally {
    streamAbort?.abort();
    if (agent && !agent.ended()) {
      console.log(agent.output().split('\n').filter(x => /JARVIS (?:managed )?browser/.test(x)).join('\n'));
      await stopAgent(agent);
    }
    await stop(server);
  }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
