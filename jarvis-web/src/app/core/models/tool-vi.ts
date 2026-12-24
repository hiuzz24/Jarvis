import { HttpErrorResponse } from '@angular/common/http';

import { ActionMode, ToolDefinition, ToolRequest, ToolStatus } from './tool';

export const toolsVi = {
  title: 'Công cụ', quick: 'Lệnh nhanh', command: 'Lệnh', request: 'Gửi yêu cầu',
  device: 'Thiết bị', pair: 'Ghép nối Windows Agent trong mục', devices: 'Thiết bị',
  loading: 'Đang tải công cụ của thiết bị…', needsAgent: 'Cần Windows Agent trực tuyến để dùng công cụ.',
  permission: 'Quyền truy cập', settings: 'Cài đặt công cụ', trusted: 'Hành động tin cậy',
  scope: 'Địa chỉ được phép tự mở', chooseScope: 'Chọn địa chỉ', grantTrust: 'Cấp quyền tin cậy',
  trustHelp: 'NEXA chỉ tự mở đúng địa chỉ đã cấp. Chọn Luôn hỏi hoặc Chặn để thu hồi.',
  trustUsed: 'NEXA dùng quyền tin cậy bạn đã cấp.',
  enable: 'Bật quyền', disable: 'Tắt quyền', openNotepad: 'Mở Notepad', openSelected: 'Mở ứng dụng đã chọn',
  enabled: 'Đã bật', disabled: 'Đã tắt', risk: 'Mức rủi ro', process: 'Mã tiến trình',
  uncertain: 'Kiểm tra thiết bị trước khi gửi lại yêu cầu.', approved: 'Đã phê duyệt',
  history: 'Lịch sử thực thi', waiting: 'Đang kết nối để nhận trạng thái…',
  empty: 'Chưa có lịch sử thực thi', result: 'Dữ liệu từ Agent', review: 'Xem yêu cầu phê duyệt',
  approval: 'Yêu cầu xác nhận', approve: 'Cho phép', deny: 'Từ chối', close: 'Đóng',
  tool: 'Công cụ', parameters: 'Thông tin thao tác', approvalExpiry: 'Hạn phê duyệt',
  confirm: 'Bạn có đồng ý cho NEXA thực hiện thao tác này trên thiết bị đã chọn?',
  decided: 'Yêu cầu đã có quyết định.', commandHint: 'Nhập “Mở Notepad” hoặc “Open Notepad”.',
  readPermissions: 'Không thể tải quyền của thiết bị.', loadTools: 'Không thể tải danh sách công cụ.',
  savePermission: 'Không thể cập nhật quyền truy cập.', createRequest: 'Không thể tạo yêu cầu công cụ.',
  saveDecision: 'Không thể lưu quyết định phê duyệt.',
} as const;

export const groupsVi: Readonly<Record<string, string>> = {
  Applications: 'Ứng dụng', 'System & Audio': 'Hệ thống và âm thanh',
  'File Manager': 'Tệp và thư mục', Browser: 'Trình duyệt', Windows: 'Cửa sổ và tiện ích',
};

const catalog: Readonly<Record<string, readonly [string, string]>> = {
  nexa_control: ['Điều khiển NEXA', 'Dừng tác vụ hoặc giọng đọc, chuyển giao diện và chép câu trả lời sau khi xác nhận.'],
  list_open_windows: ['Xem cửa sổ đang mở', 'Liệt kê ứng dụng và tiêu đề ngắn của các cửa sổ đang mở.'],
  focus_window: ['Chuyển sang cửa sổ đang mở', 'Đưa một cửa sổ đang mở lên trước theo tiêu đề hoặc tên ứng dụng.'],
  vision_counter: ['Bộ đếm thử NEXA','Chỉ mở hoặc tăng bộ đếm thử một lần. Luôn cần duyệt riêng.'],
  window_assist: ['Hỗ trợ cửa sổ', 'Đếm thành phần cửa sổ. Chỉ đặt tiêu điểm trong Notepad và Word. Duyệt riêng từng lần.'],
  window_control: ['Điều khiển cửa sổ', 'Bố trí cửa sổ. Có thể cuộn hoặc chuyển thẻ trong Notepad và Word khi ứng dụng hỗ trợ.'],
  audio_control: ['Điều khiển thiết bị âm thanh', 'Xem thiết bị, chọn đầu ra, chỉnh âm lượng từng ứng dụng và micro mặc định.'],
  system_info: ["Thông tin máy", "Xem mức dùng CPU, thời gian chạy hoặc cấu hình máy."],
  network_info: ["Thông tin kết nối", "Xem trạng thái Internet, tên Wi-Fi đã che hoặc địa chỉ IPv4 nội bộ."],
  file_control: ["Tệp và thư mục được phép", "Mở tài liệu, mở thư mục hoặc kiểm tra thông tin trong vùng được cấp quyền."],
  site_search: ["Tìm trên website", "Mở trang kết quả, bản đồ, trang dịch hoặc tìm playlist trong trình duyệt đã chọn."],
  video_control: ["Điều khiển video YouTube", "Gửi lệnh cố định tới tab YouTube do NEXA quản lý."],
  personal_tab: ["Điều khiển tab cá nhân", "Dùng tiện ích NEXA trên trình duyệt đã ghép đôi. Luôn yêu cầu duyệt."],
  tab_titles: ["Xem tên các tab", "Chỉ đọc tên tab đã rút gọn và hiển thị tạm thời."],
  media_now_playing: ["Xem bài đang phát", "Đọc tiêu đề và nghệ sĩ từ phiên media Windows."],
  display_control: ['Điều khiển hiển thị', 'Điều chỉnh độ sáng, đổi giao diện, tắt màn hình hoặc mở cài đặt.'],
  browser_media: ['Âm thanh video YouTube', 'Tắt/bật tiếng đúng video đã chọn trong tab YouTube; không đổi âm thanh Windows.'],
  media_control: ['Điều khiển nhạc', 'Phát/tạm dừng, bài tiếp theo hoặc bài trước cho trình phát đang dùng.'],
  lock_screen: ['Khóa màn hình', 'Khóa máy tính ngay lập tức.'],
  file_preview: ['Xem trước thay đổi tệp', 'Xem nguồn, đích, hash và xung đột; chưa đổi tên hay xóa tệp.'],
  read_text_file: ['Đọc tệp và bảng dữ liệu', 'Đọc văn bản hoặc giá trị CSV/XLSX có giới hạn trong thư mục được phép.'],
  write_clipboard: ['Chép vào clipboard', 'Đưa một dòng văn bản ngắn vào clipboard của Windows.'],
  close_application: ['Đóng ứng dụng', 'Đóng ứng dụng đã cài như bấm nút X. Ứng dụng có thể hỏi bạn lưu trước khi đóng.'],
  open_application: ['Mở ứng dụng', 'Mở phần mềm đã được cài đặt và cho phép trên máy tính.'],
  get_system_volume: ['Xem âm lượng hiện tại', 'Xem mức âm lượng và trạng thái tắt tiếng của máy tính.'],
  set_system_volume: ['Đặt mức âm lượng', 'Điều chỉnh âm lượng hệ thống đến mức bạn chọn, từ 0% đến 100%.'],
  adjust_system_volume: ['Tăng hoặc giảm âm lượng', 'Thay đổi âm lượng theo số điểm phần trăm bạn nhập.'],
  set_system_mute: ['Bật hoặc tắt tiếng', 'Bật tiếng, tắt tiếng hoặc đảo trạng thái âm thanh hiện tại.'],
  get_system_metrics: ['Xem thông tin máy tính', 'Kiểm tra mức sử dụng CPU, RAM và thông tin hệ thống.'],
  get_disk_information: ['Kiểm tra dung lượng ổ đĩa', 'Xem tổng dung lượng và dung lượng còn trống của ổ đĩa.'],
  get_battery_information: ['Xem thông tin pin', 'Xem phần trăm pin và trạng thái sạc.'],
  get_process_memory: ['Đọc RAM theo tiến trình', 'Xem mức dùng bộ nhớ làm việc của các tiến trình Windows.'],
  list_allowed_roots: ['Xem thư mục được phép', 'Xem các thư mục NEXA được quyền truy cập.'],
  register_allowed_root: ['Cấp quyền truy cập thư mục', 'Đề xuất cấp quyền truy cập một thư mục cục bộ.'],
  list_directory: ['Xem nội dung thư mục', 'Liệt kê tệp và thư mục con ở vị trí đã cấp quyền.'],
  find_files: ['Tìm kiếm tệp', 'Tìm tệp theo tên trong những thư mục bạn đã cấp quyền.'],
  open_file: ['Mở tệp', 'Mở tệp văn bản được hỗ trợ trong thư mục đã cấp quyền.'],
  create_directory: ['Tạo thư mục', 'Tạo thư mục mới bên trong thư mục đã cấp quyền.'],
  browser_open_url: ['Mở trang web', 'Truy cập địa chỉ website trong trình duyệt do NEXA quản lý.'],
  browser_open_in: ['Mở trang trong trình duyệt chỉ định', 'Mở liên kết hoặc trang tìm kiếm bằng trình duyệt đã chọn.'],
  browser_open_tab: ['Mở tab mới', 'Mở một tab mới tại địa chỉ đã nhập.'],
  browser_search_web: ['Tìm kiếm trên Internet', 'Tìm từ khóa trên Google trong trình duyệt NEXA.'],
  browser_read_page: ['Đọc nội dung trang web', 'Lấy tiêu đề và đoạn văn bản hiển thị trong tab đã chọn.'],
  browser_list_tabs: ['Xem danh sách tab', 'Xem các tab đang mở trong trình duyệt NEXA.'],
  browser_close_tab: ['Đóng tab', 'Đóng tab do NEXA quản lý theo mã tab.'],
  browser_snapshot: ['Đọc thành phần trang', 'Chụp danh sách rút gọn các nút và ô nhập đang hiển thị trên tab trình duyệt đã cấp quyền.'],
  browser_click: ['Bấm trên trang', 'Bấm vào một thành phần tương tác đã xác minh trên tab trình duyệt được cấp quyền.'],
  browser_type: ['Nhập chữ trên trang', 'Nhập văn bản không nhạy cảm vào ô nhập đã xác minh trên tab trình duyệt được cấp quyền.'],
  browser_scroll: ['Cuộn trang web', 'Cuộn khung nhìn của tab trình duyệt đã cấp quyền lên, xuống, đầu hoặc cuối trang.'],
  web_search: ['Tra cứu web công khai', 'Tìm kiếm nguồn công khai không dùng cookie hay lịch sử cá nhân và trả về trích dẫn đã xác minh.'],
  uia_snapshot: ['Đọc nút trên cửa sổ ứng dụng', 'Chụp danh sách rút gọn các nút điều khiển của một cửa sổ ứng dụng Windows không phải trình duyệt.'],
  uia_invoke: ['Bấm nút trên cửa sổ ứng dụng', 'Thực hiện thao tác chọn/bấm/bật-tắt theo UI Automation đã xác minh trên cửa sổ ứng dụng.'],
  window_vision_read: ['Đọc hình ảnh cửa sổ (Vision)', 'Chụp chỉ-xem một cửa sổ ứng dụng không phải trình duyệt khi UIA không đọc được. Luôn yêu cầu bạn duyệt.'],
  window_input_action: ['Thao tác chuột/phím có xác minh', 'Bấm, gõ chữ hoặc gửi phím tắt an toàn trên điều khiển UIA đã xác minh của cửa sổ ứng dụng. Luôn yêu cầu bạn duyệt.'],
  screen_annotate: ['Chú thích lên màn hình', 'Vẽ khung nổi bật, mũi tên hoặc nhãn hướng dẫn NEXA xuyên chuột trên cửa sổ ứng dụng đã xác minh. Chỉ hiển thị trực quan, tự tắt sau vài giây.'],
  youtube_entities: ['Tìm kênh và video YouTube', 'Tìm kiếm và quan sát danh sách kênh hoặc video công khai trên YouTube.'],
  youtube_find: ['Tìm video trên YouTube', 'Tìm video phù hợp trong phiên trình duyệt được quản lý.'],
  youtube_media: ['Điều khiển phát video YouTube', 'Phát, tạm dừng hoặc tắt tiếng video trong phiên được quản lý.'],
};

const values: Readonly<Record<string, string>> = {
  notepad: 'Notepad', calculator: 'Máy tính', chrome: 'Google Chrome',
  vscode: 'VS Code', intellij: 'IntelliJ IDEA', google: 'Google',
  mute: 'Tắt tiếng', unmute: 'Bật tiếng', toggle: 'Đảo trạng thái',
  DOCUMENTS: 'Tài liệu', DOWNLOADS: 'Tải xuống', DESKTOP: 'Màn hình nền',
  up: 'Cuộn lên', down: 'Cuộn xuống', top: 'Về đầu trang', bottom: 'Xuống cuối trang',
  show: 'Hiển thị chú thích', clear: 'Xóa chú thích', box: 'Khung nổi bật', arrow: 'Mũi tên chỉ dẫn',
  callout: 'Thẻ hướng dẫn', cyan: 'Xanh lam', amber: 'Vàng hổ phách', emerald: 'Xanh lục',
  rose: 'Đỏ hồng', window: 'Toàn bộ cửa sổ',
};

const fields: Readonly<Record<string, string>> = {
  appKey: 'Ứng dụng', percent: 'Mức âm lượng (%)', delta: 'Số điểm phần trăm thay đổi',
  mode: 'Thao tác âm thanh', drive: 'Ký tự ổ đĩa', root: 'Thư mục gốc', absolutePath: 'Đường dẫn thư mục',
  path: 'Đường dẫn tương đối', query: 'Từ khóa', extension: 'Phần mở rộng tệp',
  limit: 'Số kết quả tối đa', folderName: 'Tên thư mục mới', url: 'Địa chỉ', searchEngine: 'Công cụ tìm kiếm',
  tabId: 'Mã tab', browser: 'Trình duyệt', channel: 'Kênh YouTube', view: 'Chế độ xem', order: 'Thứ tự sắp xếp',
  snapshot_id: 'Mã ảnh chụp trang', ref: 'Mã phần tử', text: 'Nội dung nhập', direction: 'Hướng cuộn',
  binding_id: 'Mã cửa sổ', style: 'Kiểu hiển thị', color: 'Màu sắc', label: 'Nhãn hướng dẫn',
  step: 'Bước số', duration_seconds: 'Thời gian hiển thị (giây)', effect_class: 'Phân loại tác động',
};

const placeholders: Readonly<Record<string, string>> = {
  absolutePath: 'Ví dụ D:\\DuAn', root: 'Ví dụ CUSTOM_DUAN', path: 'Ví dụ BaoCao/ghi-chu.txt',
  query: 'Nhập từ khóa cần tìm', extension: 'Ví dụ txt', folderName: 'Ví dụ Báo cáo',
  url: 'Ví dụ https://www.youtube.com/', tabId: 'Nhập mã từ danh sách tab',
  drive: 'Ví dụ C', delta: 'Ví dụ -5 hoặc 10', limit: 'Ví dụ 8',
};

export const toolTitle = (tool: ToolDefinition): string => catalog[tool.code]?.[0] ?? tool.name;
export const toolDescription = (tool: ToolDefinition): string => catalog[tool.code]?.[1] ?? tool.description;
export const fieldLabel = (key: string): string => fields[key] ?? key;
export const requiredField = (key: string): string =>
  'Hãy nhập ' + fieldLabel(key).toLocaleLowerCase('vi') + ' trước khi gửi yêu cầu.';
export const fieldPlaceholder = (key: string): string | null => placeholders[key] ?? null;
export const fieldValue = (value: string | number): string => values[String(value)] ?? String(value);
export const toolName = (item: ToolRequest): string =>
  item.application ? 'Mở ' + item.application.name : catalog[item.toolCode]?.[0] ?? item.toolCode;

export const toolLabels: Record<ToolStatus, string> = {
  CREATED: 'Đã tạo', PENDING_APPROVAL: 'Đang chờ xác nhận', QUEUED: 'Đang xếp hàng', RUNNING: 'Đang thực hiện',
  SUCCEEDED: 'Thành công', FAILED: 'Thất bại', DENIED: 'Đã từ chối', EXPIRED: 'Quá thời gian',
  CANCELLED: 'Đã hủy', UNCERTAIN: 'Chưa xác định kết quả',
};

export const actionModes: Record<ActionMode, string> = {
  ALWAYS_ASK: 'Luôn hỏi', TRUSTED_SCOPE: 'Tin cậy theo phạm vi', BLOCKED: 'Chặn',
};
export const risks = { LOW: 'Thấp', MEDIUM: 'Trung bình', HIGH: 'Cao' };
export const deviceLabels = {
  ONLINE: 'Trực tuyến', OFFLINE: 'Ngoại tuyến', REVOKED: 'Đã thu hồi', UNAVAILABLE: 'Không khả dụng',
};

const errors: Readonly<Record<string, string>> = {
  UNKNOWN_TOOL: 'Công cụ này chưa được hỗ trợ.', TOOL_DISABLED: 'Công cụ đã tắt.',
  INVALID_ARGUMENTS: 'Thông tin nhập chưa đúng định dạng của công cụ.',
  DEVICE_NOT_FOUND: 'Không tìm thấy thiết bị.', DEVICE_REVOKED: 'Thiết bị đã bị thu hồi quyền.',
  DEVICE_REQUIRED: 'Hãy chọn thiết bị trước khi gửi yêu cầu.',
  AGENT_OFFLINE: 'Thiết bị ngoại tuyến.', AGENT_UNSUPPORTED: 'Agent trên thiết bị chưa hỗ trợ công cụ này.',
  PERMISSION_REQUIRED: 'Công cụ đang bị chặn. Hãy bật quyền trên thiết bị trước.',
  INVALID_TRUSTED_SCOPE: 'Địa chỉ này không nằm trong danh sách có thể cấp quyền tin cậy.',
  TRUST_REVOKED: 'Quyền tin cậy đã bị thu hồi hoặc thay đổi.',
  APPROVAL_REQUIRED: 'Yêu cầu cần được phê duyệt.', APPROVAL_EXPIRED: 'Yêu cầu đã hết hạn phê duyệt.',
  QUEUE_EXPIRED: 'Yêu cầu đã chờ quá lâu trong hàng đợi.', RESULT_TIMEOUT: 'Đã quá thời gian chờ Agent trả kết quả.',
  DISPATCH_UNAVAILABLE: 'Không thể gửi yêu cầu đến Agent.', DISPATCH_IO: 'Kết nối bị gián đoạn khi gửi yêu cầu.',
  AGENT_DISCONNECTED: 'Agent đã ngắt kết nối.', SERVER_RESTARTED: 'Server đã khởi động lại.',
  EXECUTABLE_UNAVAILABLE: 'Không tìm thấy ứng dụng đã cài đặt.', START_FAILED: 'Không thể mở ứng dụng.',
  LAUNCH_FAILED: 'Windows không mở được ứng dụng.', AUDIO_UNAVAILABLE: 'Thiết bị âm thanh không khả dụng.',
  NATIVE_ERROR: 'Windows báo lỗi khi thực hiện thao tác.', UNSUPPORTED_PLATFORM: 'Nền tảng này chưa được hỗ trợ.',
  UNSUPPORTED_TOOL: 'Agent chưa hỗ trợ công cụ này.', DEADLINE_EXCEEDED: 'Yêu cầu đã quá thời gian.',
  FILE_NOT_FOUND: 'Không tìm thấy tệp hoặc thư mục.', FILE_TYPE_BLOCKED: 'Loại tệp này không được phép mở.',
  ALREADY_EXISTS: 'Tệp hoặc thư mục đã tồn tại.', RESPONSE_TOO_LARGE: 'Kết quả vượt quá dung lượng cho phép.',
  ACCESS_DENIED: 'Windows từ chối quyền truy cập.', PATH_BLOCKED: 'Đường dẫn nằm ngoài phạm vi được phép.',
  NOT_FOUND: 'Không tìm thấy tài nguyên.', IO_FAILED: 'Không thể đọc hoặc ghi tài nguyên.',
  BROWSER_UNAVAILABLE: 'Không thể khởi động trình duyệt.', URL_BLOCKED: 'Địa chỉ web bị chặn.',
  NAVIGATION_FAILED: 'Không thể tải trang web.', BROWSER_TIMEOUT: 'Trình duyệt đã chờ quá lâu.',
  CONTENT_NOT_READY: 'Không đọc được danh sách kết quả từ YouTube (trang yêu cầu xác nhận hoặc cấu trúc chưa sẵn sàng).',
  NAVIGATION_HTTP_ERROR: 'Agent nhận phản hồi web lỗi hoặc chưa xác nhận được địa chỉ đích.',
  VOLUME_NOT_CONFIRMED: 'Âm lượng thực tế chưa đạt mức yêu cầu.',
  UNVERIFIED_AGENT_RESULT: 'Chưa có kết quả xác nhận từ Agent.',
  UNVERIFIED_ACTION_CLAIM: 'NEXA đã chặn lời xác nhận thao tác vì chưa có kết quả từ Agent.',
  TAB_NOT_FOUND: 'Không tìm thấy tab.', TAB_LIMIT: 'Đã đạt số tab tối đa.',
  YOUTUBE_SELECTION_REQUIRED: 'Chưa chọn được video hoặc kênh phù hợp trong kết quả YouTube đã xác minh.',
  YOUTUBE_CONTEXT_REQUIRED: 'Chưa có danh sách video YouTube đã xác minh trong hội thoại.',
  YOUTUBE_CONTEXT_EXPIRED: 'Danh sách video đã hết hạn. Hãy tìm lại trước khi chọn.',
  YOUTUBE_CHANNEL_CONTEXT_REQUIRED: 'Chưa có kênh YouTube đã xác minh trong hội thoại này.',
  SYSTEM_CONTEXT_REQUIRED: 'Cần thông tin RAM hoặc tên tiến trình trước khi thực hiện bước tiếp theo.',
  DEPENDENCY_UNVERIFIED: 'Bước trước đó chưa hoàn tất nên bước này đã dừng.',
  BROWSER_NOT_INSTALLED: 'Không tìm thấy trình duyệt được yêu cầu trên máy.',
  BROWSER_AMBIGUOUS: 'Có nhiều bản cài đặt trình duyệt phù hợp.',
  BROWSER_IDENTITY_CHANGED: 'Danh tính ứng dụng trình duyệt đã thay đổi. Hãy quét lại ứng dụng.',
  BROWSER_SNAPSHOT_UNAVAILABLE: 'Chưa xác minh lại được trình duyệt, hãy thử lại.',
  BROWSER_CONTEXT_REQUIRED: 'Chưa xác định được tab do NEXA quản lý.',
  PLAYBACK_NOT_VERIFIED: 'Chưa xác minh được trạng thái phát video.',
  PLAYBACK_BLOCKED: 'Trình phát video bị chặn hoặc chưa thể phát tự động.',
  PLAYBACK_TIMEOUT: 'Quá thời gian chờ xác minh phát video.',
  TARGET_CLOSED: 'Trang hoặc trình duyệt đã đóng trước khi hoàn tất xác minh.',
  TIMEOUT: 'Thao tác đã quá thời gian.', CANCELLED: 'Thao tác đã bị hủy.', TIMED_OUT: 'Tác vụ đã hết thời gian.',
  REQUIRES_RECONCILIATION: 'Chưa xác định được kết quả bước đã gửi. Các bước sau đã dừng.',
  BROWSER_TARGET_MISMATCH: 'Đích trình duyệt hoặc ảnh chụp trang đã thay đổi. Hãy chụp lại trước khi thao tác.',
  PRIVATE: 'Phát hiện trang nhạy cảm (mật khẩu, OTP hoặc thanh toán). NEXA đã dừng để bạn tự thao tác.',
  WAITING_USER: 'Phát hiện ô nhập hoặc nút nhạy cảm. Vui lòng tự thao tác trực tiếp trên trình duyệt.',
  UAC_SECURE_DESKTOP: 'Gặp hộp thoại quyền quản trị (UAC) hoặc màn hình bảo mật Windows. Vui lòng tự xác nhận trực tiếp trên màn hình.',
  CLARIFICATION_LIMIT: 'NEXA đã dừng hỏi thêm để tránh lặp lại. Hãy nêu rõ mục tiêu cụ thể hoặc chọn yêu cầu khác.',
  NATIVE_OBSERVATION_REQUIRED: 'Cần quan sát lại trạng thái mới sau khi bạn thao tác xong trước khi xác nhận hoàn tất.',
};
export const toolTitleByCode = (code: string): string => catalog[code]?.[0] ?? code;
export const toolError = (code: string): string => errors[code] ?? `Công cụ gặp lỗi (mã ${code}).`;
export const knownToolError = (code: string): string | undefined => errors[code];

export function toolHttpError(error: unknown, fallback: string): string {
  if (!(error instanceof HttpErrorResponse)) return fallback;
  const code = error.error?.code;
  if (typeof code === 'string') return toolError(code);
  if (error.status === 0 || error.status >= 500) return 'Không thể kết nối NEXA. Hãy kiểm tra Server.';
  if (error.status === 401 || error.status === 403) return 'Phiên đăng nhập hoặc quyền truy cập đã hết hiệu lực.';
  return fallback;
}
