/** Pure helpers for Settings → "Bộ nhớ cá nhân" (GET/POST/PUT/DELETE /api/v1/memories). */

export type MemoryKind = 'PROJECT' | 'HABIT' | 'ADDRESS' | 'NOTE';

export const MEMORY_KINDS: readonly { readonly id: MemoryKind; readonly label: string }[] = [
  { id: 'PROJECT', label: 'Dự án' },
  { id: 'HABIT', label: 'Thói quen' },
  { id: 'ADDRESS', label: 'Cách xưng hô' },
  { id: 'NOTE', label: 'Ghi chú' },
];

export const MEMORY_MAX_LENGTH = 200;

export interface MemoryItem {
  readonly id: string;
  readonly kind: MemoryKind;
  readonly content: string;
  readonly updatedAt: string;
}

export interface MemoryView {
  readonly enabled: boolean;
  readonly limit: number;
  readonly items: readonly MemoryItem[];
}

const SECRET = /\b(?:bearer\s+\S+|sk-[a-z0-9._-]{8,}|(?:password|token|credential|api[_ -]?key)\s*[:=]\s*\S+)/i;

export type MemoryCheck = { readonly ok: true; readonly text: string } | { readonly ok: false; readonly error: string };

/** Mirrors the server rules so the Owner gets an answer before the request; the server still re-checks. */
export function validateMemoryText(raw: string): MemoryCheck {
  const text = (raw ?? '').replace(/\s+/g, ' ').trim();
  if (!text) return { ok: false, error: 'Hãy nhập điều bạn muốn NEXA nhớ.' };
  if (text.length > MEMORY_MAX_LENGTH) {
    return { ok: false, error: `Nội dung quá dài (tối đa ${MEMORY_MAX_LENGTH} ký tự).` };
  }
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/.test(raw ?? '')) {
    return { ok: false, error: 'Nội dung có ký tự không hợp lệ.' };
  }
  if (SECRET.test(text)) {
    return { ok: false, error: 'Không lưu mật khẩu, khóa API hay token vào bộ nhớ.' };
  }
  return { ok: true, text };
}

export function memoryKindLabel(kind: string): string {
  return MEMORY_KINDS.find((k) => k.id === kind)?.label ?? 'Ghi chú';
}

/** Short explanation under the on/off switch, depending on the real state. */
export function memoryStatusText(view: MemoryView | null): string {
  if (!view) return 'Đang tải bộ nhớ…';
  if (!view.enabled) return 'Bộ nhớ đang tắt: NEXA không dùng các mục này khi trả lời (chúng vẫn được giữ).';
  if (view.items.length === 0) return 'Chưa có gì được nhớ. NEXA chỉ nhớ những gì bạn thêm vào đây.';
  const used = Math.min(8, view.items.length);
  return `Khi bạn nhắn, NEXA gửi tối đa ${used} mục mới nhất (${view.items.length}/${view.limit}) cho AI đám mây, cùng lúc với lệnh của bạn.`;
}
