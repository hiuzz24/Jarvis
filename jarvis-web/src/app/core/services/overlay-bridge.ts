import { inject, Injectable, signal } from '@angular/core';
import {
  EMPTY_OVERLAY_SCENE,
  formatCleanNoteText,
  fullNoteText,
  NoteTheme,
  OverlayNote,
  OverlayScene,
  OverlayShape,
  reduceOverlayScene,
} from '../skydive/skydive-model';
import { noteReadingTime } from '../skydive/overlay-lifecycle';
import { WorkspaceState } from './workspace-state';

@Injectable({ providedIn: 'root' })
export class OverlayBridgeService {
  private readonly state = inject(WorkspaceState);
  readonly scene = signal<OverlayScene>(EMPTY_OVERLAY_SCENE);
  readonly lastClearMs = signal<number | null>(null);

  async initializeOverlayHost(): Promise<void> {
    if (this.state.overlayHost) await this.state.loadBuildMeta();
  }

  private isNativeOverlayAvailable(): boolean {
    return this.state.isDesktopShell();
  }

  private headers(): Record<string, string> {
    const token = this.state.desktopTokenValue();
    return {
      'Content-Type': 'application/json',
      ...(token ? { 'X-Jarvis-Desktop-Token': token } : {}),
    };
  }

  private syncNative(): void {
    if (!this.isNativeOverlayAvailable()) return;
    const payload = this.scene();
    if (payload.notes.length === 0 && payload.shapes.length === 0 && !payload.cursor.visible) {
      void this.clearAll();
      return;
    }
    void fetch('/_desktop/overlay/state', {
      method: 'POST',
      headers: this.headers(),
      body: JSON.stringify(payload),
    }).catch(() => {});
  }

  showAnswerNote(rawText: string, anchor?: { x: number; y: number }, brief?: string): void {
    const text = fullNoteText(rawText);
    if (!text) return;
    const vw = typeof window !== 'undefined' ? window.innerWidth : 1280;
    const x = anchor?.x ?? Math.max(16, Math.round(vw / 2 - 130));
    const y = anchor?.y ?? 78;
    const note: OverlayNote = {
      id: 'reply-' + Date.now(),
      x,
      y,
      text,
      ...(brief ? { brief: formatCleanNoteText(brief) } : {}),
      theme: 'light',
      placement: anchor ? 'anchored' : 'top-center',
      expiresAt: Date.now() + noteReadingTime(brief || text),
    };
    this.scene.update((s) => reduceOverlayScene(s, { type: 'SHOW_NOTE', note }));
    this.syncNative();
  }

  showAnnotation(shape: OverlayShape, note?: OverlayNote): void {
    this.scene.update((s) => reduceOverlayScene(s, { type: 'SHOW_ANNOTATION', shape, note }));
    this.syncNative();
  }

  moveVirtualCursor(x: number, y: number, clicking = false, label = 'NEXA'): void {
    this.scene.update((s) => reduceOverlayScene(s, { type: 'MOVE_CURSOR', x, y, clicking, label }));
    this.syncNative();
  }

  markStale(): void {
    this.scene.update((s) => reduceOverlayScene(s, { type: 'MARK_STALE' }));
    this.syncNative();
  }

  dismissNote(id: string): void {
    this.scene.update((s) => reduceOverlayScene(s, { type: 'DISMISS_NOTE', id }));
    this.syncNative();
  }

  setNoteTheme(id: string, theme: NoteTheme): void {
    this.scene.update((s) => reduceOverlayScene(s, { type: 'SET_NOTE_THEME', id, theme }));
    this.syncNative();
  }

  async clearAll(): Promise<number> {
    const t0 = typeof performance !== 'undefined' ? performance.now() : Date.now();
    this.scene.set(EMPTY_OVERLAY_SCENE);
    if (this.isNativeOverlayAvailable()) {
      try {
        const res = await fetch('/_desktop/overlay/clear', {
          method: 'POST',
          headers: this.headers(),
        });
        if (res.ok) {
          const data = (await res.json()) as { elapsedMs?: number };
          if (typeof data.elapsedMs === 'number') {
            this.lastClearMs.set(data.elapsedMs);
            return data.elapsedMs;
          }
        }
      } catch {
        // Silent fallback in offline/non-native mode.
      }
    }
    const elapsed = (typeof performance !== 'undefined' ? performance.now() : Date.now()) - t0;
    this.lastClearMs.set(elapsed);
    return elapsed;
  }

  reportInteractiveRegions(rects: readonly { x: number; y: number; w: number; h: number }[]): void {
    if (!this.isNativeOverlayAvailable()) return;
    void fetch('/_desktop/overlay/regions', {
      method: 'POST',
      headers: this.headers(),
      body: JSON.stringify(rects),
    }).catch(() => {});
  }
}
