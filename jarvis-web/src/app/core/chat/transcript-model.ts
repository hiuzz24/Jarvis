export type PendingSendState = 'sending' | 'uncertain_reconnect';

export interface PendingSendEntry {
  readonly localId: string;
  readonly conversationId: string | null;
  readonly content: string;
  readonly state: PendingSendState;
  readonly createdAt: number;
  readonly knownTurnIds: readonly string[];
}

export interface SendFailureInput {
  readonly httpStatus: number | null;
  readonly serverConnected: boolean;
  readonly timedOut: boolean;
}

export interface ConsentDecisionInput {
  readonly draft: string;
  readonly provider: string;
  readonly alwaysConsented: boolean;
  readonly explicitConsent: boolean;
  readonly pendingConsentText: string | null;
}

export interface ConsentDecisionResult {
  readonly action: 'ignore' | 'require_consent' | 'send';
  readonly content: string | null;
  readonly nextPendingConsentText: string | null;
}

export interface SendFailureTransitionInput {
  readonly failure: SendFailureInput;
  readonly content: string;
  readonly currentDraft: string;
  readonly currentPendingSend: PendingSendEntry | null;
  readonly currentPendingConsentText: string | null;
  readonly localId: string;
  readonly conversationId: string | null;
  readonly knownTurnIds: readonly string[];
  readonly now: number;
}

export interface SendFailureTransitionResult {
  readonly outcome: 'uncertain_reconnect' | 'error';
  readonly nextPendingConsentText: string | null;
  readonly nextPendingSend: PendingSendEntry | null;
  readonly nextDraft: string;
  readonly clearRetryKey: boolean;
}

export interface TurnCopyInput {
  readonly reply: string | null;
  readonly toolResult: string | null;
}

export interface SystemNoticeEvent {
  readonly id: string;
  readonly text: string;
  readonly tone: 'info' | 'warn' | 'danger';
}

export interface GroupedSystemNotice {
  readonly id: string;
  readonly text: string;
  readonly count: number;
  readonly tone: 'info' | 'warn' | 'danger';
}

export function classifySendFailure(input: SendFailureInput): 'uncertain_reconnect' | 'error' {
  if (
    input.timedOut ||
    !input.serverConnected ||
    input.httpStatus === null ||
    input.httpStatus === 0 ||
    input.httpStatus === 502 ||
    input.httpStatus === 503 ||
    input.httpStatus === 504
  ) {
    return 'uncertain_reconnect';
  }
  return 'error';
}

export function reconcilePendingSend(
  pending: PendingSendEntry | null,
  turns: readonly { readonly id: string; readonly input: string }[],
  activeConversationId: string | null,
): PendingSendEntry | null {
  if (!pending) return null;
  if (
    pending.conversationId !== null &&
    pending.conversationId !== activeConversationId
  ) {
    return null;
  }
  const target = pending.content.trim();
  if (!target) return pending;
  const known = new Set(pending.knownTurnIds);
  if (turns.some((t) => !known.has(t.id) && t.input.trim() === target)) {
    return null;
  }
  return pending;
}

/**
 * Adopts the newly created conversation ID when the first message in a blank
 * thread is still sending, preventing the optimistic bubble from flickering away.
 */
export function reconcilePendingSendOnConversationChange(
  pending: PendingSendEntry | null,
  previousConversationId: string | null,
  nextConversationId: string | null,
  isSending: boolean,
): PendingSendEntry | null {
  if (!pending) return null;
  if (
    previousConversationId === null &&
    nextConversationId !== null &&
    pending.conversationId === null &&
    isSending
  ) {
    return { ...pending, conversationId: nextConversationId };
  }
  return null;
}

export function resolveConsentDecision(
  input: ConsentDecisionInput,
): ConsentDecisionResult {
  const trimmedPending = input.pendingConsentText?.trim() ?? '';
  const normalizedPending = trimmedPending.length > 0 ? trimmedPending : null;
  const trimmedDraft = input.draft.trim();

  if (input.provider !== 'mock' && !input.alwaysConsented) {
    if (!input.explicitConsent) {
      if (!trimmedDraft) {
        return { action: 'ignore', content: null, nextPendingConsentText: null };
      }
      return {
        action: 'require_consent',
        content: trimmedDraft,
        nextPendingConsentText: trimmedDraft,
      };
    }

    if (normalizedPending && (!trimmedDraft || trimmedDraft === normalizedPending)) {
      return {
        action: 'send',
        content: normalizedPending,
        nextPendingConsentText: normalizedPending,
      };
    }
    if (trimmedDraft) {
      return {
        action: 'require_consent',
        content: trimmedDraft,
        nextPendingConsentText: trimmedDraft,
      };
    }
    return { action: 'ignore', content: null, nextPendingConsentText: null };
  }

  const content =
    input.explicitConsent && normalizedPending ? normalizedPending : trimmedDraft;
  if (!content) {
    return { action: 'ignore', content: null, nextPendingConsentText: null };
  }
  return { action: 'send', content, nextPendingConsentText: null };
}

export function resolveSendFailureTransition(
  input: SendFailureTransitionInput,
): SendFailureTransitionResult {
  const outcome = classifySendFailure(input.failure);
  if (outcome === 'uncertain_reconnect') {
    const nextPendingSend: PendingSendEntry = input.currentPendingSend
      ? { ...input.currentPendingSend, state: 'uncertain_reconnect' }
      : {
          localId: input.localId,
          conversationId: input.conversationId,
          content: input.content,
          state: 'uncertain_reconnect',
          createdAt: input.now,
          knownTurnIds: input.knownTurnIds,
        };
    return {
      outcome: 'uncertain_reconnect',
      nextPendingConsentText: null,
      nextPendingSend,
      nextDraft: input.currentDraft,
      clearRetryKey: false,
    };
  }

  return {
    outcome: 'error',
    nextPendingConsentText: null,
    nextPendingSend: null,
    nextDraft: input.currentDraft.trim() ? input.currentDraft : input.content,
    clearRetryKey:
      input.failure.httpStatus !== null &&
      input.failure.httpStatus >= 400 &&
      input.failure.httpStatus < 500,
  };
}

export function canCancelTurnStatus(status: string | null | undefined): boolean {
  return status === 'QUEUED' || status === 'RUNNING' || status === 'WAITING_TOOL';
}

export function mergeCancelledTurn<
  T extends { readonly status: string; readonly reply: string | null; readonly toolResult: string | null },
>(existing: T, cancelled: T): T {
  return {
    ...existing,
    ...cancelled,
    reply: cancelled.reply && cancelled.reply.trim() ? cancelled.reply : existing.reply,
    toolResult: cancelled.toolResult && cancelled.toolResult.trim() ? cancelled.toolResult : existing.toolResult,
  };
}

export function buildTurnCopyText(turn: TurnCopyInput): string {
  const parts: string[] = [];
  const reply = turn.reply?.trim() ?? '';
  const toolResult = turn.toolResult?.trim() ?? '';
  if (reply) parts.push(reply);
  if (toolResult && toolResult !== reply) parts.push(toolResult);
  return parts.join('\n\n');
}

export function groupSystemEvents(
  events: readonly SystemNoticeEvent[],
): GroupedSystemNotice[] {
  const grouped: GroupedSystemNotice[] = [];
  for (const event of events) {
    const clean = event.text.trim();
    if (!clean) continue;
    const prev = grouped.at(-1);
    if (prev && prev.tone === event.tone && prev.text === clean) {
      grouped[grouped.length - 1] = { ...prev, count: prev.count + 1 };
    } else {
      grouped.push({ id: event.id, text: clean, count: 1, tone: event.tone });
    }
  }
  return grouped;
}
