const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('s01', 'JARVIS-E2E-WIN');
const credentialFile = path.join(state, 'agent-credential.dpapi');
const evidence = process.env.JARVIS_E2E_SCREENSHOTS === '1' ? path.join(testRun, 'screenshots') : null;
const username = 'session01-e2e';
const password = randomUUID();
const expectedHealth = { status: 'UP', application: 'JARVIS', version: '0.0.1' };

async function screenshot(page, filename) {
  if (evidence) {
    fs.mkdirSync(evidence, { recursive: true });
    await page.screenshot({ path: path.join(evidence, filename) });
  }
}

async function main() {
  await assertPortsFree();
  console.log('E2E logs:', testRun);
  let server;
  let web;
  let browser;
  let agent;
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    assert.deepEqual(await (await fetch(base + '/api/v1/health')).json(), expectedHealth);
    assert.deepEqual(await (await fetch(webUrl + '/api/v1/health')).json(), expectedHealth);
    assert.equal((await (await fetch(base + '/api/v1/setup/status')).json()).configured, false);
    assert.equal((await fetch(base + '/api/v1/devices')).status, 401);
    browser = await chromium.launch({
      executablePath: process.env.JARVIS_EDGE_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
      headless: true,
    });
    const context = await browser.newContext({ viewport: { width: 1366, height: 768 } });
    const page = await context.newPage();
    const unexpected = [];
    page.on('pageerror', (error) => unexpected.push(error.message));
    page.on('console', (message) => {
      if (/CORS|cross.origin/i.test(message.text())) unexpected.push(message.text());
    });
    await page.goto(webUrl + '/devices');
    await page.waitForURL('**/setup');
    await page.getByRole('heading', { name: 'Set up your Owner account' }).waitFor();
    await page.getByLabel('Username').fill(username);
    await page.getByLabel('Password', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await page.getByLabel('Username').fill(username);
    await page.getByLabel('Password', { exact: true }).fill(randomUUID());
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('alert').filter({ hasText: 'Invalid username or password' }).waitFor();
    await page.getByLabel('Password', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).waitFor();
    await page.getByText('NOT CONNECTED', { exact: true }).waitFor();
    const cookie = (await context.cookies()).find((value) => value.name === 'JARVIS_SESSION');
    assert.equal(cookie?.httpOnly, true);
    assert.equal(cookie?.sameSite, 'Strict');
    console.log('PASS Edge setup, wrong and correct login, protected route, HttpOnly SameSite session');

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Devices', exact: true }).click();
    await page.getByText('No devices paired.').waitFor();
    await page.getByRole('button', { name: 'Add Device' }).click();
    const dialog = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
    const codeField = dialog.getByLabel('Pairing code');
    await codeField.waitFor();
    const firstCode = (await codeField.textContent()).trim();
    await dialog.getByRole('button', { name: 'Generate New Code' }).click();
    await codeField.waitFor();
    const code = (await codeField.textContent()).trim();
    assert.ok(/^[0-9A-Z]{4}(?:-[0-9A-Z]{4}){3}$/.test(code) && code !== firstCode);
    await dialog.getByText('Expires at', { exact: false }).waitFor();
    agent = startAgent(state);
    await until(() => agent.output().includes('Pairing code:'), 'console pairing prompt');
    agent.terminal.write(code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'first Agent heartbeat');
    assert.equal(agent.output().includes(code), false, 'Agent console echoed pairing code');
    await dialog.getByRole('button', { name: 'Close' }).click();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const devices = await page.evaluate(() => fetch('/api/v1/devices').then((response) => response.json()));
    assert.equal(devices.length, 1);
    assert.equal(devices[0].name, 'JARVIS-E2E-WIN');
    assert.equal(devices[0].version, '0.0.1');
    assert.ok(devices[0].lastHeartbeatAt);
    const deviceId = devices[0].id;
    const protectedBytes = fs.readFileSync(credentialFile);
    assert.ok(protectedBytes.length > 43);
    await screenshot(page, 'session-01-devices-online.png');
    console.log('PASS Edge pairing dialog, real Windows console, DPAPI file, WebSocket hello and heartbeat, Devices ONLINE');

    await stopAgent(agent);
    await page.getByText('OFFLINE', { exact: true }).waitFor();
    agent = startAgent(state);
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent restarted with saved credential');
    assert.equal(agent.output().includes('Pairing code:'), false);
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const restored = await page.evaluate(() => fetch('/api/v1/devices').then((response) => response.json()));
    assert.equal(restored.length, 1);
    assert.equal(restored[0].id, deviceId);
    console.log('PASS Ctrl+C, browser OFFLINE, DPAPI credential reuse after relaunch');

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Dashboard', exact: true }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).waitFor();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    await stop(server);
    await until(() => agent.output().includes('Reconnecting'), 'Agent detects backend outage');
    await page.locator('dl > div').filter({ hasText: 'Desktop Agent' }).getByText('UNAVAILABLE', { exact: true }).waitFor();
    server = startServer(2);
    await waitHttp(base + '/api/v1/health', server);
    await until(() => (agent.output().match(/Heartbeat acknowledged/g) ?? []).length >= 2,
      'same Agent process reconnects and resumes heartbeat', 30000);
    await page.getByText('ONLINE', { exact: true }).waitFor({ timeout: 30000 });
    await page.reload();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    await page.getByText('v0.0.1', { exact: true }).waitFor();
    await screenshot(page, 'session-01-dashboard-online.png');
    console.log('PASS Spring Boot restart, Agent exponential reconnect, persistent Owner session, SSE resync and reload');

    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Devices', exact: true }).click();
    await page.getByRole('button', { name: 'Revoke Device' }).click();
    await page.getByRole('dialog', { name: 'Revoke device access' }).getByRole('button', { name: 'Revoke Device' }).click();
    await page.getByText('REVOKED', { exact: true }).waitFor();
    await until(agent.ended, 'revoked connected Agent exits');
    assert.ok(agent.output().includes('Credential rejected or revoked'));
    assert.equal(fs.existsSync(credentialFile), false);
    const replay = path.join(testRun, 'revoked-replay');
    fs.mkdirSync(replay);
    fs.writeFileSync(path.join(replay, 'agent-credential.dpapi'), protectedBytes);
    agent = startAgent(replay);
    await until(agent.ended, 'old credential rejected during a new handshake');
    assert.ok(agent.output().includes('Credential rejected or revoked'));
    assert.equal(agent.output().includes('Heartbeat acknowledged'), false);
    assert.equal(fs.existsSync(path.join(replay, 'agent-credential.dpapi')), false);
    await screenshot(page, 'session-01-device-revoked.png');
    await page.getByRole('button', { name: 'Sign out' }).click();
    await page.waitForURL('**/login');
    assert.equal((await page.request.get(webUrl + '/api/v1/devices/events')).status(), 401);
    assert.deepEqual(unexpected, []);
    console.log('PASS revoke closes socket, old DPAPI credential denied, sign out blocks SSE; no CORS or uncaught browser errors');
  } finally {
    if (agent && !agent.ended()) {
      try { await stopAgent(agent); } catch { agent.terminal.kill(); }
    }
    if (browser) await browser.close();
    await Promise.allSettled([stop(web), stop(server)]);
  }
}

main().then(() => finish(0), (error) => {
  console.error(error);
  finish(1);
});
