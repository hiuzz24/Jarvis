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

export const AMBIENT_SIZE_LIMITS = {
  minWidth: 104, maxWidth: 492, minHeight: 104, maxHeight: 620,
} as const;

export const AMBIENT_BASE_SIZES = {
  pill: {width:412,height:176},
  orb: {width:104,height:104},
  card: {width:372,height:170},
  panel: {width:440,height:620},
} as const;
export const badgeDockY = (y: number, height: number, browser: boolean): number => Math.min(Math.max(26, y), Math.max(26, height - (browser ? 132 : 92)));

/** The measured card replaces estimates based on string lengths. The 106 logical
 * pixels are the orb, its halo, the gap and the top inset. Avoid sub-pixel jitter. */
export function ambientSize(
  layer: keyof typeof AMBIENT_BASE_SIZES,
  measuredHeight = 0,
  previous?: AmbientWindowSize,
): AmbientWindowSize {
  const base = AMBIENT_BASE_SIZES[layer];
  if (layer !== 'card' || !Number.isFinite(measuredHeight)) return base;
  const height = Math.min(AMBIENT_SIZE_LIMITS.maxHeight, Math.max(base.height, 106 + Math.ceil(measuredHeight)));
  if (previous?.width === base.width && previous.height >= height && previous.height - height < 3) return previous;
  return {width:base.width, height};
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
    const end = cleaned.lastIndexOf(' ', maxLen - 1);
    return end > 0 ? `${cleaned.slice(0, end)}…` : fallback;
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
  errorCode?: string | null,
): string {
  const raw = `${errorCode ?? ''} ${toolResult ?? ''} ${reply ?? ''}`.trim();
  if (/PLAYBACK_NOT_VERIFIED|PLAYBACK_BLOCKED|TARGET_CLOSED|PLAYBACK_TIMEOUT/i.test(raw)) {
    return 'Chưa xác minh được video đang phát.';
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

/** Shared CSS-pixel geometry for independent orb, task label and composer.
 * All surfaces stay inside the host even at a saved top/bottom anchor. */
export function ambientLayout(w: number, h: number, anchorX: number, savedY: number | undefined,
  host: boolean, topAnchor: boolean, composer: boolean, panel: boolean, statusHeight: number) {
  const padding = 12, orbRadius = 26, gap = 10;
  const safeStatus = Math.max(0, Math.min(statusHeight, 112));
  const tail = orbRadius + (safeStatus ? gap + safeStatus : 0) + (composer ? gap + 56 : 0);
  const minY = padding + orbRadius;
  const maxY = Math.max(minY, h - padding - tail - (host ? 0 : 44));
  const naturalY = host ? (topAnchor ? minY : maxY) : (savedY ?? (topAnchor ? minY : maxY));
  const y = Math.max(minY, Math.min(maxY, naturalY));
  const width = Math.min(Math.max(0, w - 24), panel ? 420 : 352);
  const dockWidth = Math.max(composer ? Math.min(w - 24, 380) : 52, safeStatus ? width : 52);
  const dockX = Math.max(padding + dockWidth/2, Math.min(w - padding - dockWidth/2, anchorX));
  const below = host ? topAnchor : y < h/2;
  const room = Math.max(0, (below ? h-y-tail : y) - 44);
  return {x:dockX, y, dockX, below, room, statusY:y+orbRadius+gap,
    statusWidth:width, composerY:y+orbRadius+gap+(safeStatus ? safeStatus+gap : 0),
    left:Math.max(padding, Math.min(w-width-padding, dockX-width/2)),
    top:below ? y+tail+16 : null, bottom:below ? null : h-y+44};
}

/** A visible status/transcript needs a card-sized HWND even when the input is folded. */
export function ambientHostLayer(layer: 'orb'|'pill'|'card'|'panel', statusHeight: number): 'orb'|'pill'|'card'|'panel' {
  return layer === 'orb' && statusHeight > 0 ? 'card' : layer;
}
