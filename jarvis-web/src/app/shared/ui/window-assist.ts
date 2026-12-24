import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { WorkspaceState } from '../../core/services/workspace-state';
import { ToolService } from '../../core/services/tool-service';
import { toolHttpError } from '../../core/models/tool-vi';

@Component({
  selector:'nexa-window-assist',
  changeDetection:ChangeDetectionStrategy.OnPush,
  template:`
    @if (state.selectedDevice(); as device) {
      @if (device.capabilities?.includes('window_assist')) {
        <details [open]="!!initialBrowser()">
          <summary>Điều khiển cửa sổ · {{device.name}}</summary>
          <p>Chỉ đếm thành phần đang hiển thị. Nội dung và ảnh cửa sổ không được gửi đi. Mỗi thao tác cần bạn duyệt.</p>
          <div class="actions">
            <select aria-label="Ứng dụng đích" [disabled]="busy()" (change)="choose($any($event.target).value)">
              <option>Notepad</option><option>Word</option>
              @for (target of surfaces; track target) { <option [selected]="target===app()">{{target}}</option> }
            </select>
            <button type="button" class="nx-btn secondary sm" [disabled]="blocked()" (click)="request('inspect')">Kiểm tra cửa sổ</button>
          </div>
          @if (latest(); as row) {
            <p>Kết quả gần nhất · {{app()}} · {{row.updatedAt | date:'HH:mm:ss'}}</p>
            @if (row.status==='SUCCEEDED' && row.execution?.output; as result) {
              <dl>
                <div><dt>Nút</dt><dd>{{result['buttons']}}</dd></div>
                <div><dt>Ô nhập</dt><dd>{{result['inputs']}}</dd></div>
                <div><dt>Văn bản</dt><dd>{{result['documents']}}</dd></div>
                <div><dt>Thẻ</dt><dd>{{result['tabs']}}</dd></div>
              </dl>
              @if (surface()) {
                <p>Chỉ kiểm tra bố cục. Nếu chưa rõ nút cần tìm, bạn có thể chọn một ảnh để hỏi Vision.</p>
              } @else if (result['documents']===1) {
                <p>{{result['focused'] ? 'Đã xác minh tiêu điểm ở vùng văn bản khi kiểm tra.' : 'Đã tìm thấy một vùng văn bản.'}}</p>
                <button type="button" class="nx-btn secondary sm" [disabled]="blocked()" (click)="request('focus_editor')">Đặt tiêu điểm vào vùng văn bản</button>
              } @else {
                <p>Cần đúng một vùng văn bản để đặt tiêu điểm.</p>
              }
            } @else if (row.status==='DENIED') {
              <p>Bạn đã từ chối yêu cầu.</p>
            } @else if (row.status==='PENDING_APPROVAL' || row.status==='RUNNING' || row.status==='QUEUED') {
              <p>Đang chờ duyệt hoặc thực hiện. Đóng hộp này để xem yêu cầu.</p>
            } @else {
              <p>Chưa xác minh được. Hãy mở đúng một cửa sổ {{app()}} và kiểm tra lại.</p>
            }
          }
          @if (!state.deviceOnline()) { <p>Đang chờ Windows Agent kết nối.</p> }
          @if (notice()) { <p role="status">{{notice()}}</p> }
        </details>
      }
    }
  `,
  imports:[DatePipe],
  styles:`
    details{margin-top:14px;border:1px solid var(--nx-border);border-radius:12px;padding:12px}
    summary{cursor:pointer;font-weight:600} p,dt{color:var(--nx-muted);font-size:14px}
    .actions{display:flex;gap:10px;flex-wrap:wrap}
    select{color:var(--nx-text-strong);background:var(--nx-input-bg);border:1px solid var(--nx-border);border-radius:8px;padding:6px}
    dl{display:grid;grid-template-columns:repeat(4,1fr);gap:6px;text-align:center}
    dl div{border:1px solid var(--nx-border);padding:6px;border-radius:8px}
    dd{font-size:20px;margin:0}
  `
})
export class WindowAssistComponent {
  readonly state=inject(WorkspaceState);
  private readonly tools=inject(ToolService);
  private readonly destroy=inject(DestroyRef);
  readonly submitted=output<void>();
  readonly initialBrowser=input<string|null>(null);
  ngOnInit(){
    const browser=this.initialBrowser();
    if(browser && this.surfaces.includes(browser))this.choose(browser);
  }
  readonly app=signal('Notepad');
  readonly surfaces=['Brave','Edge','Chrome','Firefox','Explorer','Calculator'];
  readonly surface=computed(()=>this.surfaces.includes(this.app()));
  readonly busy=signal(false);
  readonly notice=signal('');
  readonly blocked=computed(()=>this.busy() || !this.state.deviceOnline() || !!this.state.pendingApprovalRaw() || !!this.state.activeRunningTool());
  readonly latest=computed(()=>this.state.feed.toolHistory().find(row=>row.deviceId===this.state.selectedDeviceId()
    && row.toolCode==='window_assist' && row.arguments['query']===this.app()));
  choose(name:string){
    if(name==='Notepad'||name==='Word'||this.surfaces.includes(name)){this.app.set(name);this.notice.set('');}
  }
  request(action:'inspect'|'focus_editor'){
    const device=this.state.selectedDevice();
    if(this.blocked() || !device?.capabilities?.includes('window_assist'))return;
    if(action==='focus_editor' && (this.surface()||this.latest()?.execution?.output?.['documents']!==1))return;
    this.busy.set(true);this.notice.set('');
    this.tools.request(device.id,'window_assist',{action:this.surface()?'inspect_surface':action,query:this.app()},crypto.randomUUID())
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next:()=>{this.busy.set(false);this.submitted.emit();},
        error:e=>{
          this.busy.set(false);
          this.notice.set(e.status===403 ? 'Kiểm tra phiên đăng nhập và chọn Luôn hỏi cho Hỗ trợ cửa sổ trong Cài đặt → Quyền.'
            : toolHttpError(e,'Chưa gửi được yêu cầu. Kiểm tra kết nối và quyền Hỗ trợ cửa sổ.'));
        }
      });
  }
}
