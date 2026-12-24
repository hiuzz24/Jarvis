import { afterRenderEffect, ChangeDetectionStrategy, Component, computed, ElementRef, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import {
  normalizeSettingsSection,
  SETTINGS_SECTIONS,
  SettingsSectionId,
  settingsSectionMeta,
} from '../../core/navigation/nexa-routes';
import { filterSettingsSearch } from '../../core/settings/settings-model';
import { WorkspaceState } from '../../core/services/workspace-state';
import { OrbDeck } from '../ambient/ambient';
import { JarvisIcon, JarvisIconName } from '../../shared/icon';
import { SettingsAiSection } from './sections/settings-ai';
import { SettingsDevicesSection } from './sections/settings-devices';
import { SettingsDiagnosticsSection } from './sections/settings-diagnostics';
import { SettingsGeneralSection } from './sections/settings-general';
import { SettingsMemorySection } from './sections/settings-memory';
import { SettingsPermissionsSection } from './sections/settings-permissions';
import { SettingsVoiceSection } from './sections/settings-voice';

@Component({
  selector: 'jarvis-settings',
  host: { '[hidden]': '!deck.open() || state.historyDrawerOpen()' },
  imports: [
    JarvisIcon,
    RouterLink,
    SettingsAiSection,
    SettingsDevicesSection,
    SettingsDiagnosticsSection,
    SettingsGeneralSection,
    SettingsMemorySection,
    SettingsPermissionsSection,
    SettingsVoiceSection,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="settings-page" lang="vi" aria-labelledby="settings-title">
      <header class="settings-top" aria-label="Nhóm và tìm kiếm cài đặt">
        <div class="title-row">
          <h1 class="page-title" id="settings-title">{{ activeSection() === 'quyen' ? 'Công cụ & Quyền' : 'Cài đặt' }}</h1>
          <a class="nx-icon-btn" id="open-devices-btn" routerLink="/settings/thiet-bi"
            aria-label="Quản lý thiết bị" title="Quản lý thiết bị"><jarvis-icon name="devices" [size]="17" /></a>
          @if (state.pendingApprovalsCount()) {
            <a routerLink="/" class="nx-btn secondary sm">Chờ duyệt ({{ state.pendingApprovalsCount() }})</a>
          }
          <a routerLink="/" class="nx-icon-btn" aria-label="Đóng cài đặt" title="Đóng cài đặt (Esc)">
            <jarvis-icon name="x" [size]="18" />
          </a>
        </div>

        <label class="search-wrap">
          <span class="sr-only">Tìm mục cài đặt</span>
          <jarvis-icon name="search" [size]="14" />
          <input
            id="settings-search"
            class="search-input"
            type="search"
            placeholder="Tìm cài đặt…"
            aria-label="Tìm mục cài đặt"
            [value]="searchQuery()"
            (input)="searchQuery.set($any($event.target).value)" />
          @if (searchQuery().trim()) {
            <button
              type="button"
              class="clear-btn"
              (click)="searchQuery.set('')"
              aria-label="Xóa tìm kiếm">
              <jarvis-icon name="x" [size]="12" />
            </button>
          }
        </label>

        @if (isSearching()) {
          <div class="search-results" role="region" aria-label="Kết quả tìm kiếm cài đặt">
            @for (item of searchResult().items; track item.id) {
              <button
                type="button"
                class="search-item"
                [class.active]="activeSection() === item.section"
                (click)="openSection(item.section, true)">
                <span class="search-item-title">{{ item.title }}</span>
                <span class="search-item-sec">{{ item.sectionLabel }}</span>
              </button>
            } @empty {
              <div class="search-empty">
                <p>Không tìm thấy mục cài đặt phù hợp.</p>
                <button type="button" class="nx-btn ghost sm" (click)="searchQuery.set('')">
                  Xóa tìm kiếm
                </button>
              </div>
            }
          </div>
        } @else {
          <nav #tabs class="section-nav" aria-label="Nhóm cài đặt">
            @for (sec of sections; track sec.id) {
              <button
                type="button"
                class="nav-item"
                [class.active]="activeSection() === sec.id"
                [attr.aria-current]="activeSection() === sec.id ? 'page' : null"
                (click)="openSection(sec.id, false)">
                <jarvis-icon [name]="iconName(sec.icon)" [size]="15" />
                <span>{{ sec.label }}</span>
              </button>
            }
          </nav>
        }
      </header>

      <section #content class="settings-content">
        <div class="content-inner">
          <header class="section-header">
            <h2>{{ currentMeta().label }}</h2>
            <p>{{ currentMeta().description }}</p>
          </header>

          @switch (activeSection()) {
            @case ('chung') {
              <nexa-settings-general />
            }
            @case ('ai') {
              <nexa-settings-ai />
            }
            @case ('giong-noi') {
              <nexa-settings-voice />
            }
            @case ('quyen') {
              <nexa-settings-permissions />
            }
            @case ('bo-nho') {
              <nexa-settings-memory />
            }
            @case ('thiet-bi') {
              <nexa-settings-devices />
            }
            @case ('chan-doan') {
              <nexa-settings-diagnostics />
            }
          }
        </div>
      </section>
    </section>
  `,
  styles: `
    :host { display:flex; flex:1; min-height:0; min-width:0; --nx-accent:var(--nx-float-ink); --nx-accent-subtle:var(--nx-float-subtle); --nx-input-bg:var(--nx-float-glass); --nx-glass-subtle:transparent; --nx-radius-lg:12px; }
    :host([hidden]) { display:none; }
    .settings-page { display:flex; flex-direction:column; min-height:0; width:100%; }
    .settings-top { flex:none; display:grid; gap:10px; padding:8px 18px 12px; border-bottom:1px solid var(--nx-float-border); }
    .title-row { display:flex; align-items:center; gap:8px; }.page-title { flex:1; margin:0; font:500 15px/1.4 var(--nx-font-sans); letter-spacing:-.015em; }
    .search-wrap { position:relative; display:flex; align-items:center; }.search-wrap>jarvis-icon { position:absolute; left:10px; color:var(--nx-muted); pointer-events:none; }
    .search-input { width:100%; height:34px; box-sizing:border-box; border:0; border-radius:9px; background:var(--nx-float-subtle); color:var(--nx-text-strong); padding:0 30px; font:400 12px/1.5 var(--nx-font-sans); }
    .search-input:focus-visible { outline:2px solid currentColor; outline-offset:2px; }.search-input::placeholder { color:var(--nx-muted); }
    .clear-btn { position:absolute; right:7px; display:grid; place-items:center; width:22px; height:22px; padding:0; border:0; border-radius:50%; background:transparent; color:var(--nx-muted); cursor:pointer; }
    .section-nav { display:flex; gap:3px; overflow:auto; scrollbar-width:thin; padding:2px 0; }.nav-item { display:flex; align-items:center; flex:none; white-space:nowrap; border:0; border-radius:7px; padding:5px 8px; background:transparent; color:var(--nx-muted); cursor:pointer; font:400 12px/1.4 var(--nx-font-sans); }
    .nav-item jarvis-icon { display:none; }.nav-item.active,.nav-item:hover { background:var(--nx-float-subtle); color:var(--nx-text-strong); }.nav-item:focus-visible,.search-item:focus-visible { outline:2px solid currentColor; outline-offset:1px; }
    .settings-content { min-height:0; overflow:auto; flex:1; overscroll-behavior:contain; padding:16px 18px 22px; }.content-inner { min-width:0; }.section-header { margin-bottom:16px; }.section-header h2 { font:500 14px/1.5 var(--nx-font-sans); margin:0 0 4px; }.section-header p { margin:0; color:var(--nx-muted); font:400 12px/1.6 var(--nx-font-sans); }
    .search-results { display:grid; max-height:150px; overflow:auto; gap:2px; }.search-item { border:0; border-radius:8px; display:flex; justify-content:space-between; gap:12px; background:transparent; color:var(--nx-text); padding:8px; cursor:pointer; text-align:left; font:400 12px/1.4 var(--nx-font-sans); }.search-item:hover,.search-item.active { background:var(--nx-float-subtle); }.search-item-sec,.search-empty { color:var(--nx-muted); font-size:11px; }
    @media(forced-colors:active) { .search-input,.nav-item.active,.search-item.active { background:Canvas; color:CanvasText; border:1px solid CanvasText; } }
  `,
})
export class Settings {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  private readonly tabs = viewChild<ElementRef<HTMLElement>>('tabs');
  private readonly content = viewChild<ElementRef<HTMLElement>>('content');
  readonly deck = inject(OrbDeck);
  readonly state = inject(WorkspaceState);
  readonly sections = SETTINGS_SECTIONS;
  readonly activeSection = signal<SettingsSectionId>('chung');
  readonly searchQuery = signal('');

  readonly currentMeta = computed(() => settingsSectionMeta(this.activeSection()));
  readonly isSearching = computed(() => this.searchQuery().trim().length > 0);
  readonly searchResult = computed(() => filterSettingsSearch(this.searchQuery()));

  constructor() {
    afterRenderEffect(() => {
      this.activeSection();
      this.tabs()?.nativeElement.querySelector('[aria-current="page"]')
        ?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
      this.content()?.nativeElement.scrollTo(0, 0);
    });
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      this.activeSection.set(normalizeSettingsSection(params.get('section')));
    });
  }

  close(): void {
    void this.router.navigate(['/']);
  }

  iconName(raw: string): JarvisIconName {
    return raw as JarvisIconName;
  }

  openSection(section: SettingsSectionId, clearSearch: boolean): void {
    this.activeSection.set(section);
    if (clearSearch) {
      this.searchQuery.set('');
    }
    void this.router.navigate(['/settings', section]);
  }
}
