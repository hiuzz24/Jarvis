export interface ApplicationHealth {
  status: 'UP';
  application: 'JARVIS';
  version: string;
}

export type LiveStatus = 'CHECKING' | 'UP' | 'DOWN' | 'UNAVAILABLE';
