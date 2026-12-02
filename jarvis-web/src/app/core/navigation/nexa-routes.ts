export type SettingsSectionId =
  | 'chung'
  | 'ai'
  | 'giong-noi'
  | 'quyen'
  | 'bo-nho'
  | 'thiet-bi'
  | 'chan-doan';

export type LegacySettingsTabId =
  | 'appearance'
  | 'ai'
  | 'voice'
  | 'privacy'
  | 'memory'
  | 'devices'
  | 'diagnostics';

export interface SettingsSectionMeta {
  readonly id: SettingsSectionId;
  readonly legacyTabId: LegacySettingsTabId;
  readonly label: string;
  readonly description: string;
  readonly icon: string;
}

export const SETTINGS_SECTIONS: readonly SettingsSectionMeta[] = [
  {
    id: 'chung',
    legacyTabId: 'appearance',
    label: 'Giao diện & Chung',
    description: 'Bảng màu, chế độ sáng/tối, chuyển động và vị trí cửa sổ Ambient',
    icon: 'sliders',
  },
  {
    id: 'ai',
    legacyTabId: 'ai',
    label: 'AI và mô hình',
    description: 'Cấu hình Gemini, Alibaba Qwen và đồng ý gửi dữ liệu Cloud',
    icon: 'sparkles',
  },
  {
    id: 'giong-noi',
    legacyTabId: 'voice',
    label: 'Giọng nói',
    description: 'Wake word Nexa, TTS và phát thử giọng nói trên Windows',
    icon: 'mic',
  },
  {
    id: 'quyen',
    legacyTabId: 'privacy',
    label: 'Quyền và tự động hóa',
    description: 'Tự động cho phép thao tác AI, phạm vi tin cậy và website tin cậy',
    icon: 'shield-check',
  },
  {
    id: 'bo-nho',
    legacyTabId: 'memory',
    label: 'Bộ nhớ cá nhân',
    description: 'Những điều bạn muốn NEXA nhớ: xem, sửa, xóa từng mục hoặc tắt hẳn',
    icon: 'user',
  },
  {
    id: 'thiet-bi',
    legacyTabId: 'devices',
    label: 'Thiết bị và ứng dụng',
    description: 'Ghép nối, thu hồi Windows Agent và ứng dụng đã cài',
    icon: 'devices',
  },
  {
    id: 'chan-doan',
    legacyTabId: 'diagnostics',
    label: 'Chẩn đoán',
    description: 'Phiên bản build, kết nối Server/Agent và lịch sử yêu cầu công cụ',
    icon: 'cpu',
  },
] as const;

const LEGACY_TO_SECTION: Record<LegacySettingsTabId, SettingsSectionId> = {
  appearance: 'chung',
  ai: 'ai',
  voice: 'giong-noi',
  privacy: 'quyen',
  memory: 'bo-nho',
  devices: 'thiet-bi',
  diagnostics: 'chan-doan',
};

const SECTION_TO_LEGACY: Record<SettingsSectionId, LegacySettingsTabId> = {
  chung: 'appearance',
  ai: 'ai',
  'giong-noi': 'voice',
  quyen: 'privacy',
  'bo-nho': 'memory',
  'thiet-bi': 'devices',
  'chan-doan': 'diagnostics',
};

export function normalizeSettingsSection(raw: string | null | undefined): SettingsSectionId {
  const key = (raw ?? '').trim().toLowerCase();
  if (key in SECTION_TO_LEGACY) {
    return key as SettingsSectionId;
  }
  if (key in LEGACY_TO_SECTION) {
    return LEGACY_TO_SECTION[key as LegacySettingsTabId];
  }
  return 'chung';
}

export function sectionToLegacyTab(section: SettingsSectionId): LegacySettingsTabId {
  return SECTION_TO_LEGACY[section];
}

export function legacyTabToSection(tab: LegacySettingsTabId): SettingsSectionId {
  return LEGACY_TO_SECTION[tab];
}

export function settingsSectionMeta(section: SettingsSectionId): SettingsSectionMeta {
  return SETTINGS_SECTIONS.find((item) => item.id === section) ?? SETTINGS_SECTIONS[0];
}

const APP_REDIRECTS: Record<string, string> = {
  '/chat': '/',
  '/history': '/',
  '/devices': '/settings/thiet-bi',
  '/tools': '/settings/quyen',
  '/settings': '/settings/chung',
};

export function resolveAppRedirect(rawUrl: string): string | null {
  const trimmed = (rawUrl ?? '').trim();
  if (!trimmed) return null;
  const match = trimmed.match(/^([^?#]*)([?#].*)?$/);
  const rawPath = match?.[1] ?? trimmed;
  const suffix = match?.[2] ?? '';
  const normalizedPath =
    rawPath.length > 1 ? rawPath.replace(/\/+$/, '').toLowerCase() : rawPath.toLowerCase();
  const target = APP_REDIRECTS[normalizedPath];
  return target ? `${target}${suffix}` : null;
}

export function formatDocumentTitle(pendingApprovalsCount: number, baseTitle = 'NEXA'): string {
  const n = Number.isFinite(pendingApprovalsCount) ? Math.floor(pendingApprovalsCount) : 0;
  return n > 0 ? `(${n}) ${baseTitle}` : baseTitle;
}
