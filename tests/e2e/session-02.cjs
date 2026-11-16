const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish, notepadProcesses } = require('./windows-harness.cjs');

const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('s02', 'JARVIS-S02-WIN');
const expectedHealth = { status: 'UP', application: 'JARVIS', version: '0.0.1' };

async function ownerMutation(page, endpoint, input) {
  return page.evaluate(async ({ endpoint, input }) => {
    const token = await fetch('/api/v1/auth/csrf').then((result) => result.json());
    const response = await fetch('/api/v1' + endpoint, {
      method: 'POST',
      headers: { [token.headerName]: token.token, 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify(input),
    });
    return { status: response.status, body: await response.json() };
  }, { endpoint, input });
}

async function history(page) {
  return page.evaluate(() => fetch('/api/v1/tools/executions').then((response) => response.json()));
}

async function main() {
  await assertPortsFree();
  assert.deepEqual(notepadProcesses(), [], 'Use a Windows session without existing Notepad processes for this test.');
  console.log('E2E logs:', testRun);
  let server;
  let web;
  let browser;
  let agent;
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    assert.deepEqual(await (await fetch(webUrl + '/api/v1/health')).json(), expectedHealth);
    browser = await chromium.launch({
      executablePath: process.env.JARVIS_EDGE_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
      headless: true,
    });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    const errors = [];
    page.on('pageerror', (error) => errors.push(error.message));
    const username = 'session02-e2e';
    const password = randomUUID();
    await page.goto(webUrl + '/tools');
    await page.waitForURL('**/setup');
    await page.getByLabel('Username').fill(username);
    await page.getByLabel('Password', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await page.getByLabel('Username').fill(username);
    await page.getByLabel('Password', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).waitFor();

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Devices', exact: true }).click();
    await page.getByRole('button', { name: 'Add Device' }).click();
    const pairing = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
    const pairingCode = (await pairing.getByLabel('Pairing code').textContent()).trim();
    agent = startAgent(state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing prompt');
    agent.terminal.write(pairingCode + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'first Agent heartbeat');
    await pairing.getByRole('button', { name: 'Close' }).click();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const devices = await page.evaluate(() => fetch('/api/v1/devices').then((response) => response.json()));
    assert.equal(devices.length, 1);
    assert.equal(devices[0].name, 'JARVIS-S02-WIN');
    const deviceId = devices[0].id;
    await page.evaluate(async id => {
      const csrf = await fetch('/api/v1/auth/csrf').then(response => response.json());
      await fetch('/api/v1/devices/' + id + '/permissions/open_application', {
        method: 'PUT', headers: { [csrf.headerName]: csrf.token, 'Content-Type': 'application/json' },
        body: JSON.stringify({ allowed: false }),
      });
    }, deviceId);

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Công cụ', exact: true }).click();
    await page.getByRole('heading', { name: 'Công cụ', exact: true }).waitFor();
    const application = page.locator('.card').filter({ has: page.getByRole('heading', { name: 'Mở ứng dụng' }) });
    await application.getByText('Mức rủi ro · Thấp · Đã bật').waitFor();
    await application.getByText('Quyền truy cập · Chặn', { exact: true }).waitFor();
    const launch = page.getByRole('button', { name: 'Mở Notepad', exact: true });
    await launch.click();
    await page.getByRole('alert').filter({ hasText: 'Công cụ đang bị chặn' }).waitFor();
    await page.getByRole('button', { name: 'Bật quyền · Mở ứng dụng' }).click();
    await page.getByText('Quyền truy cập · Luôn hỏi', { exact: true }).waitFor();

    const approval = page.getByRole('dialog', { name: 'Yêu cầu xác nhận' });
    await launch.click();
    await approval.waitFor();
    await approval.getByRole('button', { name: 'Từ chối' }).click();
    await page.locator('.history-item [data-state="DENIED"]').waitFor();
    await delay(1300);
    const denied = (await history(page)).find((item) => item.status === 'DENIED');
    assert.equal(denied.execution, null);
    const beforeAllow = notepadProcesses();
    assert.deepEqual(beforeAllow, [], 'Deny must not create a Notepad process.');
    console.log('PASS Tool Panel, permission gate, approval dialog, Deny and SSE history. No Notepad process after Deny.');

    await launch.click();
    await approval.waitFor();
    const allowedUtc = new Date().toISOString();
    await approval.getByRole('button', { name: 'Cho phép' }).click();
    await page.locator('.history-item [data-state="SUCCEEDED"]').waitFor();
    const success = (await history(page)).find((item) => item.status === 'SUCCEEDED');
    assert.ok(success.execution.dispatchedAt && success.execution.acceptedAt && success.execution.finishedAt);
    assert.equal(success.execution.output.started, true);
    assert.ok(success.execution.output.processId > 0);
    let visible;
    await until(() => {
      visible = notepadProcesses().find((item) => item.WindowHandle !== '0'
        && Date.parse(item.StartedUtc) >= Date.parse(allowedUtc) - 250);
      return Boolean(visible);
    }, 'new Notepad process with a visible window', 15_000);
    const evidence = {
      deniedRequestId: denied.id,
      notepadProcessesBeforeAllow: beforeAllow.length,
      approvedRequestId: success.id,
      allowedUtc,
      dispatchUtc: success.execution.dispatchedAt,
      acceptedUtc: success.execution.acceptedAt,
      completedUtc: success.execution.finishedAt,
      processBuilderPid: success.execution.output.processId,
      visibleWindow: visible,
    };
    fs.writeFileSync(path.join(testRun, 'notepad-evidence.json'), JSON.stringify(evidence, null, 2) + '\n');
    console.log('PASS Allow, actual Notepad launch and visible window:', JSON.stringify(evidence));

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Dashboard', exact: true }).click();
    const command = page.getByLabel('Lệnh', { exact: true });
    await command.fill('open notepad');
    await page.getByRole('button', { name: 'Gửi yêu cầu', exact: true }).click();
    await page.getByRole('alert').filter({ hasText: 'Nhập “Mở Notepad” hoặc “Open Notepad”' }).waitFor();
    await command.fill('Mở Notepad');
    await page.getByRole('button', { name: 'Gửi yêu cầu', exact: true }).click();
    await approval.waitFor();
    await approval.getByRole('button', { name: 'Từ chối' }).click();
    await page.getByRole('status').filter({ hasText: 'Đã từ chối' }).waitFor();

    await stopAgent(agent);
    await page.getByText('OFFLINE', { exact: true }).waitFor();
    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Công cụ', exact: true }).click();
    await launch.click();
    await page.getByRole('alert').filter({ hasText: 'Thiết bị ngoại tuyến.' }).waitFor();
    agent = startAgent(state);
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent reconnect with DPAPI');
    await page.locator('#tool-device option').filter({ hasText: 'Trực tuyến' }).waitFor({ state: 'attached' });
    const blocked = await ownerMutation(page, '/tool-requests',
      { deviceId, toolCode: 'invalid_tool', arguments: { appKey: 'notepad' } });
    assert.equal(blocked.status, 400);
    assert.equal(blocked.body.code, 'UNKNOWN_TOOL');

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Devices', exact: true }).click();
    await page.getByRole('button', { name: 'Revoke Device' }).click();
    await page.getByRole('dialog', { name: 'Revoke device access' }).getByRole('button', { name: 'Revoke Device' }).click();
    await page.getByText('REVOKED', { exact: true }).waitFor();
    await until(agent.ended, 'revoked Agent exit');
    const revoked = await ownerMutation(page, '/tool-requests',
      { deviceId, toolCode: 'open_application', arguments: { appKey: 'notepad' } });
    assert.equal(revoked.status, 409);
    assert.equal(revoked.body.code, 'DEVICE_REVOKED');
    assert.equal((await history(page)).filter((item) => item.status === 'SUCCEEDED').length, 1);
    assert.deepEqual(errors, []);
    console.log('PASS exact Dashboard command, offline error, reconnect, unknown tool and revoked-device denial.');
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

main().then(() => finish(0), (error) => {
  console.error(error);
  finish(1);
});
