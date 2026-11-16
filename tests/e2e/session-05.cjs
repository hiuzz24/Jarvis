const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('s05', 'JARVIS-S05-WIN');

async function main() {
  await assertPortsFree();
  console.log('E2E logs:', testRun);
  let server, web, browser, agent;
  const fixture = 'JARVIS-S05-' + randomUUID();
  const documents = execFileSync('powershell.exe', ['-NoProfile', '-Command',
    "[Environment]::GetFolderPath('MyDocuments')"], { encoding: 'utf8', windowsHide: true }).trim();
  const folder = path.resolve(documents, fixture);
  const file = path.join(folder, 'jarvis-fixture.txt');
  const junction = path.join(folder, 'junction-fixture');
  const owned = () => path.dirname(folder) === path.resolve(documents) && path.basename(folder) === fixture;
  const report = {};
  let fixtureCreated = false;
  try {
    assert.ok(documents && path.isAbsolute(documents) && owned());
    assert.equal(fs.existsSync(folder), false);
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    browser = await chromium.launch({ executablePath: process.env.JARVIS_EDGE_PATH ??
      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: true });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    const nav = name => page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
    const username = 'session05-e2e', password = randomUUID();
    const login = async () => {
      await page.getByLabel('Username').fill(username);
      await page.getByLabel('Password', { exact: true }).fill(password);
    };
    await page.goto(webUrl + '/tools');
    await page.waitForURL('**/setup');
    await login();
    await page.getByRole('button', { name: 'Create Owner' }).click();
    await page.waitForURL('**/login');
    await login();
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('heading', { name: 'JARVIS', exact: true }).waitFor();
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

    const api = async (method, endpoint, data, key) => {
      const prefix = webUrl + '/api/v1';
      const headers = { Origin: webUrl };
      if (method !== 'GET') {
        const csrf = await page.request.get(prefix + '/auth/csrf').then(r => r.json());
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      const response = await page.request.fetch(prefix + endpoint, { method, data, headers });
      return { status: response.status(), body: await response.json() };
    };
    const device = (await api('GET', '/devices')).body[0].id;
    const permission = async code => assert.equal((await api('PUT', '/devices/' + device + '/permissions/' + code, { allowed: true })).status, 200);
    const requested = (code, args) => api('POST', '/tool-requests', { deviceId: device, toolCode: code, arguments: args }, randomUUID());
    const completed = async id => {
      let result;
      await until(async () => {
        result = (await api('GET', '/tool-requests/' + id)).body;
        return ['SUCCEEDED','FAILED','DENIED','EXPIRED','CANCELLED','UNCERTAIN'].includes(result.status);
      }, 'tool completion', 45_000);
      return result;
    };
    const run = async (code, args = {}, allow = true) => {
      await permission(code);
      const request = await requested(code, args);
      assert.equal(request.status, 201, JSON.stringify(request.body));
      assert.equal(request.body.status, 'PENDING_APPROVAL');
      assert.deepEqual(request.body.arguments, args);
      const decision = await api('POST', '/approvals/' + request.body.approval.id + '/' + (allow ? 'approve' : 'deny'));
      assert.equal(decision.status, 200);
      const result = await completed(request.body.id);
      console.log(JSON.stringify({ code, arguments: args, status: result.status,
        error: result.errorCode, output: result.execution?.output,
        agentMs: result.execution?.finishedAt && result.execution?.dispatchedAt
          ? Date.parse(result.execution.finishedAt) - Date.parse(result.execution.dispatchedAt) : null }));
      return result;
    };
    const success = async (code, args) => {
      const result = await run(code, args);
      assert.equal(result.status, 'SUCCEEDED', JSON.stringify(result));
      return result.execution.output;
    };

    await nav('Công cụ').click();
    await page.getByRole('region', { name: 'Ứng dụng' }).waitFor();
    await page.getByRole('region', { name: 'Tệp và thư mục' }).waitFor();
    await page.setViewportSize({ width: 1728, height: 960 });
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await page.setViewportSize({ width: 1366, height: 768 });
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await page.getByRole('button', { name: 'Bật quyền · Xem thông tin máy tính', exact: true }).click();
    await page.getByRole('button', { name: 'Tắt quyền · Xem thông tin máy tính', exact: true }).waitFor();
    await page.getByRole('button', { name: 'Xem thông tin máy tính', exact: true }).click();
    const uiApproval = page.getByRole('dialog', { name: 'Yêu cầu xác nhận' });
    await uiApproval.getByText('Thấp', { exact: true }).waitFor();
    await uiApproval.getByRole('button', { name: 'Từ chối' }).click();
    await uiApproval.waitFor({ state: 'hidden' });
    console.log('PASS Tools UI permissions, approval details and desktop layouts.');
    await api('PUT', '/devices/' + device + '/permissions/open_application', { allowed: false });
    assert.equal((await requested('open_application', { appKey: 'notepad' })).status, 403);
    await permission('open_application');
    const denied = await run('open_application', { appKey: 'calculator' }, false);
    assert.equal(denied.status, 'DENIED');
    assert.equal(denied.execution, null);
    for (const appKey of ['calculator', 'chrome', 'vscode', 'intellij']) {
      const result = await run('open_application', { appKey });
      if (result.errorCode === 'EXECUTABLE_UNAVAILABLE') {
        report[appKey] = 'NOT AVAILABLE';
      } else {
        assert.equal(result.status, 'SUCCEEDED', JSON.stringify(result));
        assert.ok(result.execution.output.processId > 0);
        report[appKey] = 'Agent started PID ' + result.execution.output.processId;
      }
    }
    assert.match(report.calculator, /^Agent started PID /);
    const metrics = await success('get_system_metrics');
    assert.ok(metrics.cpuPercent >= 0 && metrics.cpuPercent <= 100);
    assert.equal(metrics.usedBytes + metrics.availableBytes, metrics.totalBytes);
    const disk = await success('get_disk_information', { drive: 'C' });
    assert.ok(disk.totalBytes > disk.usableBytes && disk.usedBytes > 0);
    const battery = await success('get_battery_information');
    if (!battery.available) assert.ok(['NO_BATTERY', 'UNKNOWN'].includes(battery.reason));

    const baselineVolume = await run('get_system_volume');
    if (baselineVolume.status === 'SUCCEEDED') {
      const original = baselineVolume.execution.output;
      try {
        assert.equal((await success('set_system_volume', { percent: 30 })).currentVolume, 30);
        assert.equal((await success('adjust_system_volume', { delta: 5 })).currentVolume, 35);
        assert.equal((await success('adjust_system_volume', { delta: -5 })).currentVolume, 30);
        assert.equal((await success('set_system_mute', { mode: 'mute' })).muted, true);
        assert.equal((await success('set_system_mute', { mode: 'unmute' })).muted, false);
      } finally {
        await success('set_system_volume', { percent: original.currentVolume });
        await success('set_system_mute', { mode: original.muted ? 'mute' : 'unmute' });
        const restored = await success('get_system_volume');
        assert.equal(restored.currentVolume, original.currentVolume);
        assert.equal(restored.muted, original.muted);
        console.log('PASS restored original Windows volume and mute state.');
      }
    } else {
      report.audio = baselineVolume.errorCode;
    }

    assert.equal((await success('create_directory', { root: 'DOCUMENTS', folderName: fixture })).created, true);
    fixtureCreated = true;
    assert.ok(fs.lstatSync(folder).isDirectory() && !fs.lstatSync(folder).isSymbolicLink());
    fs.writeFileSync(file, 'JARVIS Session 05 harmless test fixture', { flag: 'wx' });
    assert.equal((await success('register_allowed_root', { root: 'CUSTOM_FIXTURE', absolutePath: folder })).registered, true);
    assert.ok((await success('list_allowed_roots')).roots.includes('CUSTOM_FIXTURE'));
    assert.ok((await success('list_directory', { root: 'CUSTOM_FIXTURE' })).entries.some(entry => entry.path === 'jarvis-fixture.txt'));
    const listed = await success('list_directory', { root: 'DOCUMENTS', path: fixture });
    assert.ok(listed.entries.some(entry => entry.path.endsWith('/jarvis-fixture.txt')));
    const found = await success('find_files', { root: 'DOCUMENTS', query: 'jarvis-fixture', extension: 'txt' });
    assert.ok(found.entries.some(entry => entry.path === fixture + '/jarvis-fixture.txt'));
    assert.equal((await requested('open_file', { root: 'DOCUMENTS', path: '../secret.txt' })).status, 400);
    assert.ok((await success('open_file', { root: 'DOCUMENTS', path: fixture + '/jarvis-fixture.txt' })).processId > 0);
    fs.symlinkSync(documents, junction, 'junction');
    const reparse = await run('list_directory', { root: 'DOCUMENTS', path: fixture + '/junction-fixture' });
    assert.equal(reparse.errorCode, 'PATH_BLOCKED');
    fs.rmdirSync(junction);

    await permission('browser_open_url');
    assert.equal((await requested('browser_open_url', { url: 'https://127.0.0.1/' })).status, 400);
    const first = await run('browser_open_url', { url: 'https://example.com/' });
    if (first.status === 'SUCCEEDED') {
      const id = first.execution.output.tabId;
      const read = await success('browser_read_page', { tabId: id });
      assert.equal(read.title, 'Example Domain');
      assert.match(read.text, /documentation examples/i);
      const other = await success('browser_open_tab', { url: 'https://example.com/' });
      assert.notEqual(other.tabId, id);
      assert.equal((await success('browser_list_tabs')).tabs.length, 2);
      const search = await run('browser_search_web', { query: 'Spring Boot Security', searchEngine: 'google' });
      if (search.status === 'SUCCEEDED') await success('browser_close_tab', { tabId: search.execution.output.tabId });
      await success('browser_close_tab', { tabId: id });
      await success('browser_close_tab', { tabId: other.tabId });
      assert.equal((await success('browser_list_tabs')).tabs.length, 0);
    } else {
      report.browser = first.errorCode;
    }

    await nav('Chat').click();
    await page.getByLabel('Conversation title').fill('Session 05 chat');
    await page.getByRole('button', { name: 'New Conversation' }).click();
    await page.getByRole('heading', { name: 'Session 05 chat', exact: true }).waitFor();
    const conversation = new URL(page.url()).searchParams.get('conversation');
    const cases = [
      ['Mở Calculator.', 'open_application', { appKey: 'calculator' }],
      ['Mở IntelliJ.', 'open_application', { appKey: 'intellij' }],
      ['Đặt âm lượng 30%.', 'set_system_volume', { percent: 30 }],
      ['Tôi còn bao nhiêu RAM?', 'get_system_metrics', {}],
      ['Tìm file report trong Documents.', 'find_files', { root: 'DOCUMENTS', query: 'report' }],
      ['Tạo thư mục Java Projects trong Documents.', 'create_directory', { root: 'DOCUMENTS', folderName: 'Java Projects' }],
      ['Tìm kiếm Spring Boot Security trên Google.', 'browser_search_web', { query: 'Spring Boot Security', searchEngine: 'google' }],
    ];
    for (const [content, tool, args] of cases) {
      await permission(tool);
      const endpoint = '/conversations/' + conversation + '/messages';
      const sent = await api('POST', endpoint, { content, provider: 'mock', deviceId: device }, randomUUID());
      assert.equal(sent.status, 202);
      let turn;
      await until(async () => {
        turn = (await api('GET', endpoint)).body.find(item => item.id === sent.body.id);
        return turn?.status === 'WAITING_TOOL';
      }, 'Chat tool proposal');
      assert.equal(turn.tool.toolCode, tool);
      if (tool === 'open_application' && turn.tool.arguments.applicationId) {
        const catalog = (await api('GET', '/devices/' + device + '/applications')).body;
        const app = catalog.applications.find(item => item.id === turn.tool.arguments.applicationId);
        assert.ok(app && app.available);
        assert.equal(app.fingerprint, turn.tool.arguments.fingerprint);
        assert.ok(app.name.toLowerCase().includes(args.appKey === 'intellij' ? 'intellij' : 'calculator'));
      } else {
        assert.deepEqual(turn.tool.arguments, args);
      }
      assert.equal((await api('POST', '/approvals/' + turn.tool.approval.id + '/deny')).status, 200);
      await until(async () => {
        const denied = (await api('GET', endpoint)).body.find(item => item.id === turn.id);
        return denied?.status === 'FAILED' && denied.tool?.status === 'DENIED';
      }, 'Chat tool denial');
    }
    console.log('PASS seven Chat intents reached approval with the expected arguments.');
    assert.deepEqual(errors, []);
    fs.writeFileSync(path.join(testRun, 'session-05-summary.json'), JSON.stringify(report, null, 2) + '\n');
    console.log('Session 05 environment:', JSON.stringify(report));
  } finally {
    if (fixtureCreated && owned() && fs.existsSync(folder) && !fs.lstatSync(folder).isSymbolicLink()) {
      if (fs.existsSync(junction) && fs.lstatSync(junction).isSymbolicLink()) fs.rmdirSync(junction);
      if (fs.existsSync(file) && fs.readFileSync(file, 'utf8') === 'JARVIS Session 05 harmless test fixture') fs.unlinkSync(file);
      if (fs.readdirSync(folder).length === 0) fs.rmdirSync(folder);
    }
    if (agent && !agent.ended()) { try { await stopAgent(agent); } catch { agent.terminal.kill(); } }
    if (browser) await browser.close();
    await Promise.all([stop(web), stop(server)]);
  }
}

main().then(() => finish(0), error => { console.error(error); finish(1); });
