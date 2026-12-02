const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { spawn, execFileSync } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const { createRequire } = require('node:module');
const requireFromRootE2E = createRequire('D:/jarvis/tests/e2e/package.json');
const { chromium } = requireFromRootE2E('playwright-core');
const { until, stop, finish } = require('./windows-harness.cjs');

const src = path.resolve(__dirname, '../..');
const rootDir = path.resolve('D:/jarvis');
const output = path.resolve(rootDir, '.local/session-11b-work/evidence/native-e2e');
const base = 'http://127.0.0.1:18114';
const origin = 'http://127.0.0.1:8080';
const debug = 'http://127.0.0.1:19314';
const schema = 'session11b_' + randomUUID().replaceAll('-', '');
const java = path.join(process.env.JAVA_HOME, 'bin/java.exe');
const dbPassword = process.env.NEXA_TEST_DB_PASSWORD;
assert.ok(dbPassword, 'NEXA_TEST_DB_PASSWORD must be set for isolated QA PostgreSQL port 55452');

const env = {
  ...process.env,
  SPRING_DATASOURCE_URL: 'jdbc:postgresql://127.0.0.1:55452/jarvis?currentSchema=' + schema,
  SPRING_FLYWAY_SCHEMAS: schema,
  SPRING_DATASOURCE_USERNAME: 'jarvis',
  SPRING_DATASOURCE_PASSWORD: dbPassword,
  QWEN_ENABLED: 'false',
  QWEN_API_KEY: '',
  QWEN_TTS_API_KEY: '',
  GEMINI_API_KEY: '',
  GOOGLE_API_KEY: '',
};

fs.mkdirSync(output, { recursive: true });

function run(bin, args, where, environment, name) {
  const fd = fs.openSync(path.join(output, name + '.log'), 'w');
  try {
    return spawn(bin, args, { cwd: where, env: environment, windowsHide: true, stdio: ['ignore', fd, fd] });
  } finally {
    fs.closeSync(fd);
  }
}

function start(jar, name) {
  return run(java, ['-jar', jar, '--server.port=18114'], src, env, name);
}

async function healthy(child) {
  await until(
    async () => {
      assert.equal(child.exitCode, null, 'Server exited before healthy');
      return (await fetch(base + '/api/v1/health').catch(() => null))?.ok;
    },
    'isolated backend health',
    60000,
  );
}

async function runAll() {
  let server;
  let app;
  let cdp;
  const externalRequests = [];
  const metrics = {
    capturedAt: new Date().toISOString(),
    schema,
    realEndToEndStates: [],
    fixtureDrivenStates: [],
    workspacePreservation: {},
    ambientStates: {},
    transparentAlphaCheck: null,
    reducedMotionCheck: null,
    hiddenPauseCheck: null,
    themeChecks: [],
    externalRequests: [],
  };

  try {
    for (const url of [base, origin, debug]) {
      const occupied = await fetch(url, { signal: AbortSignal.timeout(1000) }).then(() => true, () => false);
      assert.equal(occupied, false, 'Port already occupied: ' + url);
    }

    // Start V14 backend on isolated QA schema
    server = start(path.join(src, 'jarvis-server/target/jarvis-server-0.0.1.jar'), 'v14-server');
    await healthy(server);

    const apiReq = await requireFromRootE2E('playwright-core').request.newContext();
    const credentials = { username: 'session11b-qa', password: randomUUID() };
    const csrf = await (await apiReq.get(base + '/api/v1/auth/csrf')).json();
    const setupRes = await apiReq.post(base + '/api/v1/setup/owner', {
      data: credentials,
      headers: { [csrf.headerName]: csrf.token },
    });
    assert.equal(setupRes.status(), 201);
    await apiReq.dispose();

    const fixture = fs.mkdtempSync(path.join(output, 'desktop-'));
    fs.mkdirSync(path.join(fixture, 'scripts'));
    fs.writeFileSync(
      path.join(fixture, 'scripts/start-dev.ps1'),
      'param([switch]$Desktop,[switch]$NoBrowser)\r\nif ((Invoke-RestMethod "' + base + '/api/v1/health" -TimeoutSec 3).status -ne "UP") { exit 1 }\r\nexit 0',
    );

    const launchStart = Date.now();
    app = run(
      path.join(src, 'jarvis-desktop/src-tauri/target/release/JARVIS.exe'),
      [],
      fixture,
      {
        ...env,
        JARVIS_DESKTOP_ROOT: fixture,
        JARVIS_DESKTOP_API_PORT: '18114',
        JARVIS_DESKTOP_PREFS_DIR: fixture,
        WEBVIEW2_USER_DATA_FOLDER: path.join(fixture, 'webview'),
        WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS: '--remote-debugging-port=' + debug.split(':').pop(),
      },
      'desktop',
    );

    await until(async () => (await fetch(debug + '/json/version').catch(() => null))?.ok, 'WebView2 CDP', 30000);
    cdp = await chromium.connectOverCDP(debug);
    const context = cdp.contexts()[0];

    await context.route('**/*', (route) => {
      const url = route.request().url();
      if ((url.startsWith('http://') || url.startsWith('https://')) && !url.startsWith('http://127.0.0.1:')) {
        externalRequests.push(url);
        return route.abort();
      }
      return route.continue();
    });

    await until(
      () => context.pages().some((p) => p.url().startsWith(origin) && !p.url().includes('/ambient')),
      'Workspace page navigation',
      15000,
    );
    const mainPage = context.pages().find((p) => p.url().startsWith(origin) && !p.url().includes('/ambient'));
    await until(async () => (await context.request.get(origin + '/api/v1/health')).status() === 200, 'native gateway ready', 25000);
    metrics.desktopReadyMs = Date.now() - launchStart;

    // 1. Real Login + Empty Workspace verification (confirm Workspace preserved unchanged)
    await mainPage.setViewportSize({ width: 1280, height: 720 });
    await mainPage.goto(origin + '/login');
    await mainPage.locator('input[autocomplete="username"]').fill(credentials.username);
    await mainPage.locator('input[autocomplete="current-password"]').fill(credentials.password);
    await mainPage.locator('button[type="submit"]').click();
    await mainPage.waitForURL((u) => u.pathname !== '/login', { timeout: 15000 });
    await mainPage.locator('.empty-void').waitFor({ timeout: 10000 });
    await mainPage.evaluate(() => document.fonts.ready);

    const wsHome = await mainPage.evaluate(() => ({
      silkCount: document.querySelectorAll('nexa-silk-entity svg').length,
      chibiCount: document.querySelectorAll('nexa-chibi-avatar').length,
      sidebarCount: document.querySelectorAll('.nx-sidebar').length,
      hasConnIndicator: document.querySelectorAll('.conn-indicator, .rail-conn').length >= 1,
      headerBtns: document.querySelectorAll('.sentient-header button, .sentient-header a').length,
      emptyItems: document.querySelectorAll('.empty-inner > *').length,
      scrollWidth: document.documentElement.scrollWidth,
      innerWidth: window.innerWidth,
    }));
    assert.equal(wsHome.silkCount >= 2, true, 'Workspace must keep Silk Entity in sidebar and empty void');
    assert.equal(wsHome.chibiCount, 0, 'Workspace must NOT contain Chibi avatar');
    assert.equal(wsHome.sidebarCount, 1, 'Workspace must render left sidebar shell');
    assert.equal(wsHome.hasConnIndicator, true, 'Sidebar must show connection indicator');
    assert.equal(wsHome.headerBtns, 3);
    assert.equal(wsHome.emptyItems, 3);
    assert.ok(wsHome.scrollWidth <= wsHome.innerWidth);
    metrics.workspacePreservation = wsHome;
    metrics.realEndToEndStates.push('login', 'workspace_empty');
    await mainPage.screenshot({ path: path.join(output, 'workspace-home.png') });
    console.log('CHECK_1_WORKSPACE_PRESERVED_PASS', JSON.stringify(wsHome));

    // 2. Open real Native Ambient Window via /_desktop/window?mode=voice (stays at / in Workspace)
    const token = await mainPage.evaluate(async () => (await fetch('/_desktop/version')).headers.get('x-jarvis-desktop-token'));
    assert.ok(token);
    const voiceOpenStatus = await mainPage.evaluate(async (tok) => {
      const r = await fetch('/_desktop/window?mode=voice', { method: 'POST', headers: { 'X-Jarvis-Desktop-Token': tok } });
      return r.status;
    }, token);
    assert.equal(voiceOpenStatus, 200);

    await until(() => context.pages().some((p) => p.url().includes('/ambient')), 'native Ambient WebView', 15000);
    const ambientPage = context.pages().find((p) => p !== mainPage && p.url().includes('/ambient'));
    await ambientPage.waitForSelector('nexa-ambient nexa-chibi-avatar img.chibi-img', { timeout: 12000 });
    await ambientPage.evaluate(() => document.fonts.ready);

    // Real E2E initial Ambient state (real backend running with 0 Agent devices -> offline)
    let lastRealCheck = null;
    await until(async () => {
      lastRealCheck = await ambientPage.evaluate(() => {
        const img = document.querySelector('nexa-chibi-avatar img.chibi-img');
        const st = document.querySelector('[data-ambient-state]')?.getAttribute('data-ambient-state');
        return {
          complete: img?.complete ?? false,
          nw: img?.naturalWidth ?? 0,
          nh: img?.naturalHeight ?? 0,
          st,
          url: location.href,
        };
      });
      return Boolean(lastRealCheck.complete && lastRealCheck.nw === 1024 && lastRealCheck.nh === 1024 && lastRealCheck.st === 'offline');
    }, 'Chibi WebP/PNG decoded 1024x1024 and real state offline in WebView2', 12000).catch((e) => {
      throw new Error(e.message + ' debug=' + JSON.stringify(lastRealCheck));
    });

    metrics.realEndToEndStates.push('ambient_native_offline');
    await ambientPage.screenshot({ path: path.join(output, 'ambient-11-offline-real.png') });

    // Verify true transparency on Ambient transparent background (corner & stage pixels outside card/chibi)
    const alphaBytes = await ambientPage.screenshot({ omitBackground: true });
    fs.writeFileSync(path.join(output, 'ambient-alpha-sample.png'), alphaBytes);
    const alphaCheck = await mainPage.evaluate(async (b64) => {
      const img = new Image();
      img.src = 'data:image/png;base64,' + b64;
      await img.decode();
      const canvas = document.createElement('canvas');
      canvas.width = img.naturalWidth;
      canvas.height = img.naturalHeight;
      const ctx = canvas.getContext('2d');
      ctx.drawImage(img, 0, 0);
      const tl = ctx.getImageData(2, 2, 1, 1).data;
      const tr = ctx.getImageData(img.naturalWidth - 3, 2, 1, 1).data;
      return { width: img.naturalWidth, height: img.naturalHeight, topLeftRgba: Array.from(tl), topRightRgba: Array.from(tr) };
    }, alphaBytes.toString('base64'));
    assert.equal(alphaCheck.topLeftRgba[3], 0, 'Top-left Ambient window corner must be genuinely transparent');
    metrics.transparentAlphaCheck = alphaCheck;
    console.log('CHECK_2_REAL_NATIVE_AMBIENT_AND_ALPHA_PASS', JSON.stringify(alphaCheck));

    // 3. Inject isolated SSE/REST mocks at Ambient WebView boundary to test ALL state presentations
    await ambientPage.addInitScript(() => {
      const OrigES = window.EventSource;
      window.__nexaSseInstances = [];
      window.__nexaEmitSse = (type, payload) => {
        for (const inst of window.__nexaSseInstances) {
          if (inst.__closed) continue;
          inst.dispatchEvent(new MessageEvent(type, { data: typeof payload === 'string' ? payload : JSON.stringify(payload) }));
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
          setInterval(() => {
            if (!target.__closed) target.dispatchEvent(new MessageEvent('stream.keepalive', { data: '{}' }));
          }, 3000);
          return target;
        }
        return new OrigES(url, opts);
      };
    });

    const convId = '11111111-1111-4111-8111-111111111111';
    const turnId1 = '22222222-2222-4222-8222-222222222222';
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
      provider: 'gemini',
      model: 'gemini-3.5-flash-lite',
      actualModel: 'gemini-3.5-flash-lite',
      status: 'SUCCEEDED',
      errorCode: null,
      input: 'Kiểm tra âm lượng hiện tại',
      reply: 'Tôi đã kiểm tra loa hệ thống trên DESKTOP-MAIN, mức hiện tại là 35%.',
      toolResult: 'Âm lượng Windows là 35%.',
      tool: {
        id: '66666666-6666-4666-8666-666666666666',
        toolCode: 'set_system_volume',
        riskLevel: 'LOW',
        status: 'SUCCEEDED',
        deviceId: 'dev-1',
        deviceName: 'DESKTOP-MAIN',
        arguments: { percent: 35 },
        createdAt: new Date().toISOString(),
      },
      inputTokens: 32,
      outputTokens: 48,
    };

    const mockSseDevices = [{ id: 'dev-1', name: 'DESKTOP-MAIN', status: 'ONLINE', platform: 'Windows' }];
    let mockConvs = [];
    let mockMsgs = [];
    let mockSpeechJobs = [];
    let activeVoiceSessionId = 'voice-sess-1';
    let lastConsentMode = 'ASK';

    await ambientPage.unrouteAll();
    await ambientPage.route('**/api/v1/speech/catalog', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ configured: true, voices: [{ id: 'Cherry', name: 'Qwen Cherry' }] }) }),
    );
    await ambientPage.route('**/api/v1/devices/*/speech/settings', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ enabled: true, automatic: false, includeChat: false, voice: 'Cherry', speed: 1, volume: 80 }) }),
    );
    await ambientPage.route('**/api/v1/devices/*/speech/jobs', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockSpeechJobs) }),
    );
    await ambientPage.route('**/api/v1/conversations', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockConvs) }),
    );
    await ambientPage.route('**/api/v1/conversations/*/messages', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(mockMsgs) }),
    );
    await ambientPage.route('**/api/v1/ai/providers/status', (r) =>
      r.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          defaultModel: 'gemini-3.5-flash-lite',
          providers: [{ id: 'gemini', model: 'gemini-3.5-flash-lite', available: true }],
        }),
      }),
    );
    await ambientPage.route('**/api/v1/cloud-consents', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([{ provider: 'gemini', mode: lastConsentMode }]) }),
    );
    await ambientPage.route('**/api/v1/voice/devices/dev-1', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ enabled: true, background: false }) }),
    );
    await ambientPage.route('**/api/v1/voice/devices/dev-1/start', async (r) => {
      const body = r.request().postDataJSON();
      activeVoiceSessionId = body.id;
      return r.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          device: 'dev-1',
          id: activeVoiceSessionId,
          state: 'LISTENING',
          transcript: '',
          at: Date.now(),
        }),
      });
    });
    await ambientPage.route('**/api/v1/voice/devices/dev-1/cancel', (r) => r.fulfill({ status: 200, contentType: 'application/json', body: '{}' }));
    await ambientPage.route('**/api/v1/voice/devices/dev-1/submit', (r) =>
      r.fulfill({
        status: 202,
        contentType: 'application/json',
        body: JSON.stringify({
          conversation: convId,
          turn: { ...mockTurn1, status: 'RUNNING', reply: null, tool: null },
        }),
      }),
    );
    await ambientPage.route('**/api/v1/approvals/*/decision', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ request: { ...toolPendingObj, status: 'SUCCEEDED' } }) }),
    );

    async function assertAndCapture(stateKey, fileName, setupFn) {
      await setupFn();
      await until(
        async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === stateKey,
        `Ambient state ${stateKey}`,
        8000,
      );
      await new Promise((r) => setTimeout(r, 220));
      const check = await ambientPage.evaluate(() => {
        const avatar = document.querySelector('nexa-chibi-avatar');
        const img = document.querySelector('nexa-chibi-avatar img.chibi-img');
        const stage = document.querySelector('nexa-chibi-avatar .chibi-stage');
        const surface = document.querySelector('.companion-surface');
        const aRect = avatar ? avatar.getBoundingClientRect() : null;
        const sRect = surface ? surface.getBoundingClientRect() : null;
        const aStyle = avatar ? getComputedStyle(avatar) : null;
        const sStyle = surface ? getComputedStyle(surface) : null;
        const textOverflow = surface ? surface.scrollWidth > surface.clientWidth + 2 || surface.scrollHeight > surface.clientHeight + 2 : false;
        const bgMatch = sStyle?.backgroundColor?.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);
        const surfaceAlpha = bgMatch ? (bgMatch[4] !== undefined ? Number(bgMatch[4]) : 1) : 0;
        const headCloseBtns = document.querySelectorAll('.head-actions button[aria-label="Đóng Ambient"]').length;
        const dupFooterClose = Array.from(document.querySelectorAll('.companion-surface .surface-body button')).filter((b) => (b.textContent || '').trim() === 'Đóng').length;
        return {
          state: document.querySelector('[data-ambient-state]')?.getAttribute('data-ambient-state'),
          phase: document.querySelector('[data-assistant-phase]')?.getAttribute('data-assistant-phase'),
          avatarState: stage?.getAttribute('data-chibi-state'),
          avatarPaused: stage?.getAttribute('data-paused'),
          innerWidth: window.innerWidth,
          innerHeight: window.innerHeight,
          imgNaturalWidth: img ? img.naturalWidth : 0,
          imgNaturalHeight: img ? img.naturalHeight : 0,
          avatarBg: aStyle?.backgroundColor ?? null,
          avatarBorderW: aStyle?.borderWidth ?? null,
          avatarBorderRadius: aStyle?.borderRadius ?? null,
          surfaceBg: sStyle?.backgroundColor ?? null,
          surfaceAlpha,
          headCloseBtns,
          dupFooterClose,
          gapPx: aRect && sRect ? Math.round(sRect.left - aRect.right) : null,
          avatarRect: aRect ? { x: Math.round(aRect.left), y: Math.round(aRect.top), right: Math.round(aRect.right), bottom: Math.round(aRect.bottom), w: Math.round(aRect.width), h: Math.round(aRect.height) } : null,
          surfaceRect: sRect ? { x: Math.round(sRect.left), y: Math.round(sRect.top), w: Math.round(sRect.width), h: Math.round(sRect.height) } : null,
          textOverflow,
          stageChildren: document.querySelectorAll('.ambient-stage > *').length,
        };
      });
      assert.equal(check.stageChildren, 2, 'Ambient stage must stay minimal with 2 components (Chibi + Surface)');
      assert.equal(check.imgNaturalWidth, 1024);
      assert.equal(check.imgNaturalHeight, 1024);
      assert.equal(check.avatarBg, 'rgba(0, 0, 0, 0)', 'Avatar must NOT have opaque card background');
      assert.equal(check.avatarBorderW, '0px', 'Avatar must NOT have rectangular border');
      assert.equal(check.avatarRect.h, 146, 'Polished Chibi avatar height must be 146px (+17.7%)');
      assert.ok(check.surfaceAlpha >= 0.95, `Surface opacity must be >= 0.95 for busy wallpaper legibility, got ${check.surfaceAlpha}`);
      assert.equal(check.headCloseBtns, 1, `Expected single close button in header for ${stateKey}`);
      assert.equal(check.dupFooterClose, 0, `Duplicate footer close button detected in ${stateKey}`);
      if (['idle', 'listening', 'thinking', 'executing', 'speaking', 'cancelled', 'offline', 'error'].includes(stateKey)) {
        assert.ok(check.surfaceRect.h < check.avatarRect.h, `Expected compact content-driven panel height < Chibi height in ${stateKey}: ${check.surfaceRect.h} vs ${check.avatarRect.h}`);
      }
      assert.ok(check.avatarRect.y >= -2 && check.avatarRect.bottom <= check.innerHeight + 2, `Chibi clipped vertically in ${stateKey}: ${JSON.stringify(check.avatarRect)} vs ${check.innerHeight}`);
      assert.ok(check.avatarRect.x >= 0 && check.avatarRect.right <= check.innerWidth, `Chibi clipped horizontally in ${stateKey}`);
      assert.equal(check.textOverflow, false, `Text overflow detected inside companion surface for ${stateKey}`);
      metrics.fixtureDrivenStates.push(stateKey);
      metrics.ambientStates[stateKey] = check;
      if (fileName) {
        await ambientPage.screenshot({ path: path.join(output, fileName), omitBackground: true });
      }
      return check;
    }

    // State 1: Idle (reload Ambient so initScript SSE intercepts cleanly)
    await ambientPage.reload();
    await ambientPage.waitForSelector('nexa-ambient [data-ambient-state]');
    await until(
      () => ambientPage.evaluate(() => Array.isArray(window.__nexaSseInstances) && window.__nexaSseInstances.length > 0),
      'Ambient SSE instance created',
      8000,
    );
    await assertAndCapture('idle', 'ambient-01-idle.png', async () => {
      await ambientPage.evaluate((devs) => {
        window.__nexaEmitSse('agent.status', devs);
        window.__nexaEmitSse('tool.status', []);
      }, mockSseDevices);
    });

    // Check subtle backdrop-wallpaper overlay preview in Chrome page using real runtime WebP + CSS glass surface
    // State 2: Listening (real mic button click + partial transcript)
    await assertAndCapture('listening', 'ambient-02-listening.png', async () => {
      await ambientPage.locator('.idle-trigger').click();
      await until(
        async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'listening',
        'listening state',
        5000,
      );
      await ambientPage.evaluate((sid) => {
        window.__nexaEmitSse('voice.status', [
          { device: 'dev-1', id: sid, state: 'PARTIAL', transcript: 'Mở Brave và phát video mới nhất của Sơn Tùng', at: Date.now() },
        ]);
      }, activeVoiceSessionId);
    });

    // State 3: Cloud Consent (FINAL transcript triggers voice.pending() without auto-sending)
    await assertAndCapture('cloud_consent', 'ambient-03-cloud-consent.png', async () => {
      await ambientPage.evaluate((sid) => {
        window.__nexaEmitSse('voice.status', [
          { device: 'dev-1', id: sid, state: 'FINAL', transcript: 'Mở Brave và phát video mới nhất của Sơn Tùng', at: Date.now() },
        ]);
      }, activeVoiceSessionId);
    });

    // State 4: Cancelled (click Hủy on Cloud Consent -> cancelled)
    await assertAndCapture('cancelled', 'ambient-12-cancelled.png', async () => {
      await ambientPage.locator('.companion-surface button:has-text("Hủy")').click();
    });
    // Click header close X -> native Ambient hides (effectiveState === 'hidden' & avatar paused) -> reopen via mode=voice -> back to 'idle'
    await ambientPage.locator('.head-actions button[aria-label="Đóng Ambient"]').click();
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'hidden',
      'Ambient hidden on Đóng',
      5000,
    );
    await mainPage.evaluate(async (tok) => {
      await fetch('/_desktop/window?mode=voice', { method: 'POST', headers: { 'X-Jarvis-Desktop-Token': tok } });
    }, token);
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'idle',
      'Ambient reopened to idle',
      5000,
    );
    await ambientPage.locator('.idle-trigger').click();
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'listening',
      'listening reactivated on Ambient',
      5000,
    );
    await ambientPage.evaluate((sid) => {
      window.__nexaEmitSse('voice.status', [
        { device: 'dev-1', id: sid, state: 'FINAL', transcript: 'Bật loa mức 35%', at: Date.now() },
      ]);
    }, activeVoiceSessionId);
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) === 'cloud_consent',
      'cloud_consent before submit',
      5000,
    );
    await ambientPage.locator('.companion-surface button:has-text("Đồng ý gửi Cloud AI")').click();
    await until(
      async () => (await ambientPage.locator('[data-ambient-state]').getAttribute('data-ambient-state')) !== 'cloud_consent',
      'cloud consent confirmed',
      5000,
    );

    // State 5: Waiting Approval
    await assertAndCapture('waiting_approval', 'ambient-06-approval.png', async () => {
      await ambientPage.evaluate((tools) => window.__nexaEmitSse('tool.status', tools), [toolPendingObj]);
    });

    // State 6: Executing
    await assertAndCapture('executing', 'ambient-05-executing.png', async () => {
      await ambientPage.evaluate((tools) => window.__nexaEmitSse('tool.status', tools), [{ ...toolPendingObj, status: 'RUNNING' }]);
    });

    // State 7: Thinking
    mockConvs = [{ id: convId, title: 'Chibi ambient check', updatedAt: new Date().toISOString() }];
    mockMsgs = [{ ...mockTurn1, status: 'RUNNING', reply: null, tool: null }];
    await assertAndCapture('thinking', 'ambient-04-thinking.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('tool.status', []);
        window.__nexaEmitSse('chat.status', {});
      });
    });

    // State 8: Speaking
    mockMsgs = [mockTurn1];
    mockSpeechJobs = [{ id: 'sp-1', deviceId: 'dev-1', turnId: turnId1, phase: 'SPEAKING', status: 'SPEAKING', errorCode: null, apiCalls: 1, characters: 96 }];
    await assertAndCapture('speaking', 'ambient-07-speaking.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('chat.status', {});
        window.__nexaEmitSse('speech.status', {});
      });
    });

    // State 9: Completion
    mockSpeechJobs = [];
    await assertAndCapture('completion', 'ambient-08-completed.png', async () => {
      await ambientPage.evaluate(() => window.__nexaEmitSse('speech.status', {}));
    });

    // State 10: Partial Success
    mockMsgs = [{ ...mockTurn1, errorCode: 'PLAYBACK_NOT_VERIFIED', toolResult: 'Đã mở video nhưng chưa xác minh được video đang phát.' }];
    await assertAndCapture('partial', 'ambient-09-partial.png', async () => {
      await ambientPage.evaluate(() => window.__nexaEmitSse('chat.status', {}));
    });

    // State 11: Error
    mockMsgs = [];
    mockConvs = [];
    mockSpeechJobs = [{ id: 'sp-fail', deviceId: 'dev-1', turnId: null, phase: 'FAILED', status: 'FAILED', errorCode: 'TTS_TIMEOUT', apiCalls: 1, characters: 0 }];
    await assertAndCapture('error', 'ambient-10-error.png', async () => {
      await ambientPage.evaluate(() => {
        window.__nexaEmitSse('chat.status', {});
        window.__nexaEmitSse('speech.status', {});
      });
    });

    // Test Reduced Motion + Hidden pause (verify animation pauses cleanly)
    mockSpeechJobs = [];
    await ambientPage.evaluate(() => {
      localStorage.setItem('nexa.sentient.motion', 'reduced');
      window.dispatchEvent(new StorageEvent('storage', { key: 'nexa.sentient.motion', newValue: 'reduced' }));
    });
    await new Promise((r) => setTimeout(r, 150));
    const reducedCheck = await ambientPage.evaluate(() => {
      const stage = document.querySelector('nexa-chibi-avatar .chibi-stage');
      const sprite = document.querySelector('nexa-chibi-avatar .chibi-sprite');
      return {
        pausedAttr: stage?.getAttribute('data-paused'),
        animationName: sprite ? getComputedStyle(sprite).animationName : null,
      };
    });
    assert.equal(reducedCheck.pausedAttr, 'true');
    assert.equal(reducedCheck.animationName, 'none');
    metrics.reducedMotionCheck = reducedCheck;

    // Test Hidden window pause event (nexa-window-visibility = false)
    await ambientPage.evaluate(() => {
      localStorage.setItem('nexa.sentient.motion', 'auto');
      window.dispatchEvent(new StorageEvent('storage', { key: 'nexa.sentient.motion', newValue: 'auto' }));
      window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: false }));
    });
    await new Promise((r) => setTimeout(r, 150));
    const hiddenCheck = await ambientPage.evaluate(() => {
      const stage = document.querySelector('nexa-chibi-avatar .chibi-stage');
      const sprite = document.querySelector('nexa-chibi-avatar .chibi-sprite');
      return {
        ambientState: document.querySelector('[data-ambient-state]')?.getAttribute('data-ambient-state'),
        pausedAttr: stage?.getAttribute('data-paused'),
        animationName: sprite ? getComputedStyle(sprite).animationName : null,
      };
    });
    assert.equal(hiddenCheck.pausedAttr, 'true');
    assert.equal(hiddenCheck.animationName, 'none');
    metrics.hiddenPauseCheck = hiddenCheck;

    // Restore visibility & verify 3 themes
    await ambientPage.evaluate(() => window.dispatchEvent(new CustomEvent('nexa-window-visibility', { detail: true })));
    for (const theme of ['ethereal', 'humanized', 'monochrome']) {
      await ambientPage.evaluate((th) => {
        localStorage.setItem('nexa.sentient.theme', th);
        window.dispatchEvent(new StorageEvent('storage', { key: 'nexa.sentient.theme', newValue: th }));
      }, theme);
      await new Promise((r) => setTimeout(r, 120));
      const applied = await ambientPage.evaluate(() => document.documentElement.dataset.theme);
      assert.equal(applied, theme);
      metrics.themeChecks.push(theme);
    }

    assert.equal(externalRequests.length, 0, 'External requests forbidden: ' + externalRequests.join(', '));
    metrics.externalRequests = externalRequests;

    // Composite real transparent WebView2 captures over Bright, Dark, and Busy desktop wallpapers
    const wallpaperShots = [
      { key: 'idle', label: 'Bright Daylight Wallpaper · Idle', file: 'ambient-01-idle.png', bg: 'bright' },
      { key: 'listening', label: 'Dark Obsidian Wallpaper · Listening', file: 'ambient-02-listening.png', bg: 'dark' },
      { key: 'error', label: 'Visually Busy Wallpaper · Error State', file: 'ambient-10-error.png', bg: 'busy' },
      { key: 'approval', label: 'Visually Busy Wallpaper · Tool Approval', file: 'ambient-06-approval.png', bg: 'busy' },
    ].map((s) => ({
      ...s,
      dataUrl: 'data:image/png;base64,' + fs.readFileSync(path.join(output, s.file)).toString('base64'),
    }));
    const plateB64 = await mainPage.evaluate(async (shots) => {
      const cols = 2;
      const cellW = 580;
      const cellH = 300;
      const canvas = document.createElement('canvas');
      canvas.width = cellW * cols;
      canvas.height = cellH * Math.ceil(shots.length / cols);
      const ctx = canvas.getContext('2d');
      for (let idx = 0; idx < shots.length; idx++) {
        const s = shots[idx];
        const ox = (idx % cols) * cellW;
        const oy = Math.floor(idx / cols) * cellH;
        ctx.save();
        ctx.beginPath();
        ctx.rect(ox, oy, cellW, cellH);
        ctx.clip();
        if (s.bg === 'bright') {
          const g = ctx.createLinearGradient(ox, oy, ox + cellW, oy + cellH);
          g.addColorStop(0, '#f4efe6');
          g.addColorStop(0.55, '#dbeafe');
          g.addColorStop(1, '#fef3c7');
          ctx.fillStyle = g;
          ctx.fillRect(ox, oy, cellW, cellH);
          ctx.fillStyle = 'rgba(255,255,255,0.72)';
          ctx.fillRect(ox + 28, oy + 46, cellW - 56, cellH - 72);
          ctx.fillStyle = '#334155';
          ctx.font = '13px monospace';
          ctx.fillText('Document.docx — Bright Daylight UI behind Ambient', ox + 44, oy + 82);
        } else if (s.bg === 'dark') {
          const g = ctx.createLinearGradient(ox, oy, ox + cellW, oy + cellH);
          g.addColorStop(0, '#0a0b0e');
          g.addColorStop(1, '#181a24');
          ctx.fillStyle = g;
          ctx.fillRect(ox, oy, cellW, cellH);
        } else {
          const g = ctx.createLinearGradient(ox, oy, ox + cellW, oy + cellH);
          g.addColorStop(0, '#1e3a8a');
          g.addColorStop(0.4, '#db2777');
          g.addColorStop(0.75, '#f59e0b');
          g.addColorStop(1, '#10b981');
          ctx.fillStyle = g;
          ctx.fillRect(ox, oy, cellW, cellH);
          for (let i = 0; i < 16; i++) {
            ctx.fillStyle = i % 2 === 0 ? 'rgba(255,255,255,0.22)' : 'rgba(15,23,42,0.28)';
            ctx.fillRect(ox + ((i * 53) % cellW), oy + ((i * 29) % cellH), 110, 44);
          }
          ctx.fillStyle = 'rgba(255,255,255,0.85)';
          ctx.font = 'bold 12px monospace';
          for (let r = 0; r < 8; r++) {
            ctx.fillText('const busyWallpaper = { contrast: "HIGH", grid: ' + r + ' };', ox + 20, oy + 58 + r * 28);
          }
        }
        ctx.fillStyle = s.bg === 'bright' ? '#0f172a' : '#f8fafc';
        ctx.font = 'bold 13px sans-serif';
        ctx.fillText(s.label, ox + 16, oy + 26);

        const img = new Image();
        img.src = s.dataUrl;
        await img.decode();
        const drawW = Math.min(cellW - 40, img.naturalWidth);
        const drawH = Math.round(img.naturalHeight * (drawW / img.naturalWidth));
        const dx = ox + Math.round((cellW - drawW) / 2);
        const dy = oy + cellH - drawH - 22;
        ctx.drawImage(img, dx, dy, drawW, drawH);
        ctx.strokeStyle = s.bg === 'bright' ? '#cbd5e1' : '#334155';
        ctx.strokeRect(ox + 0.5, oy + 0.5, cellW - 1, cellH - 1);
        ctx.restore();
      }
      return canvas.toDataURL('image/png').split(',')[1];
    }, wallpaperShots);
    fs.writeFileSync(path.join(output, 'ambient-3-wallpapers.png'), Buffer.from(plateB64, 'base64'));

    // Sample native process memory/CPU across active idle vs hidden Ambient
    const sampleProc = () => {
      try {
        const out = execFileSync(
          'powershell.exe',
          [
            '-NoProfile',
            '-Command',
            `$pids = Get-CimInstance Win32_Process | Where-Object { $_.ProcessId -eq ${app.pid} -or $_.ParentProcessId -eq ${app.pid} } | Select-Object -ExpandProperty ProcessId; Get-Process -Id $pids -ErrorAction SilentlyContinue | Measure-Object -Property WorkingSet64,CPU -Sum | ConvertTo-Json -Compress`,
          ],
          { encoding: 'utf8' },
        );
        return JSON.parse(out || '[]');
      } catch {
        return null;
      }
    };
    const activeSample = sampleProc();
    await mainPage.evaluate(async (tok) => {
      await fetch('/_desktop/window?mode=ambient-hide', { method: 'POST', headers: { 'X-Jarvis-Desktop-Token': tok } });
    }, token);
    await new Promise((r) => setTimeout(r, 350));
    const hiddenSample = sampleProc();
    metrics.nativeResourceSample = { activeSample, hiddenSample };

    fs.writeFileSync(path.join(output, 'metrics.json'), JSON.stringify(metrics, null, 2));
    console.log('SESSION_11B_CHIBI_NATIVE_VERIFICATION_PASS');
  } finally {
    if (cdp) await cdp.close().catch(() => {});
    await stop(app);
    await stop(server);
    try {
      const psqlBin = fs.existsSync('C:\\Program Files\\PostgreSQL\\16\\bin\\psql.exe')
        ? 'C:\\Program Files\\PostgreSQL\\16\\bin\\psql.exe'
        : 'psql';
      const dropSql = `DROP SCHEMA IF EXISTS "${schema}" CASCADE;`;
      execFileSync(
        psqlBin,
        ['-h', '127.0.0.1', '-p', '55452', '-U', 'jarvis', '-d', 'jarvis', '-Atc', dropSql],
        { env: { ...process.env, PGPASSWORD: dbPassword }, stdio: 'ignore' },
      );
    } catch {
      // Best-effort cleanup
    }
    console.log('SCHEMA_CLEANED', schema);
  }
}

runAll()
  .then(() => finish(0))
  .catch((err) => {
    console.error(err);
    finish(1);
  });
