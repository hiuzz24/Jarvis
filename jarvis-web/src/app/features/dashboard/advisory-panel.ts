import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { WorkspaceState } from '../../core/services/workspace-state';
import { advisories, Feedback } from '../../core/models/advisories';

@Component({
  selector:'nexa-advisory',changeDetection:ChangeDetectionStrategy.OnPush,
  template:`
    @if (current(); as item) {
      <aside role="status">
        <span>{{item.message}}</span>
        <button (click)="dismiss(true)">Ẩn loại này 1 giờ</button>
        <button (click)="dismiss(false)">Đã xem</button>
      </aside>
    }
  `,
  styles:[`
    aside {display:flex;align-items:center;flex-wrap:wrap;gap:8px;padding:10px 14px;
      border:1px solid var(--nx-border-subtle);border-radius:14px;background:var(--nx-bg-subtle);font-size:14px}
    span {flex:1 1 200px} button{cursor:pointer;background:transparent;color:inherit;border:0;text-decoration:underline}
  `]
})
export class AdvisoryPanel {
  private state = inject(WorkspaceState);
  private clock = signal(Date.now());
  private feedback = new Map<string,Feedback>();
  private revision = signal(0);
  private scope = computed(() => this.state.owner()?.id + '/' + this.state.selectedDeviceId());

  constructor() {
    effect(cleanup => {
      if (!this.state.owner()) { this.feedback.clear(); return; }
      const timer = setInterval(()=>{ if(!document.hidden) this.clock.set(Date.now()); },15000);
      const refresh=(e:StorageEvent)=>{if(e.key?.startsWith('nexa.feedback.v1/'))this.revision.update(n=>n+1);};
      window.addEventListener('storage',refresh);
      cleanup(()=>{clearInterval(timer);window.removeEventListener('storage',refresh);});
    });
  }

  private filter(){
    const key=this.scope();
    let filter=this.feedback.get(key);
    if(!filter){
      try{filter=new Feedback(key,window.localStorage);}catch{filter=new Feedback();}
      this.feedback.set(key,filter);
    }
    return filter;
  }

  readonly current = computed(()=>{
    this.revision();
    if(!this.state.owner() || !this.state.deviceOnline() || this.state.pendingApprovalRaw() || this.state.listeningActive()) return;
    this.clock();
    const now = Date.now();
    const filter = this.filter();
    return advisories(this.state.feed.toolHistory(),this.state.selectedDeviceId(),now)
      .find(row=>!filter || filter.allow(row,now));
  });

  dismiss(less:boolean) {
    const item=this.current();
    if(!item) return;
    const filter=this.filter();
    filter.dismiss(item,Date.now(),less);
    this.feedback.set(this.scope(),filter);
    this.revision.update(n=>n+1);
  }
}
