const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const { spawn, execFileSync } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const { mkdirSync, writeFileSync } = require('node:fs');
const path = require('node:path');
const { createWindowsHarness, stop, until, finish } = require('./windows-harness.cjs');

const executable = process.env.NEXA_INSTALLED_EXE
  || path.resolve(__dirname, '..', '..', 'jarvis-desktop', 'src-tauri', 'target', 'release', 'JARVIS.exe');
const debugPort = 19288;
const desktopOrigin = 'http://127.0.0.1:8080';
const rootDir = path.resolve(__dirname, '..', '..');
const evidenceRoot = path.join(rootDir, '.local', 'nexa-sentient-production-ui', 'evidence');
const shotDir = path.join(evidenceRoot, 'screenshots');

process.env.JARVIS_E2E_DESKTOP = 'true';
const h = createWindowsHarness('sentient', 'NEXA-SENTIENT-QA');

function readDesktopProcessMetrics(pid) {
  const cmd = `
$rootPid = ${Number(pid)}
$procs = Get-CimInstance Win32_Process | Select-Object ProcessId, ParentProcessId, Name
$byParent = @{}
foreach ($p in $procs) {
  $ppid = [int]$p.ParentProcessId
  if (-not $byParent.ContainsKey($ppid)) { $byParent[$ppid] = @() }
  $byParent[$ppid] += [int]$p.ProcessId
}
$tree = New-Object System.Collections.Generic.HashSet[int]
$q = New-Object System.Collections.Generic.Queue[int]
$null = $tree.Add($rootPid); $q.Enqueue($rootPid)
while ($q.Count -gt 0) {
  $cur = $q.Dequeue()
  if ($byParent.ContainsKey($cur)) {
    foreach ($c in $byParent[$cur]) {
      if ($tree.Add($c)) { $q.Enqueue($c) }
    }
  }
}
$items = @(foreach ($id in $tree) {
  $gp = Get-Process -Id $id -ErrorAction SilentlyContinue
  if ($gp) {
    [pscustomobject]@{
      pid = $gp.Id
      name = $gp.ProcessName
      wsMB = [math]::Round($gp.WorkingSet64 / 1MB, 2)
      cpuSec = if ($null -ne $gp.CPU) { [math]::Round($gp.CPU, 3) } else { 0 }
    }
  }
})
$totalWs = [math]::Round(($items | Measure-Object -Property wsMB -Sum).Sum, 2)
$totalCpu = [math]::Round(($items | Measure-Object -Property cpuSec -Sum).Sum, 3)
$root = $items | Where-Object { $_.pid -eq $rootPid } | Select-Object -First 1
ConvertTo-Json -InputObject ([pscustomobject]@{
  rootWsMB = $root.wsMB
  rootCpuSec = $root.cpuSec
  treeWsMB = $totalWs
  treeCpuSec = $totalCpu
  processCount = $items.Count
}) -Compress
`;
  const raw = execFileSync(
    'powershell.exe',
    ['-NoProfile', '-NonInteractive', '-Command', cmd],
    { encoding: 'utf8', windowsHide: true, timeout: 10000 }
  ).trim();
  return JSON.parse(raw);
}

async function main() {
  mkdirSync(shotDir, { recursive: true });
  let server, app, cdp;
  const externalUrls = [];
  const results = {
    capturedAt: new Date().toISOString(),
    executable,
    desktopReadyMs: null,
    externalRequests: 0,
    loopbackSecurityPass: false,
    preferencesPersistencePass: false,
    loginPass: false,
    emptyStatePass: false,
    responsiveViewports: [],
    historyDrawerPass: false,
    drawerBackdropFilter: null,
    activeWorkspacePass: false,
    searchResultsPass: false,
    taskSummaryExpandPass: false,
    approvalDialogPass: false,
    settingsCategories: [],
    themesVerified: [],
    reducedMotionPass: false,
    browserAmbientCheck: null,
    ambientStatesVerified: [],
    ambientSizes: {},
    ambientSilkChecks: {},
    ambientToWorkspaceSyncPass: false,
    processMetrics: {},
    homeMetrics: {},
    screenshots: [],
  };

  try {
    for (const port of [8080, debugPort]) {
      const occupied = await fetch('http://127.0.0.1:' + port, { signal: AbortSignal.timeout(750) })
        .then(() => true)
        .catch(() => false);
      assert.equal(occupied, false, `Port ${port} must be free before verification`);
    }

    server = h.startServer(1);
    writeFileSync(path.join(h.testRun, 'owned-pids.json'), JSON.stringify({ server: server.pid }));
    await h.waitHttp(h.base + '/api/v1/health', server);

    const isolated = path.join(h.testRun, 'desktop-root');
    const scriptsDir = path.join(isolated, 'scripts');
    const prefsDir = path.join(h.testRun, 'prefs');
    mkdirSync(scriptsDir, { recursive: true });
    mkdirSync(prefsDir, { recursive: true });
    writeFileSync(
      path.join(scriptsDir, 'start-dev.ps1'),
      "param([switch]$Desktop,[switch]$NoBrowser)\r\n" +
        "if ((Invoke-RestMethod '" + h.base + "/api/v1/health' -TimeoutSec 3).status -ne 'UP') { exit 1 }\r\nexit 0"
    );

    const launchStart = Date.now();
    app = spawn(executable, [], {
      cwd: isolated,
      windowsHide: true,
      stdio: 'ignore',
      env: {
        ...process.env,
        JARVIS_DESKTOP_ROOT: isolated,
        JARVIS_DESKTOP_API_PORT: new URL(h.base).port,
        JARVIS_DESKTOP_PREFS_DIR: prefsDir,
        WEBVIEW2_USER_DATA_FOLDER: path.join(h.testRun, 'webview-profile'),
        WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS: '--remote-debugging-port=' + debugPort,
      },
    });
    writeFileSync(path.join(h.testRun, 'owned-pids.json'), JSON.stringify({ server: server.pid, app: app.pid }));

    await until(
      async () => (await fetch('http://127.0.0.1:' + debugPort + '/json/version').catch(() => null))?.ok,
      'WebView2 remote debugging port',
      25000
    );

    cdp = await chromium.connectOverCDP('http://127.0.0.1:' + debugPort);
    const ctx = cdp.contexts()[0];
    ctx.on('request', (req) => {
      const url = req.url();
      if (/^https?:\/\//.test(url) && !url.startsWith('http://127.0.0.1:') && !url.startsWith('http://localhost:')) {
        externalUrls.push(url);
      }
    });

    await until(
      () => ctx.pages().some((p) => p.url().startsWith(desktopOrigin) && !p.url().includes('/ambient')),
      'Main Desktop page navigation',
      15000
    );
    const mainPage = ctx.pages().find((p) => p.url().startsWith(desktopOrigin) && !p.url().includes('/ambient'));
    const api = ctx.request;

    await until(
      async () => (await api.get(desktopOrigin + '/api/v1/health')).status() === 200,
      'Desktop gateway READY health',
      15000
    );
    results.desktopReadyMs = Date.now() - launchStart;

    // 1. Loopback security checks
    const secWindowNoToken = await fetch(desktopOrigin + '/_desktop/window?mode=workspace', {
      method: 'POST',
      headers: { Origin: 'https://evil.example' },
    });
    assert.equal(secWindowNoToken.status, 403, '/_desktop/window without token must return 403');
    const secRetryNoToken = await fetch(desktopOrigin + '/_desktop/retry', {
      method: 'POST',
      headers: { Origin: 'https://evil.example' },
    });
    assert.equal(secRetryNoToken.status, 403, '/_desktop/retry without token must return 403');
    const secPrefsNoToken = await fetch(desktopOrigin + '/_desktop/preferences', {
      method: 'POST',
      headers: { Origin: 'https://evil.example', 'Content-Type': 'application/json' },
      body: JSON.stringify({ theme: 'monochrome' }),
    });
    assert.equal(secPrefsNoToken.status, 403, '/_desktop/preferences without token must return 403');
    const secMetaCrossOrigin = await fetch(desktopOrigin + '/_desktop/version', {
      headers: { 'Sec-Fetch-Site': 'cross-site' },
    });
    assert.equal(secMetaCrossOrigin.headers.get('x-jarvis-desktop-token'), null, 'Cross-site /_desktop/version must not leak desktop token');
    results.loopbackSecurityPass = true;
    console.log('CHECK_1_LOOPBACK_SECURITY_PASS');

    // 2. Owner setup + UI Login
    const credentials = { username: 'owner-qa', password: randomUUID() };
    const csrf = await (await api.get(h.base + '/api/v1/auth/csrf')).json();
    const setupRes = await api.post(h.base + '/api/v1/setup/owner', {
      data: credentials,
      headers: { [csrf.headerName]: csrf.token, Origin: h.base },
    });
    assert.equal(setupRes.status(), 201);

    await mainPage.setViewportSize({ width: 1280, height: 720 });
    await mainPage.goto(desktopOrigin + '/login');
    await mainPage.locator('#auth-heading').waitFor({ timeout: 10000 });
    await mainPage.screenshot({ path: path.join(shotDir, '01-login.png') });
    results.screenshots.push('01-login.png');

    await mainPage.locator('input[autocomplete="username"]').fill(credentials.username);
    await mainPage.locator('input[autocomplete="current-password"]').fill(credentials.password);
    await mainPage.locator('button[type="submit"]').click();
    await mainPage.waitForURL((u) => u.pathname !== '/login', { timeout: 10000 });
    results.loginPass = true;
    console.log('CHECK_2_LOGIN_PASS');

    // 3. Empty Workspace State audit + metrics + screenshot
    await mainPage.locator('.empty-void').waitFor({ timeout: 10000 });
    await mainPage.evaluate(() => document.fonts.ready);
    await until(
      () => mainPage.evaluate(() => document.querySelectorAll('.empty-inner > *').length === 3),
      'Empty void has strictly 3 items',
      5000
    );

    const homeStats = await mainPage.evaluate(() => {
      const legacy = document.querySelector('jarvis-particle-sphere, ai-orb, agora-lottie, .quick-actions-popover');
      const headerBtns = document.querySelectorAll('.sentient-header button, .sentient-header a').length;
      const bodyFont = getComputedStyle(document.body).fontFamily;
      const headingFont = getComputedStyle(document.querySelector('.empty-greeting')).fontFamily;
      const emptyChildren = document.querySelectorAll('.empty-inner > *').length;
      const svgs = document.querySelectorAll('.empty-entity svg').length;
      const perfMem = performance.memory ? +(performance.memory.usedJSHeapSize / (1024 * 1024)).toFixed(2) : null;
      return {
        domNodes: document.querySelectorAll('*').length,
        jsHeapMB: perfMem,
        headerButtons: headerBtns,
        emptyItems: emptyChildren,
        silkSvgs: svgs,
        hasLegacy: Boolean(legacy),
        bodyFont,
        headingFont,
        scrollWidth: document.documentElement.scrollWidth,
        innerWidth: window.innerWidth,
      };
    });
    assert.equal(homeStats.hasLegacy, false, 'Legacy UI components must not exist');
    assert.equal(homeStats.headerButtons, 5, 'Header should have exactly 5 minimal items');
    assert.equal(homeStats.emptyItems, 3, 'Empty state should have strictly 3 items');
    assert.equal(homeStats.silkSvgs, 1, 'Empty state must render Silk Entity SVG');
    assert.ok(homeStats.scrollWidth <= homeStats.innerWidth, 'Empty workspace must have zero horizontal overflow');
    assert.ok(/Geist|Inter/i.test(homeStats.bodyFont) || /Geist|Inter/i.test(homeStats.headingFont), 'Local bundled Geist/Inter font must apply');
    results.homeMetrics = homeStats;
    results.emptyStatePass = true;
    await mainPage.screenshot({ path: path.join(shotDir, '02-workspace-empty.png') });
    results.screenshots.push('02-workspace-empty.png');
    console.log('CHECK_3_EMPTY_WORKSPACE_PASS', JSON.stringify(homeStats));

    // 4. Desktop preferences persistence check
    const desktopToken = await mainPage.evaluate(async () => {
      const r = await fetch('/_desktop/version');
      return r.headers.get('x-jarvis-desktop-token');
    });
    assert.ok(desktopToken, 'Same-origin /_desktop/version must provide desktop token');
    const prefCheck = await mainPage.evaluate(async (tok) => {
      const save = await fetch('/_desktop/preferences', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-jarvis-desktop-token': tok },
        body: JSON.stringify({ theme: 'ethereal', motion: 'auto', ambientPosition: 'bottom-right', alwaysListeningOptIn: false }),
      });
      const read = await (await fetch('/_desktop/preferences')).json();
      return { ok: save.ok, read };
    }, desktopToken);
    assert.equal(prefCheck.ok, true);
    assert.equal(prefCheck.read.ambientPosition, 'bottom-right');
    results.preferencesPersistencePass = true;

    // 5. Responsive Viewport matrix (before locking into 1280x720)
    const viewports = [
      { width: 1280, height: 720, shot: null },
      { width: 1366, height: 768, shot: '14-responsive-1366x768.png' },
      { width: 1440, height: 900, shot: null },
      { width: 1920, height: 1080, shot: '15-responsive-1920x1080.png' },
      { width: 760, height: 720, shot: null },
    ];
    for (const vp of viewports) {
      await mainPage.setViewportSize({ width: vp.width, height: vp.height });
      const overflow = await mainPage.evaluate(() => ({
        w: window.innerWidth,
        sw: document.documentElement.scrollWidth,
      }));
      assert.ok(overflow.sw <= overflow.w, `Horizontal overflow at ${vp.width}x${vp.height}: ${overflow.sw} > ${overflow.w}`);
      results.responsiveViewports.push({ width: vp.width, height: vp.height, scrollWidth: overflow.sw, pass: true });
      if (vp.shot) {
        await mainPage.screenshot({ path: path.join(shotDir, vp.shot) });
        results.screenshots.push(vp.shot);
      }
    }
    await mainPage.setViewportSize({ width: 1280, height: 720 });
    console.log('CHECK_4_RESPONSIVE_PASS');

    // 6. Active Workspace + Mocked AI Task + Consent + History Drawer + Approval Dialog
    // Test Consent modal cleanly on Qwen route without live API calls
    const convId = '11111111-1111-4111-8111-111111111111';
    const turnId1 = '22222222-2222-4222-8222-222222222222';
    const turnId2 = '33333333-3333-4333-8333-333333333333';
    const approvalReqId = '44444444-4444-4444-8444-444444444444';
    const approvalId = '55555555-5555-4555-8555-555555555555';

    const toolPendingObj = {
      id: approvalReqId,
      toolCode: 'set_system_volume',
      riskLevel: 'HIGH',
      status: 'PENDING_APPROVAL',
      deviceId: 'dev-1',
      deviceName: 'DESKTOP-MAIN',
      arguments: { percent: 35 },
      createdAt: new Date().toISOString(),
      approval: { id: approvalId, expiresAt: new Date(Date.now() + 60000).toISOString() },
    };
    const mockTurn1 = {
      id: turnId1,
      provider: 'qwen',
      model: 'qwen-plus',
      actualModel: 'qwen-plus',
      status: 'SUCCEEDED',
      errorCode: null,
      input: 'Kiểm tra âm lượng hiện tại và tóm tắt cho tôi',
      reply:
        'Tôi đã kiểm tra trạng thái âm thanh trên Windows Agent.\n\n- **Thiết bị chính:** DESKTOP-MAIN\n- **Cấu hình:** Loa hệ thống đang ở mức an toàn\n\nBạn muốn điều chỉnh tiếp mức nào?',
      toolResult: null,
      tool: {
        id: '66666666-6666-4666-8666-666666666666',
        toolCode: 'get_system_volume',
        riskLevel: 'LOW',
        status: 'SUCCEEDED',
        deviceId: 'dev-1',
        deviceName: 'DESKTOP-MAIN',
        arguments: {},
        createdAt: new Date().toISOString(),
      },
      inputTokens: 42,
      outputTokens: 64,
    };
    const mockTurn2Pending = {
      id: turnId2,
      provider: 'qwen',
      model: 'qwen-plus',
      actualModel: 'qwen-plus',
      status: 'WAITING_APPROVAL',
      errorCode: null,
      input: 'Đặt âm lượng thành 35%',
      reply: 'Tôi cần bạn xác nhận thay đổi âm lượng hệ thống xuống 35%.',
      toolResult: null,
      tool: toolPendingObj,
      inputTokens: 20,
      outputTokens: 28,
    };
    const turnIdYouTube = '22222222-2222-4222-8222-333333333333';
    const convYtId = '11111111-1111-4111-8111-222222222222';
    const mockTurnYouTube = {
      id: turnIdYouTube,
      provider: 'qwen',
      model: 'qwen-plus',
      actualModel: 'qwen-plus',
      status: 'SUCCEEDED',
      errorCode: null,
      input: 'Tìm video mới nhất trên kênh FAPTV và phát giúp tôi',
      reply:
        'Tôi đã tìm thấy kênh chính thức **FAPTV** và mở video mới nhất trên trình duyệt Windows Agent.',
      toolResult: null,
      tool: {
        id: '77777777-7777-4777-8777-777777777777',
        toolCode: 'youtube_entities',
        riskLevel: 'LOW',
        status: 'SUCCEEDED',
        deviceId: 'dev-1',
        deviceName: 'DESKTOP-MAIN',
        arguments: { query: 'FAPTV' },
        execution: {
          id: 'exec-yt-1',
          status: 'SUCCEEDED',
          output: {
            channel: {
              title: 'FAPTV',
              handle: '@FAPTV',
              url: 'https://www.youtube.com/@FAPTV',
            },
            videos: [
              {
                id: 'dQw4w9WgXcQ',
                title: 'FAPTV Cơm Nguội Tập 350 - Official',
                url: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
              },
              {
                id: 'M7lc1UVf-VE',
                title: 'FAPTV Hậu Trường Mới Nhất',
                url: 'https://www.youtube.com/watch?v=M7lc1UVf-VE',
              },
            ],
          },
        },
        createdAt: new Date().toISOString(),
      },
      inputTokens: 38,
      outputTokens: 54,
    };

    const mockTasksById = {
      [turnId2]: {
        id: turnId2,
        conversationId: convId,
        input: 'Đặt âm lượng thành 35%',
        planVersion: 1,
        state: 'WAITING_APPROVAL',
        result: null,
        deadline: new Date(Date.now() + 60000).toISOString(),
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        steps: [
          {
            id: 'step-1',
            position: 1,
            code: 'get_system_volume',
            arguments: {},
            dependency: null,
            state: 'SUCCEEDED',
            requestId: '66666666-6666-4666-8666-666666666666',
            permission: 'TRUSTED_SCOPE',
            verifiedResult: { currentVolume: 62 },
            errorCode: null,
          },
          {
            id: 'step-2',
            position: 2,
            code: 'set_system_volume',
            arguments: { percent: 35 },
            dependency: 'step-1',
            state: 'WAITING_APPROVAL',
            requestId: approvalReqId,
            permission: 'APPROVAL',
            verifiedResult: null,
            errorCode: null,
          },
        ],
      },
      [turnIdYouTube]: {
        id: turnIdYouTube,
        conversationId: convYtId,
        input: mockTurnYouTube.input,
        planVersion: 1,
        state: 'SUCCEEDED',
        result: mockTurnYouTube.reply,
        deadline: new Date(Date.now() + 60000).toISOString(),
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        steps: [
          {
            id: 'yt-step-1',
            position: 1,
            code: 'youtube_entities',
            arguments: { query: 'FAPTV' },
            dependency: null,
            state: 'SUCCEEDED',
            requestId: '77777777-7777-4777-8777-777777777777',
            permission: 'TRUSTED_SCOPE',
            verifiedResult: mockTurnYouTube.tool.execution.output,
            errorCode: null,
          },
          {
            id: 'yt-step-2',
            position: 2,
            code: 'youtube_media',
            arguments: { action: 'play', url: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ' },
            dependency: 'yt-step-1',
            state: 'SUCCEEDED',
            requestId: '88888888-8888-4888-8888-888888888888',
            permission: 'TRUSTED_SCOPE',
            verifiedResult: {
              state: 'PLAYING_VERIFIED',
              videoId: 'dQw4w9WgXcQ',
              url: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
            },
            errorCode: null,
          },
        ],
      },
    };

    let currentTurns = [mockTurn1, mockTurnYouTube, mockTurn2Pending];
    let currentReqs = [toolPendingObj];

    await ctx.route('**/api/v1/conversations', async (route) => {
      if (route.request().method() === 'GET') {
        return route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify([
            { id: convId, title: 'Điều khiển hệ thống & Âm lượng', updatedAt: new Date().toISOString() },
            { id: convYtId, title: 'Tìm & phát YouTube FAPTV', updatedAt: new Date(Date.now() - 1800000).toISOString() },
          ]),
        });
      }
      if (route.request().method() === 'POST') {
        return route.fulfill({
          status: 201,
          contentType: 'application/json',
          body: JSON.stringify({ id: convId, title: 'Điều khiển hệ thống & Âm lượng', updatedAt: new Date().toISOString() }),
        });
      }
      return route.continue();
    });

    await ctx.route('**/api/v1/conversations/*/messages', async (route) => {
      if (route.request().method() === 'GET') {
        const url = route.request().url();
        const bodyTurns = url.includes(convYtId) ? [mockTurnYouTube] : currentTurns;
        return route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify(bodyTurns),
        });
      }
      return route.fulfill({ status: 202, contentType: 'application/json', body: JSON.stringify(mockTurn2Pending) });
    });

    await ctx.route('**/api/v1/ai/tasks/*', async (route) => {
      const taskId = route.request().url().split('/').pop();
      const payload = mockTasksById[taskId];
      if (payload) {
        return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(payload) });
      }
      return route.fulfill({ status: 404, contentType: 'application/json', body: JSON.stringify({ message: 'Not found' }) });
    });

    await ctx.route('**/api/v1/approvals/*/decision', async (route) => {
      const reqBody = route.request().postDataJSON();
      toolPendingObj.status = reqBody.approved ? 'SUCCEEDED' : 'DENIED';
      mockTurn2Pending.status = reqBody.approved ? 'SUCCEEDED' : 'FAILED';
      currentReqs = [{ ...toolPendingObj }];
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ request: { ...toolPendingObj } }),
      });
    });

    // Load active conversation first so History Drawer verifies crisp non-blurred text behind backdrop
    await mainPage.goto(desktopOrigin + '/');
    await mainPage.locator('#history-drawer-btn').click();
    await mainPage.getByText('Điều khiển hệ thống & Âm lượng').waitFor({ timeout: 8000 });
    await mainPage.getByText('Điều khiển hệ thống & Âm lượng').click();
    await mainPage.getByText('Tôi đã kiểm tra trạng thái âm thanh trên Windows Agent.').waitFor({ timeout: 8000 });
    await mainPage.locator('nexa-task-summary').first().waitFor({ timeout: 5000 });
    await mainPage.locator('nexa-search-results .result-row').first().waitFor({ timeout: 5000 });
    results.activeWorkspacePass = true;
    await mainPage.screenshot({ path: path.join(shotDir, '03-workspace-active.png') });
    results.screenshots.push('03-workspace-active.png');

    // Expand Task Summary to verify step ratio & technical details collapsible
    await mainPage.locator('nexa-task-summary button.task-toggle').first().click();
    await mainPage.locator('nexa-task-summary .task-body').first().waitFor({ timeout: 5000 });
    await mainPage.locator('nexa-task-summary details.tech-details').first().waitFor({ timeout: 5000 });
    results.taskSummaryExpandPass = true;
    await mainPage.locator('nexa-task-summary button.task-toggle').first().click();

    // Open History drawer OVER active workspace and assert backdropFilter === 'none'
    await mainPage.locator('#history-drawer-btn').click();
    await mainPage.locator('.drawer-backdrop').waitFor({ timeout: 5000 });
    results.drawerBackdropFilter = await mainPage.evaluate(() => getComputedStyle(document.querySelector('.drawer-backdrop')).backdropFilter);
    assert.equal(results.drawerBackdropFilter, 'none', 'History drawer backdrop must NOT blur background conversation text');
    await mainPage.screenshot({ path: path.join(shotDir, '04-history-drawer.png') });
    results.screenshots.push('04-history-drawer.png');
    results.historyDrawerPass = true;

    // Switch to YouTube playback conversation and verify PLAYING_VERIFIED badge on NexaSearchResultsComponent
    await mainPage.getByText('Tìm & phát YouTube FAPTV').click();
    await mainPage.locator('nexa-search-results .playback-pill[data-tone="verified"]').waitFor({ timeout: 5000 });
    const searchStats = await mainPage.evaluate(() => ({
      channelTitle: document.querySelector('nexa-search-results .channel-name')?.textContent?.trim() ?? null,
      rowCount: document.querySelectorAll('nexa-search-results .result-row').length,
      verifiedLabel: document.querySelector('nexa-search-results .playback-pill')?.textContent?.trim() ?? null,
    }));
    assert.equal(searchStats.channelTitle, 'FAPTV');
    assert.equal(searchStats.rowCount, 2);
    assert.equal(searchStats.verifiedLabel, 'Đã xác minh phát');
    results.searchResultsPass = true;

    // Switch back to main pending conversation for Approval Dialog & Ambient flow
    await mainPage.locator('#history-drawer-btn').click();
    await mainPage.getByText('Điều khiển hệ thống & Âm lượng').click();
    await mainPage.getByRole('button', { name: 'Xem & Duyệt yêu cầu' }).waitFor({ timeout: 8000 });
    console.log('CHECK_5_ACTIVE_WORKSPACE_SEARCH_HISTORY_PASS');

    // Open Approval Dialog
    await mainPage.getByRole('button', { name: 'Xem & Duyệt yêu cầu' }).click();
    await mainPage.locator('dialog.approval-dialog[open]').waitFor({ timeout: 5000 });
    await mainPage.screenshot({ path: path.join(shotDir, '05-approval-dialog.png') });
    results.screenshots.push('05-approval-dialog.png');
    results.approvalDialogPass = true;
    await mainPage.locator('dialog.approval-dialog button:has-text("Đóng")').click();
    console.log('CHECK_6_APPROVAL_DIALOG_PASS');

    // 7. Settings 6 categories + Themes + Reduced Motion
    await mainPage.locator('#open-settings-btn').click();
    await mainPage.locator('.settings-window').waitFor({ timeout: 8000 });
    const tabLabels = ['AI và mô hình', 'Giọng nói', 'Quyền riêng tư và bảo mật', 'Thiết bị', 'Giao diện', 'Chẩn đoán'];
    for (const label of tabLabels) {
      await mainPage.locator('.win-nav button', { hasText: label }).click();
      results.settingsCategories.push(label);
      if (label === 'AI và mô hình') {
        await mainPage.screenshot({ path: path.join(shotDir, '06-settings-ai.png') });
        results.screenshots.push('06-settings-ai.png');
      }
      if (label === 'Giao diện') {
        await mainPage.screenshot({ path: path.join(shotDir, '07-settings-appearance.png') });
        results.screenshots.push('07-settings-appearance.png');

        await mainPage.locator('.theme-card', { hasText: 'Humanized' }).click();
        await until(() => mainPage.evaluate(() => document.documentElement.dataset.theme === 'humanized'), 'humanized theme', 3000);
        await mainPage.locator('.theme-card.selected', { hasText: 'Humanized' }).waitFor({ timeout: 3000 });
        await new Promise((r) => setTimeout(r, 220));
        results.themesVerified.push('humanized');
        await mainPage.screenshot({ path: path.join(shotDir, '08-theme-humanized.png') });
        results.screenshots.push('08-theme-humanized.png');

        await mainPage.locator('.theme-card', { hasText: 'Monochrome' }).click();
        await until(() => mainPage.evaluate(() => document.documentElement.dataset.theme === 'monochrome'), 'monochrome theme', 3000);
        await mainPage.locator('.theme-card.selected', { hasText: 'Monochrome' }).waitFor({ timeout: 3000 });
        await new Promise((r) => setTimeout(r, 220));
        results.themesVerified.push('monochrome');
        await mainPage.screenshot({ path: path.join(shotDir, '09-theme-monochrome.png') });
        results.screenshots.push('09-theme-monochrome.png');

        // Select Reduced Motion via motion selector and restore Auto
        const motionSelect = mainPage.getByLabel('Chế độ chuyển động');
        await motionSelect.selectOption('reduced');
        await until(() => mainPage.evaluate(() => document.documentElement.dataset.reducedMotion === 'true'), 'reduced motion on', 3000);
        results.reducedMotionPass = true;
        await motionSelect.selectOption('auto');
        await until(() => mainPage.evaluate(() => document.documentElement.dataset.reducedMotion === 'false'), 'reduced motion auto', 3000);

        // Restore Ethereal Minimal
        await mainPage.locator('.theme-card', { hasText: 'Ethereal Minimal' }).click();
        await until(() => mainPage.evaluate(() => document.documentElement.dataset.theme === 'ethereal'), 'ethereal restore', 3000);
        results.themesVerified.unshift('ethereal');
      }
    }
    console.log('CHECK_7_SETTINGS_THEMES_PASS');

    // Return to workspace cleanly via nexa-navigate custom event (same path Tray uses)
    await mainPage.evaluate(() => window.dispatchEvent(new CustomEvent('nexa-navigate', { detail: '/' })));
    await mainPage.locator('.active-workspace').waitFor({ timeout: 8000 });

    // 8. Real Desktop Multi-Window Switch to AMBIENT & Verify State Sync + 9 States
    // Update turns to clear pending approval first for clean idle -> listening flow, or test waiting_approval first!
    await mainPage.locator('#switch-ambient-btn').click();
    await until(
      () => ctx.pages().some((p) => p.url().includes('/ambient')),
      'Ambient WebView open at /ambient',
      8000
    );
    const ambientPage = ctx.pages().find((p) => p.url().includes('/ambient'));
    await ambientPage.waitForSelector('nexa-ambient [data-ambient-state]', { timeout: 10000 });

    // Set up SSE/state mock routes at page level so we can verify every Ambient state deterministically!
    // Check waiting_approval synced automatically or via events/history
    // Wait until ambient receives conversation state
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) !== null,
      'Ambient state attribute ready',
      5000
    );

    let mockSseTools = [];
    let mockSseDevices = [{ id: 'dev-1', name: 'DESKTOP-MAIN', status: 'ONLINE', platform: 'Windows' }];
    let mockConvs = [];
    let mockMsgs = [];
    let mockSpeechJobs = [];

    await ambientPage.addInitScript(() => {
      const OrigES = window.EventSource;
      window.__nexaSseInstances = [];
      window.__nexaEmitSse = (type, payload) => {
        for (const inst of window.__nexaSseInstances) {
          if (inst.__closed) continue;
          const ev = new MessageEvent(type, { data: typeof payload === 'string' ? payload : JSON.stringify(payload) });
          inst.dispatchEvent(ev);
        }
      };
      window.EventSource = function (url, opts) {
        if (typeof url === 'string' && url.includes('/api/v1/devices/events')) {
          const target = new EventTarget();
          target.url = url;
          target.readyState = 1;
          target.__closed = false;
          target.onerror = null;
          target.onopen = null;
          target.close = () => {
            target.readyState = 2;
            target.__closed = true;
          };
          window.__nexaSseInstances.push(target);
          const keepalive = setInterval(() => {
            if (target.__closed) { clearInterval(keepalive); return; }
            target.dispatchEvent(new MessageEvent('stream.keepalive', { data: '{}' }));
          }, 3000);
          return target;
        }
        return new OrigES(url, opts);
      };
    });

    async function applyAmbientRoutes() {
      await ambientPage.unrouteAll();
      await ambientPage.route('**/api/v1/speech/catalog', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ configured: true, voices: [{ id: 'Cherry', name: 'Qwen Cherry' }] }) })
      );
      await ambientPage.route('**/api/v1/devices/*/speech/settings', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ enabled: true, automatic: false, includeChat: false, voice: 'Cherry', speed: 1, volume: 80 }) })
      );
      await ambientPage.route('**/api/v1/devices/*/speech/jobs', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockSpeechJobs) })
      );
      await ambientPage.route('**/api/v1/conversations', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockConvs) })
      );
      await ambientPage.route('**/api/v1/conversations/*/messages', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockMsgs) })
      );
      await ambientPage.route('**/api/v1/approvals/*/decision', (route) =>
        route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({ request: { ...toolPendingObj, status: 'DENIED' } }),
        })
      );
    }

    async function captureAmbientState(stateKey, fileName, setupFn) {
      await setupFn();
      await until(
        async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === stateKey,
        `Ambient state ${stateKey}`,
        8000
      );
      await new Promise((r) => setTimeout(r, 180));
      const dims = await ambientPage.evaluate(() => {
        const svg = document.querySelector('nexa-ambient nexa-silk-entity svg');
        const svgRect = svg ? svg.getBoundingClientRect() : null;
        const card = document.querySelector('nexa-ambient .pill-idle, nexa-ambient .pill-card, nexa-ambient .pill-compact, nexa-ambient .pill-complete');
        const cardRect = card ? card.getBoundingClientRect() : null;
        return {
          state: document.querySelector('[data-ambient-state]')?.getAttribute('data-ambient-state'),
          innerWidth: window.innerWidth,
          innerHeight: window.innerHeight,
          outerWidth: window.outerWidth,
          outerHeight: window.outerHeight,
          screenX: window.screenX,
          screenY: window.screenY,
          hasTextInput: document.querySelectorAll('textarea, input[type="text"]').length > 0,
          silkSvgWidth: svgRect ? Math.round(svgRect.width) : 0,
          silkSvgHeight: svgRect ? Math.round(svgRect.height) : 0,
          cardWidth: cardRect ? Math.round(cardRect.width) : 0,
          cardHeight: cardRect ? Math.round(cardRect.height) : 0,
        };
      });
      assert.ok(
        dims.silkSvgWidth >= 18 && dims.silkSvgHeight >= 18,
        `Silk Entity SVG missing/too small in ambient state ${stateKey}: ${dims.silkSvgWidth}x${dims.silkSvgHeight}`
      );
      results.ambientStatesVerified.push(stateKey);
      results.ambientSizes[stateKey] = dims;
      results.ambientSilkChecks[stateKey] = {
        silkSvgWidth: dims.silkSvgWidth,
        silkSvgHeight: dims.silkSvgHeight,
        cardWidth: dims.cardWidth,
        cardHeight: dims.cardHeight,
      };
      if (fileName) {
        await ambientPage.screenshot({ path: path.join(shotDir, fileName), omitBackground: false });
        results.screenshots.push(fileName);
      }
      return dims;
    }

    // Verify Workspace -> Ambient shared storage / broadcast sync before resetting for 10-state suite
    const syncedConvId = await ambientPage.evaluate(() => localStorage.getItem('nexa.sentient.activeConversationId'));
    assert.equal(syncedConvId, convId, 'Ambient must see active conversation from Workspace without re-calling AI');

    // State 1: Idle (online SSE connected, no active turns or pending approval)
    await applyAmbientRoutes();
    await captureAmbientState('idle', '10-ambient-idle.png', async () => {
      await mainPage.evaluate(() => localStorage.removeItem('nexa.sentient.activeConversationId'));
      await ambientPage.evaluate(() => localStorage.removeItem('nexa.sentient.activeConversationId'));
      await ambientPage.evaluate(({ devs, tools }) => {
        window.__nexaInitialDevices = devs;
        window.__nexaInitialTools = tools;
      }, { devs: mockSseDevices, tools: [] });
      await ambientPage.reload();
      await ambientPage.waitForSelector('nexa-ambient [data-ambient-state]');
      await ambientPage.evaluate(({ devs, tools }) => {
        window.__nexaEmitSse('agent.status', devs);
        window.__nexaEmitSse('tool.status', tools);
      }, { devs: mockSseDevices, tools: [] });
    });

    // State 2: Listening (real click on "Hey Nexa" trigger)
    const listenDims = await captureAmbientState('listening', '11-ambient-listening.png', async () => {
      await ambientPage.locator('.idle-trigger').click();
    });
    assert.equal(listenDims.hasTextInput, false, 'Ambient listening must NOT contain any text composer input');
    await ambientPage.keyboard.press('Escape');
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'idle',
      'Escape cancels ambient listening back to idle',
      5000
    );

    // State 3: Waiting Approval
    await captureAmbientState('waiting_approval', '13-ambient-approval.png', async () => {
      await ambientPage.evaluate((tools) => window.__nexaEmitSse('tool.status', tools), [toolPendingObj]);
    });

    // State 4: Executing
    await captureAmbientState('executing', 'ambient-executing.png', async () => {
      await ambientPage.evaluate((tools) => window.__nexaEmitSse('tool.status', tools), [{ ...toolPendingObj, status: 'RUNNING' }]);
    });

    // State 5: Thinking
    mockConvs = [{ id: convId, title: 'Control check', updatedAt: new Date().toISOString() }];
    mockMsgs = [{ ...mockTurn1, status: 'RUNNING', reply: null, tool: null }];
    await captureAmbientState('thinking', 'ambient-thinking.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('tool.status', []);
        window.__nexaEmitSse('chat.status', {});
      });
    });

    // State 6: Speaking
    mockMsgs = [mockTurn1];
    mockSpeechJobs = [{ id: 'sp-1', deviceId: 'dev-1', turnId: turnId1, phase: 'SPEAKING', status: 'SPEAKING', errorCode: null, apiCalls: 1, characters: 120 }];
    await captureAmbientState('speaking', '12-ambient-speaking.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('chat.status', {});
        window.__nexaEmitSse('speech.status', {});
      });
    });

    // State 7: Completion
    mockSpeechJobs = [];
    await captureAmbientState('completion', 'ambient-completion.png', async () => {
      await ambientPage.evaluate(() => window.__nexaEmitSse('speech.status', {}));
    });

    // State 8: Partial
    mockMsgs = [{ ...mockTurn1, errorCode: 'PLAYBACK_NOT_VERIFIED', toolResult: 'Đã mở video nhưng chưa xác minh được video đang phát.' }];
    await captureAmbientState('partial', 'ambient-partial.png', async () => {
      await ambientPage.evaluate(() => window.__nexaEmitSse('chat.status', {}));
    });

    // State 9: Error
    mockMsgs = [];
    mockConvs = [];
    mockSpeechJobs = [{ id: 'sp-fail', deviceId: 'dev-1', turnId: null, phase: 'FAILED', status: 'FAILED', errorCode: 'TTS_TIMEOUT', apiCalls: 1, characters: 0 }];
    await captureAmbientState('error', 'ambient-error.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('chat.status', {});
        window.__nexaEmitSse('speech.status', {});
      });
    });

    // State 10: Offline (clear speech failure + disconnect SSE EventSource)
    mockSpeechJobs = [];
    await captureAmbientState('offline', 'ambient-offline.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('speech.status', {});
        for (const inst of window.__nexaSseInstances || []) {
          if (!inst.__closed && typeof inst.onerror === 'function') {
            inst.onerror(new Event('error'));
          }
        }
      });
    });
    console.log('CHECK_8_AMBIENT_10_STATES_PASS', results.ambientStatesVerified.join(','));

    // Click "Mở Workspace" from Ambient offline card -> transitions back to MAIN WebView without losing state
    await ambientPage.unrouteAll();
    await ambientPage.getByRole('button', { name: 'Mở Workspace' }).click();
    await mainPage.locator('.sentient-shell').waitFor({ timeout: 8000 });
    results.ambientToWorkspaceSyncPass = true;

    // 8b. Verify Browser /ambient route at 1280x720 (prevents giant fullscreen oval regression)
    const browserInst = await chromium.launch({ channel: 'msedge', headless: true });
    try {
      const browserCtx = await browserInst.newContext({ viewport: { width: 1280, height: 720 } });
      await browserCtx.route('**/_desktop/version', (route) =>
        route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
      );
      const bPage = await browserCtx.newPage();
      await bPage.goto(desktopOrigin + '/login');
      await bPage.locator('input[autocomplete="username"]').fill(credentials.username);
      await bPage.locator('input[autocomplete="current-password"]').fill(credentials.password);
      await bPage.locator('button[type="submit"]').click();
      await bPage.waitForURL((u) => u.pathname !== '/login', { timeout: 10000 });
      await bPage.goto(desktopOrigin + '/ambient');
      await bPage.locator('nexa-ambient [data-ambient-state]').waitFor({ timeout: 10000 });
      await bPage.locator('.ambient-shell.browser-stage').waitFor({ timeout: 5000 });
      await bPage.waitForSelector('nexa-ambient [data-ambient-state="idle"]', { timeout: 5000 }).catch(() => {});
      await new Promise((r) => setTimeout(r, 200));
      const bMetrics = await bPage.evaluate(() => {
        const pill = document.querySelector('nexa-ambient .pill-idle, nexa-ambient .pill-complete, nexa-ambient .pill-card');
        const svg = document.querySelector('nexa-ambient nexa-silk-entity svg');
        const pillRect = pill ? pill.getBoundingClientRect() : null;
        const svgRect = svg ? svg.getBoundingClientRect() : null;
        return {
          state: document.querySelector('[data-ambient-state]')?.getAttribute('data-ambient-state'),
          viewportWidth: window.innerWidth,
          viewportHeight: window.innerHeight,
          browserStage: Boolean(document.querySelector('.ambient-shell.browser-stage')),
          pillWidth: pillRect ? Math.round(pillRect.width) : 0,
          pillHeight: pillRect ? Math.round(pillRect.height) : 0,
          silkSvgWidth: svgRect ? Math.round(svgRect.width) : 0,
          silkSvgHeight: svgRect ? Math.round(svgRect.height) : 0,
        };
      });
      assert.equal(bMetrics.browserStage, true, 'Browser /ambient must activate .browser-stage');
      assert.ok(bMetrics.pillWidth >= 180 && bMetrics.pillWidth <= 420, `Browser /ambient pill must stay compact (got width ${bMetrics.pillWidth}px)`);
      assert.ok(bMetrics.pillHeight <= 160, `Browser /ambient pill must not fill screen height (got height ${bMetrics.pillHeight}px)`);
      assert.ok(bMetrics.silkSvgWidth >= 18, `Browser /ambient Silk SVG must render visibly (${bMetrics.silkSvgWidth}px)`);
      await bPage.screenshot({ path: path.join(shotDir, '10b-ambient-browser-route.png') });
      results.screenshots.push('10b-ambient-browser-route.png');
      results.browserAmbientCheck = { ...bMetrics, pass: true };
      await browserCtx.close();
    } finally {
      await browserInst.close();
    }
    console.log('CHECK_8B_BROWSER_AMBIENT_STAGE_PASS');

    assert.equal(results.reducedMotionPass, true, 'Reduced Motion setting must toggle data-reduced-motion');

    // 9. Process resource metrics: settle workspace idle -> active -> hidden in tray
    await mainPage.goto(desktopOrigin + '/');
    await mainPage.locator('.sentient-shell').waitFor({ timeout: 8000 });
    await new Promise((r) => setTimeout(r, 1000));
    const activeProc = readDesktopProcessMetrics(app.pid);
    await mainPage.evaluate(async (tok) => {
      await fetch('/_desktop/window?mode=hide', {
        method: 'POST',
        headers: { 'x-jarvis-desktop-token': tok },
      });
    }, desktopToken);
    await new Promise((r) => setTimeout(r, 2500));
    const idleSample1 = readDesktopProcessMetrics(app.pid);
    await new Promise((r) => setTimeout(r, 3000));
    const idleSample2 = readDesktopProcessMetrics(app.pid);
    const hiddenIdleCpuDeltaSec = +(idleSample2.treeCpuSec - idleSample1.treeCpuSec).toFixed(3);

    results.processMetrics = {
      active: activeProc,
      hiddenSample1: idleSample1,
      hiddenSample2: idleSample2,
      hiddenIdleCpuDelta3sSec: hiddenIdleCpuDeltaSec,
    };

    assert.equal(externalUrls.length, 0, 'Unexpected external CDN/network requests: ' + externalUrls.join(', '));
    results.externalRequests = externalUrls.length;

    writeFileSync(path.join(evidenceRoot, 'after-metrics.json'), JSON.stringify(results, null, 2));
    console.log('NEXA_SENTIENT_VERIFICATION_PASS');
  } finally {
    if (cdp) await cdp.close().catch(() => {});
    await stop(app);
    await stop(server);
    console.log('TEST_LOGS ' + h.testRun);
  }
}

main()
  .then(() => finish(0))
  .catch((error) => {
    console.error(error);
    finish(1);
  });
