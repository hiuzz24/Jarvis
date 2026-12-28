import type { OrbVisualMode } from './skydive-model';

export type ProjectionState =
  | 'IDLE'
  | 'OBSERVING'
  | 'DECIDING'
  | 'WAIT_APPROVAL'
  | 'EXECUTING'
  | 'VERIFYING'
  | 'WAIT_USER'
  | 'PAUSED_OWNER'
  | 'STOPPING'
  | 'STOPPED'
  | 'FAILED'
  | 'BLOCKED'
  | 'UNKNOWN'
  | 'PARTIAL'
  | 'COMPLETED';

export const PROJECTION_SCHEMA = 'projection-v2';

export interface CoordinatorProjection {
  readonly schemaVersion: string;
  readonly runId: string | null;
  readonly conversationId: string | null;
  readonly epoch: number;
  readonly revision: number;
  readonly state: ProjectionState;
  readonly mode: 'GUIDE' | 'BACKGROUND' | 'DRIVE';
  readonly actionId: string | null;
  readonly observationId: string | null;
  readonly effectStatus: string | null;
  readonly evidenceRef: string | null;
  readonly canStop: boolean;
  readonly canResume: boolean;
  readonly approvalPending: boolean;
  readonly reasonCode: string | null;
  readonly summary: string;
  /** Server evidence that every effect was observed before the reply. Absent on older servers. */
  readonly goalVerified?: boolean;
  readonly outcome?: 'ANSWERED' | 'VERIFIED' | 'UNVERIFIED' | null;
  readonly actionLabel?: string | null;
}

export function isSupportedProjection(value: CoordinatorProjection | null): value is CoordinatorProjection {
  return value?.schemaVersion === PROJECTION_SCHEMA || value?.schemaVersion === 'projection-v1';
}

/** The Orb shows "done" only for an effect observed afterwards: an answer such as "Chưa làm được" did nothing (1135 3722271). */
export function completionShownAsDone(projection: CoordinatorProjection | null): boolean {
  return isSupportedProjection(projection) && projection.state === 'COMPLETED' && projection.goalVerified === true;
}

export interface ProjectionReduceResult {
  readonly projection: CoordinatorProjection | null;
  readonly accepted: boolean;
  readonly needsSnapshotResync: boolean;
}

/**
 * Applies a versioned Coordinator projection while rejecting stale epochs/revisions
 * and signalling snapshot resync when a revision gap occurs.
 */
export function applyProjection(
  current: CoordinatorProjection | null,
  incoming: CoordinatorProjection | null,
): ProjectionReduceResult {
  if (!isSupportedProjection(incoming)) {
    return { projection: current, accepted: false, needsSnapshotResync: false };
  }
  if (!current || !current.runId || !incoming.runId || current.runId !== incoming.runId) {
    return { projection: incoming, accepted: true, needsSnapshotResync: false };
  }
  if (incoming.epoch < current.epoch) {
    return { projection: current, accepted: false, needsSnapshotResync: false };
  }
  if (incoming.epoch > current.epoch) {
    return { projection: incoming, accepted: true, needsSnapshotResync: false };
  }
  if (incoming.revision < current.revision) {
    return { projection: current, accepted: false, needsSnapshotResync: false };
  }
  const gap = incoming.revision > current.revision + 1;
  return { projection: incoming, accepted: true, needsSnapshotResync: gap };
}

export type WindowChoice = 'ALLOW' | 'KEEP';

export function windowChoiceTurn(
  projection: CoordinatorProjection | null,
  turnId: string | null,
  conversationId: string | null,
  connected: boolean,
  cancelled: boolean,
): string | null {
  if (!connected || cancelled || !turnId || !conversationId || !isSupportedProjection(projection) ||
      projection.runId !== turnId || projection.conversationId !== conversationId ||
      projection.state !== 'WAIT_USER' || projection.reasonCode !== 'WINDOW_SCOPE_CHOICE' ||
      !projection.canStop || !projection.canResume || projection.approvalPending) return null;
  return turnId;
}

export type PauseAction = 'pause' | 'resume';

export function pauseAction(
  projection: CoordinatorProjection | null,
  turnId: string | null,
  connected: boolean,
  cancelled: boolean,
): PauseAction | null {
  if (!connected || cancelled || !turnId || !isSupportedProjection(projection) ||
      projection.runId !== turnId || !projection.canStop) return null;
  if (projection.state === 'PAUSED_OWNER') return projection.canResume && !projection.approvalPending ? 'resume' : null;
  return ['OBSERVING', 'DECIDING', 'EXECUTING', 'VERIFYING', 'WAIT_APPROVAL'].includes(projection.state)
    ? 'pause' : null;
}

export function orbModeFromProjection(
  projection: CoordinatorProjection | null,
  hasApprovalCard: boolean,
  textMode: boolean,
): OrbVisualMode {
  if (hasApprovalCard || projection?.state === 'WAIT_APPROVAL') return 'approval';
  if (
    projection &&
    (projection.state === 'OBSERVING' ||
      projection.state === 'DECIDING' ||
      projection.state === 'EXECUTING' ||
      projection.state === 'VERIFYING' ||
      projection.state === 'STOPPING')
  ) {
    return 'executing';
  }
  if (textMode) return 'idle';
  return 'listening';
}

export function whisperCaptionFromState(
  projection: CoordinatorProjection | null,
  connected: boolean,
  stopMessage: string,
): string {
  if (stopMessage) return stopMessage;
  if (!connected) return 'Mất kết nối máy chủ.';
  if (!projection) return '';
  switch (projection.state) {
    case 'OBSERVING':
      return 'Đang quan sát…';
    case 'DECIDING':
      return 'Đang suy nghĩ…';
    case 'EXECUTING': {
      const label = projection.schemaVersion === PROJECTION_SCHEMA ? projection.actionLabel?.trim() : null;
      return label ? label : 'Đang thao tác…';
    }
    case 'VERIFYING':
      return 'Đang kiểm tra kết quả…';
    case 'WAIT_APPROVAL':
      return 'Đang chờ bạn duyệt.';
    case 'WAIT_USER':
      return projection.reasonCode === 'WINDOW_SCOPE_CHOICE' ? 'Bạn muốn dùng cửa sổ nào?' : 'Cần bạn hướng dẫn thêm.';
    case 'PAUSED_OWNER':
      return projection.reasonCode === 'OWNER_PAUSED' ? 'Đã tạm dừng.' : 'Bạn đang điều khiển.';
    case 'STOPPING':
      return 'Đang dừng thao tác…';
    case 'STOPPED':
      return 'Đã dừng an toàn.';
    case 'FAILED':
      return 'Dừng chưa hoàn tất — kiểm tra thao tác đang chạy.';
    case 'BLOCKED':
      return 'Đã chặn để bảo vệ quyền riêng tư/phạm vi.';
    case 'UNKNOWN':
      return 'Kết quả chưa được xác minh.';
    case 'PARTIAL':
      return 'Đã hoàn tất một phần.';
    case 'COMPLETED':
      return completionShownAsDone(projection) || projection.outcome === 'ANSWERED' ? '' : 'Đã làm, chưa xác minh được.';
    default:
      return '';
  }
}

/** Captions of a finished run fade; a Stop the server has not confirmed and requests to the Owner stay. */
export function captionFades(projection: CoordinatorProjection | null, connected: boolean, unconfirmed: boolean): boolean {
  return connected && !unconfirmed && !!projection && ['STOPPED', 'COMPLETED', 'PARTIAL', 'UNKNOWN'].includes(projection.state);
}

export function shouldDisplayTurnNote(
  turnId: string | null | undefined,
  initialHydratedTurnId: string | null,
  hasHydrated: boolean,
): boolean {
  if (!turnId || !hasHydrated) return false;
  return turnId !== initialHydratedTurnId;
}
