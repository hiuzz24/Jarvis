import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { AuthService } from './auth-service';
import { WorkspaceState } from './workspace-state';
import { byName, Routine, Triggers, Workflow } from '../settings/workflow-model';

@Injectable({providedIn:'root'})
export class WorkflowService {
  private state = inject(WorkspaceState);
  private auth = inject(AuthService);
  private http = inject(HttpClient);
  readonly scope = computed(() => {
    const owner = this.state.owner()?.id, device = this.state.selectedDeviceId();
    return owner && device ? owner + '/' + device : '';
  });
  private data = signal({scope:'', rows: [] as Workflow[]});
  readonly rows = computed(() => this.data().scope === this.scope() ? this.data().rows : []);
  readonly ready = computed(() => !!this.scope() && this.data().scope === this.scope());
  readonly error = signal('');
  readonly busy = signal(false);
  private queue = signal<string[]>([]);
  readonly next = computed(() => this.rows().find(r => r.spec.enabled && this.queue().includes(r.id)));
  private version = 0;
  private channel?:BroadcastChannel;
  readonly sharedDraft=signal<{id:string;conversation:string|null;consumed:boolean}|null>(null);
  shareDraft(command:string,consumed=false){
    const matches=this.rows().filter(r=>r.spec.enabled && r.spec.command===command);
    if(matches.length!==1)return;
    this.channel?.postMessage({id:matches[0].id,conversation:this.state.activeConversationId(),consumed});
  }

  constructor() {
    effect(cleanup => {
      const scope = this.scope();
      this.version++;
      this.data.set({scope:'', rows:[]});
      this.queue.set([]);
      this.error.set('');
      if (!scope) return;
      this.sharedDraft.set(null);
      if(typeof BroadcastChannel!=='undefined'){
        const channel=new BroadcastChannel('nexa.workflows.v1/'+scope);
        this.channel=channel;
        channel.onmessage=({data})=>{
          if(this.scope()!==scope)return;
          if(data==='refresh'){this.queue.set([]);this.sharedDraft.set(null);void this.reload();return;}
          if(typeof data?.id==='string' && typeof data.consumed==='boolean' &&
             data.conversation===this.state.activeConversationId() && this.rows().some(r=>r.id===data.id && r.spec.enabled)){
            this.sharedDraft.set({id:data.id,conversation:data.conversation,consumed:data.consumed});
          }
        };
        cleanup(()=>{channel.close();this.channel=undefined;});
      }
      untracked(() => void this.reload());
      if (location.pathname === '/ambient') return;
      let storage:Storage;
      try{storage=window.localStorage;}catch{return;}
      const triggers = new Triggers(scope,storage);
      const tick = () => {
        if (this.scope() !== scope || !this.ready() || !this.state.feed.connected()) return;
        const apps = this.state.feed.toolHistory().flatMap(t => {
          const receipt = t.execution?.output;
          const name = receipt?.['name'] ?? receipt?.['appKey'];
          return t.deviceId === this.state.selectedDeviceId() && t.toolCode === 'open_application'
            && t.status === 'SUCCEEDED' && receipt?.['started'] === true && typeof name === 'string' ? [{id:t.id,name}] : [];
        });
        const matches = triggers.collect(this.rows(),new Date(),this.state.deviceOnline(),apps);
        if (matches.length) this.queue.update(q => [...new Set([...q,...matches.map(r => r.id)])]);
      };
      const timer = setInterval(()=>{
        if(navigator.locks)void navigator.locks.request('nexa.reminder/'+scope,{ifAvailable:true},lock=>{if(lock)tick();});
        else tick();
      },5000);
      cleanup(() => clearInterval(timer));
    });
  }

  match(text: string) { return byName(this.rows(),text); }
  dismiss() { const id = this.next()?.id; this.queue.update(q => q.filter(i => i !== id)); }
  private url() { return '/api/v1/devices/' + this.state.selectedDeviceId() + '/workflows'; }

  async reload() {
    const scope = this.scope(), version = ++this.version;
    if (!scope) return;
    try {
      const rows = await firstValueFrom(this.http.get<Workflow[]>(this.url()));
      if (!Array.isArray(rows)) throw Error();
      if (version !== this.version || scope !== this.scope()) return;
      this.data.set({scope,rows});
      this.error.set('');
    } catch {
      if (version === this.version) {
        this.data.set({scope:'',rows:[]});
        this.error.set('Chưa tải được quy trình. Hãy thử lại.');
      }
    }
  }

  async save(id: string, spec?: Routine) {
    if (!this.ready() || this.busy() || (!id && !spec)) return false;
    const scope = this.scope();
    this.busy.set(true);
    try {
      await firstValueFrom(this.auth.mutate(!spec ? 'DELETE' : id ? 'PUT' : 'POST',
        this.url() + (id ? '/' + id : ''),spec));
      if (scope !== this.scope()) return false;
      this.queue.update(q => q.filter(i => i !== id));
      this.channel?.postMessage('refresh');
      await this.reload();
      return true;
    } catch {
      if (scope === this.scope()) this.error.set('Không lưu được. Kiểm tra tên trùng, nội dung và giới hạn 30 quy trình.');
      return false;
    } finally { this.busy.set(false); }
  }
}
