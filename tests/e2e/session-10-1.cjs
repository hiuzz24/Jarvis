const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('unified', 'JARVIS-UNIFIED-TEST');

async function main() {
  let server, agent;
  let cookie;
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
    const credentials = { username: 'unified-owner', password: randomUUID() };
    assert.equal((await api('POST','/setup/owner', credentials)).status, 201);
    assert.equal((await api('POST','/auth/login', credentials)).status, 200);
    const pairing = (await api('POST','/devices/pair/start')).body.code;
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing');
    agent.terminal.write(pairing + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'real Agent');
    const device = (await api('GET','/devices')).body[0].id;
    const conversation = (await api('POST', '/conversations', { title: 'Unified Intelligence' })).body.id;
    const messages = '/conversations/' + conversation + '/messages';
    const timings = [];
    async function run(content, decision = 'approve', opts = {}) {
      const route = opts.messages ?? messages;
      const started = Date.now();
      const { status, body } = await api('POST', route,
        { content, deviceId: device, provider: opts.provider ?? 'mock', cloudConsent: false }, randomUUID());
      assert.equal(status, 202);
      const decisions = new Set();
      let turn;
      await until(async () => {
        turn = (await api('GET', route)).body.find(t => t.id === body.id);
        const tool = turn?.tool;
        if (tool?.status === 'PENDING_APPROVAL' && !decisions.has(tool.id)) {
          assert.equal(tool.execution, null);
          decisions.add(tool.id);
          assert.equal((await api('POST', '/approvals/' + tool.approval.id + '/' + decision)).status, 200);
        }
        return ['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(turn?.status);
      }, content, 160000);
      const task = (await api('GET', '/ai/tasks/' + body.id)).body;
      const sample = turn.tool?.execution;
      const summary = { content, status: turn.status, error: turn.errorCode, result: turn.toolResult ?? turn.reply,
        toolCode: turn.tool?.toolCode, trusted: turn.tool?.trusted, approvals: decisions.size,
        elapsedMs: Date.now() - started,
        ...(sample?.dispatchedAt ? { dispatchMs: Date.parse(sample.dispatchedAt) - started } : {}),
        ...(sample?.finishedAt ? { agentMs: Date.parse(sample.finishedAt) - Date.parse(sample.dispatchedAt) } : {}),
        steps: task?.steps?.map(({ code, state, errorCode, verifiedResult }) => ({ code, state, errorCode, verifiedResult })) };
      timings.push(summary);
      console.log(JSON.stringify(summary));
      return { turn, task, summary };
    }
    function windows(command) {
      return JSON.parse(execFileSync('pwsh.exe', ['-NoProfile', '-Command', command],
        { encoding: 'utf8', windowsHide: true, timeout: 20000 }));
    }
    const output = result => result.turn.tool.execution.output;
    const qwenStatus = () => api('GET', '/ai/providers/status');
    const providerBefore = (await qwenStatus()).body;
    const ungranted = await run('Pin máy đang là bao nhiêu?', 'deny', { provider: 'qwen' });
    assert.equal(ungranted.turn.errorCode, 'PERMISSION_REQUIRED');
    assert.equal(ungranted.turn.tool, null);
    for (const code of ['get_battery_information', 'get_system_metrics', 'get_process_memory', 'youtube_entities', 'browser_open_in']) {
      assert.equal((await api('PUT', '/devices/' + device + '/permissions/' + code + '/policy', { mode: 'ALWAYS_ASK' })).status, 200);
    }
    const battery = await run('Pin máy đang là bao nhiêu?', 'approve', { provider: 'qwen' });
    assert.equal(battery.turn.status, 'SUCCEEDED');
    assert.equal(battery.turn.tool.toolCode, 'get_battery_information');
    const power = windows('ConvertTo-Json -InputObject @(Get-CimInstance Win32_Battery | Select-Object EstimatedChargeRemaining,BatteryStatus) -Compress');
    const snapshot = output(battery);
    assert.ok(snapshot.sampledAt);
    if (power.length && snapshot.percent !== null) assert.ok(Math.abs(power[0].EstimatedChargeRemaining - snapshot.percent) <= 5);
    if (!power.length) assert.ok(['NO_BATTERY', 'UNKNOWN'].includes(snapshot.reason));
    console.log('BATTERY_INDEPENDENT ' + JSON.stringify({ devices: power.length, status: snapshot.reason, percent: snapshot.percent }));

    const ram = await run('RAM đang sử dụng bao nhiêu?');
    assert.equal(ram.turn.tool.toolCode, 'get_system_metrics');
    assert.match(ram.turn.toolResult, /GiB.*GiB/);
    const memory = output(ram);
    const independent = windows('Get-CimInstance Win32_OperatingSystem | Select-Object TotalVisibleMemorySize,FreePhysicalMemory | ConvertTo-Json -Compress');
    assert.ok(Math.abs(independent.TotalVisibleMemorySize * 1024 - memory.totalBytes) < 32 * 1048576);
    assert.ok(Math.abs(independent.FreePhysicalMemory * 1024 - memory.availableBytes) < 1024 * 1048576);
    console.log('RAM_INDEPENDENT ' + JSON.stringify(independent));

    const denied = await run('App nào đang sử dụng nhiều RAM nhất?', 'deny');
    assert.equal(denied.turn.tool.status, 'DENIED');
    assert.equal(denied.turn.tool.execution, null);
    const top = await run('App nào đang sử dụng nhiều RAM nhất?');
    assert.equal(top.turn.status, 'SUCCEEDED');
    assert.equal(top.turn.tool.toolCode, 'get_process_memory');
    const first = output(top).processes[0];
    assert.ok(first.pid > 0 && first.bytes > 0);
    const workingSet = windows('(Get-Process -Id ' + first.pid + ').WorkingSet64 | ConvertTo-Json -Compress');
    assert.ok(Math.abs(workingSet - first.bytes) <= Math.max(128 * 1048576, 0.45 * first.bytes));
    console.log('WORKING_SET_INDEPENDENT ' + JSON.stringify({ pid: first.pid, native: first.bytes, comparison: workingSet }));
    await run('Ứng dụng đó đang dùng bao nhiêu RAM?').then(result => {
      assert.equal(result.turn.status, 'SUCCEEDED');
      assert.equal(output(result).processes[0].name, first.name);
    });
    await run('Cho tôi top 5.').then(result => assert.equal(output(result).processes.length, 5));
    await run('Kiểm tra CPU, RAM và pin.').then(result => {
      assert.equal(result.turn.status, 'SUCCEEDED');
      assert.deepEqual(result.task.steps.map(s => s.code), ['get_system_metrics', 'get_battery_information']);
    });
    assert.deepEqual((await qwenStatus()).body, providerBefore);
    const secondConversation = (await api('POST', '/conversations', { title: 'No borrowed context' })).body.id;
    const elsewhere = { messages: '/conversations/' + secondConversation + '/messages' };
    const isolated = await run('Cho tôi top 5.', 'deny', elsewhere);
    assert.equal(isolated.turn.errorCode, 'SYSTEM_CONTEXT_REQUIRED');
    assert.equal(isolated.turn.tool, null);
    const permission = '/devices/' + device + '/permissions/get_system_metrics/policy';
    assert.equal((await api('PUT', permission, { mode: 'TRUSTED_SCOPE', scope: {} })).status, 200);
    assert.equal((await run('RAM đang sử dụng bao nhiêu?')).turn.tool.trusted, true);
    assert.equal((await api('PUT', permission, { mode: 'ALWAYS_ASK' })).status, 200);
    assert.equal((await run('RAM đang sử dụng bao nhiêu?', 'deny')).turn.tool.status, 'DENIED');

    if (!process.argv.includes('--system-only')) {
      for (const phrase of ['Mở YouTube ở Brave và tìm kênh Trực Tiếp Game mở video Garrymod.',
        'Mở YouTube ở Brave và tìm kiếm kênh Trực Tiếp Game Garrymod và mở video đầu tiên.']) {
        const probe = await run(phrase);
        assert.equal(probe.task.steps[0].code, 'youtube_entities');
        assert.equal(probe.task.steps[1].code, 'browser_open_in');
        const evidence = probe.task.steps[0].verifiedResult;
        if (evidence?.status === 'FOUND' && evidence.videos.length) {
          assert.equal(evidence.channel.id, 'UCc_gMV4N9vJtpy7GcMUHaVw');
          assert.ok(evidence.videos.every(video => video.channelId === evidence.channel.id));
          if (probe.turn.status === 'SUCCEEDED') assert.equal(probe.task.steps[1].verifiedResult.url, evidence.videos[0].url);
        } else {
          assert.equal(probe.turn.status, 'FAILED');
          assert.equal(probe.task.steps[1].verifiedResult, null);
        }
      }
      const followUp = await run('Mở video thứ hai.');
      const independentContext = await run('Mở video thứ hai.', 'deny', elsewhere);
      assert.equal(independentContext.turn.errorCode, 'YOUTUBE_SELECTION_REQUIRED');
      assert.equal(independentContext.turn.tool, null);
      console.log('YOUTUBE_SECOND ' + followUp.turn.status);
    }
    console.log('UNIFIED_WINDOWS_EVIDENCE ' + timings.length);
  } finally {
    try { await stopAgent(agent); } finally { await stop(server); }
  }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
