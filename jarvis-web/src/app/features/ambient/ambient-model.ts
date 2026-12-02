export type AmbientVisualState =
  | 'idle'
  | 'listening'
  | 'thinking'
  | 'executing'
  | 'speaking'
  | 'completion'
  | 'partial'
  | 'waiting_approval'
  | 'error'
  | 'offline';

export type AmbientSurfaceState = AmbientVisualState | 'cloud_consent' | 'cancelled' | 'hidden';

export interface AmbientWindowSize {
  readonly width: number;
  readonly height: number;
}

export interface AmbientContentMetrics {
  readonly copyLength?: number;
  readonly subcopyLength?: number;
  readonly hasError?: boolean;
  readonly hasActions?: boolean;
  readonly hasWaveform?: boolean;
  readonly pendingQueueCount?: number;
  readonly composerExpanded?: boolean;
  readonly composerLines?: number;
  readonly hasComposerError?: boolean;
  readonly hasBackgroundNotice?: boolean;
}

export interface AmbientSizeOptions {
  readonly previous?: AmbientWindowSize | null;
  readonly previousState?: AmbientSurfaceState | null;
  readonly hysteresisPx?: number;
}

export const AMBIENT_SIZE_LIMITS = {
  minWidth: 384,
  maxWidth: 440,
  minHeight: 154,
  maxHeight: 280,
} as const;

export const AMBIENT_BASE_SIZES: Readonly<Record<AmbientSurfaceState, AmbientWindowSize>> = {
  idle: { width: 384, height: 154 },
  listening: { width: 384, height: 154 },
  thinking: { width: 384, height: 154 },
  executing: { width: 384, height: 154 },
  speaking: { width: 384, height: 154 },
  completion: { width: 384, height: 154 },
  partial: { width: 384, height: 162 },
  waiting_approval: { width: 408, height: 186 },
  cloud_consent: { width: 408, height: 186 },
  cancelled: { width: 384, height: 154 },
  error: { width: 384, height: 154 },
  offline: { width: 384, height: 154 },
  hidden: { width: 384, height: 154 },
};

function clampDim(value: number, min: number, max: number, fallback: number): number {
  if (!Number.isFinite(value)) return fallback;
  const rounded = Math.round(value);
  if (rounded < min) return min;
  if (rounded > max) return max;
  return rounded;
}

function safeNonNegative(value: number | undefined): number {
  if (value === undefined || !Number.isFinite(value) || value < 0) return 0;
  return value;
}

function applyAxisHysteresis(
  target: number,
  prev: number,
  threshold: number,
): number {
  const diff = target - prev;
  if (Math.abs(diff) < threshold) {
    return prev;
  }
  // Resist minor shrinks within the same state so partial transcripts do not bounce height.
  if (diff < 0 && Math.abs(diff) < threshold * 2) {
    return prev;
  }
  return target;
}

/** Computes bounded Ambient container dimensions with 11B defaults and anti-jitter hysteresis. */
export function ambientSize(
  state: AmbientSurfaceState,
  metrics: AmbientContentMetrics = {},
  options: AmbientSizeOptions = {},
): AmbientWindowSize {
  const base = AMBIENT_BASE_SIZES[state] ?? { width: 384, height: 154 };
  let w = base.width;
  let h = base.height;

  const copyLen = safeNonNegative(metrics.copyLength);
  const subLen = safeNonNegative(metrics.subcopyLength);
  const queueCount = safeNonNegative(metrics.pendingQueueCount);

  if (state === 'listening' || state === 'speaking') {
    if (copyLen > 150) {
      w = 408;
      h = 184;
    } else if (copyLen > 90) {
      w = 408;
      h = 172;
    }
  } else if (state === 'waiting_approval' || state === 'cloud_consent') {
    if (copyLen > 110) {
      w += 16;
      h += 12;
    }
    if (metrics.hasError) {
      h += 16;
    }
    if (queueCount > 1 && h < 194) {
      h += 8;
    }
  } else if (state === 'partial' || state === 'error') {
    if (copyLen > 110) {
      h += 14;
    }
    if (subLen > 60) {
      h += 8;
    }
  } else if (state === 'completion' || state === 'executing') {
    if (copyLen > 100) {
      w += 16;
      h += 10;
    }
  }

  if (state !== 'waiting_approval' && state !== 'cloud_consent' && state !== 'hidden') {
    if (metrics.composerExpanded) {
      const lines = Math.min(4, Math.max(1, Math.round(safeNonNegative(metrics.composerLines) || 1)));
      w = Math.max(w, 412);
      h += 24 + (lines - 1) * 18;
    }
    if (metrics.hasComposerError) {
      h += 20;
    }
    if (metrics.hasBackgroundNotice) {
      h += 34;
    }
  }

  let width = clampDim(
    w,
    AMBIENT_SIZE_LIMITS.minWidth,
    AMBIENT_SIZE_LIMITS.maxWidth,
    base.width,
  );
  let height = clampDim(
    h,
    AMBIENT_SIZE_LIMITS.minHeight,
    AMBIENT_SIZE_LIMITS.maxHeight,
    base.height,
  );

  const previous = options.previous;
  if (previous && options.previousState === state) {
    const threshold =
      options.hysteresisPx !== undefined && Number.isFinite(options.hysteresisPx)
        ? Math.max(1, options.hysteresisPx)
        : 8;
    const prevW = clampDim(
      previous.width,
      AMBIENT_SIZE_LIMITS.minWidth,
      AMBIENT_SIZE_LIMITS.maxWidth,
      width,
    );
    const prevH = clampDim(
      previous.height,
      AMBIENT_SIZE_LIMITS.minHeight,
      AMBIENT_SIZE_LIMITS.maxHeight,
      height,
    );
    width = applyAxisHysteresis(width, prevW, threshold);
    height = applyAxisHysteresis(height, prevH, threshold);
  }

  return { width, height };
}

/** Removes markdown markers, raw JSON blobs, PIDs, and UPPER_SNAKE_CASE error codes for compact Ambient display. */
export function sanitizeAmbientText(
  raw: string | null | undefined,
  fallback: string,
  maxLen = 110,
): string {
  if (!raw || typeof raw !== 'string') return fallback;
  let cleaned = raw.trim();
  if (!cleaned) return fallback;

  // Reject pure JSON payloads.
  if (
    (cleaned.startsWith('{') && cleaned.endsWith('}')) ||
    (cleaned.startsWith('[') && cleaned.endsWith(']'))
  ) {
    return fallback;
  }

  cleaned = cleaned
    // Strip inline JSON objects or key=val technical tokens.
    .replace(/\{[^}]{1,300}\}/g, ' ')
    .replace(/\b(?:pid|launchPid|applicationId|toolCode|errorCode)\s*[:=]\s*\S+/gi, ' ')
    // Strip UPPER_SNAKE_CASE codes inside parentheses or standalone.
    .replace(/\(\s*[A-Z][A-Z0-9_]{3,}\s*\)/g, ' ')
    .replace(/\b[A-Z]{2,}(?:_[A-Z0-9]{2,})+\b/g, ' ')
    // Strip markdown formatting noise.
    .replace(/[*`#]/g, '')
    .replace(/\s+/g, ' ')
    .replace(/\s+([.,!?;:])/g, '$1')
    .replace(/^[.,!?;:\-·\s]+|[.,;:\-·\s]+$/g, '')
    .trim();

  if (!cleaned || cleaned.length < 2) {
    return fallback;
  }

  if (cleaned.length > maxLen) {
    return `${cleaned.slice(0, Math.max(1, maxLen - 1)).trimEnd()}…`;
  }
  return cleaned;
}

export function ambientBadgeLabel(
  state: AmbientSurfaceState,
  serverConnected: boolean,
): string {
  switch (state) {
    case 'listening':
      return 'Đang lắng nghe…';
    case 'cloud_consent':
      return 'Xác nhận Cloud AI';
    case 'thinking':
      return 'Đang suy nghĩ…';
    case 'executing':
      return 'Đang thực thi';
    case 'waiting_approval':
      return 'Yêu cầu xác nhận';
    case 'speaking':
      return 'Đang nói';
    case 'completion':
      return 'Hoàn tất tác vụ';
    case 'partial':
      return 'Hoàn tất một phần';
    case 'cancelled':
      return 'Đã hủy ghi âm';
    case 'error':
      return 'Không thể hoàn tất';
    case 'offline':
      return serverConnected ? 'Agent ngoại tuyến' : 'Chưa kết nối máy chủ';
    case 'hidden':
      return 'Đang ẩn';
    default:
      return 'Chế độ chờ';
  }
}

export function formatAmbientOutcomeHeadline(input: {
  toolCode?: string | null;
  applicationName?: string | null;
  hasLaunchPid?: boolean;
  toolResult?: string | null;
  reply?: string | null;
}): string {
  if (input.toolCode === 'browser_open_in' && input.hasLaunchPid) {
    return 'Đã gửi liên kết tới trình duyệt';
  }
  const appName = input.applicationName?.trim();
  if (appName) {
    return `Đã mở ${sanitizeAmbientText(appName, 'ứng dụng', 40)}`;
  }
  const candidate = input.toolResult?.trim() || input.reply?.trim();
  return sanitizeAmbientText(candidate, 'Đã hoàn tất yêu cầu', 72);
}

export function formatAmbientPartialMessage(
  toolResult?: string | null,
  reply?: string | null,
): string {
  const raw = `${toolResult ?? ''} ${reply ?? ''}`.trim();
  if (/PLAYBACK_NOT_VERIFIED|PLAYBACK_BLOCKED|TARGET_CLOSED|PLAYBACK_TIMEOUT/i.test(raw)) {
    return 'Đã mở nhưng chưa xác minh được video đang phát.';
  }
  return sanitizeAmbientText(
    toolResult?.trim() || reply?.trim(),
    'Yêu cầu chỉ hoàn tất một phần.',
    96,
  );
}

export function formatAmbientErrorMessage(detail?: string | null): string {
  return sanitizeAmbientText(
    detail,
    'Không thể hoàn tất yêu cầu vừa rồi. Vui lòng thử lại.',
    96,
  );
}

function riskLabelVi(risk: string | null | undefined): string {
  switch ((risk ?? '').toUpperCase()) {
    case 'HIGH':
      return 'Rủi ro cao';
    case 'MEDIUM':
      return 'Rủi ro vừa';
    case 'LOW':
      return 'Rủi ro thấp';
    default:
      return '';
  }
}

export function formatAmbientApprovalMeta(input: {
  deviceName?: string | null;
  riskLevel?: string | null;
  countdownLabel?: string | null;
  queueCount?: number;
}): string {
  const parts: string[] = [];
  const device = input.deviceName?.trim();
  if (device) {
    parts.push(device);
  }
  const risk = riskLabelVi(input.riskLevel);
  if (risk) {
    parts.push(risk);
  }
  const countdown = input.countdownLabel?.trim();
  if (countdown) {
    parts.push(countdown);
  }
  if (input.queueCount && input.queueCount > 1) {
    parts.push(`Còn ${input.queueCount} chờ duyệt`);
  }
  return parts.join(' · ') || 'Cần xác nhận từ Owner';
}

export type AmbientComposerKeyAction = 'submit' | 'collapse' | 'newline' | 'ignore';

export interface AmbientComposerKeyInput {
  readonly key: string;
  readonly shiftKey: boolean;
  readonly isComposing: boolean;
  readonly keyCode?: number;
  readonly repeat?: boolean;
  readonly draft: string;
  readonly disabled: boolean;
}

export function canSubmitAmbientText(draft: string, disabled: boolean): boolean {
  return !disabled && typeof draft === 'string' && draft.trim().length > 0;
}

/**
 * Resolves Enter / Shift+Enter / Escape actions in the Ambient composer.
 * Always ignores IME composition frames (including keyCode 229 on WebView2/Windows).
 */
export function evaluateAmbientComposerKeydown(
  input: AmbientComposerKeyInput,
): AmbientComposerKeyAction {
  if (input.isComposing || input.keyCode === 229) {
    return 'ignore';
  }
  if (input.key === 'Escape') {
    return 'collapse';
  }
  if (input.key === 'Enter') {
    if (input.shiftKey) {
      return 'newline';
    }
    return !input.repeat && canSubmitAmbientText(input.draft, input.disabled)
      ? 'submit'
      : 'ignore';
  }
  return 'ignore';
}

export function estimateComposerLines(
  draft: string,
  charsPerLine = 26,
  maxLines = 4,
): number {
  const safeMax = Math.max(1, Math.round(maxLines));
  const safeWidth = Math.max(8, Math.round(charsPerLine));
  if (!draft) return 1;
  const rows = draft.split('\n');
  let total = 0;
  for (const row of rows) {
    total += Math.max(1, Math.ceil(row.length / safeWidth));
  }
  return Math.min(safeMax, Math.max(1, total));
}

export interface AmbientDragTriggerInput {
  readonly supported: boolean;
  readonly defaultPrevented: boolean;
  readonly button: number;
  readonly buttons?: number;
  readonly pointerType?: string;
  readonly isPrimary?: boolean;
  readonly inDragZone: boolean;
  readonly inInteractiveControl: boolean;
  readonly hasTextSelection: boolean;
}

export function shouldStartAmbientDrag(input: AmbientDragTriggerInput): boolean {
  if (!input.supported || input.defaultPrevented) return false;
  if (input.isPrimary === false) return false;
  if (input.pointerType && input.pointerType !== 'mouse' && input.pointerType !== 'pen') {
    return false;
  }
  if (input.button !== 0) return false;
  if (typeof input.buttons === 'number' && (input.buttons & 1) === 0) return false;
  return input.inDragZone && !input.inInteractiveControl && !input.hasTextSelection;
}
