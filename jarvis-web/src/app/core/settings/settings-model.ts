export type SettingsSectionKey =
  | 'chung'
  | 'ai'
  | 'giong-noi'
  | 'quyen'
  | 'bo-nho'
  | 'thiet-bi'
  | 'chan-doan';

export interface SettingsSearchItem {
  readonly id: string;
  readonly section: SettingsSectionKey;
  readonly sectionLabel: string;
  readonly title: string;
  readonly description: string;
  readonly keywords: readonly string[];
}

export interface SettingsSearchResult {
  readonly matchedSections: readonly SettingsSectionKey[];
  readonly items: readonly SettingsSearchItem[];
}

export interface NormalizedAppSnapshot<T> {
  readonly loading: boolean;
  readonly applications: readonly T[];
  readonly error: string | null;
}

const SECTION_ORDER: readonly SettingsSectionKey[] = [
  'chung',
  'ai',
  'giong-noi',
  'quyen',
  'bo-nho',
  'thiet-bi',
  'chan-doan',
];

export const SETTINGS_SEARCH_ITEMS: readonly SettingsSearchItem[] = [
  {
    id: 'bo-nho-memory',
    section: 'bo-nho',
    sectionLabel: 'Bộ nhớ cá nhân',
    title: 'Bộ nhớ cá nhân của NEXA',
    description: 'Thêm, sửa, xóa những điều NEXA nhớ về bạn (dự án, thói quen, cách xưng hô) hoặc tắt hẳn.',
    keywords: ['bo nho', 'ghi nho', 'nho', 'memory', 'du an', 'thoi quen', 'xung ho', 'quen'],
  },
  {
    id: 'chung-color-mode',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Chế độ màu sắc sáng / tối',
    description: 'Chuyển đổi giữa nền tối, nền sáng dịu hoặc đồng bộ theo hệ điều hành Windows.',
    keywords: ['sang', 'toi', 'dark', 'light', 'giao dien', 'mau sac', 'theme'],
  },
  {
    id: 'chung-palette',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Bảng màu giao diện NEXA',
    description: 'Chọn giữa phong cách Tối giản thanh thoát, Tông ấm thân thiện hoặc Đơn sắc.',
    keywords: ['bang mau', 'ethereal', 'humanized', 'monochrome', 'theme'],
  },
  {
    id: 'chung-reduced-motion',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Giảm chuyển động',
    description: 'Giảm hiệu ứng động trên giao diện và biểu tượng theo Windows hoặc tùy chọn thủ công.',
    keywords: ['chuyen dong', 'giam hieu ung', 'motion', 'silk'],
  },
  {
    id: 'chung-ambient-pos',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Vị trí cửa sổ Ambient',
    description: 'Chọn vị trí khởi đầu của cửa sổ Ambient; chế độ Tự do cho phép kéo thả và nhớ vị trí.',
    keywords: ['ambient', 'vi tri', 'cua so', 'thu gon', 'keo tha', 'tu do', 'vi tri khoi dau'],
  },
  {
    id: 'chung-keep-running',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Tiếp tục chạy nền khi đóng Workspace',
    description: 'Chỉ ẩn cửa sổ chính và mở Ambient khi đóng Workspace, không bật mic; có thể thoát hẳn bằng nút Thoát NEXA.',
    keywords: ['chay nen', 'dong workspace', 'ambient', 'thoat nexa', 'khay he thong'],
  },
  {
    id: 'chung-logout',
    section: 'chung',
    sectionLabel: 'Giao diện & Chung',
    title: 'Phiên đăng nhập chủ nhân & Đăng xuất',
    description: 'Xem tài khoản Owner hiện tại và đăng xuất khỏi phiên trình duyệt.',
    keywords: ['dang xuat', 'logout', 'tai khoan', 'owner', 'phien'],
  },
  {
    id: 'ai-cloud-consent',
    section: 'ai',
    sectionLabel: 'AI và mô hình',
    title: 'Quyền gửi dữ liệu Cloud AI (Cloud Consent)',
    description: 'Chọn Hỏi mỗi lần, Luôn cho phép hoặc Không cho phép cho từng nhà cung cấp Gemini và Qwen.',
    keywords: ['cloud consent', 'dong y', 'quyen rieng tu', 'gemini', 'qwen', 'gui du lieu'],
  },
  {
    id: 'ai-gemini',
    section: 'ai',
    sectionLabel: 'AI và mô hình',
    title: 'Google Gemini · Gói miễn phí & dự phòng',
    description: 'Bật Gemini, chọn mô hình hội thoại chính, mô hình lập kế hoạch và thứ tự ưu tiên.',
    keywords: ['gemini', 'model', 'mo hinh', 'planner', 'fallback', 'quota', 'han muc'],
  },
  {
    id: 'ai-qwen-catalog',
    section: 'ai',
    sectionLabel: 'AI và mô hình',
    title: 'Alibaba Qwen & Danh mục mô hình',
    description: 'Xem trạng thái khả dụng của các mô hình hội thoại được cấu hình trên máy chủ.',
    keywords: ['qwen', 'alibaba', 'provider', 'nha cung cap', 'mac dinh'],
  },
  {
    id: 'voice-always-listening',
    section: 'giong-noi',
    sectionLabel: 'Giọng nói',
    title: 'Nghe lệnh gọi "Nexa" liên tục',
    description: 'Kích hoạt nhận từ khóa đánh thức ngoại tuyến trên Windows Agent và tùy chọn chạy nền.',
    keywords: ['wake word', 'nexa', 'micro', 'nghe', 'chay nen', 'vosk'],
  },
  {
    id: 'voice-tts',
    section: 'giong-noi',
    sectionLabel: 'Giọng nói',
    title: 'Phản hồi giọng nói (TTS) & Phát thử',
    description: 'Bật đọc phản hồi tiếng Việt, tự động phát, chọn giọng đọc, tốc độ và âm lượng.',
    keywords: ['giong noi', 'tts', 'doc lai', 'toc do', 'am luong', 'phat thu'],
  },
  {
    id: 'quyen-ai-auto',
    section: 'quyen',
    sectionLabel: 'Quyền và tự động hóa',
    title: 'Tự động cho phép thao tác AI đề xuất',
    description: 'Cho phép AI chạy các bước an toàn theo phạm vi cho thiết bị này mà không cần hộp thoại mỗi lần.',
    keywords: ['tu dong', 'ai auto', 'phe duyet', 'thao tac', 'rui ro'],
  },
  {
    id: 'quyen-tool-scope',
    section: 'quyen',
    sectionLabel: 'Quyền và tự động hóa',
    title: 'Phạm vi tin cậy theo công cụ & Thu hồi tất cả',
    description: 'Cấu hình Luôn hỏi, Tin cậy theo phạm vi hoặc Chặn cho thông tin máy, âm lượng và trình duyệt.',
    keywords: ['tin cay', 'thu hoi', 'am luong', 'cpu', 'ram', 'pin', 'o dia', 'website', 'trinh duyet'],
  },
  {
    id: 'quyen-auto-app',
    section: 'quyen',
    sectionLabel: 'Quyền và tự động hóa',
    title: 'Tự mở ứng dụng thông thường',
    description: 'Kiểm soát quyền tự khởi chạy các ứng dụng đã xác minh danh tính trên Windows.',
    keywords: ['mo ung dung', 'open application', 'tu mo', 'phan mem'],
  },
  {
    id: 'thiet-bi-pair',
    section: 'thiet-bi',
    sectionLabel: 'Thiết bị và ứng dụng',
    title: 'Ghép nối & Quản lý Windows Agent',
    description: 'Tạo mã ghép nối thiết bị mới, chọn thiết bị mặc định và thu hồi quyền khi cần.',
    keywords: ['thiet bi', 'ghep noi', 'agent', 'thu hoi', 'windows'],
  },
  {
    id: 'thiet-bi-apps',
    section: 'thiet-bi',
    sectionLabel: 'Thiết bị và ứng dụng',
    title: 'Ứng dụng đã cài đặt & Đăng ký ứng dụng chạy trực tiếp',
    description: 'Quét, tìm kiếm, mở thử hoặc đăng ký đường dẫn tệp thực thi trên máy Windows.',
    keywords: ['ung dung', 'app', 'portable', 'exe', 'tim kiem', 'lam moi'],
  },
  {
    id: 'chan-doan-health',
    section: 'chan-doan',
    sectionLabel: 'Chẩn đoán',
    title: 'Sức khỏe kết nối & Bản dựng NEXA',
    description: 'Kiểm tra trạng thái máy chủ, luồng sự kiện trực tiếp, Windows Agent và phiên bản bản dựng.',
    keywords: ['chan doan', 'build', 'ket noi', 'sse', 'model', 'agent'],
  },
  {
    id: 'chan-doan-history',
    section: 'chan-doan',
    sectionLabel: 'Chẩn đoán',
    title: 'Lịch sử yêu cầu công cụ & JSON kỹ thuật',
    description: 'Xem nhật ký thực thi công cụ gần đây và dữ liệu JSON chi tiết cho mục đích kiểm tra.',
    keywords: ['lich su', 'yeu cau', 'cong cu', 'json', 'ky thuat', 'log'],
  },
];

export function normalizeSettingsQuery(text: string): string {
  return (text ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[đĐ]/g, 'd')
    .toLowerCase()
    .replace(/\s+/g, ' ')
    .trim();
}

export function filterSettingsSearch(query: string): SettingsSearchResult {
  const needle = normalizeSettingsQuery(query);
  if (!needle) {
    return {
      matchedSections: SECTION_ORDER,
      items: [],
    };
  }

  const tokens = needle.split(' ').filter(Boolean);
  const matched = SETTINGS_SEARCH_ITEMS.filter((item) => {
    const haystack = normalizeSettingsQuery(
      `${item.sectionLabel} ${item.title} ${item.description} ${item.keywords.join(' ')}`,
    );
    return tokens.every((tok) => haystack.includes(tok));
  });

  const sectionSet = new Set(matched.map((item) => item.section));
  const matchedSections = SECTION_ORDER.filter((sec) => sectionSet.has(sec));
  return {
    matchedSections,
    items: matched,
  };
}

export function normalizeApplicationSnapshot<T>(raw: unknown): NormalizedAppSnapshot<T> {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return {
      loading: false,
      applications: [],
      error: null,
    };
  }
  const obj = raw as Record<string, unknown>;
  return {
    loading: obj['loading'] === true,
    applications: Array.isArray(obj['applications']) ? (obj['applications'] as T[]) : [],
    error: typeof obj['error'] === 'string' && obj['error'].trim() ? obj['error'] : null,
  };
}

export function ambientPositionLabel(position: string): string {
  switch (position) {
    case 'bottom-center':
      return 'Giữa đáy';
    case 'bottom-right':
      return 'Góc phải đáy';
    case 'free-float':
    default:
      return 'Tự do (kéo thả, nhớ vị trí)';
  }
}

export function deviceStatusLabel(status: string, serverConnected: boolean): string {
  if (status === 'REVOKED') return 'Đã thu hồi';
  if (!serverConnected) return 'Không khả dụng';
  switch (status) {
    case 'ONLINE':
      return 'Trực tuyến';
    case 'OFFLINE':
      return 'Ngoại tuyến';
    case 'UNAVAILABLE':
      return 'Không khả dụng';
    default:
      return 'Ngoại tuyến';
  }
}

export function formatDiagnosticToolJson(request: unknown): string {
  if (!request || typeof request !== 'object') {
    return '{}';
  }
  const r = request as Record<string, unknown>;
  const payload = {
    id: r['id'] ?? null,
    toolCode: r['toolCode'] ?? null,
    status: r['status'] ?? null,
    riskLevel: r['riskLevel'] ?? null,
    deviceName: r['deviceName'] ?? null,
    errorCode: r['errorCode'] ?? null,
    createdAt: r['createdAt'] ?? null,
    updatedAt: r['updatedAt'] ?? null,
    arguments: r['arguments'] ?? null,
    application: r['application'] ?? null,
    approval: r['approval'] ?? null,
    execution: r['execution'] ?? null,
  };
  return JSON.stringify(payload, null, 2);
}
