const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree } =
  createWindowsHarness('smarttools', 'JARVIS-SMART-TOOLS');

const youtube = 'https://www.youtube.com/';
const names = [
  'Mở ứng dụng', 'Xem âm lượng hiện tại', 'Đặt mức âm lượng', 'Tăng hoặc giảm âm lượng',
  'Bật hoặc tắt tiếng', 'Xem thông tin máy tính', 'Kiểm tra dung lượng ổ đĩa', 'Xem thông tin pin',
  'Xem thư mục được phép', 'Cấp quyền truy cập thư mục', 'Xem nội dung thư mục', 'Tìm kiếm tệp',
  'Mở tệp', 'Tạo thư mục', 'Mở trang web', 'Mở tab mới', 'Tìm kiếm trên Internet',
  'Đọc nội dung trang web', 'Xem danh sách tab', 'Đóng tab',
];

async function main() {
  await assertPortsFree();
  let server, web, browser, agent;
  try {
    server = startServer(1);
    web = startWeb();
    await Promise.all([waitHttp(base + '/api/v1/health', server), waitHttp(webUrl, web)]);
    browser = await chromium.launch({ executablePath: process.env.JARVIS_EDGE_PATH ??
      'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: false });
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
    console.log('Edge:', browser.version(), 'Run:', testRun);
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    const nav = name => page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
    const toolHistory = page.getByRole('region', { name: 'Lịch sử thực thi' });
    const browserTool = page.locator('.card').filter({ has: page.getByRole('heading', { name: 'Mở trang web', exact: true }) });
    const username = 'smart-tools-e2e', password = randomUUID();
    const login = async () => {
      await page.getByLabel('Username').fill(username);
      await page.getByLabel('Password', { exact: true }).fill(password);
    };
    const api = async (method, path, data, key) => {
      const prefix = webUrl + '/api/v1';
      const headers = { Origin: webUrl };
      if (method !== 'GET') {
        const csrf = await page.request.get(prefix + '/auth/csrf').then(response => response.json());
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      const response = await page.request.fetch(prefix + path, { method, data, headers });
      return { status: response.status(), body: await response.json() };
    };
    await page.goto(webUrl + '/tools');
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
    await until(() => agent.output().includes('Pairing code:'), 'pairing prompt');
    agent.terminal.write(code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent heartbeat');
    await pairing.getByRole('button', { name: 'Close' }).click();
    await page.getByText('ONLINE', { exact: true }).waitFor();
    const device = (await api('GET', '/devices')).body[0].id;
    const policyPath = '/devices/' + device + '/permissions';
    const browserPolicy = async () => (await api('GET', policyPath)).body.find(tool => tool.toolCode === 'browser_open_url');
    const settings = browserTool.getByText('Cài đặt công cụ · Hành động tin cậy', { exact: true });
    const openSettings = async () => {
      await browserTool.waitFor();
      if (!await browserTool.locator('details').evaluate(element => element.open)) await settings.click();
    };
    const requestUrl = (url) => api('POST', '/tool-requests', {
      deviceId: device, toolCode: 'browser_open_url', arguments: { url },
    }, randomUUID());
    const dialog = page.getByRole('dialog', { name: 'Yêu cầu xác nhận' });
    const openApproval = async () => {
      await page.getByRole('button', { name: 'Xem yêu cầu phê duyệt', exact: true }).click();
      await dialog.getByText(youtube, { exact: true }).waitFor();
      await dialog.getByText('Địa chỉ', { exact: true }).waitFor();
      await dialog.getByText('Trung bình', { exact: true }).waitFor();
    };

    await nav('Công cụ').click();
    await page.getByRole('heading', { name: 'Công cụ', exact: true }).waitFor();
    for (const group of ['Ứng dụng', 'Hệ thống và âm thanh', 'Tệp và thư mục', 'Trình duyệt']) {
      await page.getByRole('region', { name: group, exact: true }).waitFor();
    }
    assert.deepEqual((await page.locator('.card h3').allTextContents()).sort(), names.sort());
    const descriptions = await page.locator('.card > p.muted').allTextContents();
    assert.equal(descriptions.length, 20);
    assert.ok(descriptions.every(text => /[ăâđêôơư\u1ea0-\u1ef9]/i.test(text) && text.endsWith('.')));
    await toolHistory.getByText('Chưa có lịch sử thực thi').waitFor();
    await openSettings();
    for (const [width, height] of [[1366, 768], [1728, 960]]) {
      await page.setViewportSize({ width, height });
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
    assert.equal((await browserPolicy()).mode, 'BLOCKED');
    await browserTool.getByRole('button', { name: 'Luôn hỏi', exact: true }).click();
    await browserTool.getByText('Quyền truy cập · Luôn hỏi', { exact: true }).waitFor();
    console.log('PASS 20 Vietnamese tool names/descriptions, localized groups and both desktop viewports.');

    await nav('Chat').click();
    await page.getByLabel('Conversation title').fill('Điều khiển trang web');
    await page.getByRole('button', { name: 'New Conversation' }).click();
    await page.getByRole('heading', { name: 'Điều khiển trang web', exact: true }).waitFor();
    const send = async (text, terminalState) => {
      const before = await page.locator('.turn').count();
      await page.getByLabel('Message', { exact: true }).fill(text);
      await page.getByRole('button', { name: 'Send', exact: true }).click();
      const turn = page.locator('.turn').nth(before);
      await turn.and(page.locator('[data-turn-status=' + terminalState + ']')).waitFor({ timeout: 30_000 });
      const conversation = new URL(page.url()).searchParams.get('conversation');
      return (await api('GET', '/conversations/' + conversation + '/messages')).body[before];
    };
    const completed = async id => {
      let result;
      await until(async () => {
        result = (await api('GET', '/tool-requests/' + id)).body;
        return ['SUCCEEDED', 'FAILED', 'DENIED', 'EXPIRED', 'CANCELLED', 'UNCERTAIN'].includes(result.status);
      }, 'tool terminal status', 40_000);
      return result;
    };
    const verifyYouTube = async (turn, trusted) => {
      const result = await completed(turn.tool.id);
      console.log('YOUTUBE ' + JSON.stringify({
        trusted, id: result.id, status: result.status, output: result.execution?.output, error: result.errorCode,
      }));
      assert.equal(result.trusted, trusted);
      assert.equal(result.status, 'SUCCEEDED');
      const url = new URL(result.execution.output.url);
      assert.match(url.hostname, /(^|\.)youtube\.com$/);
      assert.ok(result.execution.output.tabId);
      assert.ok(result.execution.output.status >= 200 && result.execution.output.status < 400);
    };

    const manual = await send('Mở YouTube cho tôi.', 'WAITING_TOOL');
    assert.deepEqual(manual.tool.arguments, { url: youtube });
    assert.equal(manual.tool.toolCode, 'browser_open_url');
    assert.equal(manual.tool.status, 'PENDING_APPROVAL');
    assert.equal(manual.tool.execution, null);
    await openApproval();
    await dialog.getByRole('button', { name: 'Cho phép', exact: true }).click();
    await verifyYouTube(manual, false);
    await page.locator('.turn[data-turn-status=SUCCEEDED]').waitFor();
    for (const text of ['Đừng mở YouTube.', 'Mở YouTube như thế nào?', 'What is YouTube?']) {
      assert.equal((await send(text, 'SUCCEEDED')).tool, null);
    }
    const ambiguous = await send('Mở YouTube hoặc GitHub.', 'SUCCEEDED');
    assert.equal(ambiguous.tool, null);
    assert.match(ambiguous.reply, /Hãy chọn một mục/);
    console.log('PASS explicit proposal and Allow, no tool for questions, negation or ambiguous request.');

    await nav('Công cụ').click();
    await openSettings();
    await browserTool.getByLabel('Địa chỉ được phép tự mở').selectOption(youtube);
    await browserTool.getByRole('button', { name: 'Cấp quyền tin cậy', exact: true }).click();
    await browserTool.getByText('Quyền truy cập · Tin cậy theo phạm vi', { exact: true }).waitFor();
    assert.equal((await browserPolicy()).trustedUrl, youtube);
    await nav('Chat').click();
    await page.getByRole('button', { name: 'Điều khiển trang web', exact: true }).click();
    await page.locator('.turn').nth(4).waitFor();
    const trusted = await send('Please mở website YT giúp tôi.', 'SUCCEEDED');
    assert.deepEqual(trusted.tool.arguments, { url: youtube });
    assert.equal(trusted.tool.approval, null);
    await verifyYouTube(trusted, true);
    await nav('Công cụ').click();
    await toolHistory.getByText('JARVIS dùng quyền tin cậy bạn đã cấp.', { exact: false }).waitFor();
    const outside = await requestUrl('https://www.youtube.com/feed/subscriptions');
    assert.equal(outside.status, 201);
    assert.equal(outside.body.status, 'PENDING_APPROVAL');
    assert.equal(outside.body.trusted, false);
    const denied = await api('POST', '/approvals/' + outside.body.approval.id + '/deny');
    assert.equal(denied.body.status, 'DENIED');
    console.log('PASS trusted URL from Chat, history records scope, same-host path still requires approval.');

    await stopAgent(agent);
    agent = undefined;
    await page.locator('#tool-device option:checked').filter({ hasText: 'Ngoại tuyến' }).waitFor({ state: 'attached' });
    await openSettings();
    await browserTool.getByRole('button', { name: 'Luôn hỏi', exact: true }).click();
    await until(async () => (await browserPolicy()).mode === 'ALWAYS_ASK', 'scope revoked while offline');
    agent = startAgent(state);
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent DPAPI reconnect');
    await page.locator('#tool-device option:checked').filter({ hasText: 'Trực tuyến' }).waitFor({ state: 'attached' });
    const afterRevoke = await requestUrl(youtube);
    assert.equal(afterRevoke.body.status, 'PENDING_APPROVAL');
    assert.equal((await api('POST', '/approvals/' + afterRevoke.body.approval.id + '/deny')).body.status, 'DENIED');
    await openSettings();
    await browserTool.getByRole('button', { name: 'Chặn', exact: true }).click();
    await browserTool.getByText('Quyền truy cập · Chặn', { exact: true }).waitFor();
    await browserTool.getByLabel('Địa chỉ', { exact: true }).fill(youtube);
    await browserTool.getByRole('button', { name: 'Mở trang web', exact: true }).click();
    await page.getByRole('alert').filter({ hasText: 'Công cụ đang bị chặn.' }).waitFor();
    assert.equal((await requestUrl(youtube)).status, 403);
    assert.deepEqual(errors, []);
    console.log('PASS offline revocation, reconnect, ALWAYS_ASK, BLOCKED and Vietnamese error.');
    console.log('Smart routing and trusted actions PASS');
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

main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
