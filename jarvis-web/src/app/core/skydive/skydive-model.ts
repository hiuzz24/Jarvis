export type DockPosition = 'left' | 'center' | 'right';
export type CursorSpeed = 'standard' | 'fastest';
export type OrbVisualMode = 'listening' | 'executing' | 'approval' | 'idle';
export type NoteTheme = 'light' | 'dark' | 'amber';

export interface OverlayShape {
  readonly id: string;
  readonly kind: 'circle' | 'box' | 'arrow';
  readonly x: number;
  readonly y: number;
  readonly w?: number;
  readonly h?: number;
  readonly x2?: number;
  readonly y2?: number;
  readonly color?: string;
}

export interface OverlayNote {
  readonly brief?: string;
  readonly expiresAt?: number;
  readonly placement?: 'top-center' | 'anchored';
  readonly id: string;
  readonly x: number;
  readonly y: number;
  readonly text: string;
  readonly theme: NoteTheme;
}

export interface VirtualCursorState {
  readonly visible: boolean;
  readonly x: number;
  readonly y: number;
  readonly clicking: boolean;
  readonly stale: boolean;
  readonly label: string;
}

export interface OverlayScene {
  readonly shapes: readonly OverlayShape[];
  readonly notes: readonly OverlayNote[];
  readonly cursor: VirtualCursorState;
}

export const INITIAL_CURSOR: VirtualCursorState = {
  visible: false,
  x: 0,
  y: 0,
  clicking: false,
  stale: false,
  label: 'NEXA',
};

export const EMPTY_OVERLAY_SCENE: OverlayScene = {
  shapes: [],
  notes: [],
  cursor: INITIAL_CURSOR,
};

export type OverlayAction =
  | { type: 'SHOW_NOTE'; note: OverlayNote }
  | { type: 'SHOW_ANNOTATION'; shape: OverlayShape; note?: OverlayNote }
  | { type: 'DISMISS_NOTE'; id: string }
  | { type: 'SET_NOTE_THEME'; id: string; theme: NoteTheme }
  | { type: 'MOVE_CURSOR'; x: number; y: number; clicking?: boolean; label?: string }
  | { type: 'MARK_STALE' }
  | { type: 'CLEAR_ALL' };

export function reduceOverlayScene(scene: OverlayScene, action: OverlayAction): OverlayScene {
  switch (action.type) {
    case 'SHOW_NOTE': {
      const next = scene.notes.filter((n) => n.id !== action.note.id && !(action.note.id.startsWith('reply-') && n.id.startsWith('reply-')));
      return {
        ...scene,
        notes: [...next.slice(-3), { ...action.note, text: fullNoteText(action.note.text) }],
      };
    }
    case 'SHOW_ANNOTATION': {
      const shapes = [...scene.shapes.filter((s) => s.id !== action.shape.id).slice(-5), action.shape];
      const notes = action.note
        ? [
            ...scene.notes.filter((n) => n.id !== action.note!.id).slice(-3),
            { ...action.note, text: fullNoteText(action.note.text) },
          ]
        : scene.notes;
      return { ...scene, shapes, notes };
    }
    case 'DISMISS_NOTE':
      return {
        ...scene,
        notes: scene.notes.filter((n) => n.id !== action.id),
      };
    case 'SET_NOTE_THEME':
      return {
        ...scene,
        notes: scene.notes.map((n) => (n.id === action.id ? { ...n, theme: action.theme } : n)),
      };
    case 'MOVE_CURSOR':
      return {
        ...scene,
        cursor: {
          visible: true,
          x: action.x,
          y: action.y,
          clicking: Boolean(action.clicking),
          stale: false,
          label: action.label || 'NEXA',
        },
      };
    case 'MARK_STALE':
      return {
        shapes: [],
        notes: scene.notes,
        cursor: { ...scene.cursor, visible: false, clicking: false, stale: true },
      };
    case 'CLEAR_ALL':
      return EMPTY_OVERLAY_SCENE;
  }
}

export function normalizeDockPosition(raw: string | null | undefined): DockPosition {
  if (raw === 'left' || raw === 'right') return raw;
  return 'center';
}

export function normalizeCursorSpeed(raw: string | null | undefined): CursorSpeed {
  return raw === 'standard' ? 'standard' : 'fastest';
}

export function computeDockSnap(clientX: number, viewportWidth: number): DockPosition {
  if (!Number.isFinite(clientX) || !Number.isFinite(viewportWidth) || viewportWidth <= 0) {
    return 'center';
  }
  const ratio = clientX / viewportWidth;
  if (ratio < 0.33) return 'left';
  if (ratio > 0.67) return 'right';
  return 'center';
}

export function isDoubleEscape(nowMs: number, lastMs: number | null, windowMs = 1000): boolean {
  if (lastMs === null || lastMs <= 0 || nowMs < lastMs) return false;
  return nowMs - lastMs < windowMs;
}

const TECH_PREFIXES = [
  /kết\s*quả\s*agent\s*đã\s*xác\s*minh[^.\n]*[.\n]?/gi,
  /đã\s*xác\s*minh\s*bước[^.\n]*[.\n]?/gi,
  /\[(?:INFO|WARN|ERROR|DEBUG)\][^\n]*/gi,
  /^\s*at\s+[\w.$]+\([^)]*\)\s*$/gm,
  /\b(?:Exception|Error|NullPointerException|IllegalStateException|RuntimeException)\s*:\s*[^\n]*/g,
];

/**
 * Strips verbose technical status boilerplate, stacktraces, and raw JSON fragments
 * before displaying any message in an on-screen Skydive note.
 */
export function formatCleanNoteText(raw: string | null | undefined, maxLen = Number.POSITIVE_INFINITY): string {
  if (!raw) return '';
  let text = raw.replace(/\r/g, '');
  // Drop fenced code / JSON blocks that would clutter the screen.
  text = text.replace(/```[\s\S]*?```/g, '').trim();
  for (const re of TECH_PREFIXES) {
    text = text.replace(re, ' ');
  }
  // Remove inline JSON objects like {"status":"OK",...}
  text = text.replace(/\{\s*"[^"]+"\s*:[\s\S]{0,400}\}/g, ' ');
  text = text.replace(/\s+/g, ' ').trim();
  if (!text) return '';
  if (text.length <= maxLen) return text;
  return text.slice(0, maxLen - 1).trimEnd() + '…';
}

export function humanizeApprovalSummary(toolCode: string, args?: Record<string, unknown> | null): string {
  const target =
    (typeof args?.['path'] === 'string' && args['path']) ||
    (typeof args?.['file'] === 'string' && args['file']) ||
    (typeof args?.['target'] === 'string' && args['target']) ||
    (typeof args?.['to'] === 'string' && args['to']) ||
    (typeof args?.['title'] === 'string' && args['title']) ||
    (typeof args?.['app'] === 'string' && args['app']) ||
    '';
  const shortTarget = target.length > 42 ? '…' + target.slice(-40) : target;
  switch (toolCode) {
    case 'delete_file':
    case 'file_control':
      return shortTarget ? `Xác nhận thao tác tệp: ${shortTarget}?` : 'Xác nhận thao tác tệp nhạy cảm?';
    case 'send_email':
    case 'send_message':
      return shortTarget ? `Gửi nội dung tới ${shortTarget}?` : 'Xác nhận gửi tin nhắn / email?';
    case 'close_application':
      return shortTarget ? `Đóng ứng dụng ${shortTarget}?` : 'Xác nhận đóng ứng dụng?';
    case 'lock_screen':
      return 'Khóa màn hình Windows ngay?';
    case 'write_clipboard':
      return 'Ghi nội dung mới vào khay nhớ tạm?';
    default:
      return shortTarget ? `Duyệt thao tác với ${shortTarget}?` : 'Duyệt thao tác nhạy cảm này?';
  }
}

export function needsFirstTimeCloudConsent(
  consents: readonly { provider: string; mode: string }[],
  provider: string,
  dismissedOnce: boolean,
): boolean {
  if (dismissedOnce) return false;
  const entry = consents.find((c) => c.provider === provider);
  return !entry || entry.mode === 'ASK';
}

export function buildCirclePath(cx: number, cy: number, rx: number, ry: number): string {
  return [
    `M ${(cx - rx * 0.92).toFixed(1)} ${(cy - ry * 0.32).toFixed(1)}`,
    `C ${(cx - rx * 0.72).toFixed(1)} ${(cy - ry * 1.18).toFixed(1)}, ${(cx + rx * 0.9).toFixed(1)} ${(cy - ry * 1.14).toFixed(1)}, ${(cx + rx * 1.02).toFixed(1)} ${(cy - ry * 0.06).toFixed(1)}`,
    `C ${(cx + rx * 1.1).toFixed(1)} ${(cy + ry * 0.98).toFixed(1)}, ${(cx - rx * 0.72).toFixed(1)} ${(cy + ry * 1.12).toFixed(1)}, ${(cx - rx * 0.98).toFixed(1)} ${(cy + ry * 0.14).toFixed(1)}`,
    `C ${(cx - rx * 1.04).toFixed(1)} ${(cy - ry * 0.24).toFixed(1)}, ${(cx - rx * 0.78).toFixed(1)} ${(cy - ry * 0.62).toFixed(1)}, ${(cx - rx * 0.42).toFixed(1)} ${(cy - ry * 0.82).toFixed(1)}`,
  ].join(' ');
}

export function buildCurvedArrowPath(x1: number, y1: number, x2: number, y2: number): { shaft: string; head: string } {
  const ctrlX = (x1 + x2) / 2;
  const ctrlY = y1 + 14;
  return {
    shaft: `M ${x1.toFixed(1)} ${y1.toFixed(1)} Q ${ctrlX.toFixed(1)} ${ctrlY.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`,
    head: `M ${(x2 - 6).toFixed(1)} ${(y2 - 5).toFixed(1)} L ${x2.toFixed(1)} ${y2.toFixed(1)} L ${(x2 - 7).toFixed(1)} ${(y2 + 4).toFixed(1)}`,
  };
}

/** Full reply content is user data: preserve code, JSON and line breaks for Details/Copy. */
export function fullNoteText(raw: string | null | undefined): string { return (raw ?? "").replace(/\r\n?/g, "\n").trim(); }
