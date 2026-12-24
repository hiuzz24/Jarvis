export interface TaskSummaryStepInput {
  readonly id: string;
  readonly position?: number;
  readonly code: string;
  readonly arguments?: Readonly<Record<string, unknown>> | null;
  readonly dependency?: string | null;
  readonly state: string;
  readonly requestId?: string | null;
  readonly permission?: string | null;
  readonly verifiedResult?: Readonly<Record<string, unknown>> | null;
  readonly errorCode?: string | null;
}

export interface TaskSummaryTaskInput {
  readonly id: string;
  readonly planVersion?: number;
  readonly state: string;
  readonly result?: string | null;
  readonly steps?: readonly TaskSummaryStepInput[] | null;
}

export interface TaskSummaryToolInput {
  readonly id: string;
  readonly deviceName?: string | null;
  readonly toolCode: string;
  readonly arguments?: Readonly<Record<string, unknown>> | null;
  readonly status: string;
  readonly errorCode?: string | null;
  readonly trusted?: boolean;
  readonly application?: {
    readonly id?: string | null;
    readonly name?: string | null;
    readonly target?: string | null;
    readonly mechanism?: string | null;
  } | null;
  readonly approval?: { readonly status?: string | null } | null;
  readonly execution?: {
    readonly output?: Readonly<Record<string, unknown>> | null;
  } | null;
}

export interface TaskSummaryInput {
  readonly task: TaskSummaryTaskInput | null;
  readonly fallbackTool: TaskSummaryToolInput | null;
  readonly turnErrorCode?: string | null;
}

export type TaskTone = 'ok' | 'info' | 'warn' | 'danger' | 'muted';
export type TaskStepIcon = 'check' | 'play' | 'shield' | 'alert' | 'x' | 'clock';

export interface TaskStepRow {
  readonly id: string;
  readonly icon: TaskStepIcon;
  readonly tone: TaskTone;
  readonly sentence: string;
  readonly stateLabel: string;
  readonly permissionLabel: string | null;
  readonly metaNote: string | null;
  readonly alertMessage: string | null;
  readonly alertTone: 'warn' | 'danger' | null;
}

export interface TaskAlertItem {
  readonly tone: 'warn' | 'danger';
  readonly message: string;
}

export interface TaskTechnicalField {
  readonly label: string;
  readonly value: string;
}

export interface TaskTechnicalDetails {
  readonly fields: readonly TaskTechnicalField[];
  readonly rawJson: string | null;
}

export interface TaskSummaryStats {
  readonly total: number;
  readonly done: number;
  readonly running: number;
  readonly waiting: number;
  readonly warnings: number;
  readonly errors: number;
  readonly cancelled: number;
  readonly pending: number;
}

export interface TaskSummaryModel {
  readonly hasContent: boolean;
  readonly overallTone: TaskTone;
  readonly overallIcon: TaskStepIcon;
  readonly headline: string;
  readonly isDone: boolean;
  readonly defaultExpanded: boolean;
  readonly progress: { readonly done: number; readonly total: number; readonly percent: number } | null;
  readonly stats: TaskSummaryStats | null;
  readonly steps: readonly TaskStepRow[];
  readonly collapsedAlerts: readonly TaskAlertItem[];
  readonly technicalDetails: TaskTechnicalDetails | null;
}

const BROWSER_NAMES: Readonly<Record<string, string>> = {
  brave: 'Brave',
  edge: 'Edge',
  chrome: 'Chrome',
  firefox: 'Firefox',
};

const PERMISSION_LABELS: Readonly<Record<string, string>> = {
  TRUSTED_SCOPE: 'Quyền tin cậy',
  AI_AUTO: 'Tự động cho phép AI',
  APPROVED: 'Đã phê duyệt',
  APPROVAL: 'Cần phê duyệt',
  DENIED: 'Bị từ chối',
};

const TOOL_VERBS_VI: Readonly<Record<string, { readonly active: string; readonly done: string; readonly base: string }>> = {
  open_application: { active: 'Đang mở ứng dụng…', done: 'Đã mở ứng dụng', base: 'Mở ứng dụng' },
  close_application: { active: 'Đang đóng ứng dụng…', done: 'Đã gửi lệnh đóng ứng dụng', base: 'Đóng ứng dụng' },
  list_open_windows: { active: 'Đang xem cửa sổ đang mở…', done: 'Đã xem cửa sổ đang mở', base: 'Xem cửa sổ đang mở' },
  focus_window: { active: 'Đang chuyển cửa sổ…', done: 'Đã chuyển cửa sổ', base: 'Chuyển cửa sổ' },
  window_control: { active: 'Đang điều khiển cửa sổ…', done: 'Đã xử lý lệnh cửa sổ', base: 'Điều khiển cửa sổ' },
  audio_control: { active: 'Đang xử lý âm thanh…', done: 'Đã xử lý lệnh âm thanh', base: 'Điều khiển âm thanh' },
  system_info: { active: "Thông tin máy…", done: "Đã nhận kết quả", base: "Thông tin máy" },
  network_info: { active: "Thông tin kết nối…", done: "Đã nhận kết quả", base: "Thông tin kết nối" },
  file_control: { active: "Tệp và thư mục được phép…", done: "Đã nhận kết quả", base: "Tệp và thư mục được phép" },
  site_search: { active: "Mở trang kết quả…", done: "Đã gửi địa chỉ trang kết quả", base: "Mở trang kết quả" },
  video_control: { active: "Gửi lệnh YouTube…", done: "Đã gửi lệnh tới tab YouTube", base: "Gửi lệnh YouTube" },
  personal_tab: { active: "Đang chờ tiện ích trình duyệt…", done: "Tiện ích đã phản hồi", base: "Điều khiển tab cá nhân" },
  tab_titles: { active: "Xem tên các tab…", done: "Đã đọc tên tab", base: "Xem tên các tab" },
  media_now_playing: { active: "Xem bài đang phát…", done: "Đã đọc thông tin phiên media", base: "Xem bài đang phát" },
  display_control: { active: 'Đang xử lý hiển thị…', done: 'Đã xử lý lệnh hiển thị', base: 'Điều khiển hiển thị' },
  browser_media: { active: 'Đang đổi tiếng video YouTube…', done: 'Đã xác minh tiếng video', base: 'Âm thanh video YouTube' },
  media_control: { active: 'Đang điều khiển nhạc…', done: 'Đã gửi lệnh điều khiển nhạc', base: 'Điều khiển nhạc' },
  lock_screen: { active: 'Đang khóa màn hình…', done: 'Đã khóa màn hình', base: 'Khóa màn hình' },
  read_text_file: { active: 'Đang đọc tệp…', done: 'Đã đọc tệp', base: 'Đọc tệp văn bản' },
  write_clipboard: { active: 'Đang chép vào clipboard…', done: 'Đã chép vào clipboard', base: 'Chép vào clipboard' },
  get_system_volume: { active: 'Đang kiểm tra âm lượng…', done: 'Đã kiểm tra âm lượng', base: 'Kiểm tra âm lượng' },
  set_system_volume: { active: 'Đang đặt âm lượng…', done: 'Đã đặt âm lượng', base: 'Đặt âm lượng' },
  adjust_system_volume: { active: 'Đang điều chỉnh âm lượng…', done: 'Đã điều chỉnh âm lượng', base: 'Điều chỉnh âm lượng' },
  set_system_mute: { active: 'Đang đổi trạng thái tắt tiếng…', done: 'Đã đổi trạng thái âm thanh', base: 'Bật/tắt tiếng' },
  get_system_metrics: { active: 'Đang kiểm tra CPU và RAM…', done: 'Đã kiểm tra CPU và RAM', base: 'Xem CPU và RAM' },
  get_disk_information: { active: 'Đang kiểm tra dung lượng ổ đĩa…', done: 'Đã kiểm tra dung lượng ổ đĩa', base: 'Kiểm tra ổ đĩa' },
  get_battery_information: { active: 'Đang kiểm tra thông tin pin…', done: 'Đã kiểm tra thông tin pin', base: 'Kiểm tra pin' },
  get_process_memory: { active: 'Đang kiểm tra RAM theo tiến trình…', done: 'Đã kiểm tra RAM tiến trình', base: 'Đọc RAM tiến trình' },
  list_allowed_roots: { active: 'Đang xem thư mục được phép…', done: 'Đã xem thư mục được phép', base: 'Xem thư mục được phép' },
  register_allowed_root: { active: 'Đang đăng ký thư mục được phép…', done: 'Đã cấp quyền thư mục', base: 'Cấp quyền thư mục' },
  list_directory: { active: 'Đang liệt kê thư mục…', done: 'Đã đọc danh sách tệp', base: 'Xem nội dung thư mục' },
  find_files: { active: 'Đang tìm kiếm tệp…', done: 'Đã tìm kiếm tệp', base: 'Tìm kiếm tệp' },
  open_file: { active: 'Đang mở tệp…', done: 'Đã mở tệp', base: 'Mở tệp' },
  create_directory: { active: 'Đang tạo thư mục…', done: 'Đã tạo thư mục', base: 'Tạo thư mục' },
  browser_open_url: { active: 'Đang mở trang web…', done: 'Đã mở trang web', base: 'Mở trang web' },
  browser_open_in: { active: 'Đang mở trang trên trình duyệt…', done: 'Đã mở trang trên trình duyệt', base: 'Mở trang trên trình duyệt' },
  browser_open_tab: { active: 'Đang mở tab mới…', done: 'Đã mở tab mới', base: 'Mở tab mới' },
  browser_search_web: { active: 'Đang tìm kiếm trên web…', done: 'Đã tìm kiếm trên web', base: 'Tìm kiếm trên web' },
  browser_read_page: { active: 'Đang đọc nội dung trang…', done: 'Đã đọc nội dung trang', base: 'Đọc nội dung trang' },
  browser_list_tabs: { active: 'Đang xem danh sách tab…', done: 'Đã lấy danh sách tab', base: 'Xem danh sách tab' },
  browser_close_tab: { active: 'Đang đóng tab…', done: 'Đã đóng tab', base: 'Đóng tab' },
  browser_snapshot: { active: 'Đang chụp thành phần trang…', done: 'Đã chụp thành phần trang', base: 'Chụp thành phần trang' },
  browser_click: { active: 'Đang bấm trên trang…', done: 'Đã bấm trên trang', base: 'Bấm trên trang' },
  browser_type: { active: 'Đang nhập chữ trên trang…', done: 'Đã nhập chữ trên trang', base: 'Nhập chữ trên trang' },
  browser_scroll: { active: 'Đang cuộn trang…', done: 'Đã cuộn trang', base: 'Cuộn trang' },
  web_search: { active: 'Đang tra cứu nguồn công khai…', done: 'Đã tra cứu nguồn công khai', base: 'Tra cứu web công khai' },
  youtube_entities: { active: 'Đang tìm kênh và video trên YouTube…', done: 'Đã tìm trên YouTube', base: 'Tìm trên YouTube' },
  youtube_find: { active: 'Đang chọn video trên YouTube…', done: 'Đã chọn video trên YouTube', base: 'Chọn video YouTube' },
  youtube_media: { active: 'Đang điều khiển phát video…', done: 'Đã xác minh phát video', base: 'Điều khiển phát video' },
};

const WARNING_CODES = new Set([
  'PLAYBACK_NOT_VERIFIED',
  'PLAYBACK_BLOCKED',
  'PLAYBACK_TIMEOUT',
  'TARGET_CLOSED',
  'OPENED_NOT_VERIFIED',
  'UNCERTAIN',
  'PRIVATE',
  'WAITING_USER',
  'UAC_SECURE_DESKTOP',
  'CLARIFICATION_LIMIT',
]);

const ERROR_MESSAGES_VI: Readonly<Record<string, string>> = {
  PLAYBACK_NOT_VERIFIED: 'Chưa xác minh được video đang phát.',
  BROWSER_CONTEXT_REQUIRED: 'Chưa xác định được tab do NEXA quản lý. Với tab cá nhân, hãy chọn tab bằng tiện ích NEXA.',
  TAB_NOT_FOUND: 'Không tìm thấy tab đã chọn. Hãy kiểm tra xem tab còn mở không.',
  WINDOW_NOT_FOUND: 'Chưa xác định được duy nhất một cửa sổ hoặc thẻ. Hãy kiểm tra đích đang mở và nêu tên cụ thể hơn.',
  NAVIGATION_FAILED: 'Trình duyệt chưa tải được trang yêu cầu.',
  PLAYBACK_BLOCKED: 'Trình phát video bị chặn hoặc chưa thể phát tự động.',
  PLAYBACK_TIMEOUT: 'Quá thời gian chờ xác minh phát video.',
  TARGET_CLOSED: 'Trang hoặc trình duyệt đã đóng trước khi hoàn tất xác minh.',
  OPENED_NOT_VERIFIED: 'Đã gửi lệnh mở trang nhưng chưa xác minh được trạng thái phát.',
  UNCERTAIN: 'Chưa xác định được kết quả bước thực thi trên thiết bị.',
  REQUIRES_RECONCILIATION: 'Chưa xác định được kết quả bước đã gửi, các bước sau đã dừng.',
  NATIVE_CITATION_INVALID: 'Câu trả lời có trích dẫn nguồn không khớp với kết quả đã tra cứu nên đã bị chặn.',
  APPROVAL_EXPIRED: 'Yêu cầu duyệt đã hết thời hạn.',
  QUEUE_EXPIRED: 'Yêu cầu chờ quá lâu trong hàng đợi.',
  RESULT_TIMEOUT: 'Quá thời gian chờ thiết bị trả kết quả.',
  TIMED_OUT: 'Tác vụ đã vượt quá thời gian chờ.',
  TIMEOUT: 'Thao tác đã quá thời gian chờ.',
  AGENT_OFFLINE: 'Windows Agent đang ngoại tuyến.',
  AGENT_DISCONNECTED: 'Mất kết nối với Windows Agent.',
  AGENT_UNSUPPORTED: 'Windows Agent chưa hỗ trợ thao tác này.',
  PERMISSION_REQUIRED: 'Thao tác chưa được cấp quyền trên thiết bị này.',
  TRUST_REVOKED: 'Quyền tin cậy đã bị thu hồi trước khi chạy.',
  DEPENDENCY_UNVERIFIED: 'Bước trước đó chưa xong nên bước này đã dừng.',
  BROWSER_NOT_INSTALLED: 'Không tìm thấy trình duyệt yêu cầu trên máy.',
  BROWSER_IDENTITY_CHANGED: 'Danh tính trình duyệt thay đổi; hãy làm mới danh sách ứng dụng.',
  BROWSER_SNAPSHOT_UNAVAILABLE: 'Chưa xác minh lại được trình duyệt, hãy thử lại.',
  BROWSER_UNAVAILABLE: 'Không thể khởi chạy trình duyệt trên thiết bị.',
  EXECUTABLE_UNAVAILABLE: 'Không tìm thấy ứng dụng đã cài đặt trên Windows.',
  LAUNCH_FAILED: 'Windows không khởi chạy được ứng dụng.',
  ACCESS_DENIED: 'Windows từ chối quyền truy cập.',
  PATH_BLOCKED: 'Đường dẫn nằm ngoài thư mục được phép.',
  URL_BLOCKED: 'Địa chỉ web bị chặn theo chính sách an toàn.',
  CANCELLED: 'Thao tác đã được dừng.',
  DENIED: 'Owner đã từ chối thực hiện bước này.',
  BROWSER_TARGET_MISMATCH: 'Đích trình duyệt hoặc ảnh chụp trang đã thay đổi. Hãy chụp lại trước khi thao tác.',
  PRIVATE: 'Phát hiện trang nhạy cảm (mật khẩu, OTP hoặc thanh toán). NEXA đã dừng để bạn tự thao tác.',
  WAITING_USER: 'Phát hiện ô nhập hoặc nút nhạy cảm. Vui lòng tự thao tác trực tiếp trên trình duyệt.',
  UAC_SECURE_DESKTOP: 'Gặp hộp thoại quyền quản trị (UAC) hoặc màn hình bảo mật Windows. Vui lòng tự xác nhận trực tiếp trên màn hình.',
  CLARIFICATION_LIMIT: 'NEXA đã dừng hỏi thêm để tránh lặp lại. Hãy nêu rõ mục tiêu cụ thể hoặc chọn yêu cầu khác.',
  NATIVE_OBSERVATION_REQUIRED: 'Cần quan sát lại trạng thái mới sau khi bạn thao tác xong trước khi xác nhận hoàn tất.',
};

export function describeTaskErrorCode(code: string | null | undefined): string | null {
  if (!code) return null;
  return ERROR_MESSAGES_VI[code] ?? 'Bước thực thi chưa hoàn tất.';
}

function browserLabel(raw: unknown): string {
  if (typeof raw !== 'string' || !raw.trim()) return 'trình duyệt';
  const key = raw.trim().toLowerCase();
  return BROWSER_NAMES[key] ?? raw.trim();
}

function extractHost(url: unknown): string | null {
  if (typeof url !== 'string' || !url.trim()) return null;
  try {
    return new URL(url.startsWith('http') ? url : `https://${url}`).hostname.replace(/^www\./, '');
  } catch {
    return null;
  }
}

function classifyStepState(
  state: string,
  errorCode: string | null | undefined,
  extraWarningCode?: string | null,
): { readonly tone: TaskTone; readonly icon: TaskStepIcon; readonly label: string } {
  const code = extraWarningCode || errorCode || null;
  if (code && WARNING_CODES.has(code)) {
    return { tone: 'warn', icon: 'alert', label: 'Chưa xác minh đầy đủ' };
  }
  switch (state) {
    case 'SUCCEEDED':
      return errorCode
        ? { tone: 'danger', icon: 'x', label: 'Có lỗi' }
        : { tone: 'ok', icon: 'check', label: 'Hoàn tất' };
    case 'RUNNING':
    case 'EXECUTING':
      return { tone: 'info', icon: 'play', label: 'Đang chạy' };
    case 'WAITING_APPROVAL':
    case 'WAITING_FOR_APPROVAL':
    case 'PENDING_APPROVAL':
      return { tone: 'warn', icon: 'shield', label: 'Chờ duyệt' };
    case 'READY':
    case 'QUEUED':
    case 'CREATED':
      return { tone: 'muted', icon: 'clock', label: 'Chờ chạy' };
    case 'SKIPPED':
      return { tone: 'muted', icon: 'clock', label: 'Đã bỏ qua' };
    case 'CANCELLED':
      return { tone: 'muted', icon: 'x', label: 'Đã dừng' };
    case 'NOT_VERIFIED':
    case 'UNCERTAIN':
    case 'REQUIRES_RECONCILIATION':
      return { tone: 'warn', icon: 'alert', label: 'Chưa rõ kết quả' };
    case 'DENIED':
      return { tone: 'danger', icon: 'x', label: 'Đã từ chối' };
    case 'EXPIRED':
      return { tone: 'danger', icon: 'x', label: 'Hết hạn' };
    case 'FAILED':
      return { tone: 'danger', icon: 'x', label: 'Lỗi' };
    default:
      return errorCode ? { tone: 'danger', icon: 'x', label: 'Lỗi' } : { tone: 'muted', icon: 'clock', label: 'Đang chờ' };
  }
}

function buildStepSentence(
  code: string,
  tone: TaskTone,
  state: string,
  args: Readonly<Record<string, unknown>>,
  res: Readonly<Record<string, unknown>>,
  appName?: string | null,
): { readonly sentence: string; readonly metaNote: string | null } {
  if (code === 'youtube_entities') {
    const status = String(res['status'] ?? '');
    const videos = Array.isArray(res['videos']) ? res['videos'] : [];
    const ch = res['channel'] as Readonly<Record<string, unknown>> | undefined;
    const channelTitle = typeof ch?.['title'] === 'string' ? ch['title'].trim() : '';
    const query = typeof args['query'] === 'string' ? args['query'].trim() : '';
    if (tone === 'info') {
      return { sentence: 'Đang tìm kiếm kết quả trên YouTube…', metaNote: query ? `Từ khóa: “${query}”` : null };
    }
    if (state === 'SUCCEEDED') {
      if (status === 'NOT_FOUND') {
        return { sentence: 'Đã tìm trên YouTube (không có kết quả phù hợp)', metaNote: null };
      }
      if (status === 'AMBIGUOUS_CHANNEL') {
        return { sentence: 'Đã tìm kênh YouTube (có nhiều kênh trùng tên)', metaNote: null };
      }
      if (channelTitle) {
        return {
          sentence: `Đã tìm kênh “${channelTitle}” trên YouTube`,
          metaNote: videos.length ? `${videos.length} video công khai` : null,
        };
      }
      return {
        sentence: 'Đã tìm video phù hợp trên YouTube',
        metaNote: videos.length ? `${videos.length} kết quả công khai` : null,
      };
    }
    return { sentence: 'Tìm kiếm trên YouTube', metaNote: query ? `Từ khóa: “${query}”` : null };
  }

  if (code === 'youtube_find') {
    if (tone === 'info') return { sentence: 'Đang chọn video phù hợp…', metaNote: null };
    if (state === 'SUCCEEDED') return { sentence: 'Đã chọn video mục tiêu trên YouTube', metaNote: null };
    return { sentence: 'Chọn video trên YouTube', metaNote: null };
  }

  if (code === 'youtube_media') {
    const pb = String(res['state'] ?? '');
    if (tone === 'ok' && pb === 'PAUSED_VERIFIED') {
      return { sentence: 'Đã xác minh video đang tạm dừng', metaNote: null };
    }
    if (tone === 'ok' && (pb === 'PLAYING_VERIFIED' || pb === 'RESUMED_VERIFIED')) {
      return { sentence: 'Đã xác minh video đang phát', metaNote: null };
    }
    if (pb === 'PLAYBACK_NOT_VERIFIED' || pb === 'OPENED_NOT_VERIFIED') {
      return { sentence: 'Chưa xác minh được video đang phát', metaNote: null };
    }
    if (tone === 'info') return { sentence: 'Đang kiểm tra phát video trên trình duyệt…', metaNote: null };
    return { sentence: 'Điều khiển phát video trên YouTube', metaNote: null };
  }

  if (code === 'browser_open_in' || code === 'browser_open_url') {
    const browser = browserLabel(res['browser'] ?? args['browser']);
    const title = typeof res['_selectedTitle'] === 'string' ? res['_selectedTitle'].trim() : '';
    const host = extractHost(res['url'] ?? args['url']);
    const unverifiedPlayback = res['playbackVerified'] === false || res['launchPid'] !== undefined;
    if (tone === 'info') {
      return { sentence: `Đang mở kết quả trên ${browser}…`, metaNote: null };
    }
    if (state === 'SUCCEEDED') {
      if (unverifiedPlayback && !title) {
        return { sentence: host ? `Đã gửi liên kết ${host} tới ${browser}` : `Đã gửi liên kết tới ${browser}`, metaNote: null };
      }
      if (title) {
        return {
          sentence: unverifiedPlayback
            ? `Đã gửi video “${title}” tới ${browser}`
            : `Đã mở video “${title}” trên ${browser}`,
          metaNote: res['tabId'] ? `Mở qua trình duyệt quản lý (${browser})` : null,
        };
      }
      return {
        sentence: host ? `Đã mở ${host} trên ${browser}` : `Đã mở trang trên ${browser}`,
        metaNote: null,
      };
    }
    return {
      sentence: host ? `Mở ${host} bằng ${browser}` : `Mở trang bằng ${browser}`,
      metaNote: null,
    };
  }

  if (code === 'open_application') {
    const label = appName?.trim();
    if (tone === 'info') return { sentence: label ? `Đang mở ${label}…` : 'Đang mở ứng dụng…', metaNote: null };
    if (state === 'SUCCEEDED') return { sentence: label ? `Đã mở ${label}` : 'Đã mở ứng dụng trên Windows', metaNote: null };
    return { sentence: label ? `Mở ${label}` : 'Mở ứng dụng trên Windows', metaNote: null };
  }

  if (code === 'set_system_volume') {
    const percent = typeof args['percent'] === 'number' ? args['percent'] : null;
    if (tone === 'info') {
      return {
        sentence: percent !== null ? `Đang đặt âm lượng ${percent}%…` : 'Đang đặt âm lượng…',
        metaNote: null,
      };
    }
    if (state === 'SUCCEEDED') {
      return {
        sentence: percent !== null ? `Đã đặt âm lượng ${percent}%` : 'Đã đặt âm lượng',
        metaNote: null,
      };
    }
    return { sentence: percent !== null ? `Đặt âm lượng ${percent}%` : 'Đặt âm lượng hệ thống', metaNote: null };
  }

  if (state === 'SUCCEEDED') {
    const action = args['action'];
    if (code === 'system_info' && action === 'top_cpu') {
      if (!Array.isArray(res['cpuProcesses'])) return { sentence: 'Kết quả CPU đã hết hạn', metaNote: null };
      const list = res['cpuProcesses'] as { name: string; percent: number }[];
      return { sentence: 'Tiến trình dùng CPU trong mẫu đo',
        metaNote: list.map((row) => row.name + ' ' + row.percent + '%').join(' · ') || 'Không có mẫu khác 0' };
    }
    if (code === 'network_info' && (action === 'wifi' || action === 'local_ip')) {
      if (!res['action']) return { sentence: 'Kết quả mạng đã hết hạn', metaNote: null };
      const addresses = Array.isArray(res['addresses']) ? res['addresses'].join(' · ') : '';
      return action === 'wifi'
        ? { sentence: 'Wi-Fi hiện tại', metaNote: typeof res['ssid'] === 'string' ? res['ssid'] : 'Windows chưa cung cấp tên Wi-Fi' }
        : { sentence: 'IPv4 nội bộ', metaNote: addresses || 'Không thấy địa chỉ IPv4 nội bộ' };
    }
    if (code === 'file_control' && action === 'recent_download') {
      if (!res['action']) return { sentence: 'Kết quả tệp tải về đã hết hạn', metaNote: null };
      if (typeof res['fileName'] !== 'string') return { sentence: 'Không thấy tệp tải về phù hợp', metaNote: null };
      return { sentence: 'Tệp tải về gần nhất theo thời gian sửa', metaNote: res['fileName'] + ' · ' + res['modifiedAt'] };
    }
  }

  if (code === 'tab_titles' && state === 'SUCCEEDED') {
    const titles = res['titles'];
    if (!Array.isArray(titles)) return { sentence: 'Danh sách tên tab đã hết hạn', metaNote: null };
    const names = titles.filter((title): title is string => typeof title === 'string');
    return { sentence: names.length ? 'Các tab đang mở' : 'Không thấy tên tab nào', metaNote: names.join(' · ') || null };
  }

  const verb = TOOL_VERBS_VI[code];
  if (verb) {
    if (tone === 'info') return { sentence: verb.active, metaNote: null };
    if (state === 'SUCCEEDED') return { sentence: verb.done, metaNote: null };
    return { sentence: verb.base, metaNote: null };
  }

  return {
    sentence: tone === 'info' ? 'Đang chạy bước tác vụ…' : state === 'SUCCEEDED' ? 'Đã hoàn tất bước tác vụ' : 'Thực hiện bước tác vụ',
    metaNote: null,
  };
}

function mapTaskStep(step: TaskSummaryStepInput): TaskStepRow {
  const args = step.arguments ?? {};
  const res = step.verifiedResult ?? {};
  const pbState = typeof res['state'] === 'string' ? res['state'] : null;
  const warningOverride =
    pbState === 'PLAYBACK_NOT_VERIFIED' || pbState === 'OPENED_NOT_VERIFIED' ? pbState : null;
  const classified = classifyStepState(step.state, step.errorCode, warningOverride);
  const { sentence, metaNote } = buildStepSentence(step.code, classified.tone, step.state, args, res);

  let alertCode = step.errorCode ?? warningOverride;
  if (!alertCode && classified.tone === 'danger' && step.state !== 'SUCCEEDED') {
    alertCode = step.state;
  } else if (!alertCode && classified.tone === 'warn' && step.state !== 'WAITING_APPROVAL' && step.state !== 'PENDING_APPROVAL') {
    alertCode = step.state;
  }
  const alertMessage =
    classified.tone === 'danger' || (classified.tone === 'warn' && step.state !== 'WAITING_APPROVAL' && step.state !== 'PENDING_APPROVAL')
      ? describeTaskErrorCode(alertCode)
      : null;

  return {
    id: step.id,
    icon: classified.icon,
    tone: classified.tone,
    sentence,
    stateLabel: classified.label,
    permissionLabel: step.permission ? (PERMISSION_LABELS[step.permission] ?? null) : null,
    metaNote,
    alertMessage,
    alertTone: alertMessage ? (classified.tone === 'danger' ? 'danger' : 'warn') : null,
  };
}

function mapFallbackTool(req: TaskSummaryToolInput): TaskStepRow {
  const output = req.execution?.output ?? {};
  const pbState = typeof output['playbackState'] === 'string' ? output['playbackState'] : null;
  const warningOverride =
    pbState === 'PLAYBACK_NOT_VERIFIED' || req.status === 'UNCERTAIN' ? (pbState ?? 'UNCERTAIN') : null;
  const classified = classifyStepState(req.status, req.errorCode, warningOverride);
  const { sentence, metaNote } = buildStepSentence(
    req.toolCode,
    classified.tone,
    req.status,
    req.arguments ?? {},
    output,
    req.application?.name ?? null,
  );

  let alertCode = req.errorCode ?? warningOverride;
  if (!alertCode && (classified.tone === 'danger' || (classified.tone === 'warn' && req.status !== 'PENDING_APPROVAL'))) {
    alertCode = req.status;
  }
  const alertMessage = alertCode ? describeTaskErrorCode(alertCode) : null;

  return {
    id: req.id,
    icon: classified.icon,
    tone: classified.tone,
    sentence,
    stateLabel: classified.label,
    permissionLabel: req.trusted
      ? 'Quyền tin cậy'
      : req.approval?.status === 'APPROVED'
        ? 'Đã phê duyệt'
        : null,
    metaNote,
    alertMessage,
    alertTone: alertMessage ? (classified.tone === 'danger' ? 'danger' : 'warn') : null,
  };
}

function buildTechnicalDetails(
  task: TaskSummaryTaskInput | null,
  tool: TaskSummaryToolInput | null,
): TaskTechnicalDetails | null {
  if (!task && !tool) return null;
  const fields: TaskTechnicalField[] = [];

  if (tool) {
    fields.push({ label: 'Công cụ', value: tool.toolCode });
    fields.push({ label: 'Trạng thái', value: tool.status });
    fields.push({ label: 'Mã yêu cầu', value: tool.id });
    if (tool.deviceName) fields.push({ label: 'Thiết bị', value: tool.deviceName });
    const appId =
      tool.application?.id ??
      (typeof tool.arguments?.['applicationId'] === 'string' ? tool.arguments['applicationId'] : null);
    if (appId) fields.push({ label: 'applicationId', value: String(appId) });
    if (tool.application?.target) fields.push({ label: 'Đích thực thi', value: tool.application.target });
    const out = tool.execution?.output;
    const pid = out?.['processId'] ?? out?.['launchPid'];
    if (pid !== undefined && pid !== null) {
      fields.push({ label: 'PID', value: String(pid) });
    }
    if (tool.errorCode) fields.push({ label: 'Mã lỗi', value: tool.errorCode });
  }

  if (task) {
    fields.push({ label: 'Mã tác vụ', value: task.id });
    fields.push({ label: 'Trạng thái kế hoạch', value: task.state });
    if (typeof task.planVersion === 'number') {
      fields.push({ label: 'Phiên bản kế hoạch', value: `v${task.planVersion}` });
    }
  }

  const jsonPayload = tool?.execution?.output ?? (task?.steps?.length ? task.steps : null);
  let rawJson: string | null = null;
  if (jsonPayload) {
    try {
      rawJson = JSON.stringify(jsonPayload, null, 2);
    } catch {
      rawJson = null;
    }
  }

  return { fields, rawJson };
}

export function buildTaskSummaryModel(input: TaskSummaryInput): TaskSummaryModel {
  const { task, fallbackTool, turnErrorCode } = input;
  const steps: TaskStepRow[] = task?.steps?.length
    ? task.steps.map(mapTaskStep)
    : fallbackTool
      ? [mapFallbackTool(fallbackTool)]
      : [];

  const activeTask = !!task && ['QUEUED','RUNNING','EXECUTING','WAITING_APPROVAL','WAITING_USER'].includes(task.state);
  const taskWaiting = task?.state === 'WAITING_APPROVAL' || task?.state === 'WAITING_USER';
  if (!steps.length) {
    return {
      hasContent: activeTask,
      overallTone: taskWaiting ? 'warn' : activeTask ? 'info' : 'muted',
      overallIcon: taskWaiting ? 'shield' : activeTask ? 'play' : 'clock',
      headline: taskWaiting ? 'Đang chờ bạn' : activeTask ? 'Đang xử lý yêu cầu…' : '',
      isDone: !activeTask,
      defaultExpanded: activeTask,
      progress: null,
      stats: null,
      steps: [],
      collapsedAlerts: [],
      technicalDetails: null,
    };
  }

  const total = steps.length;
  const done = steps.filter((s) => s.tone === 'ok').length;
  const running = steps.filter((s) => s.tone === 'info').length;
  const waiting = steps.filter((s) => s.icon === 'shield').length;
  const warnings = steps.filter((s) => s.tone === 'warn' && s.icon !== 'shield').length;
  const errors = steps.filter((s) => s.tone === 'danger').length;
  const cancelled = steps.filter((s) => s.tone === 'muted' && s.stateLabel === 'Đã dừng').length;
  const pending = total - done - running - waiting - warnings - errors - cancelled;

  const isDone = !activeTask && running === 0 && waiting === 0 && pending === 0;

  let overallTone: TaskTone = 'muted';
  let overallIcon: TaskStepIcon = 'clock';
  let headline: string;

  if (waiting > 0) {
    overallTone = 'warn';
    overallIcon = 'shield';
    headline = total === 1 ? 'Đang chờ duyệt 1 bước' : `Đang chờ duyệt (${done}/${total} bước)`;
  } else if (running > 0) {
    overallTone = 'info';
    overallIcon = 'play';
    const currentIdx = Math.min(done + running, total);
    headline = total === 1 ? 'Đang chạy 1 bước…' : `Đang chạy bước ${currentIdx}/${total}…`;
  } else if (errors > 0) {
    overallTone = 'danger';
    overallIcon = 'x';
    headline = `Xong ${done}/${total} bước, ${errors} lỗi`;
  } else if (warnings > 0) {
    overallTone = 'warn';
    overallIcon = 'alert';
    headline =
      done > 0
        ? `Xong ${done}/${total} bước, ${warnings} cảnh báo`
        : `Hoàn tất một phần (${warnings} cảnh báo)`;
  } else if (cancelled > 0) {
    overallTone = 'muted';
    overallIcon = 'x';
    headline = `Đã dừng (${done}/${total} bước)`;
  } else if (activeTask && done === total) {
    overallTone = taskWaiting ? 'warn' : 'info';
    overallIcon = taskWaiting ? 'shield' : 'play';
    headline = taskWaiting ? 'Đang chờ bạn' : 'Đang xử lý yêu cầu…';
  } else if (done === total && (turnErrorCode || task?.state === 'PARTIALLY_SUCCEEDED' || task?.state === 'NOT_VERIFIED' || task?.state === 'FAILED')) {
    // The native launcher can succeed while the requested playback remains unverified.
    const warning = turnErrorCode ? WARNING_CODES.has(turnErrorCode) : task?.state !== 'FAILED';
    overallTone = warning ? 'warn' : 'danger';
    overallIcon = warning ? 'alert' : 'x';
    headline = turnErrorCode === 'PLAYBACK_NOT_VERIFIED'
      ? 'Chưa xác minh được video đang phát'
      : warning ? 'Yêu cầu chỉ hoàn tất một phần' : 'Yêu cầu chưa hoàn tất';
  } else if (done === total) {
    overallTone = 'ok';
    overallIcon = 'check';
    headline = `Đã xong ${total} bước`;
  } else {
    headline = `Tác vụ (${done}/${total} bước)`;
  }

  const seenAlerts = new Set<string>();
  const collapsedAlerts: TaskAlertItem[] = [];
  for (const row of steps) {
    if (row.alertMessage && row.alertTone && !seenAlerts.has(row.alertMessage)) {
      seenAlerts.add(row.alertMessage);
      collapsedAlerts.push({ tone: row.alertTone, message: row.alertMessage });
    }
  }
  if (!collapsedAlerts.length && turnErrorCode) {
    const fallbackAlert = describeTaskErrorCode(turnErrorCode);
    if (fallbackAlert) {
      collapsedAlerts.push({
        tone: WARNING_CODES.has(turnErrorCode) ? 'warn' : 'danger',
        message: fallbackAlert,
      });
    }
  }

  const progress =
    running > 0 || total > 1
      ? { done, total, percent: Math.max(12, Math.round((done / total) * 100)) }
      : null;

  return {
    hasContent: true,
    overallTone,
    overallIcon,
    headline,
    isDone,
    defaultExpanded: !isDone,
    progress,
    stats: { total, done, running, waiting, warnings, errors, cancelled, pending },
    steps,
    collapsedAlerts,
    technicalDetails: buildTechnicalDetails(task, fallbackTool),
  };
}
