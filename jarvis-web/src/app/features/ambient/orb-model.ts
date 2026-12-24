export type OrbPhase = 'idle' | 'listening' | 'thinking' | 'approval' | 'executing' | 'private' | 'done' | 'error';
export const orbLabels: Readonly<Record<OrbPhase,string>> = {
  idle: 'Sẵn sàng', done: 'Hoàn tất', listening: 'Đang nghe', thinking: 'Đang suy luận',
  approval: 'Chờ bạn duyệt', executing: 'Đang thực thi', private: 'Chờ bạn thao tác', error: 'Cần chú ý',
};

export interface OrbActivity {
  decision: boolean;
  task: string | undefined;
  running: boolean;
  listening: boolean;
  thinking: boolean;
  error: boolean;
  done?: boolean;
}

export function orbPhase(a: OrbActivity): OrbPhase {
  if (a.decision) return 'approval';
  if (a.task === 'PRIVATE' || a.task === 'WAITING_USER' || a.task === 'UAC_SECURE_DESKTOP') return 'private';
  if (a.running) return 'executing';
  if (a.listening) return 'listening';
  if (a.thinking) return 'thinking';
  if (a.error) return 'error';
  if (a.done) return 'done';
  return 'idle';
}

export type Layer = 'orb' | 'card' | 'panel' | 'pill';

export const DONE_TIMEOUT = 5000;
export const MORPH_MS = 420;

export function collapseToOrb(phase: OrbPhase, composing: boolean, pinnedRest: boolean): boolean {
  if (composing || phase === 'error') return false;
  return phase !== 'idle' || pinnedRest;
}

export function canHideResult(phase: OrbPhase, pinned: boolean, composing: boolean, pending: boolean): boolean {
  return phase === 'done' && !pinned && !composing && !pending;
}

export function doubleEscape(now: number, previous: number | null): boolean {
  return previous !== null && now >= previous && now > previous && now - previous <= 1000;
}

export function isDrag(dx: number, dy: number): boolean {
  return Math.hypot(dx, dy) >= 5;
}

export function snapOrb(value: number, size: number, released: boolean): number {
  const lo = Math.min(52, size / 2);
  const hi = size - lo;
  if (released && value < lo + 22) return lo;
  if (released && value > hi - 22) return hi;
  return Math.max(lo, Math.min(hi, value));
}
