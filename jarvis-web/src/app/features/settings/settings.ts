import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import {
  normalizeSettingsSection,
  SETTINGS_SECTIONS,
  SettingsSectionId,
  settingsSectionMeta,
} from '../../core/navigation/nexa-routes';
import { filterSettingsSearch } from '../../core/settings/settings-model';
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
    <div class="settings-page" lang="vi">
      <aside class="settings-sidebar" aria-label="Nhóm và tìm kiếm cài đặt">
        <div class="sidebar-top">
          <h1 class="page-title">Cài đặt</h1>
          <a routerLink="/" class="nx-btn ghost sm" aria-label="Quay lại Workspace">
            <jarvis-icon name="chevron-left" [size]="14" />
            <span>Quay lại</span>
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
          <nav class="section-nav" aria-label="Nhóm cài đặt">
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
      </aside>

      <main class="settings-content">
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
      </main>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex: 1;
      min-height: 0;
      width: 100%;
    }

    .settings-page {
      flex: 1;
      min-height: 0;
      width: 100%;
      display: flex;
      background: var(--nx-bg);
      overflow: hidden;
    }

    .settings-sidebar {
      width: 260px;
      flex-shrink: 0;
      padding: var(--nx-space-4);
      border-right: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      display: flex;
      flex-direction: column;
      gap: var(--nx-space-3);
      overflow-y: auto;
    }

    .sidebar-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--nx-space-2);
    }

    .page-title {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-lg);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .search-wrap {
      position: relative;
      display: flex;
      align-items: center;
    }

    .search-wrap > jarvis-icon {
      position: absolute;
      left: 10px;
      color: var(--nx-muted);
      pointer-events: none;
    }

    .search-input {
      width: 100%;
      min-width: 0;
      height: 34px;
      padding: 0 28px 0 30px;
      border-radius: var(--nx-radius-md);
      border: 1px solid var(--nx-border);
      background: var(--nx-input-bg);
      color: var(--nx-text-strong);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
    }

    .search-input::placeholder {
      color: var(--nx-muted);
    }

    .search-input:focus {
      border-color: var(--nx-accent);
      box-shadow: 0 0 0 2px var(--nx-accent-subtle);
      outline: none;
    }

    .clear-btn {
      position: absolute;
      right: 6px;
      width: 20px;
      height: 20px;
      border: 0;
      border-radius: 9999px;
      background: var(--nx-control-bg);
      color: var(--nx-muted);
      display: inline-grid;
      place-items: center;
      cursor: pointer;
    }

    .section-nav,
    .search-results {
      display: grid;
      gap: 4px;
    }

    .nav-item,
    .search-item {
      width: 100%;
      padding: var(--nx-space-2) var(--nx-space-3);
      border-radius: var(--nx-radius-md);
      border: 1px solid transparent;
      background: transparent;
      color: var(--nx-text);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-sm);
      font-weight: 500;
      display: flex;
      align-items: center;
      gap: var(--nx-space-2);
      text-align: left;
      cursor: pointer;
      transition: background var(--nx-dur-1) var(--nx-ease), color var(--nx-dur-1) var(--nx-ease);
    }

    .search-item {
      flex-direction: column;
      align-items: flex-start;
      gap: 2px;
    }

    .nav-item:hover,
    .search-item:hover {
      background: var(--nx-control-bg);
      color: var(--nx-text-strong);
    }

    .nav-item.active,
    .search-item.active {
      background: var(--nx-accent-subtle);
      border-color: var(--nx-border);
      color: var(--nx-text-strong);
      font-weight: 600;
    }

    .search-item-title {
      font-size: var(--nx-text-sm);
      color: var(--nx-text-strong);
    }

    .search-item-sec {
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .search-empty {
      padding: var(--nx-space-3) var(--nx-space-1);
      display: grid;
      justify-items: start;
      gap: var(--nx-space-2);
    }

    .search-empty p {
      margin: 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .settings-content {
      flex: 1;
      min-width: 0;
      overflow-y: auto;
      padding: var(--nx-space-6) var(--nx-space-5);
    }

    .content-inner {
      width: 100%;
      max-width: 780px;
      margin: 0 auto;
      display: grid;
      gap: var(--nx-space-4);
    }

    .section-header h2 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: var(--nx-text-lg);
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .section-header p {
      margin: var(--nx-space-1) 0 0;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    @media (max-width: 860px) {
      .settings-page {
        flex-direction: column;
      }

      .settings-sidebar {
        width: 100%;
        flex-shrink: 0;
        border-right: 0;
        border-bottom: 1px solid var(--nx-border-subtle);
        padding: var(--nx-space-3);
        overflow-y: visible;
      }

      .section-nav {
        display: flex;
        flex-wrap: nowrap;
        overflow-x: auto;
        gap: var(--nx-space-1);
      }

      .nav-item {
        width: auto;
        white-space: nowrap;
        flex-shrink: 0;
      }

      .settings-content {
        padding: var(--nx-space-4) var(--nx-space-3);
      }
    }

    @media (prefers-reduced-motion: reduce) {
      .nav-item,
      .search-item {
        transition: none;
      }
    }

    @media (forced-colors: active) {
      .settings-sidebar,
      .search-input,
      .nav-item.active,
      .search-item.active {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class Settings {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly sections = SETTINGS_SECTIONS;
  readonly activeSection = signal<SettingsSectionId>('chung');
  readonly searchQuery = signal('');

  readonly currentMeta = computed(() => settingsSectionMeta(this.activeSection()));
  readonly isSearching = computed(() => this.searchQuery().trim().length > 0);
  readonly searchResult = computed(() => filterSettingsSearch(this.searchQuery()));

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      this.activeSection.set(normalizeSettingsSection(params.get('section')));
    });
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
