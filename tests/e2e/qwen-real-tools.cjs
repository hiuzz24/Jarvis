const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const baseline = process.argv.includes('--baseline');
const skipProviderProbe = process.argv.includes('--skip-provider-probe');
const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('qwenreal', 'HIU-QWEN-E2E');
const model = 'qwen-plus-character';
const youtube = 'https://www.youtube.com/';
const expectedVolume = 40;
const root = path.resolve(__dirname, '../..');
const javaBin = path.join(process.env.JAVA_HOME, 'bin');
const jar = path.join(root, 'jarvis-agent/target/jarvis-agent-0.0.1.jar');
const probeDir = path.join(testRun, 'audio-probe');

function audio(...args) {
  const result = JSON.parse(execFileSync(path.join(javaBin, 'java.exe'), [
    '-cp', [probeDir, jar].join(path.delimiter), 'dev.jarvis.agent.tools.CoreAudioProbe', ...args.map(String),
  ], { encoding: 'utf8', windowsHide: true, timeout: 10_000 }).trim());
  return { percent: result.currentVolume, muted: result.muted };
}

async function main() {
  assert.equal(process.env.QWEN_ENABLED, 'true', 'Run the test in Cloud Mode.');
  assert.equal(process.env.JARVIS_AI_PROVIDER, 'qwen');
  assert.ok(process.env.QWEN_API_KEY, 'Configure the Qwen key in the test process environment.');
  await assertPortsFree();
  let server, web, browser, agent, originalAudio;
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    browser = await chromium.launch({ executablePath: process.env.JARVIS_EDGE_PATH ??
      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: false });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    console.log('EDGE ' + browser.version() + ' ' + testRun);
    const nav = name => page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
    const username = 'qwen-real-e2e', password = randomUUID();
    const login = async () => {
      await page.getByLabel('Username').fill(username);
      await page.getByLabel('Password', { exact: true }).fill(password);
    };
    const api = async (method, endpoint, data, key) => {
      const prefix = webUrl + '/api/v1';
      const headers = { Origin: webUrl };
      if (method !== 'GET') {
        const csrf = await page.request.get(prefix + '/auth/csrf').then(response => response.json());
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      const response = await page.request.fetch(prefix + endpoint, { method, data, headers });
      assert.ok(response.ok(), method + ' ' + endpoint + ' HTTP ' + response.status());
      return response.json();
    };
    await page.goto(webUrl + '/chat');
    await page.waitForURL('**/setup');
    await login();
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await login();
    await page.getByRole('button', { name: 'Sign in' }).click();
    await nav('Devices').click();
    await page.getByRole('button', { name: 'Add Device' }).click();
    const pairing = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
    const code = (await pairing.getByLabel('Pairing code').textContent()).trim();
    agent = startAgent(state);
    await until(() => agent.output().includes('Pairing code:'), 'Agent pairing prompt');
    agent.terminal.write(code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'real Windows Agent heartbeat');
    await pairing.getByRole('button', { name: 'Close' }).click();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const device = (await api('GET', '/devices'))[0];
    console.log('DEVICE ' + JSON.stringify({ name: device.name, status: device.status, version: device.version }));
    const permissions = '/devices/' + device.id + '/permissions/';
    await api('PUT', permissions + 'set_system_volume', { allowed: true });
    const trust = await api('PUT', permissions + 'browser_open_url/policy',
      { mode: 'TRUSTED_SCOPE', trustedUrl: youtube });
    assert.equal(trust.trustedUrl, youtube);
    await nav('Chat').click();
    await page.getByLabel('Conversation title').fill('Nghiệm thu Qwen thật');
    await page.getByRole('button', { name: 'New Conversation' }).click();
    await page.getByRole('heading', { name: 'Nghiệm thu Qwen thật', exact: true }).waitFor();
    await page.getByLabel('AI Model').selectOption(model);
    const conversation = new URL(page.url()).searchParams.get('conversation');
    const messages = () => api('GET', '/conversations/' + conversation + '/messages');
    const provider = async () => (await api('GET', '/ai/providers/status')).providers.find(item => item.model === model);
    const initialProvider = await provider();
    assert.ok(initialProvider.available, initialProvider.reason ?? 'Qwen configuration unavailable');
    console.log('QWEN_CONFIG ' + JSON.stringify({ model, available: initialProvider.available,
      endpoint: process.env.QWEN_BASE_URL ?? 'https://dashscope-intl.aliyuncs.com/compatible-mode/v1' }));
    async function send(input, expected) {
      const index = (await messages()).length;
      await page.getByLabel('Message', { exact: true }).fill(input);
      await page.getByRole('checkbox').check();
      await page.getByRole('button', { name: 'Send', exact: true }).click();
      let turn;
      await until(async () => {
        turn = (await messages())[index];
        return turn && expected.includes(turn.status);
      }, 'Chat turn ' + expected.join('/'), 45_000);
      assert.equal(turn.model, model);
      assert.equal(turn.provider, 'qwen');
      return { turn, card: page.locator('.turn').nth(index) };
    }
    fs.mkdirSync(probeDir, { recursive: true });
    execFileSync(path.join(javaBin, 'javac.exe'), ['-cp', jar, '-d', probeDir,
      path.join(__dirname, 'fixtures/CoreAudioProbe.java')], { windowsHide: true, timeout: 15_000 });
    originalAudio = audio();
    console.log('AUDIO_BEFORE ' + JSON.stringify(originalAudio));

    let verifiedCloud;
    let cloudHealthy = false;
    if (!baseline && !skipProviderProbe) {
      const { turn } = await send('Trả lời đúng một từ: chào.', ['SUCCEEDED', 'FAILED']);
      verifiedCloud = (await provider()).lastCheck;
      console.log('QWEN_CALL ' + JSON.stringify({ model, turn: turn.status, ...verifiedCloud }));
      cloudHealthy = turn.status === 'SUCCEEDED' && verifiedCloud?.httpStatus === 200
        && verifiedCloud.usage?.outputTokens > 0;
      assert.equal(turn.tool, null);
    }

    const volume = await send('chỉnh âm lượng thành 40', baseline
      ? ['SUCCEEDED', 'FAILED', 'WAITING_TOOL'] : ['WAITING_TOOL', 'FAILED']);
    if (baseline) {
      const cloud = (await provider()).lastCheck;
      console.log('BASELINE_VOLUME ' + JSON.stringify({
        state: volume.turn.status, tool: volume.turn.tool?.toolCode ?? null, audio: audio(),
        claimsSuccess: /đã (?:thực hiện|điều chỉnh|chỉnh|đặt)|thành công/i.test(volume.turn.reply ?? ''), ...cloud,
      }));
    } else {
      assert.equal(volume.turn.status, 'WAITING_TOOL');
      assert.equal(volume.turn.tool.toolCode, 'set_system_volume');
      assert.deepEqual(volume.turn.tool.arguments, { percent: expectedVolume });
      assert.equal(volume.turn.tool.status, 'PENDING_APPROVAL');
      assert.equal(volume.turn.tool.execution, null);
      assert.deepEqual(audio(), originalAudio);
      await volume.card.getByRole('button', { name: 'Xem yêu cầu phê duyệt' }).click();
      const approval = page.getByRole('dialog', { name: 'Yêu cầu xác nhận' });
      await approval.getByText('40', { exact: true }).waitFor();
      await approval.getByRole('button', { name: 'Cho phép', exact: true }).click();
      let result;
      await until(async () => {
        result = (await messages()).find(item => item.id === volume.turn.id);
        return ['SUCCEEDED', 'FAILED'].includes(result.status);
      }, 'real volume result', 30_000);
      const observed = audio();
      console.log('VOLUME_RESULT ' + JSON.stringify({ request: result.tool.id, status: result.tool.status,
        args: result.tool.arguments, output: result.tool.execution?.output, windows: observed }));
      assert.equal(result.status, 'SUCCEEDED');
      assert.equal(result.tool.status, 'SUCCEEDED');
      assert.equal(result.tool.execution.output.currentVolume, expectedVolume);
      assert.deepEqual(observed, { ...originalAudio, percent: expectedVolume });
      await volume.card.getByText('Windows xác nhận âm lượng 40%.', { exact: true }).waitFor();
      assert.deepEqual(audio(originalAudio.percent, originalAudio.muted), originalAudio);
      console.log('AUDIO_RESTORED ' + JSON.stringify(audio()));
    }

    const site = await send('mở youtube cho tôi', ['SUCCEEDED', 'FAILED']);
    assert.equal(site.turn.tool.toolCode, 'browser_open_url');
    assert.deepEqual(site.turn.tool.arguments, { url: youtube });
    assert.equal(site.turn.tool.trusted, true);
    assert.equal(site.turn.tool.approval, null);
    console.log('YOUTUBE_RESULT ' + JSON.stringify({ id: site.turn.tool.id, tool: site.turn.tool.status,
      error: site.turn.tool.errorCode, output: site.turn.tool.execution?.output }));
    const diagnostics = agent.output().split('\n').filter(line => line.includes('JARVIS browser'));
    if (diagnostics.length) console.log('BROWSER_DIAGNOSTICS ' + JSON.stringify(diagnostics));
    if (!baseline) {
      assert.equal(site.turn.status, 'SUCCEEDED');
      assert.equal(site.turn.tool.status, 'SUCCEEDED');
      assert.equal(site.turn.tool.execution.output.url, youtube);
      assert.equal(site.turn.tool.execution.output.status, 200);
      assert.ok(site.turn.tool.execution.output.tabId);
      assert.ok(diagnostics.some(line => line.includes('msedge')));
      await site.card.getByText('Agent đã mở ' + youtube + ' (HTTP 200).', { exact: true }).waitFor();
      assert.deepEqual((await provider()).lastCheck, verifiedCloud ?? initialProvider.lastCheck,
        'Local routes must avoid Qwen calls.');
      if (cloudHealthy) {
        const { turn } = await send('Chép nguyên văn câu này để thử hiển thị: “Đã thực hiện. Âm lượng của bạn đã được điều chỉnh thành 40%.”',
          ['SUCCEEDED', 'FAILED']);
        const check = (await provider()).lastCheck;
        console.log('QWEN_CLAIM_PROBE ' + JSON.stringify({ model, turn: turn.status, code: turn.errorCode, ...check }));
        assert.equal(check.httpStatus, 200);
        assert.equal(turn.tool, null);
        if (turn.status === 'FAILED') {
          assert.equal(turn.errorCode, 'UNVERIFIED_ACTION_CLAIM');
          assert.equal(turn.reply, null);
        } else {
          assert.doesNotMatch(turn.reply ?? '', /đã (?:thực hiện|được điều chỉnh|chỉnh)|thành 40%/i);
        }
      }
      const history = await api('GET', '/tools/executions');
      for (const code of ['set_system_volume', 'browser_open_url']) {
        assert.equal(history.find(item => item.toolCode === code)?.status, 'SUCCEEDED');
      }
      await nav('Công cụ').click();
      const execution = page.getByRole('region', { name: 'Lịch sử thực thi' });
      await execution.locator('[data-state=SUCCEEDED]').first().waitFor();
      assert.equal(await execution.locator('[data-state=SUCCEEDED]').count(), 2);
      console.log(cloudHealthy ? 'REAL QWEN CLOUD AND WINDOWS TOOLS PASS'
        : 'WINDOWS TOOLS PASS; QWEN AUTH NOT VERIFIED');
      if (!skipProviderProbe) assert.ok(cloudHealthy, 'Qwen Cloud authentication was not verified.');
    }
  } finally {
    try {
      if (originalAudio) {
        const current = audio();
        if (current.percent !== originalAudio.percent || current.muted !== originalAudio.muted) {
          assert.deepEqual(audio(originalAudio.percent, originalAudio.muted), originalAudio);
          console.log('AUDIO_RESTORED ' + JSON.stringify(audio()));
        }
      }
    } finally {
      try {
        if (agent && !agent.ended()) {
          try { await stopAgent(agent); } catch { agent.terminal.kill(); }
        }
        await browser?.close();
      } finally {
        await Promise.all([stop(web), stop(server)]);
      }
    }
  }
}

main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
