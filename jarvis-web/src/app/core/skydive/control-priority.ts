/**
 * Orb mirror of dev.jarvis.shared.protocol.ControlPriority. Keep ranks identical; tests/orb checks every pair.
 * Lower rank wins: Stop, Owner takeover, Pause, then a new command or steering.
 */
export type ControlSignal = 'STOP' | 'OWNER_TAKEOVER' | 'PAUSE' | 'NEW_COMMAND' | 'STEERING' | 'NONE';

export const CONTROL_RANK: Readonly<Record<ControlSignal, number>> = {
  STOP: 0,
  OWNER_TAKEOVER: 1,
  PAUSE: 2,
  NEW_COMMAND: 3,
  STEERING: 3,
  NONE: 9,
};

const HALTS: ReadonlySet<ControlSignal> = new Set(['STOP', 'OWNER_TAKEOVER', 'PAUSE']);

export function resolveControl(current: ControlSignal, incoming: ControlSignal): ControlSignal {
  if (CONTROL_RANK[incoming] < CONTROL_RANK[current]) return incoming;
  if (CONTROL_RANK[incoming] > CONTROL_RANK[current]) return current;
  return HALTS.has(current) ? current : incoming;
}

export function haltsInput(signal: ControlSignal): boolean {
  return HALTS.has(signal);
}
