export type StopSource = 'ui' | 'native' | 'hotkey';

// Start the stop on press. A pointer-generated click follows the same press;
// keyboard and accessibility activations have no preceding pointer event.
export function activatesStop(event: { type: string; button: number; detail: number; isPrimary?: boolean }): boolean {
  if (event.button !== 0) return false;
  if (event.type === 'pointerdown') return event.isPrimary === true;
  return event.type === 'click' && event.detail === 0;
}

export type StopStatus =
  | 'idle'
  | 'local_blocked_pending_ack'
  | 'stopped_acked'
  | 'local_blocked_unacked';

export interface StopSnapshot {
  readonly stopEpoch: number;
  readonly status: StopStatus;
  readonly message: string;
  readonly pendingAcks: number;
  readonly failedAcks: number;
}

/**
 * Pure lifecycle coordinator for full-stack Stop.
 * Enforces anti-re-entry between native double-Esc and renderer UI triggers,
 * fences in-flight HTTP sends whose turnId arrives after Stop, and never
 * treats Server/Speech cancellation acknowledgements as proof of physical halt.
 */
export class StopCoordinatorModel {
  private stopEpoch = 0;
  private status: StopStatus = 'idle';
  private pendingAcks = 0;
  private failedAcks = 0;
  private readonly cancelledTurnIds = new Set<string>();

  beginSend(): number {
    if (this.status === 'stopped_acked' || this.status === 'local_blocked_unacked') {
      this.status = 'idle';
    }
    return this.stopEpoch;
  }

  shouldCancelLateTurn(sendEpoch: number): boolean {
    return sendEpoch < this.stopEpoch;
  }

  shouldNotifyNative(source: StopSource): boolean {
    return source !== 'native';
  }

  beginStop(turnIdsToCancel: readonly string[], stopSpeech: boolean): {
    epoch: number;
    turnIds: string[];
    stopSpeech: boolean;
  } {
    this.stopEpoch++;
    const uniqueTurns = [...new Set(turnIdsToCancel.filter(Boolean))];
    for (const id of uniqueTurns) this.cancelledTurnIds.add(id);
    this.pendingAcks = uniqueTurns.length + (stopSpeech ? 1 : 0);
    this.failedAcks = 0;
    this.status = this.pendingAcks > 0 ? 'local_blocked_pending_ack' : 'stopped_acked';
    return { epoch: this.stopEpoch, turnIds: uniqueTurns, stopSpeech };
  }

  recordLateTurnCancel(epoch: number): boolean {
    if (epoch !== this.stopEpoch) return false;
    this.pendingAcks++;
    if (this.status !== 'local_blocked_unacked') {
      this.status = 'local_blocked_pending_ack';
    }
    return true;
  }

  recordAck(epoch: number, ok: boolean): StopSnapshot {
    if (epoch !== this.stopEpoch) return this.snapshot();
    if (this.pendingAcks > 0) this.pendingAcks--;
    if (!ok) this.failedAcks++;
    if (this.pendingAcks === 0) {
      this.status = this.failedAcks > 0 ? 'local_blocked_unacked' : 'stopped_acked';
    } else if (this.failedAcks > 0) {
      this.status = 'local_blocked_unacked';
    }
    return this.snapshot();
  }

  canAutoResume(): boolean {
    // Stop never grants automatic continuation. Only the Coordinator can release an Owner yield.
    return false;
  }

  wasTurnCancelled(turnId: string): boolean {
    return this.cancelledTurnIds.has(turnId);
  }

  currentEpoch(): number {
    return this.stopEpoch;
  }

  snapshot(): StopSnapshot {
    let message = '';
    if (this.status === 'local_blocked_pending_ack') {
      message = 'Đã chặn cục bộ; đang chờ máy chủ xác nhận dừng…';
    } else if (this.status === 'local_blocked_unacked') {
      message = 'Đã chặn cục bộ; chưa xác nhận dừng trên máy chủ.';
    } else if (this.status === 'stopped_acked') {
      message = 'Máy chủ đã nhận yêu cầu dừng; chưa xác minh Agent đã ngừng thao tác.';
    }
    return {
      stopEpoch: this.stopEpoch,
      status: this.status,
      message,
      pendingAcks: this.pendingAcks,
      failedAcks: this.failedAcks,
    };
  }
}
