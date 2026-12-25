import type { OverlayNote } from './skydive-model';

export function notePreview(text: string, brief?: string): { summary: string; hasDetails: boolean } {
  if (brief && brief.length <= 480) return { summary: brief, hasDetails: text !== brief };
  const fence = text.indexOf('```');
  if (fence >= 0) { const lead = text.slice(0,fence).trim(); return {summary: brief || lead || 'Nội dung có mã. Mở Chi tiết để đọc đầy đủ.',hasDetails:true}; }
  const sentences = [...new Intl.Segmenter('vi', { granularity: 'sentence' }).segment(text)]
    .map((part) => part.segment.trim()).filter(Boolean);
  const summary = sentences.slice(0, 2).join(' ');
  return { summary: summary || text, hasDetails: sentences.length > 2 };
}

export function noteReadingTime(text: string): number {
  return Math.min(20_000, Math.max(6_000, notePreview(text).summary.length * 55));
}

/** Expiry belongs to the fullscreen overlay, not the 128px orb WebView. */
export class NoteLifetimes {
  private readonly deadlines = new Map<string, number>();
  private readonly dismissed = new Set<string>();
  private readonly pauses = new Map<string, number>();
  private key(note: OverlayNote): string {
    return JSON.stringify([note.id, note.expiresAt ?? null, note.text, note.brief ?? null]);
  }
  accept(notes: readonly OverlayNote[], now: number): readonly OverlayNote[] {
    const active = new Set(notes.map((note) => this.key(note)));
    for (const key of this.deadlines.keys()) if (!active.has(key)) this.retire(key);
    return notes.filter((note) => {
      const key = this.key(note);
      if (this.dismissed.has(key)) return false;
      if (!this.deadlines.has(key)) this.deadlines.set(key, note.expiresAt ?? now + noteReadingTime(note.text));
      if (!this.pauses.has(key) && this.deadlines.get(key)! <= now) {
        this.retire(key);
        return false;
      }
      return true;
    });
  }
  pause(note: OverlayNote, now: number): void {
    const key = this.key(note);
    if (!this.pauses.has(key)) this.pauses.set(key, now);
  }
  resume(note: OverlayNote, now: number): void {
    const key = this.key(note), since = this.pauses.get(key);
    if (since !== undefined) {
      this.deadlines.set(key, (this.deadlines.get(key) ?? now) + Math.max(0, now - since));
      this.pauses.delete(key);
    }
  }
  dismiss(note: OverlayNote): void {
    const key = this.key(note);
    this.retire(key);
  }
  private retire(key: string): void {
    this.deadlines.delete(key); this.pauses.delete(key); this.dismissed.add(key);
    while (this.dismissed.size > 256) this.dismissed.delete(this.dismissed.values().next().value!);
  }
  clear(): void { this.deadlines.clear(); this.dismissed.clear(); this.pauses.clear(); }
}

export interface NotePoint { x: number; y: number }
export interface NotePlacement {
  size?: { w: number; h: number };
  orb?: { x: number; y: number; w: number; h: number } | null;
  moved?: NotePoint | null;
}

export function layoutNote(note: OverlayNote, viewportWidth: number, viewportHeight: number, placed: NotePlacement = {}) {
  const margin = 16, gap = 10;
  const width = Math.max(0, Math.min(placed.size?.w ?? 360, 360, viewportWidth - margin * 2));
  const maxX = Math.max(margin, viewportWidth - width - margin);
  const clampX = (x: number) => Math.min(Math.max(margin, x), maxX);
  const full = Math.max(0, viewportHeight - margin * 2);
  const height = Math.min(placed.size?.h ?? 84, full);
  const maxY = Math.max(margin, viewportHeight - height - margin);
  if (note.placement !== 'anchored' && placed.moved) {
    // Near the bottom edge a longer text grows upwards instead of being squeezed.
    return { x: margin + placed.moved.x * (maxX - margin), y: margin + placed.moved.y * (maxY - margin), maxHeight: full };
  }
  if (note.placement === 'top-center' && placed.orb) {
    const orb = placed.orb;
    const x = clampX(orb.x + (orb.w - width) / 2);
    const below = viewportHeight - margin - (orb.y + orb.h + gap), above = orb.y - gap - margin;
    if (below >= Math.min(height, 200) || below >= above) return { x, y: orb.y + orb.h + gap, maxHeight: Math.max(0, below) };
    return { x, y: Math.max(margin, orb.y - gap - height), maxHeight: above };
  }
  const x = note.placement === 'top-center' ? (viewportWidth - width) / 2 : clampX(note.x);
  const y = Math.min(Math.max(margin, note.y), maxY);
  return { x, y, maxHeight: Math.max(0, viewportHeight - y - margin) };
}

/** Where a dragged note sits, as a share of the free space, so it also fits another monitor. */
export function movedNote(x: number, y: number, size: { w: number; h: number }, viewportWidth: number, viewportHeight: number): NotePoint {
  const share = (value: number, free: number) => (free <= 0 ? 0 : Math.min(1, Math.max(0, (value - 16) / free)));
  return { x: share(x, viewportWidth - size.w - 32), y: share(y, viewportHeight - size.h - 32) };
}
