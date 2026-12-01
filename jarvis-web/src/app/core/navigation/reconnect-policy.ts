export const RECONNECT_BASE_MS = 1500;
export const RECONNECT_MAX_MS = 15_000;
export const MANUAL_RETRY_THRESHOLD = 6;

export interface ReconnectState {
  readonly consecutiveFailures: number;
  readonly showManualRetry: boolean;
}

export interface ReconnectDecision {
  readonly nextState: ReconnectState;
  readonly shouldSchedule: boolean;
  readonly delayMs: number;
}

export function initialReconnectState(): ReconnectState {
  return {
    consecutiveFailures: 0,
    showManualRetry: false,
  };
}

export function computeReconnectDelayMs(
  failures: number,
  randomUnit: number = Math.random(),
): number {
  const attempt = Number.isFinite(failures) ? Math.max(1, Math.floor(failures)) : 1;
  const u = Number.isFinite(randomUnit) ? Math.max(0, Math.min(1, randomUnit)) : 0.5;
  const exponent = Math.min(attempt - 1, 10);
  const capped = Math.min(RECONNECT_BASE_MS * Math.pow(2, exponent), RECONNECT_MAX_MS);
  const minMs = Math.max(RECONNECT_BASE_MS, Math.round(capped * 0.85));
  const maxMs = Math.min(RECONNECT_MAX_MS, Math.round(capped * 1.15));
  return Math.round(minMs + u * (maxMs - minMs));
}

export function onReconnectFailure(
  state: ReconnectState,
  randomUnit: number = Math.random(),
): ReconnectDecision {
  const consecutiveFailures = Math.max(0, Math.floor(state.consecutiveFailures)) + 1;
  return {
    nextState: {
      consecutiveFailures,
      showManualRetry: consecutiveFailures >= MANUAL_RETRY_THRESHOLD,
    },
    shouldSchedule: true,
    delayMs: computeReconnectDelayMs(consecutiveFailures, randomUnit),
  };
}

export function onReconnectReset(): ReconnectState {
  return initialReconnectState();
}
