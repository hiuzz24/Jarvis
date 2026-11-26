import { JsonPipe, KeyValuePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { finalize, Observable } from 'rxjs';

import {
  ActionMode,
  ToolArguments,
  ToolDefinition,
  ToolPermission,
  ToolRequest,
  toolProgress,
} from '../../core/models/tool';
import {
  actionModes,
  deviceLabels,
  fieldLabel,
  fieldPlaceholder,
  fieldValue,
  groupsVi,
  requiredField,
  risks,
  toolDescription,
  toolError,
  toolHttpError,
  toolLabels,
  toolName,
  toolsVi,
  toolTitle,
} from '../../core/models/tool-vi';
import { DeviceFeed } from '../../core/services/device-feed';
import { openApplication, ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { ExecutionCard } from '../../shared/execution-card';
import { JarvisIcon, JarvisIconName } from '../../shared/icon';
import { LoadingSkeleton } from '../../shared/loading-skeleton';
import { ApprovalDialog } from './approval-dialog';
import { InstalledApplications } from './installed-applications';

type ToolTab = 'all' | 'apps' | 'Applications' | 'System & Audio' | 'File Manager' | 'Browser' | 'permissions';

@Component({
  selector: 'jarvis-tool-panel',
  imports: [
    ApprovalDialog,
    ExecutionCard,
    InstalledApplications,
    JarvisIcon,
    JsonPipe,
    KeyValuePipe,
    LoadingSkeleton,
    RouterLink,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './tool-panel.html',
  styleUrl: './tool-panel.scss',
})
export class ToolPanel implements OnInit {
  private readonly api = inject(ToolService);
  private readonly destroy = inject(DestroyRef);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = viewChild.required(ApprovalDialog);
  private readonly receipt = signal<ToolRequest | null>(null);
  private readonly permissionSnapshot = signal<{ deviceId: string; entries: ToolPermission[] } | null>(null);
  private readonly trustedDrafts = signal<Record<string, string>>({});
  private retry?: { fingerprint: string; key: string };

  readonly commandMode = input(false);
  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  readonly ui = toolsVi;
  readonly groupLabels = groupsVi;
  readonly risks = risks;
  readonly deviceLabels = deviceLabels;
  readonly modes = actionModes;
  readonly title = toolTitle;
  readonly description = toolDescription;
  readonly fieldLabel = fieldLabel;
  readonly fieldPlaceholder = fieldPlaceholder;
  readonly fieldValue = fieldValue;
  readonly toolError = toolError;
  readonly labels = toolLabels;
  readonly name = toolName;

  readonly groups = ['Applications', 'System & Audio', 'File Manager', 'Browser'] as const;
  readonly activeTab = signal<ToolTab>(
    (this.route.snapshot.queryParamMap.get('tab') as ToolTab) || 'all',
  );

  readonly catalog = signal<ToolDefinition[]>([]);
  readonly devices = this.state.devices;
  readonly deviceId = this.state.selectedDeviceId;
  private readonly selectedDevice = this.state.selectedDevice;
  readonly deviceOnline = this.state.deviceOnline;
  private readonly permissionRevision = computed(() => this.selectedDevice()?.permissionRevision);

  readonly permissions = computed(() => {
    const snapshot = this.permissionSnapshot();
    return snapshot?.deviceId === this.deviceId() ? snapshot.entries : null;
  });

  readonly permissionError = signal('');
  readonly fields = signal<Record<string, ToolArguments>>({});

  readonly visibleTools = computed(() => {
    const device = this.selectedDevice();
    const entries = this.permissions();
    return this.catalog().filter((tool) =>
      entries?.some(
        (entry) =>
          entry.toolCode === tool.code &&
          ((device?.capabilities?.includes(tool.code) ?? entry.supported) ||
            entry.mode === 'TRUSTED_SCOPE' ||
            (tool.code === openApplication && (device?.status !== 'ONLINE' || entry.supported === undefined))),
      ),
    );
  });

  readonly advancedApplications = computed(() => {
    return (
      this.selectedDevice()?.capabilities?.includes('applications_v5') ??
      this.permissions()?.some((entry) => entry.advancedApplications) ??
      false
    );
  });

  readonly permissionBusy = signal(false);
  readonly busy = signal(false);
  readonly deciding = signal(false);
  readonly error = signal('');
  readonly decisionError = signal('');

  readonly active = computed(() => {
    const receipt = this.receipt();
    if (receipt === null) return null;
    const current = this.feed.toolHistory().find((item) => item.id === receipt.id);
    return current && toolProgress[current.status] >= toolProgress[receipt.status] ? current : receipt;
  });

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroy)).subscribe((params) => {
      const tab = params.get('tab') as ToolTab | null;
      this.activeTab.set(tab ?? 'all');
    });

    effect((onCleanup) => {
      const id = this.deviceId();
      if (!id || this.commandMode()) return;
      // Status snapshots also carry heartbeats. Only the permission revision invalidates this read.
      this.permissionRevision();
      this.permissionError.set('');
      const query = this.api
        .permissions(id)
        .pipe(takeUntilDestroyed(this.destroy))
        .subscribe({
          next: (entries) => this.permissionSnapshot.set({ deviceId: id, entries }),
          error: (error: unknown) =>
            this.permissionError.set(toolHttpError(error, this.ui.readPermissions)),
        });
      onCleanup(() => query.unsubscribe());
    });
  }

  ngOnInit(): void {
    if (this.commandMode()) return;
    this.api
      .list()
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: (catalog) => this.catalog.set(catalog),
        error: (error: unknown) => this.error.set(toolHttpError(error, this.ui.loadTools)),
      });
  }

  selectDevice(id: string): void {
    this.state.selectDevice(id);
  }

  hasGroup(group: string): boolean {
    return this.visibleTools().some((tool) => (tool.category ?? 'Applications') === group);
  }

  showGroup(group: string): boolean {
    const tab = this.activeTab();
    return (tab === 'all' || tab === group) && this.hasGroup(group);
  }

  toolIcon(code: string): JarvisIconName {
    if (code === 'open_application') return 'app';
    if (code.startsWith('browser_')) return 'globe';
    if (code.includes('volume') || code.includes('mute')) return 'volume';
    if (code.includes('disk')) return 'disk';
    if (code.includes('battery')) return 'battery';
    if (code.includes('metrics')) return 'cpu';
    return 'folder';
  }

  permissionExplain(access: ToolPermission): string {
    const mode = access.mode ?? (access.allowed ? 'ALWAYS_ASK' : 'BLOCKED');
    if (mode === 'TRUSTED_SCOPE') {
      return 'Cho phép JARVIS tự thực hiện công cụ này trong phạm vi đã xác minh.';
    }
    if (mode === 'ALWAYS_ASK') {
      return 'Luôn yêu cầu Owner xác nhận qua hộp thoại trước khi gửi tới Windows Agent.';
    }
    return 'Công cụ đang bị chặn; mọi yêu cầu sẽ bị Policy Engine từ chối.';
  }

  formFields(tool: ToolDefinition) {
    return tool.code === 'open_application'
      ? { appKey: tool.inputSchema.properties['appKey'] }
      : tool.inputSchema.properties;
  }

  permission(code: string): ToolPermission | undefined {
    return this.permissions()?.find((item) => item.toolCode === code);
  }

  applicationPermission(updated: ToolPermission): void {
    this.permissionSnapshot.update((snapshot) =>
      snapshot
        ? {
            deviceId: snapshot.deviceId,
            entries: snapshot.entries.map((item) => (item.toolCode === updated.toolCode ? updated : item)),
          }
        : snapshot,
    );
  }

  updatePermission(code: string): void {
    const id = this.deviceId();
    const permission = this.permission(code);
    if (!id || !permission || this.permissionBusy()) return;
    this.savePermission(id, this.api.setPermission(id, !permission.allowed, code));
  }

  trustedSelection(code: string): string {
    return this.trustedDrafts()[this.deviceId()] ?? this.permission(code)?.trustedUrl ?? '';
  }

  selectTrustedUrl(url: string): void {
    this.trustedDrafts.update((drafts) => ({ ...drafts, [this.deviceId()]: url }));
  }

  setPolicy(code: string, mode: ActionMode): void {
    const id = this.deviceId();
    if (!id || this.permissionBusy()) return;
    const url = mode === 'TRUSTED_SCOPE' ? this.trustedSelection(code) : undefined;
    if (mode === 'TRUSTED_SCOPE' && !this.permission(code)?.trustedOptions?.includes(url ?? '')) return;
    this.savePermission(id, this.api.setPolicy(id, code, mode, url));
  }

  private savePermission(id: string, request: Observable<ToolPermission>): void {
    this.error.set('');
    this.permissionBusy.set(true);
    request
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.permissionBusy.set(false)),
      )
      .subscribe({
        next: (updated) => {
          this.permissionSnapshot.update((snapshot) =>
            snapshot?.deviceId === id
              ? {
                  deviceId: id,
                  entries: snapshot.entries.map((item) => (item.toolCode === updated.toolCode ? updated : item)),
                }
              : snapshot,
          );
        },
        error: (error: unknown) => this.error.set(toolHttpError(error, this.ui.savePermission)),
      });
  }

  runCommand(command: string): void {
    if (command.trim()) void this.router.navigate(['/chat'], { state: { draft: command.trim() } });
  }
  openNotepad(): void {
    this.submit(openApplication, { appKey: 'notepad' });
  }

  field(code: string, name: string, fallback: string | number = ''): string | number {
    return this.fields()[code]?.[name] ?? fallback;
  }

  setField(code: string, name: string, value: string): void {
    this.fields.update((fields) => ({ ...fields, [code]: { ...fields[code], [name]: value } }));
  }

  request(tool: ToolDefinition): void {
    const args: ToolArguments = {};
    for (const [name, field] of Object.entries(tool.inputSchema.properties)) {
      const fallback =
        name === 'percent'
          ? 30
          : name === 'root' && tool.code !== 'register_allowed_root'
            ? 'DOCUMENTS'
            : (field.enum?.[0] ?? '');
      const value = this.field(tool.code, name, fallback);
      if (value === '') {
        if (tool.inputSchema.required.includes(name)) {
          this.error.set(requiredField(name));
          return;
        }
      } else {
        args[name] = field.type === 'integer' ? Number(value) : value;
      }
    }
    this.submit(tool.code, args);
  }

  private submit(code: string, args: ToolArguments): void {
    const device = this.deviceId();
    if (!device || this.busy()) return;
    const fingerprint = JSON.stringify([device, code, args]);
    const key = this.retry?.fingerprint === fingerprint ? this.retry.key : crypto.randomUUID();
    this.retry = { fingerprint, key };
    this.error.set('');
    this.busy.set(true);
    this.api
      .request(device, code, args, key)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (request) => {
          this.retry = undefined;
          this.review(request);
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status >= 400 && error.status < 500) {
            this.retry = undefined;
          }
          this.error.set(toolHttpError(error, this.ui.createRequest));
        },
      });
  }

  review(request: ToolRequest): void {
    this.decisionError.set('');
    this.receipt.set(request);
    if (this.active()?.status === 'PENDING_APPROVAL') this.dialog().show();
  }

  decide(allow: boolean | 'trust'): void {
    const approval = this.active()?.approval;
    if (!approval || this.deciding()) return;
    this.deciding.set(true);
    this.decisionError.set('');
    this.api
      .decide(approval.id, allow)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.deciding.set(false)),
      )
      .subscribe({
        next: (request) => {
          this.receipt.set(request);
          this.dialog().close();
        },
        error: (error: unknown) => this.decisionError.set(toolHttpError(error, this.ui.saveDecision)),
      });
  }
}
