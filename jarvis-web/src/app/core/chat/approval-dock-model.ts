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
  vision_counter: 'bộ đếm thử NEXA',
  window_assist: 'hỗ trợ cửa sổ',
  window_control: 'thay đổi trạng thái hoặc vị trí cửa sổ',
  audio_control: 'điều khiển thiết bị hoặc phiên âm thanh',
  system_info: "Thông tin máy",
  network_info: "Thông tin kết nối",
  file_control: "Tệp và thư mục được phép",
  site_search: "Tìm trên website",
  video_control: "Điều khiển video YouTube",
  personal_tab: "Điều khiển tab cá nhân",
  tab_titles: "Xem tên các tab",
  media_now_playing: "Xem bài đang phát",
  display_control: 'điều khiển màn hình hoặc cài đặt hiển thị',
  browser_media: 'đổi tiếng video trong tab YouTube đã xác minh',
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
  browser_snapshot: 'đọc danh sách thành phần tương tác đang hiển thị trên trang',
  browser_click: 'bấm một thành phần trên trang web',
  browser_type: 'nhập chữ vào một ô trên trang web',
  browser_scroll: 'cuộn trang web đang mở',
  web_search: 'tra cứu thông tin công khai trên web',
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
  const windowTarget = typeof args['app'] === 'string' ? ` “${args['app']}”` : '';
  if (request.toolCode === 'uia_snapshot') return `Đọc các thành phần giao diện trong cửa sổ${windowTarget}; không bấm hay gõ.`;
  if (request.toolCode === 'window_vision_read') return `Đọc hình ảnh cửa sổ${windowTarget}; việc gửi ảnh cho model vẫn cần quyền riêng.`;
  if (request.toolCode === 'window_input_action') {
    const actions: Readonly<Record<string,string>> = {click:'Bấm',type:'Gõ văn bản',type_and_submit:'Gõ rồi nhấn Enter',hotkey:'Bấm phím',scroll:'Cuộn'};
    const effect = args['effect_class'] === 'SUBMIT_OR_WRITE' ? 'Có thể gửi hoặc ghi dữ liệu.' : 'Thao tác trực tiếp trên giao diện.';
    return `${actions[String(args['action'])] ?? 'Thao tác'} trên phần tử đã quan sát. ${effect}`;
  }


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

  const target = typeof args['query'] === 'string' ? args['query'].trim() : '';
  switch (request.toolCode) {
    case 'vision_counter':
      return args['action']==='increment' ? 'Tăng bộ đếm thử NEXA từ 0 lên 1 đúng một lần? Sau khi duyệt, đưa cửa sổ bộ đếm lên trước trong 7 giây. Đóng bộ đếm để hủy.' : 'Mở cửa sổ bộ đếm thử NEXA trong hai phút?';
    case 'window_assist':
      return args['action']==='focus_editor'
        ? 'Chuyển tiêu điểm bàn phím đến vùng văn bản duy nhất trong ' + target + '? NEXA sẽ không gõ nội dung.'
        : 'Đếm nút, ô nhập, vùng văn bản và thẻ đang hiển thị trong ' + target + '? Không đọc nội dung.';
    case 'window_control': {
      const actions: Readonly<Record<string, string>> = {
        minimize: 'thu nhỏ', maximize: 'phóng to', restore: 'khôi phục',
        snap_left: 'xếp nửa trái', snap_right: 'xếp nửa phải',
        corner_top_left: 'xếp góc trên trái', corner_top_right: 'xếp góc trên phải',
        corner_bottom_left: 'xếp góc dưới trái', corner_bottom_right: 'xếp góc dưới phải',
        move_monitor: 'chuyển sang màn hình khác',
        scroll_up: 'cuộn lên một đoạn trong', scroll_down: 'cuộn xuống một đoạn trong',
        tab_previous: 'chọn thẻ trước trong', tab_next: 'chọn thẻ kế tiếp trong',
      };
      if (args['action'] === 'minimize_all') return 'NEXA muốn thu nhỏ các cửa sổ ứng dụng.';
      if (args['action'] === 'previous') return 'NEXA muốn chuyển về cửa sổ ứng dụng trước đó.';
      const verb = actions[String(args['action'])];
      if (verb) return 'NEXA muốn ' + verb + ' ' + (target ? 'cửa sổ “' + target + '”' : 'cửa sổ hiện tại') + '.';
      break;
    }
    case 'audio_control':
      switch (args['action']) {
        case 'list_devices': return 'NEXA muốn xem tên các thiết bị âm thanh đang hoạt động.';
        case 'set_output': return 'NEXA muốn đổi đầu ra âm thanh đa phương tiện sang “' + target + '”.';
        case 'app_volume': return 'NEXA muốn đặt âm lượng “' + target + '” thành ' + args['percent'] + '%.';
        case 'mute_mic': return 'NEXA muốn tắt tiếng micro mặc định.';
        case 'unmute_mic': return 'NEXA muốn bật tiếng micro mặc định.';
      }
      break;
    case 'system_info': {
      const labels: Record<string, string> = { top_cpu: 'Xem tiến trình dùng CPU', uptime: 'Xem thời gian hoạt động',
        configuration: 'Xem cấu hình máy', slow_check: 'Kiểm tra máy chậm' };
      return labels[String(args['action'])] ?? 'Xem thông tin máy';
    }
    case 'network_info': {
      const labels: Record<string, string> = { online: 'Xem trạng thái Internet', wifi: 'Xem tên Wi-Fi đang nối',
        local_ip: 'Xem địa chỉ IPv4 nội bộ' };
      return labels[String(args['action'])] ?? 'Xem trạng thái mạng';
    }
    case 'file_control': {
      const labels: Record<string, string> = { open_folder: 'Mở thư mục', open_document: 'Mở tài liệu bằng ứng dụng mặc định',
        recent_download: 'Xem tệp tải gần nhất', folder_size: 'Đo dung lượng thư mục' };
      return [labels[String(args['action'])], args['root'], args['path']].filter((part): part is string =>
        typeof part === 'string' && part.length > 0).join(' · ');
    }
    case 'site_search':
      return [args['site'], args['query'], args['browser']].filter((value): value is string => typeof value === 'string').join(' · ');
    case 'media_control': {
      const actions: Record<string,string> = {pause:'Tạm dừng',resume:'Phát tiếp',play_pause:'Đảo trạng thái phát/tạm dừng',stop:'Dừng',next:'Bài sau',previous:'Bài trước'};
      return actions[String(args['action'])] ?? 'Điều khiển media';
    }
    case 'personal_tab': {
      const labels: Record<string,string> = {
        list:'Danh sách tab',audible:'Tab đang phát tiếng',focus_playing:'Chuyển tới tab đang phát tiếng',
        focus_playing_youtube:'Chuyển tới tab YouTube đang phát tiếng',
        known_site:'Tìm trang quen thuộc tại máy',open_history:'Mở giao diện lịch sử',open_downloads:'Mở trang tải xuống',
        open_bookmarks:'Mở dấu trang',open_settings:'Mở cài đặt trình duyệt',restore_last:'Khôi phục tab vừa đóng',
        result_index:'Phát theo vị trí',result_title:'Phát theo tiêu đề',result_channel:'Phát theo kênh',result_random:'Phát ngẫu nhiên từ kết quả',
        seek_forward_30:'Tua tới 30 giây',seek_back_30:'Lùi 30 giây',new_tab:'Mở tab mới',restore:'Mở lại tab vừa đóng',
        back:'Quay lại',forward:'Tiến tới',reload:'Tải lại',scroll_up:'Cuộn lên',scroll_down:'Cuộn xuống',
        read:'Đọc tại máy',summarize:'Tóm tắt tại máy',translate_vi:'Dịch sang tiếng Việt',translate_en:'Dịch sang tiếng Anh',
        pause:'Tạm dừng',resume:'Phát tiếp',seek_forward:'Tua tới 10 giây',seek_back:'Lùi 10 giây',
        fullscreen:'Bật/tắt toàn màn hình',captions:'Bật/tắt phụ đề',speed_up:'Tăng tốc',speed_down:'Giảm tốc',
        pip:'Bật/tắt hình trong hình',next_video:'Video tiếp theo',louder:'Tăng âm lượng',quieter:'Giảm âm lượng',
        focus:'Chuyển đến tab',close:'Đóng tab',pin:'Ghim tab',unpin:'Bỏ ghim tab',mute:'Tắt tiếng tab',unmute:'Bật tiếng tab',
        find:'Tìm trên trang',link:'Mở liên kết',channel:'Mở kênh',video_title:'Mở video',playlist_item:'Mở mục trong danh sách phát'
      };
      return [args['browser'], labels[String(args['action'])], args['query']].filter(Boolean).join(' · ');
    }
    case 'video_control': {
      const actions: Record<string, string> = {
        seek_forward: 'Tua tới 10 giây', seek_back: 'Tua lùi 10 giây',
        fullscreen: 'Bật/tắt toàn màn hình', captions: 'Bật/tắt phụ đề',
        speed_up: 'Tăng tốc độ phát', speed_down: 'Giảm tốc độ phát',
        pip: 'Bật/tắt Picture-in-Picture', next_video: 'Mở video tiếp theo',
      };
      return actions[String(args['action'])] ?? 'Điều khiển video YouTube';
    }
    case 'browser_snapshot': {
      const browser = browserDisplayName(args['browser']);
      return `NEXA muốn đọc danh sách nút và ô nhập đang hiển thị trên tab ${browser} đã cấp quyền.`;
    }
    case 'browser_click': {
      const browser = browserDisplayName(args['browser']);
      const ref = typeof args['ref'] === 'string' ? args['ref'] : '';
      return ref
        ? `NEXA muốn bấm phần tử ${ref} trên tab ${browser} đã cấp quyền.`
        : `NEXA muốn bấm một phần tử trên tab ${browser} đã cấp quyền.`;
    }
    case 'browser_type': {
      const browser = browserDisplayName(args['browser']);
      const ref = typeof args['ref'] === 'string' ? args['ref'] : '';
      const text = typeof args['text'] === 'string' ? args['text'] : '';
      return `NEXA muốn nhập ${text.length} ký tự vào ô ${ref || 'đích'} trên tab ${browser} đã cấp quyền.`;
    }
    case 'browser_scroll': {
      const browser = browserDisplayName(args['browser']);
      const dirs: Readonly<Record<string, string>> = {
        up: 'cuộn lên', down: 'cuộn xuống', top: 'về đầu trang', bottom: 'xuống cuối trang',
      };
      const dir = dirs[String(args['direction'])] ?? 'cuộn trang';
      return `NEXA muốn ${dir} trên tab ${browser} đã cấp quyền.`;
    }
    case 'display_control': {
      const actions: Readonly<Record<string, string>> = {
        dark: 'chuyển Windows sang chế độ tối', light: 'chuyển Windows sang chế độ sáng',
        display_off: 'gửi lệnh tắt màn hình', open_settings: 'mở cài đặt hiển thị',
        wifi_settings: 'Mở cài đặt Wi-Fi',
        bluetooth_settings: 'Mở cài đặt Bluetooth',
        printer_settings: 'Mở cài đặt máy in',
        energy_settings: 'Mở cài đặt nguồn và tiết kiệm pin',
        night_light_settings: 'mở cài đặt Night light',
      };
      const delta = Number(args['delta']);
      if (args['action'] === 'brightness' && Number.isFinite(delta)) {
        return 'NEXA muốn ' + (delta > 0 ? 'tăng' : 'giảm') + ' độ sáng ' + Math.abs(delta) + ' điểm phần trăm.';
      }
      const verb = actions[String(args['action'])];
      if (verb) return 'NEXA muốn ' + verb + '.';
      break;
    }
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
        'Chờ xác nhận gửi dữ liệu tới DeepSeek',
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

/** A tool request ID and its approval ID are distinct; only the latter addresses /approvals. */
export function pendingApprovalId(request: ApprovalRequestLike | null | undefined): string | null {
  if (request?.status !== 'PENDING_APPROVAL' || !request.approval?.id) return null;
  if (request.approval.status && request.approval.status !== 'PENDING') return null;
  return request.approval.id;
}
export function approvalVisibleArguments(args: Readonly<Record<string, unknown>> | null | undefined): string {
  const hidden = new Set(['permit_id','payload_ref','input_policy','execution_mode']);
  return JSON.stringify(Object.fromEntries(Object.entries(args ?? {}).filter(([key]) => !hidden.has(key))),null,2);
}
