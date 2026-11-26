export type AssistantPhase='HIDDEN'|'IDLE'|'LISTENING'|'THINKING'|'WAITING_APPROVAL'|'EXECUTING'|'SPEAKING'|'COMPLETION'|'PARTIAL_SUCCESS'|'ERROR'|'OFFLINE'|'CANCELLED';
export interface RuntimePhase {visible:boolean;connected:boolean;listening:boolean;thinking:boolean;waitingApproval:boolean;executing:boolean;playbackStarted:boolean;cancelled:boolean;failed:boolean;partial:boolean;completed:boolean;}
/** Sources are authenticated backend snapshots, native visibility, or capture/playback receipts. */
export function assistantPhase(s:RuntimePhase):AssistantPhase {
 if(!s.visible)return 'HIDDEN';if(!s.connected)return 'OFFLINE';if(s.waitingApproval)return 'WAITING_APPROVAL';
 if(s.playbackStarted)return 'SPEAKING';if(s.executing)return 'EXECUTING';if(s.listening)return 'LISTENING';if(s.thinking)return 'THINKING';
 if(s.cancelled)return 'CANCELLED';if(s.failed)return 'ERROR';if(s.partial)return 'PARTIAL_SUCCESS';if(s.completed)return 'COMPLETION';return 'IDLE';
}
