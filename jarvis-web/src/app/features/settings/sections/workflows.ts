import { Component, effect, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { WorkflowService } from '../../../core/services/workflow-service';
import { Routine, Workflow } from '../../../core/settings/workflow-model';

function blank(): Routine {
  return {name:'',command:'',trigger:'MANUAL',value:'',enabled:true};
}

@Component({
  selector:'nexa-workflows',
  standalone:true,
  imports:[FormsModule],
  template:`
    <h3>Quy trình trên thiết bị này</h3>
    <p>Nhập hoặc nói tên để xem bản nháp. Lịch theo giờ máy chỉ nhắc khi Workspace đang chạy và Agent online. Bạn kiểm tra rồi gửi như lệnh thường.</p>
    @if (!service.scope()) { <p>Chọn thiết bị để quản lý quy trình.</p> }
    @if (service.error()) {
      <p role="alert">{{service.error()}} <button class="nx-btn secondary sm" (click)="service.reload()">Tải lại</button></p>
    }
    @if (service.ready()) {
      <form (ngSubmit)="save()">
        <label>Tên gọi<input class="nx-input" name="name" [(ngModel)]="spec.name" required minlength="2" maxlength="64" placeholder="Giờ học"></label>
        <label>Nhắc khi
          <select class="nx-input" name="trigger" [(ngModel)]="spec.trigger" (ngModelChange)="spec.value=''">
            <option value="MANUAL">Chỉ gọi bằng tên</option><option value="TIME">Hằng ngày</option>
            <option value="ONLINE">Agent online trở lại</option><option value="APP">NEXA vừa mở ứng dụng</option>
          </select>
        </label>
        @if (spec.trigger === 'TIME' || spec.trigger === 'APP') {
          <label>{{spec.trigger === 'TIME' ? 'Giờ' : 'Tên ứng dụng'}}
            <input class="nx-input" [type]="spec.trigger === 'TIME' ? 'time' : 'text'" name="value" [(ngModel)]="spec.value" maxlength="64" required>
          </label>
        }
        <label class="wide">Các bước bằng lời, tối đa 5 dòng. Không nhập bí mật.
          <textarea class="nx-input" rows="4" name="command" [(ngModel)]="spec.command" required maxlength="800"></textarea>
        </label>
        <button class="nx-btn" [disabled]="service.busy() || !spec.command.trim() || !spec.name.trim()">{{id ? 'Cập nhật' : 'Lưu quy trình'}}</button>
        @if (id) { <button type="button" class="nx-btn secondary" (click)="edit()">Hủy</button> }
      </form>
      @for (row of service.rows(); track row.id) {
        <div>
          <strong>{{row.spec.name}}</strong>
          <button class="nx-btn secondary sm" [disabled]="service.busy()" (click)="toggle(row)">{{row.spec.enabled ? 'Tạm dừng' : 'Bật'}}</button>
          <button class="nx-btn secondary sm" (click)="edit(row)">Sửa</button>
          <button class="nx-btn danger sm" [disabled]="service.busy()" (click)="remove(row)">Xóa</button>
        </div>
      }
    }
  `,
  styles:[`
    :host {display:grid;gap:12px} h3,p{margin:0} p{opacity:.8;font-size:14px}
    form{display:grid;gap:12px;grid-template-columns:repeat(auto-fit,minmax(min(100%,180px),1fr))}
    label{display:grid;gap:6px} .wide{grid-column:1/-1} textarea{height:auto;resize:vertical}
    div{display:flex;align-items:center;gap:8px;flex-wrap:wrap}strong{margin-right:auto;overflow-wrap:anywhere}
  `]
})
export class WorkflowsComponent {
  readonly service = inject(WorkflowService);
  spec = blank();
  id = '';
  constructor() { effect(() => { this.service.scope(); this.edit(); }); }
  edit(row?:Workflow) { this.id = row?.id ?? ''; this.spec = row ? {...row.spec} : blank(); }
  async save() { if (await this.service.save(this.id,this.spec)) this.edit(); }
  async toggle(row:Workflow) {
    if (await this.service.save(row.id,{...row.spec,enabled:!row.spec.enabled}) && this.id===row.id) this.edit();
  }
  async remove(row:Workflow) {
    if (confirm('Xóa quy trình này?') && await this.service.save(row.id) && this.id===row.id) this.edit();
  }
}
