import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  buildApprovalQueue,
  buildComposerStatus,
  buildTrustConfirmationText,
  canTrustApproval,
  describeApprovalIntent,
  formatApprovalCountdown,
  selectApprovalQueueState,
  stepApprovalSelection,
  type ApprovalRequestLike,
} from '../chat/approval-dock-model.ts';
import {
  resolveConsentDecision,
  resolveSendFailureTransition,
  type PendingSendEntry,
} from '../chat/transcript-model.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../..');

function makeReq(overrides: Partial<ApprovalRequestLike> & { readonly id: string }): ApprovalRequestLike {
  return {
    toolCode: 'open_application',
    status: 'PENDING_APPROVAL',
    riskLevel: 'LOW',
    deviceName: 'DESKTOP-MAIN',
    createdAt: '2026-12-01T12:00:00.000Z',
    arguments: {},
    approval: {
      id: `appr-${overrides.id}`,
      status: 'PENDING',
      expiresAt: '2026-12-01T12:05:00.000Z',
    },
    ...overrides,
  };
}

test('buildApprovalQueue filters PENDING_APPROVAL, excludes locally decided items, sorts by expiresAt, and advances cleanly', () => {
  const history: ApprovalRequestLike[] = [
    makeReq({
      id: 'done-1',
      status: 'SUCCEEDED',
      approval: { id: 'a0', expiresAt: '2026-12-01T12:01:00.000Z' },
    }),
    makeReq({
      id: 'req-later',
      createdAt: '2026-12-01T12:00:01.000Z',
      approval: { id: 'a2', expiresAt: '2026-12-01T12:04:00.000Z' },
    }),
    makeReq({
      id: 'req-no-exp',
      createdAt: '2026-12-01T11:59:00.000Z',
      approval: { id: 'a3', expiresAt: null },
    }),
    makeReq({
      id: 'req-soon',
      createdAt: '2026-12-01T12:00:05.000Z',
      approval: { id: 'a1', expiresAt: '2026-12-01T12:02:00.000Z' },
    }),
  ];

  const queue = buildApprovalQueue(history);
  assert.deepEqual(
    queue.map((r) => r.id),
    ['req-soon', 'req-later', 'req-no-exp'],
  );

  const selectedSecond = selectApprovalQueueState(queue, 'req-later');
  assert.equal(selectedSecond.count, 3);
  assert.equal(selectedSecond.activeIndex, 1);
  assert.equal(selectedSecond.activeItem?.id, 'req-later');
  assert.equal(selectedSecond.hasMultiple, true);

  assert.equal(stepApprovalSelection(queue, 'req-soon', 1), 'req-later');
  assert.equal(stepApprovalSelection(queue, 'req-no-exp', 1), 'req-soon');
  assert.equal(stepApprovalSelection(queue, 'req-soon', -1), 'req-no-exp');
  assert.equal(stepApprovalSelection([], null, 1), null);

  // Optimistically remove decided req-soon -> selection resets to next remaining item
  const afterDecide = buildApprovalQueue(history, new Set(['req-soon']));
  assert.deepEqual(
    afterDecide.map((r) => r.id),
    ['req-later', 'req-no-exp'],
  );
  const fallbackState = selectApprovalQueueState(afterDecide, 'req-soon');
  assert.equal(fallbackState.activeIndex, 0);
  assert.equal(fallbackState.activeItem?.id, 'req-later');

  const emptyState = selectApprovalQueueState([], 'req-later');
  assert.equal(emptyState.count, 0);
  assert.equal(emptyState.activeIndex, -1);
  assert.equal(emptyState.activeItem, null);
  assert.equal(emptyState.hasMultiple, false);
});

test('formatApprovalCountdown formats minutes, seconds, urgent (<15s), expired, and missing deadlines accurately', () => {
  const base = Date.parse('2026-12-01T12:00:00.000Z');

  assert.deepEqual(formatApprovalCountdown(null, base), {
    remainingMs: null,
    expired: false,
    urgent: false,
    label: null,
  });
  assert.deepEqual(formatApprovalCountdown('not-a-date', base), {
    remainingMs: null,
    expired: false,
    urgent: false,
    label: null,
  });

  const twoMinFive = formatApprovalCountdown(new Date(base + 125_000).toISOString(), base);
  assert.equal(twoMinFive.label, 'Còn 2 phút 05 giây');
  assert.equal(twoMinFive.urgent, false);
  assert.equal(twoMinFive.expired, false);

  const exactMin = formatApprovalCountdown(new Date(base + 120_000).toISOString(), base);
  assert.equal(exactMin.label, 'Còn 2 phút');
  assert.equal(exactMin.urgent, false);

  const fortyFive = formatApprovalCountdown(new Date(base + 45_000).toISOString(), base);
  assert.equal(fortyFive.label, 'Còn 45 giây');
  assert.equal(fortyFive.urgent, false);

  const urgent = formatApprovalCountdown(new Date(base + 14_200).toISOString(), base);
  assert.equal(urgent.label, 'Còn 15 giây');
  assert.equal(urgent.urgent, true);
  assert.equal(urgent.expired, false);

  const expired = formatApprovalCountdown(new Date(base - 1_000).toISOString(), base);
  assert.equal(expired.label, 'Đã hết hạn');
  assert.equal(expired.urgent, true);
  assert.equal(expired.expired, true);
});

test('describeApprovalIntent produces readable Vietnamese explanations without raw toolCode leaks', () => {
  const ytVideo = describeApprovalIntent(
    makeReq({
      id: 'yt1',
      toolCode: 'browser_open_in',
      arguments: {
        mode: 'normal',
        browser: 'brave',
        url: 'https://www.youtube.com/watch?v=jfKfPfyJRdk',
      },
    }),
    { videoTitle: 'Lofi Chill Mix' },
  );
  assert.equal(ytVideo, 'NEXA muốn mở video “Lofi Chill Mix” trong Brave.');
  assert.equal(ytVideo.includes('browser_open_in'), false);

  const ytSearch = describeApprovalIntent(
    makeReq({
      id: 'yts',
      toolCode: 'browser_open_in',
      arguments: {
        mode: 'normal',
        browser: 'edge',
        url: 'https://www.youtube.com/results?search_query=nhac+chill',
      },
    }),
  );
  assert.equal(ytSearch, 'NEXA muốn tìm “nhac chill” trên YouTube trong Edge.');

  const managed = describeApprovalIntent(
    makeReq({
      id: 'mg1',
      toolCode: 'browser_open_in',
      arguments: { mode: 'managed', browser: 'chrome', url: 'https://example.com' },
    }),
  );
  assert.match(managed, /phiên điều khiển riêng/);

  const app = describeApprovalIntent(
    makeReq({
      id: 'app1',
      toolCode: 'open_application',
      application: { name: 'Notepad', target: 'notepad.exe' },
    }),
  );
  assert.equal(app, 'NEXA muốn mở ứng dụng Notepad trên máy tính của bạn.');

  const vol = describeApprovalIntent(
    makeReq({
      id: 'vol1',
      toolCode: 'set_system_volume',
      arguments: { percent: 35 },
    }),
  );
  assert.equal(vol, 'NEXA muốn đặt âm lượng hệ thống thành 35%.');

  const unknown = describeApprovalIntent(
    makeReq({
      id: 'unk1',
      toolCode: 'raw_snake_case_tool',
    }),
  );
  assert.equal(unknown.includes('raw_snake_case_tool'), false);
  assert.match(unknown, /^NEXA muốn /);
});

test('canTrustApproval and buildTrustConfirmationText preserve exact approval-dialog trust rules', () => {
  assert.equal(canTrustApproval(null), false);

  assert.equal(
    canTrustApproval(
      makeReq({
        id: 'hi',
        riskLevel: 'HIGH',
        toolCode: 'open_application',
        application: { name: 'Notepad' },
      }),
    ),
    false,
  );

  const validApp = makeReq({
    id: 'app-ok',
    riskLevel: 'LOW',
    toolCode: 'open_application',
    application: { name: 'Notepad' },
  });
  assert.equal(canTrustApproval(validApp), true);
  assert.match(buildTrustConfirmationText(validApp), /Lưu quyền cho thiết bị này: Notepad\?/);

  assert.equal(
    canTrustApproval(makeReq({ id: 'app-missing', toolCode: 'open_application', application: null })),
    false,
  );

  const ytSearchEnt = makeReq({ id: 'ent', riskLevel: 'LOW', toolCode: 'youtube_entities' });
  assert.equal(canTrustApproval(ytSearchEnt), true);
  assert.match(buildTrustConfirmationText(ytSearchEnt), /YouTube công khai/);

  const ytVideoNormal = makeReq({
    id: 'ytv',
    riskLevel: 'MEDIUM',
    toolCode: 'browser_open_in',
    arguments: {
      mode: 'normal',
      browser: 'brave',
      url: 'https://www.youtube.com/watch?v=jfKfPfyJRdk',
    },
  });
  assert.equal(canTrustApproval(ytVideoNormal), true);
  assert.match(buildTrustConfirmationText(ytVideoNormal), /YouTube trên brave/);

  assert.equal(
    canTrustApproval(
      makeReq({
        id: 'yt-managed',
        toolCode: 'browser_open_in',
        arguments: {
          mode: 'managed',
          browser: 'brave',
          url: 'https://www.youtube.com/watch?v=jfKfPfyJRdk',
        },
      }),
    ),
    false,
  );

  assert.equal(
    canTrustApproval(
      makeReq({
        id: 'random-url',
        toolCode: 'browser_open_in',
        arguments: { mode: 'normal', browser: 'brave', url: 'https://example.org/other' },
      }),
    ),
    false,
  );
});

test('buildComposerStatus returns single concise Vietnamese status in priority order', () => {
  const base = {
    pendingApprovalCount: 0,
    consentOpen: false,
    consentProvider: 'deepseek',
    sending: false,
    pendingSendUncertain: false,
    activeTurnStatus: null,
    taskSteps: null,
    runningToolCode: null,
    serverConnected: true,
    deviceOnline: true,
    hasDevice: true,
  };

  assert.equal(
    buildComposerStatus({ ...base, pendingApprovalCount: 2, consentOpen: true }).text,
    'Đang chờ duyệt (2 yêu cầu)',
  );
  assert.equal(
    buildComposerStatus({ ...base, pendingApprovalCount: 1 }).text,
    'Đang chờ bạn duyệt thao tác',
  );
  assert.equal(
    buildComposerStatus({ ...base, consentOpen: true, consentProvider: 'gemini' }).text,
    'Chờ xác nhận gửi dữ liệu tới DeepSeek',
  );
  assert.equal(
    buildComposerStatus({
      ...base,
      activeTurnStatus: 'RUNNING',
      taskSteps: [{ state: 'SUCCEEDED' }, { state: 'RUNNING' }, { state: 'QUEUED' }],
    }).text,
    'Đang làm bước 2/3…',
  );
  assert.equal(
    buildComposerStatus({ ...base, activeTurnStatus: 'WAITING_TOOL' }).text,
    'Đang thực thi trên thiết bị…',
  );
  assert.equal(
    buildComposerStatus({ ...base, sending: true }).text,
    'Đang gửi yêu cầu…',
  );
  assert.equal(
    buildComposerStatus({ ...base, activeTurnStatus: 'RUNNING' }).text,
    'NEXA đang suy nghĩ…',
  );
  assert.equal(
    buildComposerStatus({ ...base, pendingSendUncertain: true }).text,
    'Chờ kết nối lại · chưa tự gửi lại',
  );
  assert.equal(
    buildComposerStatus({ ...base, serverConnected: false }).text,
    'Mất kết nối máy chủ · đang tự nối lại…',
  );
  assert.equal(
    buildComposerStatus({ ...base, hasDevice: true, deviceOnline: false }).text,
    'Windows Agent đang ngoại tuyến · chỉ trò chuyện',
  );
  assert.equal(
    buildComposerStatus(base).text,
    'Sẵn sàng · Enter gửi, Shift+Enter xuống dòng',
  );
});

test('non-blocking Cloud Consent flow keeps error dismissal and non-empty invariants intact', () => {
  const decision = resolveConsentDecision({
    draft: 'Kiểm tra pin',
    provider: 'qwen',
    alwaysConsented: false,
    explicitConsent: false,
    pendingConsentText: null,
  });
  assert.equal(decision.action, 'require_consent');
  assert.equal(decision.nextPendingConsentText, 'Kiểm tra pin');

  const pending: PendingSendEntry = {
    localId: 'k-c1',
    conversationId: 'conv-4',
    content: 'Kiểm tra pin',
    state: 'sending',
    createdAt: 1000,
    knownTurnIds: [],
  };

  const fail400 = resolveSendFailureTransition({
    failure: { httpStatus: 400, serverConnected: true, timedOut: false },
    content: 'Kiểm tra pin',
    currentDraft: '',
    currentPendingSend: pending,
    currentPendingConsentText: 'Kiểm tra pin',
    localId: 'k-c1',
    conversationId: 'conv-4',
    knownTurnIds: [],
    now: 1100,
  });
  assert.equal(fail400.nextPendingConsentText, null);
  assert.equal(fail400.nextDraft, 'Kiểm tra pin');

  const fail503 = resolveSendFailureTransition({
    failure: { httpStatus: 503, serverConnected: true, timedOut: false },
    content: 'Kiểm tra pin',
    currentDraft: '',
    currentPendingSend: pending,
    currentPendingConsentText: 'Kiểm tra pin',
    localId: 'k-c1',
    conversationId: 'conv-4',
    knownTurnIds: [],
    now: 1200,
  });
  assert.equal(fail503.nextPendingConsentText, null);
  assert.equal(fail503.nextPendingSend?.state, 'uncertain_reconnect');
});

test('Phase C workspace uses non-blocking cards, keeps collapsed panel mounted, and places primary button last', () => {
  const dashHtml = fs.readFileSync(path.join(jarvisWebSrc, 'features/dashboard/dashboard.html'), 'utf8');
  const dashTs = fs.readFileSync(path.join(jarvisWebSrc, 'features/dashboard/dashboard.ts'), 'utf8');
  const approvalCard = fs.readFileSync(path.join(jarvisWebSrc, 'features/tools/approval-card.ts'), 'utf8');
  const consentCard = fs.readFileSync(path.join(jarvisWebSrc, 'features/tools/consent-card.ts'), 'utf8');
  const composerTs = fs.readFileSync(path.join(jarvisWebSrc, 'shared/ui/nexa-composer.ts'), 'utf8');

  assert.match(dashHtml, /<nexa-approval-card/);
  assert.match(dashHtml, /<nexa-consent-card/);
  assert.equal(/<jarvis-approval-dialog|<nexa-consent-dialog/.test(dashHtml), false);
  assert.match(dashTs, /toolApi\s*\.decide\(approval\.id,\s*event\.allow\)/);

  // Panel keeps body mounted when collapsed ([hidden] instead of destroying the container)
  assert.match(approvalCard, /id="approval-card-body"[\s\S]*\[hidden\]="collapsed\(\)"/);
  assert.match(approvalCard, /\[hidden\]="!hasPending\(\)"/);
  assert.match(approvalCard, /window\.confirm/);
  assert.match(approvalCard, /prefers-reduced-motion:\s*reduce/);
  assert.match(approvalCard, /forced-colors:\s*active/);

  // Dismissive action comes before primary approve action
  const denyPos = approvalCard.indexOf('Từ chối');
  const trustPos = approvalCard.indexOf('Luôn cho phép trong phạm vi này');
  const allowPos = approvalCard.indexOf('Cho phép lần này');
  assert.ok(denyPos > 0 && trustPos > denyPos && allowPos > trustPos);

  assert.match(consentCard, /\[hidden\]="!open\(\)"/);
  assert.equal(consentCard.includes('Settings → Cloud Consent'), false);
  assert.equal(consentCard.includes('Cài đặt → AI và mô hình'), true);
  const consentActions = consentCard.slice(consentCard.indexOf('consent-actions'));
  const cancelPos = consentActions.search(/\bHủy\b/);
  const confirmPos = consentActions.indexOf('Đồng ý & gửi tới');
  assert.ok(cancelPos > 0 && confirmPos > cancelPos);

  assert.match(composerTs, /composer-status-row/);
  assert.match(composerTs, /role="status"/);
  assert.match(composerTs, /composer-model-select/);
});

test('desktop controls disclose the exact requested action and never offer persistent approval', () => {
  const volume = makeReq({
    id: 'app-volume',
    toolCode: 'audio_control',
    riskLevel: 'MEDIUM',
    arguments: { action: 'app_volume', query: 'brave', percent: 45 },
  });
  assert.match(describeApprovalIntent(volume), /brave.*45%/);
  assert.equal(canTrustApproval(volume), false);

  for (const action of ['inspect','focus_editor']) {
    const assist=makeReq({id:'assist',toolCode:'window_assist',arguments:{query:'Notepad',action}});
    assert.match(describeApprovalIntent(assist),action==='inspect'?/Đếm.*Notepad/:/tiêu điểm.*Notepad/);
    assert.equal(canTrustApproval(assist),false);
  }
  const allWindows = makeReq({
    id: 'minimize-all',
    toolCode: 'window_control',
    arguments: { action: 'minimize_all' },
  });
  assert.match(describeApprovalIntent(allWindows), /thu nhỏ các cửa sổ/);
  assert.equal(canTrustApproval(allWindows), false);

  const display = makeReq({
    id: 'night-light',
    toolCode: 'display_control',
    arguments: { action: 'night_light_settings' },
  });
  assert.match(describeApprovalIntent(display), /mở cài đặt Night light/);
  assert.equal(canTrustApproval(display), false);
});
