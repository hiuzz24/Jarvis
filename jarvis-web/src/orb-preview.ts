// This entrypoint replaces main.ts ONLY in the explicit orb-preview build.
// All requests, SSE snapshots, voice, decisions and chat are in-memory. There is
// no upstream URL, permission change, real microphone, or account to sign into.
import { HttpErrorResponse, HttpInterceptorFn, HttpResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { delay, of, throwError } from 'rxjs';
import { routes } from './app/app.routes';
import { AppShell } from './app/layout/app-shell';
import type { Turn } from './app/core/services/chat-service';
import type { ToolRequest } from './app/core/models/tool';

if (location.hostname !== '127.0.0.1' && location.hostname !== 'localhost') {
  throw Error('Bản xem thử chỉ chạy trên máy cục bộ.');
}
Object.defineProperty(window, '__nexaOfflinePreview', {value:true});
const scenario = new URLSearchParams(location.search).get('orb') ?? '';
const device = {id:'demo', name:'Máy Windows · Mô phỏng', status:'ONLINE', platform:'Windows', capabilities:[]};
const owner = {id:'demo', username:'Bản xem thử ngoại tuyến'};
const now = () => new Date().toISOString();
const conversation = {id:'sample', title:'Xem thử NEXA', updatedAt:now()};
const messages: Turn[] = [];
const threads = [conversation];
let feed: PreviewFeed | undefined;
let tool: ToolRequest | null = null;
let taskState = '';
let signedIn = scenario !== 'login';
let recording = '';

class PreviewFeed extends EventTarget {
  readonly readyState = 1;
  private readonly timer = setInterval(() => this.emit('stream.keepalive',{}), 3500);
  constructor() {
    super();
    feed = this;
    setTimeout(() => {
      this.emit('agent.status',[device]);
      this.emit('tool.status',tool ? [tool] : []);
      if (scenario === 'listening') this.emit('voice.status',[voice('LISTENING')]);
    }, 90);
  }
  emit(name: string, value: unknown): void {
    this.dispatchEvent(new MessageEvent(name,{data:JSON.stringify(value)}));
  }
  close(): void { clearInterval(this.timer); }
}
function voice(state:string) {
  return {id:recording || 'sample',device:'demo',state,at:Date.now(),transcript:'Đây là giọng nói mô phỏng',level:6};
}
function refresh() {
  feed?.emit('tool.status',tool ? [tool] : []);
  feed?.emit('chat.status',{});
}
function task(kind: string, input: string): Turn {
  const id = crypto.randomUUID();
  const approval = kind === 'approval';
  const privacy = kind === 'private' || kind === 'waiting';
  const running = kind === 'executing';
  taskState = privacy ? (kind === 'private' ? 'PRIVATE' : 'WAITING_USER') : running ? 'RUNNING' : 'PENDING_APPROVAL';
  tool = approval || privacy || running ? {
    id,deviceId:device.id,deviceName:device.name,toolCode:'open_application',
    arguments:{appKey:'notepad'},riskLevel:'MEDIUM',status:approval ? 'PENDING_APPROVAL' : running ? 'RUNNING' : 'CREATED',
    application:{name:'Notepad',target:'Bản mô phỏng',reason:'',mechanism:''},
    errorCode:null,createdAt:now(),updatedAt:now(),execution:null,
    approval:approval ? {id,status:'PENDING',expiresAt:new Date(Date.now()+300000).toISOString(),decidedAt:null} : null,
  } : null;
  const turn: Turn = {
    id, status: tool ? 'WAITING_TOOL' : 'RUNNING', input, model:'deepseek-flash',provider:'deepseek',
    inputTokens:null,outputTokens:null,tool,reply:null,errorCode:null,toolResult:null,
  };
  messages.push(turn);
  if (kind === 'error') {
    turn.status='FAILED';
    turn.errorCode='PROVIDER_TIMEOUT';
  } else if (!tool && kind !== 'thinking') {
    setTimeout(() => {
      if (turn.status !== 'RUNNING') return;
      turn.status='SUCCEEDED';
      turn.reply='Đây là phản hồi mô phỏng trên máy của bạn. Không có dữ liệu nào được gửi tới AI.';
      refresh();
    }, 1800);
  }
  return turn;
}
if (['approval','private','waiting','thinking','executing','error'].includes(scenario)) {
  task(scenario,'Kiểm tra giao diện · ' + scenario);
}
const api: HttpInterceptorFn = (request) => {
  const path = new URL(request.url,location.href).pathname.replace(/^\/api\/v1/,'');
  const method = request.method;
  const data = request.body as {content?:string;title?:string;id?:string};
  const ok = (body:unknown) => of(new HttpResponse({status:200,body:structuredClone(body)})).pipe(delay(18));
  const deny = (status:number) => throwError(() => new HttpErrorResponse({status,url:request.url}));
  if (path === '/setup/status') return ok({configured:true});
  if (path === '/auth/csrf') return ok({headerName:'X-Preview',token:'offline'});
  if (path === '/auth/login') {signedIn=true;return ok(owner);}
  if (path === '/auth/logout') {signedIn=false;return ok(null);}
  if (!signedIn) return deny(401);
  if (path === '/auth/me') return ok(owner);
  if (path === '/ai/providers/status') return ok({defaultModel:'deepseek-flash',providers:[{id:'deepseek',model:'deepseek-flash',available:true}]});
  if (path === '/cloud-consents') return ok([{provider:'deepseek',mode:'ASK',policyVersion:'cloud-text-v1',dataScope:'message,recent-provider-context,tool-catalog,verified-results',revision:1}]);
  if (path === '/conversations' && method === 'POST') {
    const item = {id:crypto.randomUUID(),title:data.title ?? 'Hội thoại',updatedAt:now()};
    threads.unshift(item); return ok(item);
  }
  if (path === '/conversations') return ok(threads);
  if (path.endsWith('/messages') && method === 'POST') {
    const content = data.content ?? '';
    const turn = task(content.trim().toLowerCase(),content);
    setTimeout(refresh,70);
    return ok(turn);
  }
  if (path.endsWith('/messages')) return ok(messages);
  if (path.startsWith('/ai/tasks/')) return ok({
    id:tool?.id,conversationId:conversation.id,state:taskState,input:'Xem thử',steps:[],
    planVersion:1,result:null,deadline:null,createdAt:now(),updatedAt:now(),
  });
  if (path.startsWith('/voice/') && path.endsWith('/start')) {
    recording = data.id ?? 'voice';
    const id = recording;
    setTimeout(() => { if(recording===id)feed?.emit('voice.status',[voice('FINAL')]); },4000);
    return ok(voice('LISTENING'));
  }
  if (path.startsWith('/voice/') && path.endsWith('/cancel')) { recording='';return ok(null); }
  if (path.startsWith('/voice/') && path.endsWith('/submit')) {
    return ok({conversation:conversation.id,turn:task('','Giọng nói mô phỏng')});
  }
  if (path.startsWith('/ai/turns/') && path.endsWith('/cancel')) {
    const turn = messages.find(t=>t.id===path.split('/')[3]);
    if (!turn) return deny(404);
    turn.status='CANCELLED'; turn.tool=null; tool=null; taskState='CANCELLED';
    setTimeout(refresh,75);return ok(turn);
  }
  if (tool?.approval && path.startsWith('/approvals/'+tool.approval.id+'/')) {
    const allowed = !path.endsWith('/deny');
    tool.status = allowed ? 'SUCCEEDED' : 'DENIED';
    const turn=messages.find(t=>t.id===tool?.id);
    if (turn) {
      turn.status=allowed?'SUCCEEDED':'CANCELLED';
      turn.reply=allowed?'Đã duyệt trong bản mô phỏng. Không mở ứng dụng thật.':'Đã từ chối.';
    }
    taskState=tool.status;setTimeout(refresh,90);return ok(tool);
  }
  if (path === '/devices') return ok([device]);
  if (path === '/speech/catalog') return ok({configured:false,voices:[]});
  if (path.endsWith('/speech/settings')) return ok({enabled:false});
  if (path.endsWith('/ai-auto-approve')) return ok({deviceId:device.id,enabled:false});
  if (method !== 'GET') return deny(403);
  return ok([]);
};
Object.defineProperty(window,'EventSource',{value:PreviewFeed});
const localFetch = window.fetch.bind(window);
window.fetch = async (input,init) => {
  const url = new URL(input instanceof Request ? input.url : String(input),location.href);
  if (url.origin !== location.origin) return new Response(null,{status:403});
  if (url.pathname.startsWith('/_desktop/') && '__nexaOrbHost' in window) return localFetch(input,init);
  if (url.pathname.startsWith('/api/v1/voice/')) return Response.json({enabled:false,background:false,groqAsr:false});
  return new Response(null,{status:404});
};
bootstrapApplication(AppShell,{providers:[provideRouter(routes),provideHttpClient(withInterceptors([api]))]})
  .catch((error: unknown) => console.error(error));
