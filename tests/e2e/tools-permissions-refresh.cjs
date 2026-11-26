const assert = require('node:assert/strict');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const baseline = process.argv.includes('--baseline');
const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('permissions', 'JARVIS-PERMISSIONS');

async function main() {
  await assertPortsFree();
  let server, web, browser, agent;
  const agents = [];
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    browser = await chromium.launch({ executablePath: process.env.JARVIS_EDGE_PATH ??
      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: false });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    console.log('Edge:', browser.version(), 'Run:', testRun);
    await page.addInitScript(() => {
      const metrics = window.toolsMetrics = {
        mounts: 0, unmounts: 0, cardsRemoved: 0, shifts: 0, cls: 0, sseOpened: 0, sseClosed: 0,
        heartbeats: 0, lastHeartbeats: {}, scrollEvents: 0,
      };
      window.addEventListener('scroll', () => metrics.scrollEvents++);
      const NativeEventSource = EventSource;
      window.EventSource = class extends NativeEventSource {
        constructor(...args) {
          super(...args);
          metrics.sseOpened++;
          this.addEventListener('agent.status', event => {
            for (const device of JSON.parse(event.data)) {
              if (device.lastHeartbeatAt && metrics.lastHeartbeats[device.id] !== device.lastHeartbeatAt) {
                metrics.heartbeats++;
                metrics.lastHeartbeats[device.id] = device.lastHeartbeatAt;
              }
            }
          });
        }
        close() {
          metrics.sseClosed++;
          super.close();
        }
      };
      new PerformanceObserver(list => {
        for (const entry of list.getEntries()) {
          if (!entry.hadRecentInput) {
            metrics.shifts++;
            metrics.cls += entry.value;
          }
        }
      }).observe({ type: 'layout-shift', buffered: true });
      new MutationObserver(records => {
        for (const record of records) {
          for (const node of record.addedNodes) {
            if (node.nodeName === 'JARVIS-TOOL-PANEL' && !node.querySelector('.command')) metrics.mounts++;
          }
          for (const node of record.removedNodes) {
            if (node.nodeName === 'JARVIS-TOOL-PANEL' && !node.querySelector('.command')) metrics.unmounts++;
            if (node.nodeType === Node.ELEMENT_NODE && record.target.closest?.('jarvis-tool-panel')) {
              metrics.cardsRemoved += (node.matches('.card') ? 1 : 0) + node.querySelectorAll('.card').length;
            }
          }
        }
      }).observe(document, { childList: true, subtree: true });
    });
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    const cdp = await page.context().newCDPSession(page);
    const requests = [];
    const connections = [];
    let rendering;
    cdp.on('Network.requestWillBeSent', ({ request, initiator, requestId }) => {
      const url = new URL(request.url);
      if (request.method === 'GET' && /^\/api\/v1\/devices\/[^/]+\/permissions$/.test(url.pathname)) {
        const frames = (initiator.stack?.callFrames ?? [])
          .filter(frame => frame.url === webUrl + '/main.js' || frame.functionName === 'runEffect');
        requests.push({ device: url.pathname.split('/')[4], frames: frames.map(frame => ({
          name: frame.functionName, line: frame.lineNumber + 1, column: frame.columnNumber + 1, url: frame.url,
        })), requestId });
      }
      if (url.pathname === '/api/v1/devices/events') connections.push(requestId);
    });
    cdp.on('Network.responseReceived', ({ requestId, response }) => {
      const request = requests.find(entry => entry.requestId === requestId);
      if (request) request.status = response.status;
    });
    cdp.on('Tracing.dataCollected', ({ value }) => {
      for (const event of value) {
        if (Object.hasOwn(rendering, event.name)) rendering[event.name]++;
      }
    });
    await cdp.send('Network.enable');
    await cdp.send('Debugger.enable');
    await cdp.send('Debugger.setAsyncCallStackDepth', { maxDepth: 12 });
    const nav = name => ({ click: async () => {
      const menu = page.locator('#nav-menu-btn');
      if (await menu.count()) {
        await menu.click();
        const label = ({ Devices: 'Thiết bị Agent', Chat: 'Trò chuyện', Tools: 'Công cụ' })[name] ?? name;
        await page.getByRole('dialog', { name: 'Điều hướng JARVIS' }).getByRole('link', { name: label, exact: true }).click();
      } else {
        await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true }).click();
      }
    } });
    const username = 'permissions-e2e', password = randomUUID();
    async function fillLogin() {
      await page.getByLabel('Username').fill(username);
      await page.getByLabel('Password', { exact: true }).fill(password);
    }
    await page.goto(webUrl + '/tools');
    await page.waitForURL('**/setup');
    await fillLogin();
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await fillLogin();
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).or(page.locator('#nav-menu-btn')).first().waitFor();
    async function pair(directory) {
      await nav('Devices').click();
      await page.getByRole('button', { name: 'Add Device' }).click();
      const dialog = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
      const code = (await dialog.getByLabel('Pairing code').textContent()).trim();
      const process = startAgent(directory);
      agents.push(process);
      await until(() => process.output().includes('Pairing code:'), 'pairing prompt');
      process.terminal.write(code + '\r');
      await until(() => process.output().includes('Heartbeat acknowledged'), 'Agent heartbeat');
      await dialog.getByRole('button', { name: 'Close' }).click();
      return process;
    }
    async function api(method, endpoint, data, key) {
      const prefix = webUrl + '/api/v1';
      const headers = { Origin: webUrl };
      if (method !== 'GET') {
        const csrf = await page.request.get(prefix + '/auth/csrf').then(r => r.json());
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      const response = await page.request.fetch(prefix + endpoint, { method, data, headers });
      assert.ok(response.ok(), method + ' ' + endpoint + ' returned ' + response.status());
      return response.json();
    }
    agent = await pair(state);
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const firstId = (await api('GET', '/devices'))[0].id;
    await api('PUT', '/devices/' + firstId + '/permissions/open_application', { allowed: false });
    const measure = () => page.evaluate(() => window.toolsMetrics);
    const mountStart = await measure();
    const startCount = requests.length;
    await nav(baseline ? 'Tools' : 'Công cụ').click();
    const card = page.getByRole('button', { name: baseline ? 'Open Notepad' : 'Mở Notepad' });
    await page.locator('jarvis-tool-panel').waitFor();
    await page.getByText('Đang cập nhật ứng dụng…', { exact: true }).waitFor({ state: 'hidden', timeout: 110_000 });
    const input = page.locator('#find_files-query');
    const fallbackInput = page.locator('article input[type=text]').first();
    const field = await input.count() ? input : fallbackInput;
    const focusField = () => field.evaluate(element => {
      element.scrollIntoView({ block: 'center', behavior: 'instant' });
      element.focus({ preventScroll: true });
      window.originalToolInput = element;
    });
    await field.fill('keep this value');
    await focusField();
    await delay(1000);
    const beginning = await measure();
    const beforeScroll = await page.evaluate(() => scrollY);
    const idleStart = requests.length;
    rendering = { Layout: 0, UpdateLayoutTree: 0, LayoutShift: 0, Paint: 0 };
    await cdp.send('Tracing.start', { categories: 'devtools.timeline,loading,disabled-by-default-devtools.timeline' });
    await delay(30_000);
    const endedTrace = new Promise(resolve => cdp.once('Tracing.tracingComplete', resolve));
    await cdp.send('Tracing.end');
    await endedTrace;
    const end = await measure();
    const entries = requests.slice(idleStart);
    const fieldState = await page.evaluate(() => ({
      sameNode: window.originalToolInput.isConnected,
      focusKept: document.activeElement === window.originalToolInput,
      valueKept: window.originalToolInput.value === 'keep this value',
      scroll: scrollY,
    }));
    const stats = { mode: baseline ? 'before' : 'after', initialAndWarmup: idleStart - startCount,
      idleGet: entries.length, statuses: [...new Set(entries.map(entry => entry.status))],
      heartbeats: end.heartbeats - beginning.heartbeats, sseNetwork: connections.length,
      sseOpen: end.sseOpened, sseClosed: end.sseClosed,
      idleMount: end.mounts - beginning.mounts, idleUnmount: end.unmounts - beginning.unmounts,
      firstMount: beginning.mounts - mountStart.mounts,
      cardsRemoved: end.cardsRemoved - beginning.cardsRemoved,
      scrollEvents: end.scrollEvents - beginning.scrollEvents,
      layoutShifts: end.shifts - beginning.shifts, layoutShiftSum: end.cls - beginning.cls,
      rendering, fieldState, beforeScroll };
    console.log('IDLE ' + JSON.stringify(stats));
    if (baseline) {
      assert.ok(entries.length > 0 && stats.heartbeats > 0);
      console.log('INITIATOR ' + JSON.stringify(entries[0].frames));
      return;
    }
    assert.equal(stats.initialAndWarmup, 1);
    assert.equal(stats.idleGet, 0);
    assert.ok(stats.heartbeats > 0);
    assert.equal(stats.sseNetwork, 1);
    assert.equal(stats.idleMount + stats.idleUnmount + stats.cardsRemoved + stats.layoutShifts, 0);
    assert.deepEqual(fieldState, { sameNode: true, focusKept: true, valueKept: true, scroll: beforeScroll });
    if (process.argv.includes('--idle-only')) return;

    const selector = page.getByLabel('Thiết bị', { exact: true });
    const beforeReconnect = requests.length;
    await stopAgent(agent);
    agent = undefined;
    await until(async () => (await selector.locator('option:checked').textContent()).includes('Ngoại tuyến'), 'offline status');
    agent = startAgent(state);
    agents.push(agent);
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'reconnected Agent');
    await until(async () => (await selector.locator('option:checked').textContent()).includes('Trực tuyến'), 'online status');
    await page.getByRole('region', { name: 'Tệp và thư mục' }).waitFor();
    assert.equal(requests.length, beforeReconnect);

    await pair(path.join(testRun, 'second-agent'));
    const secondId = (await api('GET', '/devices')).find(device => device.id !== firstId).id;
    await api('PUT', '/devices/' + secondId + '/permissions/open_application', { allowed: false });
    await nav(baseline ? 'Tools' : 'Công cụ').click();
    await card.waitFor();
    const beforeSwitch = requests.length;
    const current = await selector.inputValue();
    assert.equal(current, requests.at(-1).device, 'Selector must match the device whose permissions were loaded');
    const other = current === firstId ? secondId : firstId;
    await selector.selectOption(other);
    await until(() => requests.length > beforeSwitch, 'device-specific GET');
    await card.waitFor();
    assert.equal(requests.length, beforeSwitch + 1);
    assert.equal(requests.at(-1).device, other);
    assert.equal(await selector.inputValue(), other);

    const enable = page.getByRole('button', { name: 'Bật quyền · Mở ứng dụng', exact: true });
    const disable = page.getByRole('button', { name: 'Tắt quyền · Mở ứng dụng', exact: true });
    await enable.waitFor();
    let count = requests.length;
    await enable.click();
    await disable.waitFor();
    await until(() => requests.length === count + 1 && requests.at(-1).status === 200, 'permission-change GET');
    assert.ok(await disable.evaluate(button => document.activeElement === button));
    await disable.click();
    await enable.waitFor();
    await until(() => requests.length === count + 2 && requests.at(-1).status === 200, 'permission removal GET');

    count = requests.length;
    const permissionUrl = '/devices/' + other + '/permissions/open_application';
    await field.fill('keep through permission update');
    await focusField();
    const beforePermission = await measure();
    const beforePermissionScroll = await page.evaluate(() => scrollY);
    await api('PUT', permissionUrl, { allowed: true });
    await disable.waitFor();
    await until(() => requests.length === count + 1 && requests.at(-1).status === 200, 'external permission update');
    assert.equal((await measure()).cardsRemoved, beforePermission.cardsRemoved);
    assert.deepEqual(await page.evaluate(() => ({
      focusKept: document.activeElement === window.originalToolInput,
      value: document.activeElement.value,
      scroll: scrollY,
    })), { focusKept: true, value: 'keep through permission update', scroll: beforePermissionScroll });
    await api('PUT', permissionUrl, { allowed: true });
    await delay(1600);
    assert.equal(requests.length, count + 1, 'No-op permission PUT must not cause a GET');

    const beforeNav = await measure();
    count = requests.length;
    for (let cycle = 0; cycle < 10; cycle++) {
      await nav('Chat').click();
      await page.getByRole('heading', { name: baseline ? 'Chat' : 'Trò chuyện với JARVIS', exact: true }).waitFor();
      await nav(baseline ? 'Tools' : 'Công cụ').click();
      await card.waitFor();
    }
    const afterNav = await measure();
    assert.equal(afterNav.mounts - beforeNav.mounts, 10);
    assert.equal(afterNav.unmounts - beforeNav.unmounts, 10);
    assert.equal(afterNav.sseOpened, 1);
    assert.equal(afterNav.sseClosed, 0);
    assert.equal(connections.length, 1);
    assert.equal(requests.length - count, 10);

    const activeId = await selector.inputValue();
    const metricsTool = 'get_system_metrics';
    await api('PUT', '/devices/' + activeId + '/permissions/' + metricsTool, { allowed: true });
    const history = page.getByRole('region', { name: 'Lịch sử thực thi' });
    const request = () => api('POST', '/tool-requests', {
      deviceId: activeId, toolCode: metricsTool, arguments: {},
    }, randomUUID());
    for (const [decision, status] of [['Từ chối', 'DENIED'], ['Cho phép', 'SUCCEEDED']]) {
      await request();
      await history.getByRole('button', { name: 'Xem yêu cầu phê duyệt' }).click();
      await page.getByRole('dialog').getByRole('button', { name: decision, exact: true }).click();
      await history.locator('article[data-state=' + status + ']').waitFor();
    }
    assert.deepEqual(errors, []);
    const ownerMenu = page.locator('#owner-menu-btn');
    if (await ownerMenu.count()) {
      await ownerMenu.click();
      await page.getByRole('menuitem', { name: 'Đăng xuất' }).click();
    } else {
      await page.getByRole('button', { name: 'Sign out' }).click();
    }
    await page.waitForURL('**/login');
    const signedOut = await measure();
    assert.equal(signedOut.sseOpened, 1);
    assert.equal(signedOut.sseClosed, 1);
    console.log('REALTIME ' + JSON.stringify({
      reconnectGet: 0, deviceSwitchGet: 1, permissionChangeGet: 3, permissionNoopGet: 0,
      navigationGet: 10, navigationMounts: 10, navigationUnmounts: 10,
      sseCreated: signedOut.sseOpened, sseClosedAfterSignOut: signedOut.sseClosed,
      decisions: ['DENIED', 'SUCCEEDED'],
    }));
    console.log('Permissions refresh regression PASS');
  } finally {
    try {
      await Promise.all(agents.map(async process => {
        try { await stopAgent(process); } catch { process.terminal.kill(); }
      }));
      await browser?.close();
    } finally {
      await Promise.all([stop(web), stop(server)]);
    }
  }
}

main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
