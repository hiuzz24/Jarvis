const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('ci3', 'JARVIS-CI3-TEST');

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
    const credentials = { username: 'ci3-owner', password: randomUUID() };
    assert.equal((await api('POST','/setup/owner', credentials)).status, 201);
    assert.equal((await api('POST','/auth/login', credentials)).status, 200);
    const pairing = (await api('POST','/devices/pair/start')).body.code;
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing');
    agent.terminal.write(pairing + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'real Agent');
    const device = (await api('GET','/devices')).body[0].id;
    const permission = '/devices/' + device + '/permissions/';
    const policy = async (tool, mode, scope) => assert.equal(
      (await api('PUT', permission + tool + '/policy', { mode, scope })).status, 200);
    const conversation = (await api('POST', '/conversations', { title: 'Command Intelligence 3.0' })).body.id;
    const messages = '/conversations/' + conversation + '/messages';
    async function submit(content, provider = 'mock', cloudConsent = false) {
      const start = performance.now();
      const result = await api('POST', messages, { content, deviceId: device, provider, cloudConsent }, randomUUID());
      assert.equal(result.status, 202, JSON.stringify(result.body));
      const id = result.body.id;
      const read = () => api('GET', messages).then(result => result.body.find(t => t.id === id));
      const wait = async (...states) => {
        let turn;
        await until(async () => { turn = await read(); return states.includes(turn?.status); }, content, 120_000);
        return turn;
      };
      return { read, wait, start, id };
    }
    const approval = (turn, decision) => api('POST', '/approvals/' + turn.tool.approval.id + '/' + decision)
      .then(result => assert.equal(result.status, 200));
    if (process.argv.includes('--cloud')) {
      const input = 'Mở Edge, tìm tài liệu Spring Boot và tóm tắt.';
      const status = async () => (await api('GET', '/ai/providers/status')).body.providers
        .find(provider => provider.model === 'qwen-plus-character');
      const before = await status();
      const local = await (await submit(input, 'qwen')).wait('FAILED');
      assert.equal(local.tool, null);
      assert.deepEqual((await status()).lastCheck, before.lastCheck, 'No consent must make zero Qwen calls');
      const consent = await (await submit(input, 'qwen', true)).wait('FAILED');
      assert.equal(consent.tool, null);
      const after = await status();
      console.log(JSON.stringify({ noConsent: local.errorCode, withConsent: consent.errorCode,
        providerAvailable: after.available, providerReason: after.reason, cloud: after.lastCheck }));
      assert.equal(after.lastCheck?.httpStatus, 200);
      assert.equal(consent.errorCode, 'TASK_PLAN_SCHEMA_INVALID');
      return;
    }

    if (process.argv.includes('--cloud-positive')) {
      await policy('get_system_metrics', 'TRUSTED_SCOPE', {});
      const request = await submit('Kiểm tra RAM, kiểm tra CPU rồi cho tôi xem thông tin hệ thống.', 'qwen', true);
      let result;
      const approved = new Set();
      await until(async () => {
        result = await request.read();
        const tool = result?.tool;
        if (tool?.status === 'PENDING_APPROVAL' && !approved.has(tool.id)) {
          assert.equal(tool.execution, null);
          approved.add(tool.id);
          await approval(result, 'approve');
        }
        return ['SUCCEEDED', 'FAILED'].includes(result?.status);
      }, 'Cloud-assigned read steps', 120_000);
      const provider = (await api('GET', '/ai/providers/status')).body.providers
        .find(candidate => candidate.model === 'qwen-plus-character');
      const task = (await api('GET', '/ai/tasks/' + request.id)).body;
      console.log(JSON.stringify({ status: result.status, error: result.errorCode, approvalCount: approved.size, cloud: provider.lastCheck,
        steps: task?.steps?.map(({ code, state, verifiedResult }) => ({ code, state, verified: Boolean(verifiedResult) })) }));
      assert.equal(provider.lastCheck?.httpStatus, 200);
      assert.equal(result.status, 'SUCCEEDED');
      assert.equal(task.steps.length, 3);
      assert.ok(task.steps.every(step => step.code === 'get_system_metrics' && step.state === 'SUCCEEDED' && step.verifiedResult));
      return;
    }

    if (!process.argv.includes('--multi-step-only')) await verifyVolume();
    await verifyMultiStep();

    async function verifyVolume() {
      const java = path.join(process.env.JAVA_HOME, 'bin');
      const agentJar = path.resolve(__dirname, '../../jarvis-agent/target/jarvis-agent-0.0.1.jar');
      const probe = path.join(h.testRun, 'audio-probe');
      fs.mkdirSync(probe);
      execFileSync(path.join(java, 'javac.exe'), ['-cp', agentJar, '-d', probe, path.join(__dirname, 'fixtures/CoreAudioProbe.java')]);
      const audio = (...args) => JSON.parse(execFileSync(path.join(java, 'java.exe'),
        ['-cp', probe + path.delimiter + agentJar, 'dev.jarvis.agent.tools.CoreAudioProbe', ...args.map(String)],
        { encoding: 'utf8', windowsHide: true, timeout: 10000 }));
      const original = audio();
      try {
        await policy('set_system_volume', 'ALWAYS_ASK');
        const inputs = ['Set âm lượng về 20%.', 'Alo set âm lượng về 20% cho tôi.',
          'Jarvis, chỉnh âm lượng máy tính xuống mức 20%.', 'Đặt volume thành 20.',
          'Cho âm lượng về hai mươi phần trăm.', 'Ê Jarvis, để loa ở mức 20% nhé.'];
        for (const [index, input] of inputs.entries()) {
          const request = await submit(input);
          let turn;
          if (index < 3) {
            turn = await request.wait('WAITING_TOOL');
            assert.equal(turn.tool.execution, null);
            assert.equal(turn.tool.arguments.percent, 20);
            await approval(turn, index === 1 ? 'deny' : 'approve');
            if (index === 1) {
              turn = await request.wait('FAILED');
              assert.equal(turn.tool.execution, null);
              console.log(JSON.stringify({ input, approval: 'DENIED', dispatched: false }));
              continue;
            }
          }
          turn = await request.wait('SUCCEEDED', 'FAILED');
          assert.equal(turn.status, 'SUCCEEDED', JSON.stringify(turn));
          assert.equal(turn.tool.toolCode, 'set_system_volume');
          assert.equal(turn.tool.arguments.percent, 20);
          assert.equal(turn.tool.execution.output.currentVolume, 20);
          assert.equal(audio().currentVolume, 20);
          assert.equal(turn.tool.trusted, index >= 3);
          console.log(JSON.stringify({ input, verifiedVolume: 20, trusted: turn.tool.trusted,
            elapsedMs: Math.round(performance.now() - request.start), toolRequestId: turn.tool.id }));
          if (index === 2) await policy('set_system_volume', 'TRUSTED_SCOPE', { minPercent: 20, maxPercent: 20 });
        }
        // The reported utterance must succeed after the Owner approves it.
        const originalBug = await submit(inputs[1]);
        const verified = await originalBug.wait('SUCCEEDED');
        assert.equal(verified.tool.execution.output.currentVolume, 20);
        assert.equal(verified.tool.trusted, true);
        console.log(JSON.stringify({ input: inputs[1], verifiedVolume: 20, trusted: true,
          elapsedMs: Math.round(performance.now() - originalBug.start) }));
        for (const input of ['Đừng chỉnh âm lượng.', 'Đặt âm lượng 150%.', 'Giảm âm lượng 20%']) {
          const turn = await (await submit(input)).wait('SUCCEEDED', 'FAILED');
          assert.equal(turn.tool, null);
          assert.equal(audio().currentVolume, 20);
          console.log(JSON.stringify({ input, status: turn.status, error: turn.errorCode, dispatched: false }));
        }
        const outsideRequest = await submit('Đặt âm lượng 40%.');
        const outside = await outsideRequest.wait('WAITING_TOOL');
        await approval(outside, 'deny');
        assert.equal((await outsideRequest.wait('FAILED')).tool.execution, null);
        await policy('set_system_volume', 'ALWAYS_ASK');
        const revokedRequest = await submit(inputs[1]);
        const revoked = await revokedRequest.wait('WAITING_TOOL');
        await approval(revoked, 'deny');
        assert.equal((await revokedRequest.wait('FAILED')).tool.execution, null);
        assert.equal(audio().currentVolume, 20);
        console.log('ALLOW_ONCE TRUSTED_SCOPE OUT_OF_SCOPE REVOKE PASS');
      } finally {
        const restored = audio(original.currentVolume, original.muted);
        assert.equal(restored.currentVolume, original.currentVolume);
        assert.equal(restored.muted, original.muted);
        console.log('CORE_AUDIO_RESTORED');
      }
    }

    async function verifyMultiStep() {
      await policy('get_system_metrics', 'TRUSTED_SCOPE', {});
      const request = await submit('Mở IntelliJ rồi kiểm tra RAM.');
      const pending = await request.wait('WAITING_TOOL', 'FAILED');
      if (pending.tool?.status === 'PENDING_APPROVAL') await approval(pending, 'approve');
      const completed = await request.wait('SUCCEEDED', 'FAILED');
      const taskResponse = await api('GET', '/ai/tasks/' + request.id);
      if (taskResponse.status === 404) {
        assert.equal(completed.errorCode, 'APPLICATION_NOT_RESOLVED');
        console.log(JSON.stringify({ input: 'Mở IntelliJ rồi kiểm tra RAM.', status: completed.status,
          error: completed.errorCode, dispatched: false }));
        return;
      }
      const task = taskResponse.body;
      assert.deepEqual(task.steps.map(step => step.code), ['open_application', 'get_system_metrics']);
      console.log(JSON.stringify({ input: 'Mở IntelliJ rồi kiểm tra RAM.', status: completed.status,
        error: completed.errorCode, steps: task.steps.map(({ code, state, errorCode, verifiedResult }) =>
          ({ code, state, errorCode, verified: Boolean(verifiedResult) })) }));
      if (completed.status === 'SUCCEEDED') {
        assert.equal(task.steps.every(step => step.state === 'SUCCEEDED' && step.verifiedResult), true);
      } else {
        assert.equal(task.steps.some(step => step.errorCode === 'APPLICATION_NOT_RESOLVED'), true,
          JSON.stringify(task.steps.map(({ state, errorCode }) => ({ state, errorCode }))));
      }
    }
  } finally {
    try { await stopAgent(agent); } finally { await stop(server); }
  }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
