const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish, notepadProcesses } = require('./windows-harness.cjs');

const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('s03', 'JARVIS-S03-WIN');

const cloudProbe = process.argv.includes('--cloud-probe');
const cloudModels = ['qwen-plus-character', 'qwen-flash-character'];

async function main() {
  await assertPortsFree();
  const notepadBefore = notepadProcesses();
  if (cloudProbe) {
    assert.equal(process.env.QWEN_ENABLED, 'true');
    assert.ok(process.env.QWEN_API_KEY, 'A Singapore Model Studio API key is required.');
    assert.equal(process.env.JARVIS_AI_LIMITS_MAX_OUTPUT_TOKENS, '32');
  } else {
    assert.notEqual(process.env.QWEN_ENABLED, 'true', 'Disable Qwen for the Windows regression run.');
  }
  console.log('E2E logs:', testRun);
  let server, web, browser, agent;
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    assert.equal((await (await fetch(webUrl + '/api/v1/health')).json()).status, 'UP');
    const { QWEN_API_KEY, DASHSCOPE_API_KEY, OPENROUTER_API_KEY, ...browserEnv } = process.env;
    browser = await chromium.launch({
      env: browserEnv,
      executablePath: process.env.JARVIS_EDGE_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
      headless: true,
    });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    const browserErrors = [];
    page.on('pageerror', (error) => browserErrors.push(error.message));
    const nav = (name) => page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
    const waitText = (text) => page.getByText(text, { exact: false }).waitFor();
    const approval = page.getByRole('dialog', { name: 'Yêu cầu xác nhận' });
    const credentials = { username: 'session03-e2e', password: randomUUID() };
    const fillLogin = async () => {
      await page.getByLabel('Username').fill(credentials.username);
      await page.getByLabel('Password', { exact: true }).fill(credentials.password);
    };
    await page.goto(webUrl + '/chat');
    await page.waitForURL('**/setup');
    await fillLogin();
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await fillLogin();
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).waitFor();
    if (cloudProbe) {
      await verifyCloud(page, nav, waitText);
      assert.deepEqual(browserErrors, []);
      return;
    }
    await nav('Devices').click();
    await page.getByRole('button', { name: 'Add Device' }).click();
    const pairing = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
    const code = (await pairing.getByLabel('Pairing code').textContent()).trim();
    agent = startAgent(state);
    await until(() => agent.output().includes('Pairing code:'), 'Agent pairing prompt');
    agent.terminal.write(code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent heartbeat');
    await pairing.getByRole('button', { name: 'Close' }).click();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    await page.evaluate(async () => {
      const device = (await fetch('/api/v1/devices').then(response => response.json()))[0].id;
      const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
      await fetch('/api/v1/devices/' + device + '/permissions/open_application', {
        method: 'PUT', headers: { [csrf.headerName]: csrf.token, 'Content-Type': 'application/json' },
        body: JSON.stringify({ allowed: false }),
      });
    });

    await nav('Công cụ').click();
    await page.getByText('Đang cập nhật ứng dụng…', { exact: true }).waitFor({ state: 'hidden', timeout: 110_000 });
    await page.getByRole('button', { name: 'Bật quyền · Mở ứng dụng' }).click();
    await waitText('Quyền truy cập · Luôn hỏi');
    await page.getByRole('button', { name: 'Mở Notepad', exact: true }).click();
    await approval.getByRole('button', { name: 'Từ chối' }).click();
    await page.locator('.history-item [data-state="DENIED"]').waitFor();

    await nav('Chat').click();
    const create = async (title) => {
      await page.getByLabel('Conversation title').fill(title);
      await page.getByRole('button', { name: 'New Conversation' }).click();
      await page.getByRole('heading', { name: title, exact: true }).waitFor();
    };
    const send = async (message) => {
      await page.getByLabel('Message', { exact: true }).fill(message);
      await page.getByRole('button', { name: 'Send', exact: true }).click();
    };
    await create('Windows chat');
    await page.getByLabel('AI Model').selectOption('mock-fixed');
    await waitText('Fixed development responses');
    await page.route('**/conversations/*/messages', async (route) => {
      if (route.request().method() === 'POST') await delay(550);
      await route.continue();
    });
    await send('Xin chào Jarvis');
    await page.getByRole('button', { name: 'Sending…' }).waitFor();
    await waitText('Xin chào! Đây là phản hồi thử nghiệm từ Mock Provider.');
    await page.unroute('**/conversations/*/messages');

    await send('Jarvis, mở Notepad giúp tôi.');
    await page.getByRole('button', { name: 'Xem yêu cầu phê duyệt' }).click();
    await approval.getByRole('button', { name: 'Từ chối' }).click();
    await waitText('Bạn đã từ chối. JARVIS chưa gửi yêu cầu đến Agent.');
    await delay(750);
    assert.deepEqual(notepadProcesses(), notepadBefore);
    console.log('PASS Mock greeting, loading, proposal, Deny and unchanged Notepad processes.');

    await page.getByLabel('AI Model').selectOption('qwen-flash-character');
    await page.getByRole('checkbox', { name: /I authorize sending/ }).check();
    await send('Open Notepad');
    await page.getByRole('button', { name: 'Xem yêu cầu phê duyệt' }).click();
    await approval.getByRole('button', { name: 'Từ chối' }).click();
    await waitText('You denied the request. It was not dispatched.');
    assert.deepEqual(notepadProcesses(), notepadBefore);
    console.log('PASS exact Qwen-mode command used local approval with Qwen disabled.');
    await page.getByLabel('AI Model').selectOption('mock-fixed');

    const conversation = new URL(page.url()).searchParams.get('conversation');
    const turns = () => page.request.get(webUrl + '/api/v1/conversations/' + conversation + '/messages')
      .then((response) => response.json());
    await send('Mở Notepad');
    await page.getByRole('button', { name: 'Xem yêu cầu phê duyệt' }).click();
    const allowUtc = new Date().toISOString();
    await approval.getByRole('button', { name: 'Cho phép' }).click();
    await waitText('Agent xác nhận đã khởi chạy Notepad (PID ');
    const successful = (await turns()).find((item) => item.tool?.status === 'SUCCEEDED');
    const pid = successful.tool.execution.output.processId;
    assert.ok(pid > 0);
    assert.ok(successful.toolResult.includes('PID ' + pid));
    let visible;
    await until(() => {
      visible = notepadProcesses().find((item) => item.WindowHandle !== '0'
        && (notepadBefore.length > 0 || Date.parse(item.StartedUtc) >= Date.parse(allowUtc) - 250));
      return Boolean(visible);
    }, 'visible Notepad window', 15_000);
    const evidence = { provider: 'mock', conversation, toolRequest: successful.tool.id, allowUtc,
      agentProcessId: pid, visibleWindow: visible, preExistingNotepad: notepadBefore.length > 0,
      deniedWithoutNewProcess: true };
    fs.writeFileSync(path.join(testRun, 'chat-notepad-evidence.json'), JSON.stringify(evidence, null, 2) + '\n');
    console.log('PASS Allow ran on the Windows Agent:', JSON.stringify(evidence));

    await page.reload();
    await waitText('Bạn đã từ chối. JARVIS chưa gửi yêu cầu đến Agent.');
    assert.equal((await turns()).length, 4);
    await create('Other chat');
    await send('Hello Jarvis');
    await waitText('Hello! This is a test response from the Mock Provider.');
    await page.getByLabel('AI Model').selectOption('qwen-plus-character');
    await page.getByRole('checkbox', { name: /I authorize sending/ }).check();
    await send('Hello Qwen');
    await page.getByRole('alert').filter({ hasText: 'Qwen Cloud is unavailable.' }).waitFor();
    await page.getByRole('button', { name: 'Windows chat', exact: true }).click();
    await waitText('Bạn đã từ chối. JARVIS chưa gửi yêu cầu đến Agent.');
    assert.equal(await page.getByText('Hello Qwen', { exact: true }).count(), 0);

    await stopAgent(agent);
    await page.locator('select option').filter({ hasText: 'OFFLINE' }).waitFor({ state: 'attached' });
    await page.getByLabel('AI Model').selectOption('mock-fixed');
    await send('Mở Notepad');
    await page.getByRole('alert').filter({ hasText: 'Thiết bị ngoại tuyến.' }).waitFor();
    await nav('Công cụ').click();
    await page.locator('.history-item [data-state="DENIED"]').first().waitFor();
    await page.locator('.history-item [data-state="SUCCEEDED"]').waitFor();
    assert.deepEqual(browserErrors, []);
    console.log('PASS reload, conversation switching, disabled cloud error, Agent offline and Session 02 tool history.');
  } finally {
    try {
      if (agent && !agent.ended()) {
        try { await stopAgent(agent); } catch { agent.terminal.kill(); }
      }
      if (browser) await browser.close();
    } finally {
      await Promise.all([stop(web), stop(server)]);
    }
  }
}

async function verifyCloud(page, nav, waitText) {
  await nav('Chat').click();
  await page.getByLabel('Conversation title').fill('Cloud verification');
  await page.getByRole('button', { name: 'New Conversation' }).click();
  await page.getByRole('heading', { name: 'Cloud verification', exact: true }).waitFor();
  const evidence = [];
  for (const model of cloudModels) {
    await page.getByLabel('AI Model').selectOption(model);
    await waitText(model + ' · Cloud · Configured · Unverified');
    await page.getByLabel('Message', { exact: true }).fill('Reply with OK.');
    await page.getByRole('checkbox', { name: /I authorize sending/ }).check();
    await page.getByRole('button', { name: 'Send', exact: true }).click();
    const turn = page.locator('.turn').nth(evidence.length);
    await turn.and(page.locator('[data-turn-status="SUCCEEDED"], [data-turn-status="FAILED"]')).waitFor();
    const turnState = await turn.getAttribute('data-turn-status');
    const observation = await page.request.get(webUrl + '/api/v1/ai/providers/status').then((res) => res.json());
    const check = observation.providers.find((status) => status.model === model)?.lastCheck;
    evidence.push({ model, turn: turnState, lastCheck: check ?? null });
    fs.writeFileSync(path.join(testRun, 'cloud-evidence.json'), JSON.stringify(evidence, null, 2) + '\n');
    console.log(JSON.stringify(evidence.at(-1)));
    if (turnState === 'SUCCEEDED') {
      await waitText(model + ' · Cloud · Available at last check');
      assert.equal(await turn.locator('.reply').count(), 1);
    } else if (check) {
      await waitText(model + ' · Cloud · Unavailable at last check');
    }
  }
  await page.reload();
  await page.getByRole('heading', { name: 'Cloud verification', exact: true }).waitFor();
  await page.locator('.turn').nth(1).waitFor();
  assert.equal(await page.locator('.turn').count(), 2);
  console.log('PASS model switch and conversation history after reload.');
  assert.ok(evidence.every((entry) => entry.turn === 'SUCCEEDED'), 'One or more Cloud probes failed. See sanitized evidence.');
}

main().then(() => finish(0), (error) => {
  console.error(error);
  finish(1);
});
