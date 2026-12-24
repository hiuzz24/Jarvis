export type ConnectionStateKind =
  | 'connected'
  | 'reconnecting'
  | 'disconnected'
  | 'agent_offline';

export interface ConnectionStatusInput {
  readonly serverConnected: boolean;
  readonly showManualRetry: boolean;
  readonly hasPairedDevice: boolean;
  readonly agentOnline: boolean;
}

export interface ConnectionStatusView {
  readonly state: ConnectionStateKind;
  readonly label: string;
  readonly detail: string;
  readonly tone: 'ok' | 'warn' | 'danger';
  readonly showRetry: boolean;
}

export function deriveConnectionStatus(input: ConnectionStatusInput): ConnectionStatusView {
  if (!input.serverConnected) {
    if (input.showManualRetry) {
      return {
        state: 'disconnected',
        label: 'Mất kết nối máy chủ',
        detail: 'Vẫn đang tự động kết nối lại ở nền. Nhấn Thử lại ngay để thử tức thì.',
        tone: 'danger',
        showRetry: true,
      };
    }
    return {
      state: 'reconnecting',
      label: 'Đang kết nối lại…',
      detail: 'Đang đồng bộ lại kết nối với máy chủ NEXA.',
      tone: 'warn',
      showRetry: false,
    };
  }

  if (!input.agentOnline) {
    return {
      state: 'agent_offline',
      label: 'Agent ngoại tuyến',
      detail: input.hasPairedDevice
        ? 'Máy chủ đã kết nối nhưng Windows Agent hiện chưa trực tuyến.'
        : 'Chưa có Windows Agent nào trực tuyến.',
      tone: 'warn',
      showRetry: false,
    };
  }

  return {
    state: 'connected',
    label: 'Đã kết nối',
    detail: 'Máy chủ và Windows Agent đều sẵn sàng.',
    tone: 'ok',
    showRetry: false,
  };
}
