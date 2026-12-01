export type CommandPaletteGroup = 'action' | 'navigation' | 'conversation';
export type CommandPaletteKind =
  | 'new-chat'
  | 'start-voice'
  | 'open-ambient'
  | 'toggle-color-mode'
  | 'navigate'
  | 'select-conversation';

export interface CommandPaletteItem {
  readonly id: string;
  readonly group: CommandPaletteGroup;
  readonly kind: CommandPaletteKind;
  readonly label: string;
  readonly hint: string;
  readonly icon: string;
  readonly keywords: string;
  readonly route?: string;
  readonly conversationId?: string;
}

export interface PaletteConversationInput {
  readonly id: string;
  readonly title: string;
  readonly updatedAt: string;
}

export interface PaletteSectionInput {
  readonly id: string;
  readonly label: string;
  readonly description: string;
  readonly icon: string;
}

export interface BuildCommandPaletteInput {
  readonly conversations: readonly PaletteConversationInput[];
  readonly sections: readonly PaletteSectionInput[];
  readonly colorMode: 'dark' | 'light';
}

export function normalizeSearchText(input: string): string {
  return (input ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'd')
    .toLowerCase()
    .trim();
}

export function buildCommandPaletteItems(input: BuildCommandPaletteInput): CommandPaletteItem[] {
  const nextModeLabel = input.colorMode === 'dark' ? 'Chuyển sang giao diện Sáng' : 'Chuyển sang giao diện Tối';

  const actions: CommandPaletteItem[] = [
    {
      id: 'action:new-chat',
      group: 'action',
      kind: 'new-chat',
      label: 'Cuộc trò chuyện mới',
      hint: 'Mở khung soạn yêu cầu mới',
      icon: 'plus',
      keywords: 'moi cuoc tro chuyen new chat reset',
    },
    {
      id: 'action:voice',
      group: 'action',
      kind: 'start-voice',
      label: 'Bắt đầu giọng nói (Ambient)',
      hint: 'Kích hoạt phiên nghe giọng nói hiện tại',
      icon: 'mic',
      keywords: 'giong noi voice mic ambient thu am',
    },
    {
      id: 'action:open-ambient',
      group: 'action',
      kind: 'open-ambient',
      label: 'Mở cửa sổ Ambient',
      hint: 'Chuyển sang giao diện trợ lý thu gọn',
      icon: 'sparkles',
      keywords: 'ambient thu gon companion chibi',
      route: '/ambient',
    },
    {
      id: 'action:color-mode',
      group: 'action',
      kind: 'toggle-color-mode',
      label: nextModeLabel,
      hint: 'Đổi nhanh chế độ Sáng / Tối',
      icon: 'sliders',
      keywords: 'sang toi dark light mode giao dien theme',
    },
  ];

  const navigation: CommandPaletteItem[] = [
    {
      id: 'nav:workspace',
      group: 'navigation',
      kind: 'navigate',
      label: 'Workspace trò chuyện',
      hint: '/',
      icon: 'chat',
      keywords: 'workspace chat trang chu hoi thoai',
      route: '/',
    },
    ...input.sections.map((section): CommandPaletteItem => ({
      id: `nav:settings:${section.id}`,
      group: 'navigation',
      kind: 'navigate',
      label: `Cài đặt · ${section.label}`,
      hint: section.description,
      icon: section.icon,
      keywords: `cai dat settings ${section.id} ${section.label} ${section.description}`,
      route: `/settings/${section.id}`,
    })),
  ];

  const conversations: CommandPaletteItem[] = input.conversations.slice(0, 12).map((conv) => ({
    id: `conv:${conv.id}`,
    group: 'conversation',
    kind: 'select-conversation',
    label: conv.title || 'Cuộc trò chuyện chưa đặt tên',
    hint: 'Mở lại cuộc trò chuyện',
    icon: 'history',
    keywords: `lich su hoi thoai ${conv.title}`,
    conversationId: conv.id,
  }));

  return [...actions, ...navigation, ...conversations];
}

export function filterCommandPaletteItems(
  items: readonly CommandPaletteItem[],
  query: string,
): CommandPaletteItem[] {
  const q = normalizeSearchText(query);
  if (!q) return [...items];

  const tokens = q.split(/\s+/).filter(Boolean);
  return items.filter((item) => {
    const haystack = normalizeSearchText(`${item.label} ${item.hint} ${item.keywords}`);
    return tokens.every((token) => haystack.includes(token));
  });
}
