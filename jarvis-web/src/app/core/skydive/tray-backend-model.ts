import type { DesktopExecutionMode } from '../services/chat-service';

export type SyncState = 'idle' | 'pending' | 'acked' | 'error';

export interface TrayBackendState {
  readonly executionMode: DesktopExecutionMode;
  readonly executionModeSync: SyncState;
  readonly executionModeSeq: number;
  readonly localVadEnabled: boolean;
  readonly localVadSync: SyncState;
  readonly localVadSeq: number;
  readonly localVadDeviceId: string | null;
  readonly error: string;
}

export function initialTrayBackendState(): TrayBackendState {
  return {
    executionMode: 'BACKGROUND',
    executionModeSync: 'idle',
    executionModeSeq: 0,
    localVadEnabled: false,
    localVadSync: 'idle',
    localVadSeq: 0,
    localVadDeviceId: null,
    error: '',
  };
}

export function targetModeFromNoFocus(backgroundNoFocus: boolean): DesktopExecutionMode {
  return backgroundNoFocus ? 'BACKGROUND' : 'DRIVE';
}

export function noFocusFromExecutionMode(mode: DesktopExecutionMode): boolean {
  return mode !== 'DRIVE';
}

export function beginExecutionModeChange(
  state: TrayBackendState,
  targetMode: DesktopExecutionMode,
): { state: TrayBackendState; seq: number; targetMode: DesktopExecutionMode } {
  const seq = state.executionModeSeq + 1;
  return {
    state: {
      ...state,
      executionModeSync: 'pending',
      executionModeSeq: seq,
      error: '',
    },
    seq,
    targetMode,
  };
}

export function finishExecutionModeChange(
  state: TrayBackendState,
  seq: number,
  confirmedMode: DesktopExecutionMode | null,
  errorMessage = 'Không thể đổi chế độ điều khiển (máy chủ từ chối hoặc ngoại tuyến).',
): TrayBackendState {
  if (seq !== state.executionModeSeq) return state;
  if (confirmedMode === null) {
    return {
      ...state,
      executionModeSync: 'error',
      error: errorMessage,
    };
  }
  return {
    ...state,
    executionMode: confirmedMode,
    executionModeSync: 'acked',
    error: '',
  };
}

export function beginLocalVadChange(
  state: TrayBackendState,
  deviceId: string | null,
  deviceOnline: boolean,
  desiredEnabled: boolean,
): { allowed: boolean; state: TrayBackendState; seq: number; deviceId: string | null } {
  if (desiredEnabled && (!deviceId || !deviceOnline)) {
    return {
      allowed: false,
      state: {
        ...state,
        localVadSync: 'error',
        error: 'Chưa có Agent trực tuyến để bật nghe nền.',
      },
      seq: state.localVadSeq,
      deviceId,
    };
  }
  if (!deviceId) {
    return {
      allowed: false,
      state: {
        ...state,
        localVadSync: 'error',
        error: 'Chưa chọn thiết bị Windows Agent.',
      },
      seq: state.localVadSeq,
      deviceId: null,
    };
  }
  const seq = state.localVadSeq + 1;
  return {
    allowed: true,
    state: {
      ...state,
      localVadSync: 'pending',
      localVadSeq: seq,
      localVadDeviceId: deviceId,
      error: '',
    },
    seq,
    deviceId,
  };
}

export function finishLocalVadChange(
  state: TrayBackendState,
  seq: number,
  responseDeviceId: string,
  currentDeviceId: string | null,
  confirmedEnabled: boolean | null,
  errorMessage = 'Không cập nhật được nghe nền cục bộ.',
): TrayBackendState {
  if (seq !== state.localVadSeq) return state;
  if (responseDeviceId !== currentDeviceId) return state;
  if (confirmedEnabled === null) {
    return {
      ...state,
      localVadSync: 'error',
      error: errorMessage,
    };
  }
  return {
    ...state,
    localVadEnabled: confirmedEnabled,
    localVadSync: 'acked',
    error: '',
  };
}
