import { Router } from '@angular/router';
import { WorkspaceState } from '../../../core/services/workspace-state';
import { relatedTitles } from '../../../core/settings/memory-model';
import { WorkflowsComponent } from './workflows';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';

import { AuthService, requestError } from '../../../core/services/auth-service';
import {
  MEMORY_KINDS,
  MEMORY_MAX_LENGTH,
  MemoryItem,
  MemoryKind,
  MemoryView,
  memoryKindLabel,
  memoryStatusText,
  validateMemoryText,
} from '../../../core/settings/memory-model';
import { NexaSettingsRowComponent, NexaSwitchComponent } from '../../../shared/ui/nexa-settings-row';

@Component({
  selector: 'nexa-settings-memory',
  imports: [WorkflowsComponent, NexaSettingsRowComponent, NexaSwitchComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="section-stack" lang="vi" aria-label="Bộ nhớ cá nhân">
      @if (error()) {
        <p class="banner err" role="alert">{{ error() }}</p>
      }

      <div class="settings-card">
        <nexa-settings-row
          title="Cho NEXA dùng bộ nhớ"
          description="Khi bật, các mục liên quan được gửi kèm lệnh của bạn tới AI đám mây (DeepSeek) để NEXA hiểu dự án, thói quen và cách xưng hô."
          [badge]="view()?.enabled === false ? 'Đang tắt' : 'Đang bật'"
          [badgeTone]="view()?.enabled === false ? '' : 'info'">
          <nexa-switch
            ariaLabel="Cho NEXA dùng bộ nhớ"
            [checked]="view()?.enabled !== false"
            (checkedChange)="setEnabled($event)" />
        </nexa-settings-row>
        <p class="status-note" role="status">{{ status() }}</p>
      </div>

      <div class="settings-card">
        <h3 class="card-title">Thêm điều cần nhớ</h3>
        <form class="add-form" (submit)="$event.preventDefault(); add()">
          <label class="field">
            <span>Loại</span>
            <select class="nx-select" [value]="kind()" (change)="kind.set(asKind($any($event.target).value))">
              @for (k of kinds; track k.id) {
                <option [value]="k.id">{{ k.label }}</option>
              }
            </select>
          </label>
          <label class="field grow">
            <span>Nội dung (tối đa {{ maxLength }} ký tự)</span>
            <input
              class="nx-input"
              type="text"
              [value]="draft()"
              [attr.maxlength]="maxLength"
              placeholder="Ví dụ: Dự án chính của tôi là NEXA ở D:\\jarvis"
              (input)="draft.set($any($event.target).value)" />
          </label>
          <button class="nx-btn sm" type="submit" [disabled]="busy()">Nhớ</button>
        </form>
        <p class="muted-note">Không lưu mật khẩu, khóa API hay token. NEXA không tự ghi nhớ khi bạn chưa thêm ở đây.</p>
      </div>

      <div class="settings-card">
        <div class="list-head">
          <h3 class="card-title">Đã nhớ ({{ items().length }})</h3>
          @if (items().length > 0) {
            <button class="nx-btn danger sm" type="button" [disabled]="busy()" (click)="clearAll()">Xóa tất cả</button>
          }
        </div>
        @for (item of items(); track item.id) {
          <div class="memory-row">
            @if (editing() === item.id) {
              <input
                class="nx-input grow"
                type="text"
                [value]="editText()"
                [attr.maxlength]="maxLength"
                (input)="editText.set($any($event.target).value)" />
              <button class="nx-btn sm" type="button" [disabled]="busy()" (click)="saveEdit(item)">Lưu</button>
              <button class="nx-btn secondary sm" type="button" (click)="editing.set(null)">Hủy</button>
            } @else {
              <span class="kind">{{ label(item.kind) }}</span>
              <span class="content">{{ item.content }}</span>
              <button class="nx-btn secondary sm" type="button" [disabled]="busy()" (click)="startEdit(item)">Sửa</button>
              <button class="nx-btn danger sm" type="button" [disabled]="busy()" (click)="remove(item)">Xóa</button>
            }
          </div>
        } @empty {
          <p class="muted-note">Chưa có mục nào.</p>
        }
      </div>
      <label>Tìm hội thoại liên quan trên máy
        <input class="nx-input" type="search" placeholder="Nhập từ khóa trong tiêu đề"
          [value]="query()" (input)="query.set($any($event.target).value)" />
      </label>
      @for (thread of related(); track thread.id) {
        <button type="button" class="nx-btn secondary" (click)="openThread(thread.id)">{{thread.title}}</button>
      } @empty {
        @if (query().trim()) { <p class="muted-note">Không khớp tiêu đề nào trong các hội thoại đã tải.</p> }
      }
      <nexa-workflows />
    </section>
  `,
  styles: `
    .section-stack { display: grid; gap: var(--nx-space-4); }
    .settings-card {
      padding: var(--nx-space-4);
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      display: grid;
      gap: var(--nx-space-3);
    }
    .card-title { margin: 0; font-size: var(--nx-text-sm); font-weight: 600; color: var(--nx-text); }
    .status-note, .muted-note { margin: 0; font-size: var(--nx-text-xs); color: var(--nx-muted); }
    .add-form { display: flex; flex-wrap: wrap; gap: var(--nx-space-3); align-items: flex-end; }
    .field { display: grid; gap: var(--nx-space-1); }
    .field span { font-size: var(--nx-text-xs); font-weight: 500; color: var(--nx-text); }
    .grow { flex: 1 1 220px; min-width: 0; }
    .list-head { display: flex; justify-content: space-between; align-items: center; gap: var(--nx-space-2); }
    .memory-row {
      display: flex;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      align-items: center;
      padding: var(--nx-space-2) 0;
      border-top: 1px solid var(--nx-border-subtle);
    }
    .kind { font-size: var(--nx-text-xs); color: var(--nx-muted); min-width: 92px; }
    .content { flex: 1 1 220px; min-width: 0; overflow-wrap: anywhere; font-size: var(--nx-text-sm); color: var(--nx-text); }
    .banner { margin: 0; padding: var(--nx-space-2) var(--nx-space-3); border-radius: var(--nx-radius-md); font-size: var(--nx-text-sm); }
    .banner.err { background: var(--nx-danger-subtle); color: var(--nx-danger); }
    @media (forced-colors: active) { .settings-card { border: 1px solid CanvasText; } }
  `,
})
export class SettingsMemorySection {
  private readonly auth = inject(AuthService);

  private readonly workspace = inject(WorkspaceState);
  private readonly router = inject(Router);
  readonly query = signal('');
  readonly related = computed(() => relatedTitles(this.workspace.conversations(), this.query()));
  openThread(id: string) {
    if (!this.related().some(t => t.id === id)) return;
    this.workspace.setActiveConversation(id);
    void this.router.navigateByUrl('/');
  }
  readonly kinds = MEMORY_KINDS;
  readonly maxLength = MEMORY_MAX_LENGTH;
  readonly view = signal<MemoryView | null>(null);
  readonly items = signal<readonly MemoryItem[]>([]);
  readonly status = signal(memoryStatusText(null));
  readonly error = signal('');
  readonly busy = signal(false);
  readonly kind = signal<MemoryKind>('NOTE');
  readonly draft = signal('');
  readonly editing = signal<string | null>(null);
  readonly editText = signal('');

  private version=0;
  private channel?:BroadcastChannel;
  ngOnDestroy(){this.version++;this.channel?.close();this.channel=undefined;}
  constructor() {
    if(typeof BroadcastChannel!=='undefined'){
      this.channel=new BroadcastChannel('nexa.memory.v1/'+this.workspace.owner()?.id);
      this.channel.onmessage=()=>{
        this.editing.set(null);this.editText.set('');
        void this.load();
      };
    }
    void this.load();
  }

  label(kind: string): string {
    return memoryKindLabel(kind);
  }

  asKind(value: string): MemoryKind {
    return (MEMORY_KINDS.find((k) => k.id === value)?.id ?? 'NOTE') as MemoryKind;
  }

  private apply(view: MemoryView): void {
    this.view.set(view);
    this.items.set(view.items);
    this.status.set(memoryStatusText(view));
  }

  async load(): Promise<void> {
    const generation=++this.version, owner=this.workspace.owner()?.id;
    try {
      const response = await fetch('/api/v1/memories',{cache:'no-store'});
      if (!response.ok) throw new Error('load');
      const data=await response.json() as MemoryView;
      if(generation===this.version && owner===this.workspace.owner()?.id)this.apply(data);
    } catch {
      this.error.set('Không tải được bộ nhớ. Hãy kiểm tra máy chủ NEXA.');
    }
  }

  private run(call: ReturnType<AuthService['mutate']>, fallback: string): void {
    this.busy.set(true);
    this.error.set('');
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.channel?.postMessage('refresh');
        void this.load();
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(requestError(e, fallback));
      },
    });
  }

  add(): void {
    const check = validateMemoryText(this.draft());
    if (!check.ok) {
      this.error.set(check.error);
      return;
    }
    this.run(this.auth.mutate('POST', '/api/v1/memories', { kind: this.kind(), content: check.text }), 'Không lưu được ghi nhớ.');
    this.draft.set('');
  }

  startEdit(item: MemoryItem): void {
    this.editing.set(item.id);
    this.editText.set(item.content);
  }

  saveEdit(item: MemoryItem): void {
    const check = validateMemoryText(this.editText());
    if (!check.ok) {
      this.error.set(check.error);
      return;
    }
    this.editing.set(null);
    this.run(this.auth.mutate('PUT', '/api/v1/memories/' + item.id, { kind: item.kind, content: check.text }), 'Không sửa được ghi nhớ.');
  }

  remove(item: MemoryItem): void {
    this.run(this.auth.mutate('DELETE', '/api/v1/memories/' + item.id), 'Không xóa được ghi nhớ.');
  }

  clearAll(): void {
    if (!window.confirm('Xóa toàn bộ ghi nhớ? Không thể hoàn tác.')) return;
    this.run(this.auth.mutate('DELETE', '/api/v1/memories'), 'Không xóa được bộ nhớ.');
  }

  setEnabled(enabled: boolean): void {
    this.run(this.auth.mutate('PUT', '/api/v1/memories/enabled', { enabled }), 'Không đổi được trạng thái bộ nhớ.');
  }
}
