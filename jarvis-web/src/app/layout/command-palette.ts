import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';

import {
  CommandPaletteGroup,
  CommandPaletteItem,
  filterCommandPaletteItems,
} from '../core/navigation/command-palette-model';
import { JarvisIcon, JarvisIconName } from '../shared/icon';

interface PaletteGroupBlock {
  readonly group: CommandPaletteGroup;
  readonly label: string;
  readonly entries: readonly { item: CommandPaletteItem; flatIndex: number }[];
}

const GROUP_LABELS: Record<CommandPaletteGroup, string> = {
  action: 'Hành động nhanh',
  navigation: 'Điều hướng & Cài đặt',
  conversation: 'Cuộc trò chuyện',
};

const GROUP_ORDER: readonly CommandPaletteGroup[] = ['action', 'navigation', 'conversation'];

@Component({
  selector: 'nexa-command-palette',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open()) {
      <div class="palette-backdrop" (click)="close.emit()" aria-hidden="true"></div>
      <div
        class="palette-dialog"
        role="dialog"
        aria-modal="true"
        aria-label="Bảng lệnh nhanh"
        (keydown)="onKeyDown($event)">
        <div class="palette-search">
          <jarvis-icon name="search" [size]="16" />
          <label class="sr-only" for="nx-command-palette-input">Tìm cuộc trò chuyện, trang hoặc cài đặt</label>
          <input
            #searchInput
            id="nx-command-palette-input"
            type="search"
            class="palette-input"
            autocomplete="off"
            spellcheck="false"
            [value]="query()"
            (input)="onQueryInput(searchInput.value)"
            placeholder="Tìm cuộc trò chuyện, mục cài đặt hoặc hành động…"
            role="combobox"
            aria-expanded="true"
            aria-controls="nx-command-palette-listbox"
            [attr.aria-activedescendant]="activeOptionId()" />
          <kbd class="kbd-chip" aria-hidden="true">Esc</kbd>
        </div>

        <div
          id="nx-command-palette-listbox"
          class="palette-list"
          role="listbox"
          aria-label="Kết quả bảng lệnh">
          @for (block of grouped(); track block.group) {
            <div class="palette-group-label">{{ block.label }}</div>
            @for (entry of block.entries; track entry.item.id) {
              <button
                type="button"
                class="palette-item"
                [id]="'nx-cmd-' + entry.flatIndex"
                role="option"
                [class.active]="entry.flatIndex === activeIndex()"
                [attr.aria-selected]="entry.flatIndex === activeIndex()"
                (mouseenter)="activeIndex.set(entry.flatIndex)"
                (click)="choose(entry.item)">
                <span class="item-icon">
                  <jarvis-icon [name]="asIconName(entry.item.icon)" [size]="15" />
                </span>
                <span class="item-copy">
                  <span class="item-label">{{ entry.item.label }}</span>
                  @if (entry.item.hint) {
                    <span class="item-hint">{{ entry.item.hint }}</span>
                  }
                </span>
              </button>
            }
          } @empty {
            <p class="palette-empty" role="status">Không tìm thấy mục phù hợp.</p>
          }
        </div>

        <footer class="palette-foot" aria-hidden="true">
          <span>↑↓ Chọn</span>
          <span>Enter Mở</span>
          <span>Esc Đóng</span>
        </footer>
      </div>
    }
  `,
  styles: `
    .palette-backdrop {
      position: fixed;
      inset: 0;
      z-index: 90;
      background: var(--nx-scrim);
      backdrop-filter: blur(4px);
    }

    .palette-dialog {
      position: fixed;
      top: min(14vh, 108px);
      left: 50%;
      transform: translateX(-50%);
      width: min(560px, calc(100vw - 24px));
      max-height: min(72vh, 520px);
      z-index: 91;
      display: flex;
      flex-direction: column;
      border-radius: var(--nx-radius-xl);
      border: 1px solid var(--nx-border-active);
      background: var(--nx-bg-raised);
      color: var(--nx-text);
      box-shadow: var(--nx-shadow-window);
      overflow: hidden;
    }

    .palette-search {
      display: flex;
      align-items: center;
      gap: var(--nx-space-3);
      padding: var(--nx-space-3) var(--nx-space-4);
      border-bottom: 1px solid var(--nx-border-subtle);
      color: var(--nx-muted);
    }

    .palette-input {
      flex: 1;
      min-width: 0;
      border: 0;
      background: transparent;
      color: var(--nx-text-strong);
      font-family: var(--nx-font-sans);
      font-size: var(--nx-text-md);
      line-height: 1.5;
    }

    .palette-input:focus {
      outline: none;
    }

    .palette-input::placeholder {
      color: var(--nx-muted);
    }

    .kbd-chip {
      padding: 2px 6px;
      border-radius: var(--nx-radius-sm);
      border: 1px solid var(--nx-border);
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      line-height: 1.2;
      flex-shrink: 0;
    }

    .palette-list {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      padding: var(--nx-space-2);
      display: grid;
      align-content: start;
      gap: 2px;
    }

    .palette-group-label {
      padding: var(--nx-space-2) var(--nx-space-3) var(--nx-space-1);
      font-size: var(--nx-text-xs);
      font-weight: 600;
      color: var(--nx-muted);
    }

    .palette-item {
      width: 100%;
      display: flex;
      align-items: center;
      gap: var(--nx-space-3);
      padding: var(--nx-space-2) var(--nx-space-3);
      border: 1px solid transparent;
      border-radius: var(--nx-radius-md);
      background: transparent;
      color: var(--nx-text);
      text-align: left;
      cursor: pointer;
      transition: background var(--nx-dur-1) var(--nx-ease), border-color var(--nx-dur-1) var(--nx-ease);
    }

    .palette-item.active,
    .palette-item:hover {
      background: var(--nx-accent-subtle);
      border-color: var(--nx-border-focus);
      color: var(--nx-text-strong);
    }

    .item-icon {
      width: 26px;
      height: 26px;
      border-radius: var(--nx-radius-sm);
      background: var(--nx-bg-subtle);
      color: var(--nx-accent);
      display: inline-grid;
      place-items: center;
      flex-shrink: 0;
    }

    .item-copy {
      flex: 1;
      min-width: 0;
      display: grid;
      gap: 1px;
    }

    .item-label {
      font-size: var(--nx-text-md);
      font-weight: 500;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .item-hint {
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .palette-empty {
      margin: var(--nx-space-6) var(--nx-space-4);
      text-align: center;
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
    }

    .palette-foot {
      display: flex;
      align-items: center;
      gap: var(--nx-space-4);
      padding: var(--nx-space-2) var(--nx-space-4);
      border-top: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
      font-size: var(--nx-text-xs);
    }

    @media (forced-colors: active) {
      .palette-dialog {
        border: 2px solid CanvasText;
      }

      .palette-item.active {
        background: Highlight;
        color: HighlightText;
        border-color: Highlight;
      }
    }
  `,
})
export class NexaCommandPaletteComponent {
  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');

  readonly open = input(false);
  readonly items = input<readonly CommandPaletteItem[]>([]);

  readonly close = output<void>();
  readonly selectItem = output<CommandPaletteItem>();

  readonly query = signal('');
  readonly activeIndex = signal(0);

  readonly filtered = computed(() => filterCommandPaletteItems(this.items(), this.query()));

  readonly grouped = computed<PaletteGroupBlock[]>(() => {
    const list = this.filtered();
    let idx = 0;
    const blocks: PaletteGroupBlock[] = [];

    for (const group of GROUP_ORDER) {
      const groupEntries: { item: CommandPaletteItem; flatIndex: number }[] = [];
      for (const item of list) {
        if (item.group === group) {
          groupEntries.push({ item, flatIndex: idx++ });
        }
      }
      if (groupEntries.length > 0) {
        blocks.push({
          group,
          label: GROUP_LABELS[group],
          entries: groupEntries,
        });
      }
    }
    return blocks;
  });

  readonly flatOrdered = computed(() =>
    this.grouped().flatMap((block) => block.entries.map((entry) => entry.item)),
  );

  readonly activeOptionId = computed(() => {
    const len = this.flatOrdered().length;
    if (len === 0) return null;
    const clamped = Math.max(0, Math.min(len - 1, this.activeIndex()));
    return `nx-cmd-${clamped}`;
  });

  constructor() {
    effect(() => {
      if (this.open()) {
        this.query.set('');
        this.activeIndex.set(0);
        queueMicrotask(() => this.searchInput()?.nativeElement.focus());
      }
    });

    effect(() => {
      const len = this.flatOrdered().length;
      if (len === 0) {
        this.activeIndex.set(0);
      } else if (this.activeIndex() >= len) {
        this.activeIndex.set(len - 1);
      }
    });
  }

  onQueryInput(val: string): void {
    this.query.set(val);
    this.activeIndex.set(0);
  }

  onKeyDown(event: KeyboardEvent): void {
    const list = this.flatOrdered();
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      this.close.emit();
      return;
    }
    if (!list.length) return;

    if (event.key === 'ArrowDown') {
      event.preventDefault();
      this.activeIndex.update((i) => (i + 1) % list.length);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      this.activeIndex.update((i) => (i - 1 + list.length) % list.length);
    } else if (event.key === 'Enter') {
      event.preventDefault();
      const target = list[this.activeIndex()];
      if (target) this.choose(target);
    }
  }

  choose(item: CommandPaletteItem): void {
    this.selectItem.emit(item);
    this.close.emit();
  }

  asIconName(raw: string): JarvisIconName {
    return raw as JarvisIconName;
  }
}
