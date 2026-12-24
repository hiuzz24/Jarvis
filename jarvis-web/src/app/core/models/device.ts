export type DeviceStatus = 'ONLINE' | 'OFFLINE' | 'REVOKED';

export interface Device {
  id: string;
  name: string;
  status: DeviceStatus;
  version: string | null;
  platform: string | null;
  lastHeartbeatAt: string | null;
  capabilities?: readonly string[];
  permissionRevision?: string;
  connectedBrowsers?: readonly string[];
}

export interface PairCode {
  code: string;
  expiresAt: string;
}
