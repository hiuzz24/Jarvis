export type ComposerStatusTone = 'idle' | 'info' | 'warn';

export interface ApprovalRequestLike {
  readonly id: string;
  readonly deviceName?: string | null;
  readonly toolCode: string;
  readonly riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH' | string | null;
  readonly status: string;
  readonly createdAt?: string | null;
  readonly arguments?: Readonly<Record<string, unknown>> | null;
  readonly application?: {
    readonly name?: string | null;
    readonly target?: string | null;
  } | null;
  readonly approval?: {
    readonly id: string;
    readonly status?: string | null;
    readonly expiresAt?: string | null;
  } | null;
  readonly execution?: {
    readonly output?: Readonly<Record<string, unknown>> | null;
  } | null;
}

export interface ApprovalCountdown {
  readonly remainingMs: number | null;
  readonly expired: boolean;
  readonly urgent: boolean;
  readonly label: string | null;
}

export interface ApprovalQueueState<T extends ApprovalRequestLike> {
  readonly queue: readonly T[];
  readonly count: number;
  readonly activeIndex: number;
  readonly activeItem: T | null;
  readonly hasMultiple: boolean;
}

export interface ComposerStatusTaskStep {
  readonly state: string;
}

export interface ComposerStatusInput {
  readonly pendingApprovalCount: number;
  readonly consentOpen: boolean;
  readonly consentProvider: string;
  readonly sending: boolean;
  readonly pendingSendUncertain: boolean;
  readonly activeTurnStatus: string | null;
  readonly taskSteps: readonly ComposerStatusTaskStep[] | null | undefined;
  readonly runningToolCode: string | null;
  readonly serverConnected: boolean;
  readonly deviceOnline: boolean;
  readonly hasDevice: boolean;
}

export interface ComposerStatusView {
  readonly tone: ComposerStatusTone;
  readonly text: string;
  readonly active: boolean;
  readonly pulse: boolean;
}

const BROWSER_NAMES: Readonly<Record<string, string>> = {
  brave: 'Brave',
  chrome: 'Chrome',
  edge: 'Edge',
  firefox: 'Firefox',
};

const CATALOG_ACTIONS_VI: Readonly<Record<string, string>> = {
  open_application: 'mở ứng dụng trên máy tính',
  close_application: 'đóng một ứng dụng đang chạy',
  list_open_windows: 'xem các cửa sổ đang mở',
  focus_window: 'chuyển sang một cửa sổ đang mở',
  media_control: 'điều khiển trình phát nhạc',
  lock_screen: 'khóa màn hình',
  read_text_file: 'đọc một tệp văn bản',
  write_clipboard: 'chép một dòng chữ vào clipboard',
  get_system_volume: 'xem âm lượng hiện tại',
  set_system_volume: 'đặt mức âm lượng hệ thống',
  adjust_system_volume: 'điều chỉnh âm lượng hệ thống',
  set_system_mute: 'bật hoặc tắt tiếng hệ thống',
  get_system_metrics: 'kiểm tra thông tin CPU và RAM',
  get_disk_information: 'kiểm tra dung lượng ổ đĩa',
  get_battery_information: 'kiểm tra thông tin pin',
  get_process_memory: 'kiểm tra mức dùng RAM của tiến trình',
  list_allowed_roots: 'xem các thư mục được phép truy cập',
  register_allowed_root: 'đăng ký thư mục được phép truy cập',
  list_directory: 'xem nội dung thư mục',
  find_files: 'tìm kiếm tệp',
  open_file: 'mở tệp văn bản',
  create_directory: 'tạo thư mục mới',
  browser_open_url: 'mở trang web trong trình duyệt',
  browser_open_in: 'mở trang trong trình duyệt chỉ định',
  browser_open_tab: 'mở tab trình duyệt mới',
  browser_search_web: 'tìm kiếm thông tin trên Internet',
  browser_read_page: 'đọc nội dung trang web đang mở',
  browser_list_tabs: 'xem danh sách tab đang mở',
  browser_close_tab: 'đóng tab trình duyệt',
  youtube_entities: 'tìm kênh và video trên YouTube',
  youtube_find: 'chọn video trên YouTube',
  youtube_media: 'điều khiển phát video trên YouTube',
};

const ACTIVE_STEP_STATES = new Set([
  'RUNNING',
  'EXECUTING',
  'WAITING_APPROVAL',
  'WAITING_FOR_APPROVAL',
  'PENDING_APPROVAL',
  'QUEUED',
  'READY',
]);

const TERMINAL_STEP_STATES = new Set([
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'DENIED',
  'EXPIRED',
  'SKIPPED',
]);

const ACTIVE_TURN_STATES = new Set(['QUEUED', 'RUNNING', 'WAITING_TOOL']);

function parseTimestampMs(raw: string | null | undefined): number {
  if (!raw || !raw.trim()) return Number.POSITIVE_INFINITY;
  const parsed = Date.parse(raw);
  return Number.isNaN(parsed) ? Number.POSITIVE_INFINITY : parsed;
}

function browserDisplayName(raw: unknown): string {
  if (typeof raw !== 'string' || !raw.trim()) return 'trình duyệt';
  const key = raw.trim().toLowerCase();
  return BROWSER_NAMES[key] ?? raw.trim();
}

function parseUrlSafe(rawUrl: string): URL | null {
  if (!rawUrl.trim()) return null;
  try {
    return new URL(rawUrl.startsWith('http') ? rawUrl : `https://${rawUrl}`);
  } catch {
    return null;
  }
}

export function buildApprovalQueue<T extends ApprovalRequestLike>(
  history: readonly T[],
  locallyDecidedIds?: ReadonlySet<string>,
): T[] {
  const indexed = history
    .map((item, idx) => ({ item, idx }))
    .filter(
      ({ item }) =>
        item.status === 'PENDING_APPROVAL' && !(locallyDecidedIds?.has(item.id) ?? false),
    );

  indexed.sort((a, b) => {
    const expDiff =
      parseTimestampMs(a.item.approval?.expiresAt) -
      parseTimestampMs(b.item.approval?.expiresAt);
    if (expDiff !== 0) return expDiff;

    const createdDiff =
      parseTimestampMs(a.item.createdAt) - parseTimestampMs(b.item.createdAt);
    if (createdDiff !== 0) return createdDiff;

    return a.idx - b.idx;
  });

  return indexed.map(({ item }) => item);
}

export function selectApprovalQueueState<T extends ApprovalRequestLike>(
  queue: readonly T[],
  selectedId: string | null,
): ApprovalQueueState<T> {
  if (queue.length === 0) {
    return {
      queue: [],
      count: 0,
      activeIndex: -1,
      activeItem: null,
      hasMultiple: false,
    };
  }
  const foundIdx = selectedId ? queue.findIndex((item) => item.id === selectedId) : -1;
  const activeIndex = foundIdx >= 0 ? foundIdx : 0;
  return {
    queue,
    count: queue.length,
    activeIndex,
    activeItem: queue[activeIndex],
    hasMultiple: queue.length > 1,
  };
}

export function stepApprovalSelection<T extends { readonly id: string }>(
  queue: readonly T[],
  currentId: string | null,
  delta: -1 | 1,
): string | null {
  if (queue.length === 0) return null;
  const currentIdx = currentId ? queue.findIndex((item) => item.id === currentId) : -1;
  const startIdx = currentIdx >= 0 ? currentIdx : 0;
  const nextIdx = (startIdx + delta + queue.length) % queue.length;
  return queue[nextIdx].id;
}

export function formatApprovalCountdown(
  expiresAt: string | null | undefined,
  nowMs: number,
): ApprovalCountdown {
  const expiresMs = parseTimestampMs(expiresAt);
  if (!Number.isFinite(expiresMs)) {
    return { remainingMs: null, expired: false, urgent: false, label: null };
  }
  if (expiresMs <= nowMs) {
    return { remainingMs: 0, expired: true, urgent: true, label: 'Đã hết hạn' };
  }
  const remainingMs = expiresMs - nowMs;
  const totalSeconds = Math.ceil(remainingMs / 1000);
  const urgent = totalSeconds <= 15;
  if (totalSeconds < 60) {
    return {
      remainingMs,
      expired: false,
      urgent,
      label: `Còn ${totalSeconds} giây`,
    };
  }
  const mins = Math.floor(totalSeconds / 60);
  const secs = totalSeconds % 60;
  return {
    remainingMs,
    expired: false,
    urgent,
    label:
      secs === 0
        ? `Còn ${mins} phút`
        : `Còn ${mins} phút ${String(secs).padStart(2, '0')} giây`,
  };
}

export function describeApprovalIntent(
  request: ApprovalRequestLike,
  options?: { readonly videoTitle?: string | null },
): string {
  const args = request.arguments ?? {};
  const output = request.execution?.output ?? {};

  if (request.toolCode === 'browser_open_in') {
    if (args['mode'] === 'managed') {
      return 'NEXA cần mở phiên điều khiển riêng với hồ sơ cá nhân để thao tác trên trang.';
    }
    const browser = browserDisplayName(args['browser']);
    const rawUrl = String(args['url'] ?? '').trim();
    const parsed = parseUrlSafe(rawUrl);

    if (/youtube\.com\/watch\?v=/i.test(rawUrl)) {
      const title =
        options?.videoTitle?.trim() ||
        (typeof args['title'] === 'string' ? args['title'].trim() : '') ||
        (typeof output['_selectedTitle'] === 'string' ? output['_selectedTitle'].trim() : '');
      return title
        ? `NEXA muốn mở video “${title}” trong ${browser}.`
        : `NEXA muốn mở video YouTube trong ${browser}.`;
    }

    if (parsed && /youtube\.com$/i.test(parsed.hostname) && parsed.pathname === '/results') {
      const query = parsed.searchParams.get('search_query')?.trim() ?? '';
      return query
        ? `NEXA muốn tìm “${query}” trên YouTube trong ${browser}.`
        : `NEXA muốn tìm kiếm trên YouTube trong ${browser}.`;
    }

    if (parsed && /google\.com$/i.test(parsed.hostname) && parsed.pathname === '/search') {
      const query = parsed.searchParams.get('q')?.trim() ?? '';
      return query
        ? `NEXA muốn tìm “${query}” trên Google trong ${browser}.`
        : `NEXA muốn tìm kiếm trên Google trong ${browser}.`;
    }

    const host = parsed ? parsed.hostname.replace(/^www\./, '') : '';
    return host
      ? `NEXA muốn mở ${host} trong ${browser}.`
      : `NEXA muốn mở trang web trong ${browser}.`;
  }

  if (request.toolCode === 'browser_open_url') {
    const parsed = parseUrlSafe(String(args['url'] ?? ''));
    const host = parsed ? parsed.hostname.replace(/^www\./, '') : '';
    return host
      ? `NEXA muốn mở ${host} trong trình duyệt.`
      : 'NEXA muốn mở trang web trong trình duyệt.';
  }

  if (request.toolCode === 'open_application') {
    const appName = request.application?.name?.trim();
    return appName
      ? `NEXA muốn mở ứng dụng ${appName} trên máy tính của bạn.`
      : 'NEXA muốn mở một ứng dụng trên máy tính của bạn.';
  }

  if (request.toolCode === 'set_system_volume' && args['percent'] !== undefined) {
    return `NEXA muốn đặt âm lượng hệ thống thành ${args['percent']}%.`;
  }

  if (request.toolCode === 'adjust_system_volume' && args['delta'] !== undefined) {
    const num = Number(args['delta']);
    if (Number.isFinite(num)) {
      return `NEXA muốn ${num >= 0 ? 'tăng' : 'giảm'} âm lượng ${Math.abs(num)}%.`;
    }
  }

  if (request.toolCode === 'youtube_entities') {
    const target = String(args['query'] ?? args['channel'] ?? '').trim();
    return target
      ? `NEXA muốn tìm “${target}” trên YouTube.`
      : 'NEXA muốn tìm kiếm công khai trên YouTube.';
  }

  const catalogAction = CATALOG_ACTIONS_VI[request.toolCode];
  if (catalogAction) {
    return `NEXA muốn ${catalogAction}.`;
  }

  return 'NEXA muốn thực hiện một thao tác trên thiết bị.';
}

export function canTrustApproval(request: ApprovalRequestLike | null): boolean {
  if (!request || request.riskLevel === 'HIGH') return false;
  if (request.toolCode === 'open_application') return !!request.application;
  if (request.toolCode === 'youtube_entities') return true;
  const url = String(request.arguments?.['url'] ?? '');
  return (
    request.toolCode === 'browser_open_in' &&
    request.arguments?.['mode'] === 'normal' &&
    (['https://www.youtube.com/', 'https://www.google.com/', 'https://github.com/', 'https://www.facebook.com/'].includes(
      url,
    ) ||
      url.startsWith('https://www.youtube.com/results?search_query=') ||
      url.startsWith('https://www.google.com/search?q=') ||
      /^https:\/\/www\.youtube\.com\/watch\?v=[A-Za-z0-9_-]{11}$/.test(url))
  );
}

export function buildTrustConfirmationText(request: ApprovalRequestLike): string {
  const url = String(request.arguments?.['url'] ?? '');
  const browser = String(request.arguments?.['browser'] ?? 'trình duyệt');
  const video = /^https:\/\/www\.youtube\.com\/watch\?v=/.test(url);
  const scope =
    request.toolCode === 'open_application'
      ? request.application?.name
      : request.toolCode === 'youtube_entities'
        ? 'Tìm kênh và video YouTube công khai (chỉ đọc)'
        : video
          ? `YouTube trên ${browser} (trang chủ, tìm kiếm và video chọn từ kết quả đã xác minh)`
          : `${url.split('?')[0]} · ${browser}`;
  const note =
    request.toolCode === 'youtube_entities'
      ? 'Các lượt tìm trên YouTube sau này sẽ tự chạy.'
      : video
        ? 'Các thao tác YouTube trong phạm vi này sẽ tự chạy trên đúng trình duyệt đã xác minh. Quyền mới thay phạm vi cũ của công cụ này.'
        : 'Phạm vi tìm kiếm áp dụng cho các từ khóa sau này trên cùng dịch vụ. Quyền mới thay phạm vi cũ của công cụ này.';
  return `Lưu quyền cho thiết bị này: ${scope}?\n${note}`;
}

export function buildComposerStatus(input: ComposerStatusInput): ComposerStatusView {
  if (input.pendingApprovalCount > 0) {
    return {
      tone: 'warn',
      text:
        input.pendingApprovalCount > 1
          ? `Đang chờ duyệt (${input.pendingApprovalCount} yêu cầu)`
          : 'Đang chờ bạn duyệt thao tác',
      active: true,
      pulse: true,
    };
  }

  if (input.consentOpen) {
    return {
      tone: 'warn',
      text:
        input.consentProvider === 'gemini'
          ? 'Chờ xác nhận gửi dữ liệu tới Gemini'
          : 'Chờ xác nhận gửi dữ liệu tới Qwen',
      active: true,
      pulse: false,
    };
  }

  const steps = input.taskSteps ?? [];
  const hasActiveStep = steps.some((s) => ACTIVE_STEP_STATES.has(s.state));
  const turnActive = input.activeTurnStatus ? ACTIVE_TURN_STATES.has(input.activeTurnStatus) : false;
  if (steps.length > 0 && (turnActive || hasActiveStep)) {
    const doneCount = steps.filter((s) => TERMINAL_STEP_STATES.has(s.state)).length;
    const currentStep = Math.min(doneCount + 1, steps.length);
    return {
      tone: 'info',
      text: `Đang làm bước ${currentStep}/${steps.length}…`,
      active: true,
      pulse: true,
    };
  }

  if (input.activeTurnStatus === 'WAITING_TOOL' || Boolean(input.runningToolCode)) {
    return {
      tone: 'info',
      text: 'Đang thực thi trên thiết bị…',
      active: true,
      pulse: true,
    };
  }

  if (input.sending) {
    return {
      tone: 'info',
      text: 'Đang gửi yêu cầu…',
      active: true,
      pulse: true,
    };
  }

  if (input.activeTurnStatus === 'QUEUED' || input.activeTurnStatus === 'RUNNING') {
    return {
      tone: 'info',
      text: 'NEXA đang suy nghĩ…',
      active: true,
      pulse: true,
    };
  }

  if (input.pendingSendUncertain) {
    return {
      tone: 'warn',
      text: 'Chờ kết nối lại · chưa tự gửi lại',
      active: true,
      pulse: false,
    };
  }

  if (!input.serverConnected) {
    return {
      tone: 'warn',
      text: 'Mất kết nối máy chủ · đang tự nối lại…',
      active: true,
      pulse: false,
    };
  }

  if (input.hasDevice && !input.deviceOnline) {
    return {
      tone: 'idle',
      text: 'Windows Agent đang ngoại tuyến · chỉ trò chuyện',
      active: false,
      pulse: false,
    };
  }

  return {
    tone: 'idle',
    text: 'Sẵn sàng · Enter gửi, Shift+Enter xuống dòng',
    active: false,
    pulse: false,
  };
}
