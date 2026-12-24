import { Dialogue } from '../settings/dialogue';
import { WorkflowService } from './workflow-service';
import { Injectable, untracked, inject, signal, effect, DestroyRef } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './auth-service';
import { WorkspaceState } from './workspace-state';
import { CloudConsentService } from './cloud-consent-service';
import { providerForModel, Turn } from './chat-service';
import { VoiceObservation } from './device-feed';
import { formatVoiceError, SHORT_TRANSCRIPT_NOTICE, shouldAutoSend, VoiceStatus } from '../settings/voice-status-model';
@Injectable({providedIn:'root'}) export class VoiceSessionService {
 readonly state=inject(WorkspaceState);private readonly auth=inject(AuthService);private readonly consent=inject(CloudConsentService);
 readonly pending=signal<VoiceObservation|null>(null);readonly notice=signal('');readonly enabled=signal(false);readonly background=signal(false);readonly groqAsr=signal(false);readonly cloudAsrSaving=signal(false);
 private readonly opened=new Set<string>();private readonly submitted=new Set<string>();private exiting=false;private current:string|null=null;private currentAt=0;private sending=false;
 readonly workflows = inject(WorkflowService);
 readonly preview = signal('');
 readonly continuous = signal(false);
 private loop: Dialogue | null = null;
 private followup: string | null = null;

 private guardFollowup() {
  const s = this.state;
  const hidden = document.hidden || (s.isDesktopShell() && !s.nativeVisible());
  const blocked = hidden || !this.groqAsr() || !!s.pendingApprovalRaw() || !s.deviceOnline();
  if (blocked && this.followup && this.current === this.followup) this.cancel();
 }
 private loopTimer?: number;
 private conversation: string | null = null;

 endDialogue() {
  window.clearInterval(this.loopTimer);
  this.loop = null;
  this.continuous.set(false);
 }

 toggleDialogue() {
  if (this.loop) { this.endDialogue(); return; }
  const scope = this.workflows.scope();
  if (!scope || !this.state.listeningActive() || !this.groqAsr() || !this.current) return;
  this.loop = new Dialogue(Date.now());
  this.conversation = this.state.activeConversationId();
  this.continuous.set(true);
  this.loopTimer = window.setInterval(() => {
    const s = this.state, turn = s.latestTurn();
    const safe = scope === this.workflows.scope() && !this.exiting && this.groqAsr()
      && s.activeConversationId() === this.conversation && s.deviceOnline()
      && !document.hidden && (!s.isDesktopShell() || s.nativeVisible())
      && !s.pendingApprovalRaw() && !s.voiceCancelled() && !s.lastChatError()
      && !s.ambientTextDraft().trim() && !this.preview();
    const busy = !!(this.current || this.pending() || this.progress() || this.sending
      || s.activeSpeechJob() || s.activeRunningTool() || s.chatThinking() || s.listeningActive());
    const action = this.loop?.tick(Date.now(), safe, turn?.id ?? '', turn?.status ?? '', busy);
    if (action === 'end' || action === 'last' || s.latestTurnIsPartial()) this.endDialogue();
    if ((action === 'listen' || action === 'last') && !s.latestTurnIsPartial()) {
      this.start();
      this.followup = this.current;
    }
  },250);
 }

 constructor(){
  const visibility = () => {
    if (document.hidden) this.endDialogue();
    this.guardFollowup();
  };
  document.addEventListener('visibilitychange',visibility);
  inject(DestroyRef).onDestroy(() => {
    document.removeEventListener('visibilitychange',visibility);
    this.endDialogue();
  });
  effect(() => {
    this.workflows.scope();
    this.endDialogue();
    this.preview.set('');
    this.followup=null;
    this.current=null;
    this.progress.set('');
    this.pending.set(null);
    this.groqAsr.set(false);
  });
  effect(() => this.guardFollowup());
  effect(()=>{const owner=this.state.owner(),device=this.state.selectedDeviceId();this.status.set(null);if(owner&&device)this.refresh();});
  effect(()=>{const events=this.state.feed.voiceEvents();const device=this.state.selectedDeviceId();if(!this.state.owner())return;const event=events.find(e=>e.device===device);if(event)untracked(()=>this.observe(event));});
  const beat=()=>{if(!this.exiting&&this.enabled()&&this.state.owner()&&this.state.selectedDeviceId()&&this.state.isDesktopShell())this.auth.mutate<void>('POST','/api/v1/voice/devices/'+this.state.selectedDeviceId()+'/lease',{}).subscribe({error:()=>{}});};
  window.addEventListener('nexa-runtime-heartbeat',beat);
  const start=()=>this.start();const toggle=()=>this.configure(!this.enabled(),this.background());
  window.addEventListener('nexa-start-voice',start);
  window.addEventListener('nexa-toggle-listening',toggle);
  const exit=async()=>{this.exiting=true;clearInterval(lease);const device=this.state.selectedDeviceId();if(device){try{await firstValueFrom(this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/suspend',{}));await firstValueFrom(this.auth.mutate<void>('POST','/api/v1/devices/'+device+'/speech/stop',{}));}catch{}}this.state.exitDesktop();};
  window.addEventListener('nexa-exit',exit);
  const lease=setInterval(()=>{const device=this.state.selectedDeviceId();if(!this.exiting&&this.state.owner()&&device&&this.state.isDesktopShell())this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/lease',{}).subscribe({error:()=>{}});},4000);
  inject(DestroyRef).onDestroy(()=>{clearInterval(lease);window.removeEventListener('nexa-runtime-heartbeat',beat);window.removeEventListener('nexa-start-voice',start);window.removeEventListener('nexa-toggle-listening',toggle);window.removeEventListener('nexa-exit',exit);});
 }
 refresh(){const device=this.state.selectedDeviceId();if(!device)return;fetch('/api/v1/voice/devices/'+device).then(r=>r.ok?r.json():null).then(v=>{if(v&&device===this.state.selectedDeviceId()){this.enabled.set(v.enabled);this.state.localVadEnabled.set(Boolean(v.enabled));this.background.set(v.background);this.groqAsr.set(v.groqAsr===true);}}).catch(()=>{});}
 configure(enabled:boolean,background:boolean){const device=this.state.selectedDeviceId();if(!device)return;this.auth.mutate<{enabled:boolean;background:boolean}>('PUT','/api/v1/voice/devices/'+device,{enabled,background}).subscribe({next:v=>{this.enabled.set(v.enabled);this.background.set(v.background);},error:()=>this.notice.set('Không cập nhật được quyền microphone.')});}
 configureGroqAsr(allowed:boolean){
  const device=this.state.selectedDeviceId();if(!device||this.cloudAsrSaving())return;
  this.cloudAsrSaving.set(true);
  this.auth.mutate<{cloudAsr:boolean;groqAsr:boolean}>('PUT','/api/v1/voice/devices/'+device+'/groq-asr',{allowed}).subscribe({
   next:v=>{this.cloudAsrSaving.set(false);if(device===this.state.selectedDeviceId()){this.groqAsr.set(v.groqAsr===true);this.notice.set('');this.refreshStatus();}},
   error:()=>{this.cloudAsrSaving.set(false);this.notice.set('Không cập nhật được quyền gửi âm thanh tới Groq Whisper.');}
  });
 }
 readonly status=signal<VoiceStatus|null>(null);
 refreshStatus(){const device=this.state.selectedDeviceId();if(!device){this.status.set(null);return;}fetch('/api/v1/voice/devices/'+device+'/status').then(r=>r.ok?r.json():null).then(v=>{if(v&&device===this.state.selectedDeviceId())this.status.set(v as VoiceStatus);}).catch(()=>{});}
 private formatVoiceError(code:string):string{return formatVoiceError(code);}
 readonly progress=signal('');
 start(){
  if(this.progress())return;
  this.state.voiceCancelled.set(false);
  this.state.lastChatError.set(false);
  this.state.lastChatErrorMessage.set('');
  const device=this.state.selectedDeviceId();
  if(!device)return;
  if(this.current){
   if(Date.now()-this.currentAt<18000&&(this.state.listeningActive()||this.pending())){this.state.showVoiceWindow(this.current);return;}
   this.current=null;
  }
  this.progress.set('Đang chuẩn bị mic…');
  const id=crypto.randomUUID();this.current=id;this.currentAt=Date.now();this.notice.set('Đang chuẩn bị nhận dạng giọng nói…');
  this.auth.mutate<VoiceObservation>('POST','/api/v1/voice/devices/'+device+'/start',{id}).subscribe({
   next:e=>{if(this.current!==id)return;this.progress.set('');this.state.showVoiceWindow(id);this.observe(e);},
   error:()=>{if(this.current!==id)return;this.endDialogue();this.progress.set('');this.current=null;const msg='Agent hoặc microphone chưa sẵn sàng.';this.notice.set(msg);this.state.lastChatErrorMessage.set(msg);this.state.lastChatError.set(true);this.state.showVoiceWindow(id);}
  });
 }
 private observe(e:VoiceObservation){
  if(Date.now()-e.at>30000||this.submitted.has(e.id))return;
  this.state.audioLevel.set(e.state==='LISTENING' && typeof e.level==='number' && e.level>=0 && e.level<=9 ? e.level/9 : null);
  const ambient=typeof location!=='undefined'&&location.pathname==='/ambient';
  if((e.state==='ACTIVATED'||e.state==='LISTENING')&&!this.opened.has(e.id)&&this.state.isDesktopShell()&&!ambient){this.opened.add(e.id);this.state.showVoiceWindow(e.id);}
  if(e.state==='FINAL'||e.state==='ERROR'||e.state==='CANCELLED'){
   if(this.followup===e.id)this.followup=null;
   if(!this.current||this.current===e.id)this.current=null;
  }
  // In Orb-First the visible host is also the sole voice consumer, including on settings routes.
  if(!this.state.orbHost&&!ambient&&this.state.isDesktopShell()){
   if(e.state==='ERROR'){this.notice.set(this.formatVoiceError(e.transcript));this.pending.set(null);}
   else if(e.state==='FINAL'){this.notice.set('');this.state.liveTranscript.set(e.transcript);}
   else if(e.state==='TRANSCRIBING')this.notice.set('Groq Whisper đang nhận dạng…');
   else if(e.state==='LISTENING'||e.state==='CANCELLED')this.notice.set('');
   if(e.state==='LISTENING'||e.state==='PARTIAL')this.state.listeningActive.set(true);
   else if(e.state==='TRANSCRIBING'||e.state==='FINAL'||e.state==='ERROR'||e.state==='CANCELLED')this.state.listeningActive.set(false);
   return;
  }
  this.progress.set(e.state==='TRANSCRIBING'?'Đang nhận dạng giọng nói…':'');
  if(e.state==='LISTENING'||e.state==='PARTIAL'){this.current=e.id;this.currentAt=e.at;this.state.listeningActive.set(true);this.state.liveTranscript.set(e.transcript);this.notice.set('');}
  if(e.state==='TRANSCRIBING'){this.state.listeningActive.set(false);this.notice.set('Đang nhận dạng giọng nói…');}
  if(e.state==='FINAL'){this.state.listeningActive.set(false);this.state.liveTranscript.set(e.transcript);this.current=null;
   const routine=this.workflows.match(e.transcript);
   if(routine){
    this.endDialogue();
    this.submitted.add(e.id);
    this.pending.set(null);
    this.preview.set(routine.spec.command);
    this.notice.set('Đã nhận tên quy trình. Kiểm tra bản nháp trước khi gửi.');
    return;
   }
   this.pending.set(e);const always=this.consent.always(providerForModel(this.state.selectedModel()));if(!this.workflows.ready()){this.notice.set('Chưa kiểm tra được tên quy trình. Vui lòng xem lại trước khi gửi.');return;}
   if(shouldAutoSend(e.transcript,always))void this.confirm(false);else this.notice.set(always?SHORT_TRANSCRIPT_NOTICE:'Transcript sẵn sàng. Cần Cloud Consent trước khi gửi AI.');}
  if(e.state==='ERROR'||e.state==='CANCELLED'){this.endDialogue();this.pending.set(null);this.current=null;this.state.listeningActive.set(false);const msg=e.state==='ERROR'?this.formatVoiceError(e.transcript):'Đã hủy ghi âm.';this.notice.set(msg);if(e.state==='ERROR'){this.state.lastChatErrorMessage.set(msg);this.state.lastChatError.set(true);}}
 }
 async confirm(explicit=true){const event=this.pending();if(!event||event.device!==this.state.selectedDeviceId()||this.sending||this.submitted.has(event.id))return;const provider=providerForModel(this.state.selectedModel());if(provider==='mock'){this.notice.set('Chọn cloud model đã cấu hình trước khi gửi.');return;}this.sending=true;
  const dialogue=this.loop,scope=this.workflows.scope(),conversation=this.state.activeConversationId();
  try {const result=await firstValueFrom(this.auth.mutate<{conversation:string;turn:Turn}>('POST','/api/v1/voice/devices/'+event.device+'/submit',{id:event.id,conversation:this.state.activeConversationId(),provider,model:this.state.selectedModel(),cloudConsent:explicit}));if(scope!==this.workflows.scope() || conversation!==this.state.activeConversationId()){this.endDialogue();return;}
  if(dialogue && dialogue===this.loop){this.conversation=result.conversation; dialogue.submitted(result.turn.id);}
  this.submitted.add(event.id);this.pending.set(null);this.state.setActiveConversation(result.conversation);this.state.chatThinking.set(result.turn.status==='QUEUED'||result.turn.status==='RUNNING');this.notice.set('');}
  catch{this.endDialogue();this.notice.set('Chưa gửi được transcript; quyền Cloud hoặc provider chưa sẵn sàng.');}finally{this.sending=false;}
 }
 cancel(){if(this.current)this.submitted.add(this.current);this.followup=null;this.state.audioLevel.set(null);this.endDialogue();this.preview.set('');this.progress.set('');this.state.voiceCancelled.set(true);const device=this.state.selectedDeviceId();this.pending.set(null);this.current=null;this.state.listeningActive.set(false);if(device)this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/cancel',{}).subscribe({error:()=>{}});}
}
