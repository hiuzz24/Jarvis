import { HttpClient } from '@angular/common/http';
import { inject, signal } from '@angular/core';
import { Subscription, timeout } from 'rxjs';
import { AuthService } from '../../core/services/auth-service';
import type { VoiceObservation } from '../../core/services/device-feed';
import { formatVoiceError } from '../../core/settings/voice-status-model';

// A dialog owns exactly one recording. Never use the device-wide cancel or chat submission paths.
export class VisionQuestion {
  private readonly http=inject(HttpClient);
  private readonly auth=inject(AuthService);
  readonly active=signal(false);
  readonly waiting=signal(false);
  private session?:{url:string;timer:number;poll?:number;request?:Subscription};

  stop(){
    const current=this.session;
    if(!current)return;
    this.session=undefined;
    this.active.set(false);this.waiting.set(false);
    clearTimeout(current.timer);
    clearTimeout(current.poll);
    current.request?.unsubscribe();
    this.release(current.url);
  }

  private release(url:string){
    this.auth.mutate<void>('POST',url+'/stop',{}).subscribe({error:()=>{/* expired or superseded */}});
  }

  start(device:string,onText:(text:string)=>void,status:(message:string)=>void,onWake?: ()=>boolean){
    if(this.session||!device)return;
    const id=crypto.randomUUID();
    const base='/api/v1/voice/devices/'+encodeURIComponent(device)+'/vision';
    const url=base+'/'+id;
    const fail=(message:string)=>{
      if(this.session?.url!==url)return;
      this.stop();
      status(message);
    };
    const expired=()=>fail('Đã hết thời gian nhận câu hỏi.');
    this.waiting.set(!!onWake);
    this.session={url,timer:window.setTimeout(expired,onWake?30000:25000)};
    this.active.set(true);
    status(onWake?'Đang kiểm tra chế độ đánh thức…':'Đang mở mic của Agent…');
    const error=()=>fail(this.waiting()?'Không thể chờ đánh thức. Kiểm tra Always Listening, kết nối Agent và quyền Groq.':'Chưa nhận được câu hỏi. Kiểm tra Agent, mic và quyền âm thanh Groq.');
    const receive=(event:VoiceObservation)=>{
      if(this.session?.url!==url)return;
      if(event?.id!==id||event.device!==device)return error();
      const phase:string=event.state;
      if(this.waiting() && ['ACTIVATED','LISTENING','PARTIAL','TRANSCRIBING','FINAL'].includes(phase)){
        if(!onWake?.()||!this.session)return fail('Nguồn ảnh không còn sẵn sàng.');
        this.waiting.set(false);
        clearTimeout(this.session.timer);
        this.session.timer=window.setTimeout(expired,25000);
      }
      switch(phase){
        case 'WAITING_WAKE':if(!this.waiting())return error();break;
        case 'ACTIVATED':break;
        case 'FINAL':
          if(!event.transcript?.trim()||event.transcript.length>800)return fail('Hãy nói câu hỏi ngắn hơn.');
          this.stop();
          onText(event.transcript.trim());
          return;
        case 'ERROR':return fail(formatVoiceError(event.transcript));
        case 'CANCELLED':return fail('Đã hủy câu hỏi.');
        case 'STARTING':case 'LISTENING':case 'PARTIAL':case 'TRANSCRIBING':break;
        default:return error();
      }
      status(this.waiting()?'Hãy gọi “Nexa” rồi nói câu hỏi. Chỉ lần gọi này dùng cho ảnh.':event.state==='TRANSCRIBING'?'Groq đang nhận dạng…':event.state==='STARTING'?'Đang mở mic…':'Đang nghe câu hỏi…');
      this.session.poll=window.setTimeout(()=>{
        if(this.session?.url!==url)return;
        this.session.request=this.http.get<VoiceObservation>(url).pipe(timeout(4000)).subscribe({next:receive,error});
      },500);
    };
    // A late start acknowledgement still needs a scoped stop after the dialog closes.
    this.auth.mutate<VoiceObservation>('POST',onWake?base+'/wake':base,{id}).subscribe({
      next:event=>this.session?.url===url?receive(event):this.release(url),error
    });
  }
}