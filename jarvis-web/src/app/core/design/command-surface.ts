/** Visual projection only. A glow must never change a turn or authorise a tool. */
export type EdgeState = 'ready' | 'listening' | 'thinking' | 'approval' | 'executing';

export function commandEdge(state: string, needsDecision = false, busy = false): EdgeState {
  if (needsDecision || state === 'waiting_approval' || state === 'cloud_consent') return 'approval';
  if (state === 'executing' || state === 'speaking') return 'executing';
  if (state === 'listening') return 'listening';
  if (state === 'thinking' || busy) return 'thinking';
  return 'ready';
}

/** A shortcut applies only to the focused decision, never to persistent trust. */
export function approvalShortcut(
  event: Pick<KeyboardEvent, 'key' | 'altKey' | 'shiftKey' | 'ctrlKey' | 'metaKey' | 'repeat' | 'isComposing' | 'defaultPrevented'>,
  enabled: boolean,
  plainKeys = false,
): boolean | null {
  if (!enabled || event.ctrlKey || event.metaKey || event.shiftKey ||
      event.defaultPrevented || event.repeat || event.isComposing) return null;
  if (!event.altKey) {
    if (!plainKeys) return null;
    if (event.key === 'Enter') return true;
    if (event.key === 'Escape') return false;
    return null;
  }
  switch (event.key.toLowerCase()) {
    case 'y': return true;
    case 'n': return false;
    default: return null;
  }
}
