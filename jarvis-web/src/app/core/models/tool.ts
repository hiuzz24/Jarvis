export type ToolStatus = 'CREATED' | 'PENDING_APPROVAL' | 'QUEUED' | 'RUNNING' | 'SUCCEEDED'
  | 'FAILED' | 'DENIED' | 'EXPIRED' | 'CANCELLED' | 'UNCERTAIN';

export interface ToolDefinition {
  code: string;
  name: string;
  description: string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  enabled: boolean;
  timeoutSeconds: number;
  category?: string;
  approvalRequired: boolean;
  inputSchema: { required: string[]; properties: Record<string, ToolField> };
  resultFields: Record<string, string>;
}

export interface ToolField {
  type: 'string' | 'integer';
  enum?: string[];
  minimum?: number;
  maximum?: number;
  maxLength?: number;
}

export type ToolArguments = Record<string, string | number>;
export type ActionMode = 'ALWAYS_ASK' | 'TRUSTED_SCOPE' | 'BLOCKED';
type ResultValue = string | number | boolean | null | ResultValue[] | { [key: string]: ResultValue };

export interface ToolPermission {
  toolCode: string;
  allowed: boolean;
  supported?: boolean;
  advancedApplications: boolean;
  mode?: ActionMode;
  trustedUrl?: string | null;
  trustedOptions?: readonly string[];
  trustedApplications?: Readonly<Record<string, string>> | null;
  trustedScope?: Readonly<Record<string, number | string>> | null;
  emptyTrustedScope?: boolean;
}

export interface ToolRequest {
  id: string;
  deviceId: string;
  deviceName: string;
  toolCode: string;
  arguments: ToolArguments;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  status: ToolStatus;
  errorCode: string | null;
  createdAt: string;
  updatedAt: string;
  trusted?: boolean;
  application?: { name: string; target: string; reason: string; mechanism: string } | null;
  approval: { id: string; status: string; expiresAt: string; decidedAt: string | null } | null;
  execution: {
    dispatchedAt: string | null;
    acceptedAt: string | null;
    finishedAt: string | null;
    output: Record<string, ResultValue> | null;
  } | null;
}

export const toolProgress: Record<ToolStatus, number> = {
  CREATED: 0, PENDING_APPROVAL: 1, QUEUED: 2, RUNNING: 3,
  SUCCEEDED: 4, FAILED: 4, DENIED: 4, EXPIRED: 4, CANCELLED: 4, UNCERTAIN: 4,
};
