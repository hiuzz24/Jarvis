import { Injectable, inject, signal, effect, DestroyRef } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './auth-service';
import { WorkspaceState } from './workspace-state';
import { CloudConsentService } from './cloud-consent-service';
import { providerForModel, Turn } from './chat-service';
import { VoiceObservation } from './device-feed';
@Injectable({providedIn:'root'}) export class VoiceSessionService {
 readonly state=inject(WorkspaceState);private readonly auth=inject(AuthService);private readonly consent=inject(CloudConsentService);
 readonly pending=signal<VoiceObservation|null>(null);readonly notice=signal('');readonly enabled=signal(false);readonly background=signal(false);
 private readonly opened=new Set<string>();private readonly submitted=new Set<string>();private exiting=false;private current:string|null=null;private currentAt=0;private sending=false;
 constructor(){
  effect(()=>{const owner=this.state.owner(),device=this.state.selectedDeviceId();if(owner&&device)this.refresh();});
  effect(()=>{const events=this.state.feed.voiceEvents();const device=this.state.selectedDeviceId();if(!this.state.owner())return;const event=events.find(e=>e.device===device);if(event)this.observe(event);});
  const beat=()=>{if(!this.exiting&&this.enabled()&&this.state.owner()&&this.state.selectedDeviceId()&&this.state.isDesktopShell())this.auth.mutate<void>('POST','/api/v1/voice/devices/'+this.state.selectedDeviceId()+'/lease',{}).subscribe({error:()=>{}});};
  window.addEventListener('nexa-runtime-heartbeat',beat);
  const start=()=>this.start();const toggle=()=>this.configure(!this.enabled(),this.background());
  window.addEventListener('nexa-start-voice',start);
  window.addEventListener('nexa-toggle-listening',toggle);
  const exit=async()=>{this.exiting=true;clearInterval(lease);const device=this.state.selectedDeviceId();if(device){try{await firstValueFrom(this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/suspend',{}));await firstValueFrom(this.auth.mutate<void>('POST','/api/v1/devices/'+device+'/speech/stop',{}));}catch{}}this.state.exitDesktop();};
  window.addEventListener('nexa-exit',exit);
  effect(()=>{this.state.setBackgroundOperation(this.background());});
  const lease=setInterval(()=>{const device=this.state.selectedDeviceId();if(!this.exiting&&this.state.owner()&&device&&this.state.isDesktopShell())this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/lease',{}).subscribe({error:()=>{}});},4000);
  inject(DestroyRef).onDestroy(()=>{clearInterval(lease);window.removeEventListener('nexa-runtime-heartbeat',beat);window.removeEventListener('nexa-start-voice',start);window.removeEventListener('nexa-toggle-listening',toggle);window.removeEventListener('nexa-exit',exit);});
 }
 refresh(){const device=this.state.selectedDeviceId();if(!device)return;fetch('/api/v1/voice/devices/'+device).then(r=>r.ok?r.json():null).then(v=>{if(v){this.enabled.set(v.enabled);this.background.set(v.background);}}).catch(()=>{});}
 configure(enabled:boolean,background:boolean){const device=this.state.selectedDeviceId();if(!device)return;this.auth.mutate<{enabled:boolean;background:boolean}>('PUT','/api/v1/voice/devices/'+device,{enabled,background}).subscribe({next:v=>{this.enabled.set(v.enabled);this.background.set(v.background);},error:()=>this.notice.set('Không cập nhật được quyền microphone.')});}
 private formatVoiceError(code:string):string{
  switch((code||'').trim()){
   case 'ASR_UNAVAILABLE': return 'Chưa tìm thấy mô hình nhận dạng giọng nói offline (Vosk).';
   case 'MICROPHONE_UNAVAILABLE': return 'Không thể truy cập microphone trên Windows.';
   case 'VOICE_DEVICE_UNAVAILABLE': return 'Thiết bị âm thanh Windows hiện chưa sẵn sàng.';
   case 'NO_SPEECH': return 'Không nhận diện được giọng nói. Vui lòng nói lại.';
   case 'ASR_RECOGNITION_FAILED': return 'Nhận dạng giọng nói gặp sự cố. Vui lòng thử lại.';
   default: return code||'Thiết bị hoặc microphone chưa sẵn sàng.';
  }
 }
 start(){
  this.state.voiceCancelled.set(false);
  this.state.lastChatError.set(false);
  this.state.lastChatErrorMessage.set('');
  const device=this.state.selectedDeviceId();
  if(!device)return;
  if(this.current){
   if(Date.now()-this.currentAt<18000&&(this.state.listeningActive()||this.pending())){this.state.showVoiceWindow(this.current);return;}
   this.current=null;
  }
  const id=crypto.randomUUID();this.current=id;this.currentAt=Date.now();this.notice.set('Đang chuẩn bị ASR offline...');
  this.auth.mutate<VoiceObservation>('POST','/api/v1/voice/devices/'+device+'/start',{id}).subscribe({
   next:e=>{this.state.showVoiceWindow(id);this.observe(e);},
   error:()=>{this.current=null;const msg='Agent hoặc microphone chưa sẵn sàng.';this.notice.set(msg);this.state.lastChatErrorMessage.set(msg);this.state.lastChatError.set(true);this.state.showVoiceWindow(id);}
  });
 }
 private observe(e:VoiceObservation){
  if(Date.now()-e.at>30000||this.submitted.has(e.id))return;
  const ambient=typeof location!=='undefined'&&location.pathname==='/ambient';
  if((e.state==='ACTIVATED'||e.state==='LISTENING')&&!this.opened.has(e.id)&&this.state.isDesktopShell()&&!ambient){this.opened.add(e.id);this.state.showVoiceWindow(e.id);}
  if(e.state==='FINAL'||e.state==='ERROR'||e.state==='CANCELLED'){
   if(!this.current||this.current===e.id)this.current=null;
  }
  if(!ambient&&this.state.isDesktopShell()){
   if(e.state==='LISTENING'||e.state==='PARTIAL')this.state.listeningActive.set(true);
   else if(e.state==='FINAL'||e.state==='ERROR'||e.state==='CANCELLED')this.state.listeningActive.set(false);
   return;
  }
  if(e.state==='LISTENING'||e.state==='PARTIAL'){this.current=e.id;this.currentAt=e.at;this.state.listeningActive.set(true);this.state.liveTranscript.set(e.transcript);this.notice.set('');}
  if(e.state==='FINAL'){this.state.listeningActive.set(false);this.state.liveTranscript.set(e.transcript);this.pending.set(e);this.current=null;if(this.consent.always(providerForModel(this.state.selectedModel())))void this.confirm(false);else this.notice.set('Transcript sẵn sàng. Cần Cloud Consent trước khi gửi AI.');}
  if(e.state==='ERROR'||e.state==='CANCELLED'){this.current=null;this.state.listeningActive.set(false);const msg=e.state==='ERROR'?this.formatVoiceError(e.transcript):'Đã hủy ghi âm.';this.notice.set(msg);if(e.state==='ERROR'){this.state.lastChatErrorMessage.set(msg);this.state.lastChatError.set(true);}}
 }
 async confirm(explicit=true){const event=this.pending();if(!event||this.sending||this.submitted.has(event.id))return;const provider=providerForModel(this.state.selectedModel());if(provider==='mock'){this.notice.set('Chọn cloud model đã cấu hình trước khi gửi.');return;}this.sending=true;
  try {const result=await firstValueFrom(this.auth.mutate<{conversation:string;turn:Turn}>('POST','/api/v1/voice/devices/'+event.device+'/submit',{id:event.id,conversation:this.state.activeConversationId(),provider,model:this.state.selectedModel(),cloudConsent:explicit}));this.submitted.add(event.id);this.pending.set(null);this.state.setActiveConversation(result.conversation);this.state.chatThinking.set(result.turn.status==='QUEUED'||result.turn.status==='RUNNING');this.notice.set('');}
  catch{this.notice.set('Chưa gửi được transcript; quyền Cloud hoặc provider chưa sẵn sàng.');}finally{this.sending=false;}
 }
 cancel(){this.state.voiceCancelled.set(true);const device=this.state.selectedDeviceId();this.pending.set(null);this.current=null;this.state.listeningActive.set(false);if(device)this.auth.mutate<void>('POST','/api/v1/voice/devices/'+device+'/cancel',{}).subscribe({error:()=>{}});}
}
