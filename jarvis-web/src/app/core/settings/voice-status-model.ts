/** Pure helpers for the "Tình trạng nhận diện giọng nói" panel (GET /api/v1/voice/devices/{id}/status). */

export interface VoiceObservationStatus {
  state: string;
  ageMs: number;
  errorCode: string | null;
}

export interface VoiceStatus {
  preferenceEnabled: boolean;
  background: boolean;
  leaseActive: boolean;
  leaseRemainingMs: number;
  suspended: boolean;
  agentVoiceCapability: boolean;
  lastObservation: VoiceObservationStatus | null;
  controlSent: boolean;
  micEnabled: boolean;
}

export type Tone = 'ok' | 'warn' | 'bad';

export interface ChecklistItem {
  id: 'agent' | 'capability' | 'enabled' | 'desktop' | 'last';
  label: string;
  tone: Tone;
  hint: string;
}

export interface ChecklistContext {
  agentOnline: boolean;
  isDesktopShell: boolean;
}

/** Single source for voice error texts (also used by VoiceSessionService). */
export function formatVoiceError(code: string): string {
  switch ((code || '').trim()) {
    case 'ASR_UNAVAILABLE':
      return 'Chưa tìm thấy mô hình nhận dạng giọng nói offline (Vosk).';
    case 'MICROPHONE_UNAVAILABLE':
      return 'Không thể truy cập microphone trên Windows.';
    case 'VOICE_DEVICE_UNAVAILABLE':
      return 'Thiết bị âm thanh Windows hiện chưa sẵn sàng.';
    case 'NO_SPEECH':
      return 'Không nhận diện được giọng nói. Vui lòng nói lại.';
    case 'LOW_CONFIDENCE':
      return 'Mình nghe chưa chắc nên không gửi đi. Hãy nói lại rõ hơn, gần micro hơn.';
    case 'ASR_RECOGNITION_FAILED':
      return 'Nhận dạng giọng nói gặp sự cố. Vui lòng thử lại.';
    default:
      return code || 'Thiết bị hoặc microphone chưa sẵn sàng.';
  }
}

/** A single recognized word is the typical shape of noise ("giúp"), so it is shown for review instead of being sent. */
export const MIN_AUTO_SEND_WORDS = 2;

export function wordCount(transcript: string): number {
  const text = (transcript ?? '').trim();
  return text ? text.split(/\s+/).length : 0;
}

export function shouldAutoSend(transcript: string, alwaysConsented: boolean): boolean {
  return alwaysConsented && wordCount(transcript) >= MIN_AUTO_SEND_WORDS;
}

export const SHORT_TRANSCRIPT_NOTICE =
  'Mình chỉ nghe được một từ. Hãy xem lại chữ vừa nhận rồi bấm gửi, để tránh gửi nhầm.';

export function formatAge(ms: number): string {
  const s = Math.max(0, Math.round(ms / 1000));
  if (s < 60) return `${s} giây trước`;
  const m = Math.round(s / 60);
  if (m < 60) return `${m} phút trước`;
  return `${Math.round(m / 60)} giờ trước`;
}

const STATE_LABEL: Record<string, string> = {
  STARTING: 'đang khởi động',
  ACTIVATED: 'đã nghe thấy từ khóa',
  LISTENING: 'đang nghe',
  PARTIAL: 'đang nhận dạng',
  FINAL: 'nhận dạng thành công',
  CANCELLED: 'đã hủy',
  ERROR: 'lỗi',
};

export function buildVoiceChecklist(status: VoiceStatus | null, ctx: ChecklistContext): ChecklistItem[] {
  const agent: ChecklistItem = ctx.agentOnline
    ? { id: 'agent', label: 'Agent Windows đã kết nối', tone: 'ok', hint: '' }
    : {
        id: 'agent',
        label: 'Agent Windows chưa kết nối',
        tone: 'bad',
        hint: 'Chạy lại launcher (nexa.cmd) để Agent kết nối.',
      };
  if (!status) {
    return [
      agent,
      { id: 'capability', label: 'Đang kiểm tra tình trạng giọng nói…', tone: 'warn', hint: '' },
    ];
  }
  const capability: ChecklistItem = status.agentVoiceCapability
    ? { id: 'capability', label: 'Agent hỗ trợ giọng nói', tone: 'ok', hint: '' }
    : {
        id: 'capability',
        label: 'Agent chưa báo hỗ trợ giọng nói',
        tone: 'bad',
        hint: 'Khởi động lại Agent bằng bản mới nhất.',
      };
  const enabled: ChecklistItem = status.preferenceEnabled
    ? { id: 'enabled', label: 'Đã bật "Nghe lệnh gọi Nexa"', tone: 'ok', hint: '' }
    : {
        id: 'enabled',
        label: 'Chưa bật "Nghe lệnh gọi Nexa"',
        tone: 'warn',
        hint: 'Bật công tắc phía trên nếu muốn gọi bằng từ khóa.',
      };
  let desktop: ChecklistItem;
  if (status.leaseActive) {
    desktop = { id: 'desktop', label: 'NEXA Desktop đang mở (đã cấp quyền nghe)', tone: 'ok', hint: '' };
  } else if (!ctx.isDesktopShell) {
    desktop = {
      id: 'desktop',
      label: 'Đang dùng trình duyệt thường, microphone Agent chưa mở',
      tone: 'warn',
      hint: 'Từ khóa "Nexa" chỉ hoạt động khi mở ứng dụng NEXA Desktop. Trong trình duyệt hãy dùng nút micro.',
    };
  } else {
    desktop = {
      id: 'desktop',
      label: 'NEXA Desktop chưa cấp quyền nghe',
      tone: 'warn',
      hint: status.suspended ? 'Giọng nói đang tạm dừng vì ứng dụng đang thoát.' : 'Chờ vài giây rồi làm mới.',
    };
  }
  const o = status.lastObservation;
  let last: ChecklistItem;
  if (!o) {
    last = { id: 'last', label: 'Chưa có lần nhận dạng nào', tone: 'warn', hint: 'Bấm "Thử nhận dạng" để kiểm tra.' };
  } else if (o.state === 'ERROR') {
    last = {
      id: 'last',
      label: `Lần gần nhất (${formatAge(o.ageMs)}): lỗi`,
      tone: o.errorCode === 'NO_SPEECH' || o.errorCode === 'LOW_CONFIDENCE' ? 'warn' : 'bad',
      hint: formatVoiceError(o.errorCode ?? ''),
    };
  } else {
    last = {
      id: 'last',
      label: `Lần gần nhất (${formatAge(o.ageMs)}): ${STATE_LABEL[o.state] ?? o.state.toLowerCase()}`,
      tone: o.state === 'FINAL' ? 'ok' : 'warn',
      hint: '',
    };
  }
  return [agent, capability, enabled, desktop, last];
}

export interface VoskBadge {
  badge: string;
  tone: 'success' | 'warning' | 'danger' | '';
}

export function voskBadge(status: VoiceStatus | null): VoskBadge {
  const o = status?.lastObservation;
  if (!o) return { badge: 'Chưa kiểm tra', tone: '' };
  if (o.state === 'ERROR' && o.errorCode === 'ASR_UNAVAILABLE') return { badge: 'Thiếu mô hình', tone: 'danger' };
  const quiet = o.errorCode === 'NO_SPEECH' || o.errorCode === 'LOW_CONFIDENCE';
  if (o.state === 'ERROR' && !quiet) return { badge: 'Gặp lỗi', tone: 'warning' };
  if (o.state === 'FINAL' || (o.state === 'ERROR' && quiet)) {
    return { badge: 'Hoạt động', tone: 'success' };
  }
  return { badge: 'Chưa kiểm tra', tone: '' };
}

/** Shown right under the always-listening switch when it cannot work in this window. */
export function alwaysListeningWarning(enabled: boolean, isDesktopShell: boolean): string {
  return enabled && !isDesktopShell
    ? 'Đang bật tùy chọn, nhưng chỉ nghe được khi mở ứng dụng NEXA Desktop.'
    : '';
}
