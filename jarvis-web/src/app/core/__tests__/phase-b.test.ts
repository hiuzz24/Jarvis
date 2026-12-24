import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { isNativePlaybackWarning } from '../models/turn-error.ts';

import {
  buildTaskSummaryModel,
  describeTaskErrorCode,
} from '../chat/task-summary-model.ts';
import {
  buildTurnCopyText,
  canCancelTurnStatus,
  classifySendFailure,
  groupSystemEvents,
  mergeCancelledTurn,
  reconcilePendingSend,
  resolveConsentDecision,
  resolveSendFailureTransition,
  type PendingSendEntry,
} from '../chat/transcript-model.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebSrc = path.resolve(__dirname, '../..');

function assertNoTechLeaks(model: ReturnType<typeof buildTaskSummaryModel>) {
  const userVisibleStrings = [
    model.headline,
    ...model.steps.flatMap((s) => [s.sentence, s.metaNote ?? '', s.alertMessage ?? '']),
    ...model.collapsedAlerts.map((a) => a.message),
  ].join('\n');

  assert.equal(
    /applicationId|processId|launchPid|browser_open_in|youtube_entities|youtube_media|open_application|\{.*"/.test(
      userVisibleStrings,
    ),
    false,
    `User-visible task summary leaked technical fields: ${userVisibleStrings}`,
  );
}

test('task summary auto-collapses completed 2-step task with clean Vietnamese headline and hides JSON/PID/applicationId in technicalDetails', () => {
  const model = buildTaskSummaryModel({
    task: {
      id: 'task-1',
      planVersion: 3,
      state: 'SUCCEEDED',
      steps: [
        {
          id: 's1',
          code: 'youtube_entities',
          state: 'SUCCEEDED',
          arguments: { query: 'lofi chill' },
          verifiedResult: {
            status: 'FOUND',
            videos: [{ id: 'v1', title: 'Lofi Mix' }, { id: 'v2', title: 'Rain Sounds' }],
          },
        },
        {
          id: 's2',
          code: 'browser_open_in',
          state: 'SUCCEEDED',
          permission: 'AI_AUTO',
          arguments: { browser: 'brave', applicationId: 'brave-win-app-id' },
          verifiedResult: {
            browser: 'brave',
            _selectedTitle: 'Lofi Mix',
            playbackVerified: true,
            tabId: 42,
            launchPid: 9812,
          },
        },
      ],
    },
    fallbackTool: {
      id: 'tool-1',
      deviceName: 'DESKTOP-MAIN',
      toolCode: 'browser_open_in',
      status: 'SUCCEEDED',
      application: {
        id: 'app-brave-01',
        name: 'Brave',
        target: 'C:\\Program Files\\BraveSoftware\\brave.exe',
      },
      execution: {
        output: { processId: 9812, url: 'https://www.youtube.com/watch?v=abc' },
      },
    },
  });

  assert.equal(model.hasContent, true);
  assert.equal(model.overallTone, 'ok');
  assert.equal(model.headline, 'Đã xong 2 bước');
  assert.equal(model.isDone, true);
  assert.equal(model.defaultExpanded, false);
  assert.equal(model.collapsedAlerts.length, 0);
  assert.equal(model.steps.length, 2);
  assert.match(model.steps[0].sentence, /YouTube/);
  assert.match(model.steps[1].sentence, /Lofi Mix/);
  assert.match(model.steps[1].sentence, /Brave/);

  assertNoTechLeaks(model);
  assert.ok(model.technicalDetails);
  assert.ok(model.technicalDetails.fields.some((f) => f.label === 'PID' && f.value === '9812'));
  assert.ok(
    model.technicalDetails.fields.some(
      (f) => f.label === 'applicationId' && f.value === 'app-brave-01',
    ),
  );
  assert.ok(model.technicalDetails.rawJson?.includes('"processId": 9812'));
});

test('task summary shows error count and preserves visible errors even when collapsed', () => {
  const model = buildTaskSummaryModel({
    task: {
      id: 'task-err',
      state: 'FAILED',
      steps: [
        {
          id: 's1',
          code: 'youtube_entities',
          state: 'SUCCEEDED',
          verifiedResult: { status: 'FOUND', videos: [{ id: 'v1' }] },
        },
        {
          id: 's2',
          code: 'browser_open_in',
          state: 'FAILED',
          errorCode: 'BROWSER_NOT_INSTALLED',
          arguments: { browser: 'firefox' },
        },
      ],
    },
    fallbackTool: null,
  });

  assert.equal(model.overallTone, 'danger');
  assert.equal(model.headline, 'Xong 1/2 bước, 1 lỗi');
  assert.equal(model.isDone, true);
  assert.equal(model.defaultExpanded, false);
  assert.equal(model.collapsedAlerts.length, 1);
  assert.equal(model.collapsedAlerts[0].tone, 'danger');
  assert.match(model.collapsedAlerts[0].message, /trình duyệt/i);
  assertNoTechLeaks(model);
});

test('task summary surfaces partial playback warning (chưa xác minh phát) while collapsed', () => {
  const model = buildTaskSummaryModel({
    task: {
      id: 'task-warn',
      state: 'PARTIALLY_SUCCEEDED',
      steps: [
        {
          id: 's1',
          code: 'browser_open_in',
          state: 'SUCCEEDED',
          arguments: { browser: 'brave' },
          verifiedResult: { browser: 'brave', _selectedTitle: 'Bản tin tối' },
        },
        {
          id: 's2',
          code: 'youtube_media',
          state: 'FAILED',
          errorCode: 'PLAYBACK_NOT_VERIFIED',
          verifiedResult: { state: 'PLAYBACK_NOT_VERIFIED' },
        },
      ],
    },
    fallbackTool: null,
  });

  assert.equal(model.overallTone, 'warn');
  assert.equal(model.headline, 'Xong 1/2 bước, 1 cảnh báo');
  assert.equal(model.isDone, true);
  assert.equal(model.defaultExpanded, false);
  assert.equal(model.collapsedAlerts.length, 1);
  assert.equal(model.collapsedAlerts[0].tone, 'warn');
  assert.match(model.collapsedAlerts[0].message, /chưa xác minh/i);
  assertNoTechLeaks(model);
});

test('task summary auto-expands active running/waiting steps and supports fallback tool requests', () => {
  const running = buildTaskSummaryModel({
    task: {
      id: 'task-run',
      state: 'RUNNING',
      steps: [
        { id: 's1', code: 'get_system_metrics', state: 'SUCCEEDED' },
        { id: 's2', code: 'set_system_volume', state: 'RUNNING', arguments: { percent: 45 } },
      ],
    },
    fallbackTool: null,
  });

  assert.equal(running.overallTone, 'info');
  assert.equal(running.isDone, false);
  assert.equal(running.defaultExpanded, true);
  assert.equal(running.headline, 'Đang chạy bước 2/2…');

  const uncertainTool = buildTaskSummaryModel({
    task: null,
    fallbackTool: {
      id: 'req-9',
      toolCode: 'open_application',
      status: 'UNCERTAIN',
      application: { id: 'notepad-id', name: 'Notepad', target: 'notepad.exe' },
    },
  });

  assert.equal(uncertainTool.overallTone, 'warn');
  assert.equal(uncertainTool.headline, 'Hoàn tất một phần (1 cảnh báo)');
  assert.equal(uncertainTool.collapsedAlerts.length, 1);
  assertNoTechLeaks(uncertainTool);
  assert.ok(describeTaskErrorCode('PLAYBACK_NOT_VERIFIED'));
});

test('transcript helpers classify uncertain network failures, merge cancelled partial replies, reconcile optimistic sends, and group system notices', () => {
  assert.equal(
    classifySendFailure({ httpStatus: 0, serverConnected: false, timedOut: false }),
    'uncertain_reconnect',
  );
  assert.equal(
    classifySendFailure({ httpStatus: null, serverConnected: true, timedOut: true }),
    'uncertain_reconnect',
  );
  assert.equal(
    classifySendFailure({ httpStatus: 503, serverConnected: true, timedOut: false }),
    'uncertain_reconnect',
  );
  assert.equal(
    classifySendFailure({ httpStatus: 400, serverConnected: true, timedOut: false }),
    'error',
  );
  assert.equal(
    classifySendFailure({ httpStatus: 403, serverConnected: true, timedOut: false }),
    'error',
  );

  const pending: PendingSendEntry = {
    localId: 'k1',
    conversationId: 'conv-1',
    content: 'Kiểm tra pin máy',
    state: 'uncertain_reconnect',
    createdAt: 1000,
    knownTurnIds: [],
  };
  assert.equal(reconcilePendingSend(pending, [], 'conv-1'), pending);
  assert.equal(
    reconcilePendingSend(pending, [{ id: 'turn-new-1', input: 'Kiểm tra pin máy' }], 'conv-1'),
    null,
  );
  assert.equal(reconcilePendingSend(pending, [], 'conv-other'), null);

  assert.equal(canCancelTurnStatus('RUNNING'), true);
  assert.equal(canCancelTurnStatus('QUEUED'), true);
  assert.equal(canCancelTurnStatus('WAITING_TOOL'), true);
  assert.equal(canCancelTurnStatus('SUCCEEDED'), false);

  const merged = mergeCancelledTurn(
    { status: 'RUNNING', reply: 'Phần trả lời dở đang hiện…', toolResult: null },
    { status: 'CANCELLED', reply: null, toolResult: null },
  );
  assert.equal(merged.status, 'CANCELLED');
  assert.equal(merged.reply, 'Phần trả lời dở đang hiện…');

  assert.equal(
    buildTurnCopyText({ reply: 'Giống nhau', toolResult: 'Giống nhau' }),
    'Giống nhau',
  );
  assert.equal(
    buildTurnCopyText({ reply: 'Dòng 1', toolResult: 'Dòng 2' }),
    'Dòng 1\n\nDòng 2',
  );

  const grouped = groupSystemEvents([
    { id: '1', text: 'Đang đồng bộ lại', tone: 'warn' },
    { id: '2', text: 'Đang đồng bộ lại', tone: 'warn' },
    { id: '3', text: 'Đã kết nối lại', tone: 'info' },
  ]);
  assert.equal(grouped.length, 2);
  assert.equal(grouped[0].count, 2);
});

test('dashboard stops using standalone ExecutionCard selector (consolidated into nexa-task-summary) and removes unused buildTaskSummaryModel warning leaks', () => {
  const dashHtml = fs.readFileSync(path.join(jarvisWebSrc, 'features/dashboard/dashboard.html'), 'utf8');
  assert.match(dashHtml, /<nexa-task-summary/);
  assert.match(dashHtml, /uncertain_reconnect/);
  assert.match(dashHtml, /restorePendingToComposer/);
  assert.equal(/<jarvis-execution-card/.test(dashHtml), false);

  const dashTs = fs.readFileSync(path.join(jarvisWebSrc, 'features/dashboard/dashboard.ts'), 'utf8');
  assert.equal(dashTs.includes('showStandaloneTurnError'), true);
  // Phase C replaced fullscreen modals with non-blocking dock cards above the composer
  assert.match(dashHtml, /<nexa-consent-card/);
  assert.match(dashHtml, /<nexa-approval-card/);
  assert.equal(/<nexa-consent-dialog|<jarvis-approval-dialog/.test(dashHtml), false);
});

test('reconcilePendingSend keeps pending when only pre-send historical turns match content, and clears only on a new matching turn or conversation switch', () => {
  const pending: PendingSendEntry = {
    localId: 'pending-dup-1',
    conversationId: 'conv-1',
    content: 'mở video đầu tiên',
    state: 'uncertain_reconnect',
    createdAt: 2000,
    knownTurnIds: ['turn-old-1', 'turn-old-2'],
  };

  const historicalTurns = [
    { id: 'turn-old-1', input: 'mở video đầu tiên' },
    { id: 'turn-old-2', input: 'tình trạng pin' },
  ];
  assert.equal(
    reconcilePendingSend(pending, historicalTurns, 'conv-1'),
    pending,
    'Old turn with identical input must NOT clear pending send',
  );

  assert.equal(
    reconcilePendingSend(
      pending,
      [...historicalTurns, { id: 'turn-new-other', input: 'câu hỏi khác' }],
      'conv-1',
    ),
    pending,
  );

  assert.equal(
    reconcilePendingSend(
      pending,
      [...historicalTurns, { id: 'turn-new-3', input: '  mở video đầu tiên  ' }],
      'conv-1',
    ),
    null,
    'New turn created after send with matching input MUST clear pending send',
  );

  assert.equal(reconcilePendingSend(pending, historicalTurns, 'conv-2'), null);
  assert.equal(reconcilePendingSend(pending, historicalTurns, null), null);
});

test('resolveConsentDecision and resolveSendFailureTransition close consent modal on uncertain_reconnect/400 and never produce empty string consent text', () => {
  const firstPrompt = resolveConsentDecision({
    draft: '  Kiểm tra pin  ',
    provider: 'qwen',
    alwaysConsented: false,
    explicitConsent: false,
    pendingConsentText: null,
  });
  assert.deepEqual(firstPrompt, {
    action: 'require_consent',
    content: 'Kiểm tra pin',
    nextPendingConsentText: 'Kiểm tra pin',
  });

  const confirmedSend = resolveConsentDecision({
    draft: 'Kiểm tra pin',
    provider: 'qwen',
    alwaysConsented: false,
    explicitConsent: true,
    pendingConsentText: 'Kiểm tra pin',
  });
  assert.deepEqual(confirmedSend, {
    action: 'send',
    content: 'Kiểm tra pin',
    nextPendingConsentText: 'Kiểm tra pin',
  });

  const confirmedEvenIfDraftCleared = resolveConsentDecision({
    draft: '',
    provider: 'qwen',
    alwaysConsented: false,
    explicitConsent: true,
    pendingConsentText: 'Kiểm tra pin',
  });
  assert.deepEqual(confirmedEvenIfDraftCleared, {
    action: 'send',
    content: 'Kiểm tra pin',
    nextPendingConsentText: 'Kiểm tra pin',
  });

  for (const draft of ['', '   ', 'tình trạng pin']) {
    for (const pendingConsentText of [null, '', '   ', 'Kiểm tra pin']) {
      for (const provider of ['mock', 'qwen', 'gemini']) {
        for (const alwaysConsented of [false, true]) {
          for (const explicitConsent of [false, true]) {
            const decision = resolveConsentDecision({
              draft,
              provider,
              alwaysConsented,
              explicitConsent,
              pendingConsentText,
            });
            assert.notEqual(
              decision.nextPendingConsentText,
              '',
              `Consent decision produced empty string for ${JSON.stringify({
                draft,
                pendingConsentText,
                provider,
                alwaysConsented,
                explicitConsent,
              })}`,
            );
            if (decision.nextPendingConsentText !== null) {
              assert.ok(decision.nextPendingConsentText.trim().length > 0);
            }
          }
        }
      }
    }
  }

  const sendingPending: PendingSendEntry = {
    localId: 'key-503',
    conversationId: 'conv-4',
    content: 'Kiểm tra pin',
    state: 'sending',
    createdAt: 3000,
    knownTurnIds: ['turn-old-1'],
  };

  const uncertain = resolveSendFailureTransition({
    failure: { httpStatus: 503, serverConnected: true, timedOut: false },
    content: 'Kiểm tra pin',
    currentDraft: '',
    currentPendingSend: sendingPending,
    currentPendingConsentText: 'Kiểm tra pin',
    localId: 'key-503',
    conversationId: 'conv-4',
    knownTurnIds: ['turn-old-1'],
    now: 3100,
  });
  assert.equal(uncertain.outcome, 'uncertain_reconnect');
  assert.equal(uncertain.nextPendingConsentText, null);
  assert.equal(uncertain.nextPendingSend?.state, 'uncertain_reconnect');
  assert.deepEqual(uncertain.nextPendingSend?.knownTurnIds, ['turn-old-1']);
  assert.equal(uncertain.nextDraft, '');
  assert.equal(uncertain.clearRetryKey, false);

  const clientError = resolveSendFailureTransition({
    failure: { httpStatus: 400, serverConnected: true, timedOut: false },
    content: 'Kiểm tra pin',
    currentDraft: '',
    currentPendingSend: sendingPending,
    currentPendingConsentText: 'Kiểm tra pin',
    localId: 'key-503',
    conversationId: 'conv-4',
    knownTurnIds: ['turn-old-1'],
    now: 3200,
  });
  assert.equal(clientError.outcome, 'error');
  assert.equal(clientError.nextPendingConsentText, null);
  assert.equal(clientError.nextPendingSend, null);
  assert.equal(clientError.nextDraft, 'Kiểm tra pin');
  assert.equal(clientError.clearRetryKey, true);

  const clientErrorWithEditedDraft = resolveSendFailureTransition({
    failure: { httpStatus: 400, serverConnected: true, timedOut: false },
    content: 'Kiểm tra pin',
    currentDraft: 'câu mới',
    currentPendingSend: sendingPending,
    currentPendingConsentText: 'Kiểm tra pin',
    localId: 'key-503',
    conversationId: 'conv-4',
    knownTurnIds: ['turn-old-1'],
    now: 3300,
  });
  assert.equal(clientErrorWithEditedDraft.nextPendingConsentText, null);
  assert.equal(clientErrorWithEditedDraft.nextDraft, 'câu mới');

  const dashTs = fs.readFileSync(path.join(jarvisWebSrc, 'features/dashboard/dashboard.ts'), 'utf8');
  assert.equal(dashTs.includes('resolveConsentDecision'), true);
  assert.equal(dashTs.includes('resolveSendFailureTransition'), true);
  assert.equal(dashTs.includes('knownTurnIds'), true);
  assert.equal(/pendingConsentText\.set\(\s*['"]['"]\s*\)/.test(dashTs), false);
  assert.equal(dashTs.includes('pendingConsentText.set(this.draft('), false);
});

test('a native playback receipt suppresses the generic error but a real playback failure does not', () => {
  assert.equal(isNativePlaybackWarning('PLAYBACK_NOT_VERIFIED'), true);
  assert.equal(isNativePlaybackWarning('PLAYBACK_BLOCKED'), false);
  assert.equal(isNativePlaybackWarning('PLAYBACK_TIMEOUT'), false);
  assert.equal(isNativePlaybackWarning(null), false);
});

test('native receipt cannot mark the entire playback request successful', () => {
  const step = { id: 's', code: 'browser_open_in', state: 'SUCCEEDED',
    verifiedResult: { browser: 'brave', launchPid: 123 } };
  const task = { id: 't', state: 'PARTIALLY_SUCCEEDED', steps: [step] };
  const model = buildTaskSummaryModel({ task, fallbackTool: null, turnErrorCode: 'PLAYBACK_NOT_VERIFIED' });
  assert.equal(model.overallTone, 'warn');
  assert.match(model.headline, /chưa xác minh/i);
  assert.match(model.steps[0].sentence, /đã gửi/i);
  assert.doesNotMatch(model.collapsedAlerts[0].message, /đã mở/i);
  assert.equal(buildTaskSummaryModel({ task, fallbackTool: null }).overallTone, 'warn');
  assert.equal(buildTaskSummaryModel({ task: {...task,state:'SUCCEEDED'}, fallbackTool: null }).overallTone, 'ok');
});

test('YouTube approval, missing context and verified pause are distinct', () => {
  const summary = (state: string, errorCode?: string, result?: string) => buildTaskSummaryModel({
    task: {id:'t',state,steps:[{id:'s',code:'youtube_media',state,errorCode,verifiedResult:{state:result}}]},
    fallbackTool: null
  });
  assert.doesNotMatch(summary('WAITING_APPROVAL').steps[0].sentence,/đã mở|đã gửi/i);
  assert.match(summary('FAILED','BROWSER_CONTEXT_REQUIRED').collapsedAlerts[0].message,/tab/i);
  assert.match(summary('SUCCEEDED',undefined,'PAUSED_VERIFIED').steps[0].sentence,/tạm dừng/i);
  assert.doesNotMatch(summary('FAILED','TAB_NOT_FOUND','PLAYING_VERIFIED').steps[0].sentence,/đã xác minh/i);
});


test('native progress remains active between verified calls and while waiting for user', () => {
  const step = {id:'s',code:'open_application',state:'SUCCEEDED',verifiedResult:{}};
  for(const state of ['RUNNING','QUEUED','WAITING_APPROVAL','WAITING_USER']) {
    for(const steps of [[],[step]]) {
      const model=buildTaskSummaryModel({task:{id:'native',state,steps},fallbackTool:null});
      assert.equal(model.hasContent,true);assert.equal(model.isDone,false);
      assert.notEqual(model.overallTone,'ok');assert.doesNotMatch(model.headline,/Đã xong/);
    }
  }
  assert.equal(buildTaskSummaryModel({task:{id:'native',state:'SUCCEEDED',steps:[step]},fallbackTool:null}).isDone,true);
  assert.equal(buildTaskSummaryModel({task:{id:'native',state:'FAILED',steps:[step]},fallbackTool:null}).overallTone,'danger');
});
