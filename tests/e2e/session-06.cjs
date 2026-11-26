const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('s06', 'JARVIS-VOICE-E2E');

async function main() {
  await h.assertPortsFree();
  let server, web, browser, agent, originalAudio;
  let cloudCalls = 0;
  const evidence = { cloud: [], tools: [], playback: [], speakerAudibility: 'NOT VERIFIED', voiceQuality: 'NOT VERIFIED' };
  const java = path.join(process.env.JAVA_HOME, 'bin');
  const jar = path.resolve(__dirname, '../../jarvis-agent/target/jarvis-agent-0.0.1.jar');
  const probeDir = path.join(h.testRun, 'audio-probe');
  function audio(...args) {
    return JSON.parse(execFileSync(path.join(java, 'java.exe'), ['-cp', probeDir + path.delimiter + jar,
      'dev.jarvis.agent.tools.CoreAudioProbe', ...args.map(String)], { windowsHide: true, encoding: 'utf8', timeout: 10000 }));
  }
  try {
    server = h.startServer(1); web = h.startWeb();
    await Promise.all([h.waitHttp(h.base + '/api/v1/health', server), h.waitHttp(h.webUrl, web)]);
    browser = await chromium.launch({ executablePath: 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: false });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    const errors = []; page.on('pageerror', e => errors.push(e.message));
    const nav = name => ({ click: async () => {
      const menu = page.locator('#nav-menu-btn');
      const legacy = page.getByRole('navigation', { name: 'Main navigation' });
      await menu.or(legacy).first().waitFor();
      if (await menu.count()) {
        await menu.click();
        const label = ({ Devices: 'Thiết bị Agent', Chat: 'Trò chuyện', Tools: 'Công cụ' })[name] ?? name;
        await page.getByRole('dialog', { name: 'Điều hướng JARVIS' }).getByRole('link', { name: label, exact: true }).click();
      } else {
        await legacy.getByRole('link', { name, exact: true }).click();
      }
    } });
    const password = randomUUID();
    const login = async () => { await page.getByLabel('Username').fill('s06-owner'); await page.getByLabel('Password', { exact: true }).fill(password); };
    async function api(method, endpoint, data, key) {
      const headers = { Origin: h.webUrl };
      if (method !== 'GET') { const csrf = await page.request.get(h.webUrl + '/api/v1/auth/csrf').then(r => r.json()); headers[csrf.headerName] = csrf.token; }
      if (key) headers['Idempotency-Key'] = key;
      const response = await page.request.fetch(h.webUrl + '/api/v1' + endpoint, { method, data, headers });
      const raw = await response.text();
      return { status: response.status(), body: raw ? JSON.parse(raw) : null };
    }
    await page.goto(h.webUrl); await page.waitForURL('**/setup'); await login();
    await page.getByRole('button', { name: 'Create Owner' }).click(); await page.waitForURL('**/login'); await login();
    await page.getByRole('button', { name: 'Sign in' }).click(); await nav('Devices').click();
    await page.getByRole('button', { name: 'Add Device' }).click();
    const pairing = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
    const code = (await pairing.getByLabel('Pairing code').textContent()).trim();
    agent = h.startAgent(h.state); await until(() => agent.output().includes('Pairing code:'), 'pair prompt');
    agent.terminal.write(code + '\r'); await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent online');
    await pairing.getByRole('button', { name: 'Close' }).click();
    const device = (await api('GET', '/devices')).body[0].id;
    const permissions = '/devices/' + device + '/permissions/';
    const speech = '/devices/' + device + '/speech';
    let voice = (await api('GET', speech + '/settings')).body;
    assert.equal(voice.enabled, false);
    const jobs = async () => (await api('GET', speech + '/jobs')).body;
    const voiceResult = async id => { let result; await until(async () => { result = (await jobs()).find(j => j.id === id); return result && ['FINISHED', 'STOPPED', 'FAILED'].includes(result.status); }, 'speech terminal', 100000); return result; };
    const policy = async (code, mode, scope, trustedUrl) => { const result = await api('PUT', permissions + code + '/policy', { mode, scope, trustedUrl }); assert.equal(result.status, 200, JSON.stringify(result.body)); return result.body; };
    await nav('Cài đặt').click();
    await page.getByRole('heading', { name: 'Tự động thực hiện', exact: true }).waitFor();
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    // Read-only / volume scopes and their safety boundary use the existing Policy Engine.
    for (const code of ['get_system_metrics', 'get_disk_information', 'get_system_volume']) await policy(code, 'TRUSTED_SCOPE', {});
    await policy('set_system_volume', 'TRUSTED_SCOPE', { minPercent: 20, maxPercent: 60 });
    for (const code of ['create_directory', 'set_system_mute', 'adjust_system_volume', 'register_allowed_root'])
      assert.equal((await api('PUT', permissions + code + '/policy', { mode: 'TRUSTED_SCOPE', scope: {} })).status, 400);
    const invalid = await api('PUT', permissions + 'set_system_volume/policy', { mode: 'TRUSTED_SCOPE', scope: { minPercent: 0, maxPercent: 101 } });
    assert.equal(invalid.status, 400);
    const catalogPath = '/devices/' + device + '/applications';
    let apps;
    await until(async () => { const response = await api('GET', catalogPath); assert.equal(response.status, 200); apps = response.body; return !apps.loading; }, 'applications', 110000);
    const edge = apps.applications.find(a => a.autoEligible && /Microsoft Edge/i.test(a.name)); assert.ok(edge);
    // Owner confirms application trust in the actual Settings UI.
    await page.locator('jarvis-installed-applications > section > details > summary').click();
    page.once('dialog', dialog => dialog.accept());
    await page.getByRole('button', { name: 'Tự mở ứng dụng thông thường', exact: true }).click();
    await until(async () => (await api('GET', '/devices/' + device + '/permissions')).body.find(p => p.toolCode === 'open_application').mode === 'TRUSTED_SCOPE', 'application trust');
    await nav('Chat').click();
    const titleInput = page.locator('#conversation-title');
    if (!(await titleInput.isVisible())) {
      await page.getByRole('button', { name: 'Hội thoại mới', exact: true }).click();
    }
    await titleInput.fill('Session 06');
    await page.locator('.new-conv-inline button[type="submit"]').click();
    await page.getByRole('heading', { name: 'Session 06', exact: true }).waitFor();
    await page.locator('.utility-right select').first().selectOption('qwen-plus-character');
    const conversation = new URL(page.url()).searchParams.get('conversation');
    const pathMessages = '/conversations/' + conversation + '/messages';
    const messages = async () => (await api('GET', pathMessages)).body;
    async function send(text, expected = ['SUCCEEDED', 'FAILED'], duplicate = false, consent = false) {
      const previous = await messages();
      const msgBox = page.getByLabel('Tin nhắn', { exact: true });
      await msgBox.fill(text);
      if (consent) await page.getByRole('checkbox').check();
      await until(() => page.locator('button.send-btn').isEnabled(), 'Chat ready to submit');
      await msgBox.press('Enter');
      if (duplicate) await msgBox.press('Enter');
      let result;
      await until(async () => { result = (await messages())[previous.length]; return result && expected.includes(result.status); }, 'Chat ' + text, 100000);
      assert.equal((await messages()).length, previous.length + 1);
      return result;
    }
    let turn = await send('Mở Edge.', ['SUCCEEDED', 'FAILED'], true);
    assert.equal(turn.status, 'SUCCEEDED', JSON.stringify(turn)); assert.equal(turn.tool.trusted, true); assert.equal(turn.tool.approval, null);
    assert.ok(turn.tool.execution.output.processId > 0); evidence.tools.push({ name: 'Edge', pid: turn.tool.execution.output.processId, trusted: true });
    assert.equal((await jobs()).length, 0, 'Voice OFF must not synthesize');
    await policy('open_application', 'ALWAYS_ASK');
    turn = await send('Mở Edge.', ['WAITING_TOOL']); assert.equal(turn.tool.status, 'PENDING_APPROVAL');
    assert.equal(turn.tool.execution, null);
    await api('POST', '/approvals/' + turn.tool.approval.id + '/deny');
    await until(async () => (await messages()).at(-1).status === 'FAILED', 'Denied Chat');
    await policy('open_application', 'TRUSTED_SCOPE');
    fs.mkdirSync(probeDir, { recursive: true });
    execFileSync(path.join(java, 'javac.exe'), ['-cp', jar, '-d', probeDir, path.join(__dirname, 'fixtures/CoreAudioProbe.java')], { windowsHide: true });
    originalAudio = audio();
    turn = await send('Đặt âm lượng 40%.'); assert.equal(turn.tool.trusted, true); assert.equal(turn.tool.status, 'SUCCEEDED');
    assert.equal(audio().currentVolume, 40); evidence.tools.push({ name: 'volume', current: audio().currentVolume });
    turn = await send('Đặt âm lượng 80%.', ['WAITING_TOOL']); assert.equal(turn.tool.status, 'PENDING_APPROVAL');
    await api('POST', '/approvals/' + turn.tool.approval.id + '/deny');
    await until(async () => (await messages()).at(-1).status === 'FAILED', 'Out-of-scope Denied');
    for (const text of ['Kiểm tra RAM.', 'Xem dung lượng ổ C.', 'Âm lượng hiện tại bao nhiêu?']) {
      turn = await send(text); assert.equal(turn.tool?.status, 'SUCCEEDED', JSON.stringify(turn)); assert.equal(turn.tool.trusted, true);
      evidence.tools.push({ name: turn.tool.toolCode, status: turn.tool.status });
    }
    // Negation and questions must not execute a tool (normal Qwen used only for the one probe below).
    const off = await api('GET', speech + '/usage'); assert.equal(off.body.calls, 0);
    const catalogResponse = await api('GET', '/speech/catalog');
    assert.equal(catalogResponse.status, 200);
    const catalog = catalogResponse.body;
    console.log('CLOUD_CONFIG ' + JSON.stringify({ tts: catalog.configured, chat: (await api('GET', '/ai/providers/status')).body.providers.map(p => ({model:p.model,available:p.available,reason:p.reason})) }));
    evidence.ttsConfigured = catalog.configured;
    if (catalog.configured) {
      voice = { ...voice, enabled: true, automatic: true, includeChat: true, volume: 55 };
      assert.equal((await api('PUT', speech + '/settings', voice)).status, 200);
      const sample = (await api('POST', speech + '/test')).body;
      const sampleResult = await voiceResult(sample.id); cloudCalls += sampleResult.apiCalls;
      console.log('TTS_FIRST_RESULT ' + JSON.stringify(sampleResult));
      evidence.cloud.push({ kind: 'female-test', ...sampleResult });
      if (sampleResult.status === 'FINISHED') {
        // Agent reports SourceDataLine opened/started/drained; audibility and quality require a human.
        evidence.playback.push('Windows SourceDataLine completed');
        const cdp = await page.context().newCDPSession(page);
        const { windowId } = await cdp.send('Browser.getWindowForTarget');
        await cdp.send('Browser.setWindowBounds', { windowId, bounds: { windowState: 'minimized' } });
        const replay = await api('POST', speech + '/replay/' + randomUUID()); assert.equal(replay.status, 409);
        await cdp.send('Browser.setWindowBounds', { windowId, bounds: { windowState: 'normal' } });
        turn = await send('Mở Edge.'); assert.equal(turn.status, 'SUCCEEDED');
        let speechJob;
        await until(async () => { speechJob = (await jobs()).find(j => j.turnId === turn.id); return !!speechJob; }, 'automatic speech job');
        await cdp.send('Browser.setWindowBounds', { windowId, bounds: { windowState: 'minimized' } });
        const automatic = await voiceResult(speechJob.id); cloudCalls += automatic.apiCalls;
        assert.equal(automatic.status, 'FINISHED', JSON.stringify(automatic));
        evidence.cloud.push({ kind: 'tool-auto-minimized', ...automatic });
        await delay(1600);
        const callsBeforeReplay = (await api('GET', speech + '/usage')).body.calls;
        assert.equal((await api('POST', speech + '/replay/' + turn.id)).status, 200);
        await until(async () => (await jobs())[0]?.status === 'SPEAKING', 'Replay playing', 15000);
        await api('POST', speech + '/stop');
        assert.equal((await jobs())[0].status, 'STOPPED');
        assert.equal((await api('GET', speech + '/usage')).body.calls, callsBeforeReplay);
        evidence.playback.push('Replay and Stop without additional synthesis');
        await cdp.send('Browser.setWindowBounds', { windowId, bounds: { windowState: 'normal' } });
        await page.reload(); await page.getByRole('heading', { name: 'Session 06', exact: true }).waitFor();
        await delay(2500); assert.equal((await api('GET', speech + '/usage')).body.calls, callsBeforeReplay);
        voice.voice = 'xunanchuan_v3.1'; await api('PUT', speech + '/settings', voice);
        const male = (await api('POST', speech + '/test')).body; const maleResult = await voiceResult(male.id); cloudCalls += maleResult.apiCalls;
        assert.equal(maleResult.status, 'FINISHED', JSON.stringify(maleResult)); evidence.cloud.push({ kind: 'male-test', ...maleResult });
      } else {
        voice.enabled = false;
        await api('PUT', speech + '/settings', voice);
      }
    }
    // Exactly one real general Chat call; it may legitimately fail credentials/quota.
    await page.locator('.utility-right select').first().selectOption('qwen-plus-character');
    turn = await send('Giải thích Spring Boot bằng một câu tiếng Việt ngắn.', ['SUCCEEDED', 'FAILED'], false, true);
    const provider = (await api('GET', '/ai/providers/status')).body.providers.find(p => p.model === 'qwen-plus-character');
    evidence.chatCloud = { status: turn.status, error: turn.errorCode, lastCheck: provider.lastCheck };
    if (voice.enabled && turn.status === 'SUCCEEDED' && evidence.cloud[0]?.status === 'FINISHED') {
      let job; await until(async () => { job = (await jobs()).find(j => j.turnId === turn.id); return !!job; }, 'Chat speech');
      const result = await voiceResult(job.id); assert.equal(result.status, 'FINISHED', JSON.stringify(result)); evidence.cloud.push({ kind: 'ai-chat', ...result });
    }
    await api('PUT', speech + '/settings', { ...voice, enabled: false });
    const callsBefore = (await api('GET', speech + '/usage')).body.calls;
    turn = await send('Kiểm tra RAM.'); assert.equal(turn.status, 'SUCCEEDED'); await delay(1500);
    assert.equal((await api('GET', speech + '/usage')).body.calls, callsBefore);
    await stopAgent(agent);
    turn = await send('Mở Edge.'); assert.equal(turn.status, 'FAILED'); assert.equal(turn.errorCode, 'AGENT_OFFLINE');
    agent = h.startAgent(h.state); await until(() => agent.output().includes('Heartbeat acknowledged'), 'DPAPI reconnect');
    await delay(2200); assert.equal((await api('GET', speech + '/usage')).body.calls, callsBefore);
    evidence.usage = (await api('GET', speech + '/usage')).body;
    assert.equal(errors.length, 0, errors.join('\n'));
    console.log('SESSION06 ' + JSON.stringify(evidence));
    fs.writeFileSync(path.join(h.testRun, 'session06-evidence.json'), JSON.stringify(evidence, null, 2));
    console.log('SESSION 06 AUTO EXECUTION WINDOWS PASS; VOICE acceptance is per evidence above.');
  } finally {
    if (originalAudio) { const restored = audio(originalAudio.currentVolume, originalAudio.muted); console.log('AUDIO_RESTORED ' + JSON.stringify(restored)); }
    await stopAgent(agent); await browser?.close(); await stop(web); await stop(server);
  }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
