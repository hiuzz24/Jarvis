import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  alwaysListeningWarning,
  buildVoiceChecklist,
  formatVoiceError,
  groqReadiness,
  type VoiceStatus,
} from '../settings/voice-status-model.ts';

function status(over: Partial<VoiceStatus> = {}): VoiceStatus {
  return {
    preferenceEnabled: true,
    background: false,
    leaseActive: true,
    leaseRemainingMs: 8000,
    suspended: false,
    agentVoiceCapability: true,
    lastObservation: null,
    controlSent: true,
    micEnabled: true,
    ...over,
  };
}

const tones = (s: VoiceStatus | null, ctx = { agentOnline: true, isDesktopShell: true }) =>
  Object.fromEntries(buildVoiceChecklist(s, ctx).map((i) => [i.id, i.tone]));

test('desktop with lease and a successful recognition is all green', () => {
  const t = tones(status({ lastObservation: { state: 'FINAL', ageMs: 4000, errorCode: null } }));
  assert.deepEqual(t, { agent: 'ok', capability: 'ok', enabled: 'ok', desktop: 'ok', last: 'ok' });
});

test('plain browser without lease explains that the Nexa keyword needs the Desktop app', () => {
  const items = buildVoiceChecklist(status({ leaseActive: false }), { agentOnline: true, isDesktopShell: false });
  const desktop = items.find((i) => i.id === 'desktop')!;
  assert.equal(desktop.tone, 'warn');
  assert.match(desktop.hint, /chỉ hoạt động khi mở ứng dụng NEXA Desktop/);
  assert.match(desktop.hint, /nút micro/);
});

test('desktop shell without lease is not blamed on the browser', () => {
  const items = buildVoiceChecklist(status({ leaseActive: false }), { agentOnline: true, isDesktopShell: true });
  assert.doesNotMatch(items.find((i) => i.id === 'desktop')!.hint, /trình duyệt/);
});

test('offline agent and missing capability are red', () => {
  const t = tones(status({ agentVoiceCapability: false }), { agentOnline: false, isDesktopShell: true });
  assert.equal(t.agent, 'bad');
  assert.equal(t.capability, 'bad');
});

test('ASR_UNAVAILABLE is red with the shared Vietnamese message; NO_SPEECH is only a warning', () => {
  const miss = buildVoiceChecklist(status({ lastObservation: { state: 'ERROR', ageMs: 1000, errorCode: 'ASR_UNAVAILABLE' } }), {
    agentOnline: true,
    isDesktopShell: true,
  }).find((i) => i.id === 'last')!;
  assert.equal(miss.tone, 'bad');
  assert.equal(miss.hint, formatVoiceError('ASR_UNAVAILABLE'));
  const quiet = buildVoiceChecklist(status({ lastObservation: { state: 'ERROR', ageMs: 1000, errorCode: 'NO_SPEECH' } }), {
    agentOnline: true,
    isDesktopShell: true,
  }).find((i) => i.id === 'last')!;
  assert.equal(quiet.tone, 'warn');
});

test('no status yet shows a neutral loading row instead of crashing', () => {
  const items = buildVoiceChecklist(null, { agentOnline: true, isDesktopShell: true });
  assert.equal(items.length, 2);
  assert.equal(items[1].tone, 'warn');
});

test('distinguishes consent, credential, connectivity, quota and incompatible agent', () => {
  assert.match(groqReadiness(null), /Đang kiểm tra/);
  assert.match(groqReadiness(status({groqBlocker:null})), /Đã cấp quyền/);
  for (const [code, expected] of [
    ['GROQ_CONSENT_REQUIRED', /Cài đặt/], ['GROQ_NOT_CONFIGURED', /chưa cấu hình/],
    ['GROQ_AUTH', /xác thực/], ['GROQ_RATE_LIMIT', /giới hạn/],
    ['GROQ_UNAVAILABLE', /mạng/], ['GROQ_INVALID_RESPONSE', /không hợp lệ/],
    ['VOICE_AGENT_UPDATE_REQUIRED', /cập nhật/],
  ] as const) assert.match(groqReadiness(status({groqBlocker:code})), expected);
});

test('the always-listening warning appears only when enabled outside NEXA Desktop', () => {
  assert.match(alwaysListeningWarning(true, false), /chỉ nghe được khi mở ứng dụng NEXA Desktop/);
  assert.equal(alwaysListeningWarning(true, true), '');
  assert.equal(alwaysListeningWarning(false, false), '');
});

test('the status panel is wired into settings-voice and the service reuses the shared error table', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = path.resolve(import.meta.dirname, '..', '..');
  const section = fs.readFileSync(path.join(root, 'features/settings/sections/settings-voice.ts'), 'utf8');
  assert.match(section, /Tình trạng nhận diện giọng nói/);
  assert.doesNotMatch(section, /badge="Chưa khả dụng"/);
  const service = fs.readFileSync(path.join(root, 'core/services/voice-session-service.ts'), 'utf8');
  assert.match(service, /import \{ formatVoiceError, [^}]*VoiceStatus \}/);
  assert.match(service, /shouldAutoSend\(e\.transcript,always\)/);
  assert.doesNotMatch(service, /case 'ASR_UNAVAILABLE'/);
});

test('LOW_CONFIDENCE has its own Vietnamese message and is only a warning', async () => {
  const { formatVoiceError, buildVoiceChecklist } = await import('../settings/voice-status-model.ts');
  assert.match(formatVoiceError('LOW_CONFIDENCE'), /nghe chưa chắc/);
  const last = buildVoiceChecklist(status({ lastObservation: { state: 'ERROR', ageMs: 1000, errorCode: 'LOW_CONFIDENCE' } }), {
    agentOnline: true,
    isDesktopShell: true,
  }).find((i) => i.id === 'last')!;
  assert.equal(last.tone, 'warn');
});

test('only a transcript of two or more words is sent automatically', async () => {
  const { shouldAutoSend, wordCount, SHORT_TRANSCRIPT_NOTICE } = await import('../settings/voice-status-model.ts');
  assert.equal(wordCount('  mở   youtube '), 2);
  assert.equal(wordCount(''), 0);
  assert.equal(shouldAutoSend('giúp', true), false);
  assert.equal(shouldAutoSend('mở youtube', true), true);
  assert.equal(shouldAutoSend('mở youtube ở brave', false), false);
  assert.match(SHORT_TRANSCRIPT_NOTICE, /một từ/);
});

test('shows the actual recognizer only for a Groq result', () => {
  const last = (source:'GROQ' | null) => buildVoiceChecklist(
    status({lastObservation:{state:'FINAL', ageMs:10, errorCode:null, source}}),
    {agentOnline:true,isDesktopShell:true}).find(x=>x.id==='last')!;
  assert.match(last('GROQ').label, /Groq Whisper/);
  assert.doesNotMatch(last(null).label, /Groq Whisper/);
});
