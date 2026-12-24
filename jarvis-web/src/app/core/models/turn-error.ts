export function turnError(code: string | null): string {
  switch (code) {
    case 'SEMANTIC_PROPOSAL_INVALID': return 'Kế hoạch do AI đề xuất chưa hợp lệ với quy tắc kiểm tra an toàn.';
    case 'CAPABILITY_UNSUPPORTED': return 'Tác vụ này hiện vượt quá phạm vi công cụ được hỗ trợ.';
    case 'YOUTUBE_SELECTION_REQUIRED': return 'Chưa xác định được video hoặc kênh phù hợp trong kết quả đã xác minh.';
    case 'YOUTUBE_CONTEXT_REQUIRED': return 'Chưa có danh sách kết quả YouTube đã xác minh trong hội thoại này.';
    case 'YOUTUBE_CONTEXT_EXPIRED': return 'Danh sách kết quả YouTube đã hết hạn. Hãy tìm lại trước khi chọn.';
    case 'YOUTUBE_CHANNEL_CONTEXT_REQUIRED': return 'Chưa có kênh YouTube đã xác minh trong hội thoại này.';
    case 'TASK_TOOL_UNAVAILABLE':
    case 'AGENT_UNSUPPORTED': return 'Windows Agent hiện chưa hỗ trợ hoặc chưa bật công cụ cần thiết.';
    case 'TASK_STEP_LIMIT': return 'Kế hoạch vượt quá số bước tối đa cho phép trong một tác vụ.';
    case 'DEPENDENCY_UNVERIFIED': return 'Bước phụ thuộc đã dừng vì bước trước đó chưa hoàn tất.';
    case 'BROWSER_CONTEXT_REQUIRED': return 'Chưa xác định được tab do NEXA quản lý. Với tab cá nhân, hãy chọn tab bằng tiện ích NEXA.';
    case 'TAB_NOT_FOUND': return 'Không tìm thấy tab đã chọn. Hãy kiểm tra xem tab còn mở không.';
    case 'APPROVAL_EXPIRED': return 'Yêu cầu duyệt đã hết hạn. Hãy gửi lại nếu vẫn muốn thực hiện.';
    case 'EXECUTABLE_UNAVAILABLE': return 'Không tìm thấy ứng dụng. Hãy kiểm tra cài đặt và làm mới danh sách ứng dụng.';
    case 'PROVIDER_RESPONSE_INVALID': return 'Phản hồi của AI không đúng định dạng. Hãy kiểm tra chi tiết tác vụ trước khi thử lại.';
    case 'BROWSER_NOT_INSTALLED':
    case 'BROWSER_NOT_FOUND':
    case 'BROWSER_UNAVAILABLE': return 'Không tìm thấy hoặc không thể khởi chạy trình duyệt được yêu cầu.';
    case 'BROWSER_AMBIGUOUS': return 'Có nhiều bản cài đặt trình duyệt trùng khớp trên thiết bị.';
    case 'BROWSER_IDENTITY_CHANGED': return 'Danh tính tệp thực thi trình duyệt đã thay đổi. Hãy làm mới danh sách ứng dụng.';
    case 'BROWSER_SNAPSHOT_UNAVAILABLE': return 'Chưa xác minh lại được trình duyệt, hãy thử lại.';
    case 'PERMISSION_REQUIRED': return 'Công cụ chưa được cấp quyền trên thiết bị này.';
    case 'TIMED_OUT': return 'Tác vụ đã vượt quá thời gian chờ thực thi.';
    case 'REQUIRES_RECONCILIATION': return 'Chưa xác định được kết quả bước đã gửi. Các bước sau đã dừng.';
    case 'CLOUD_CONSENT_REVOKED':
    case 'CLOUD_CONSENT_DENIED': return 'Quyền gửi yêu cầu tới Cloud đã bị thu hồi hoặc từ chối.';
    case 'CLOUD_CONSENT_REQUIRED': return 'Cần xác nhận quyền gửi dữ liệu tới nhà cung cấp Cloud.';
    case 'GROQ_DISABLED': return 'Groq đang tắt hoặc chưa xác nhận Free Plan. Kiểm tra Cài đặt → AI và mô hình.';
    case 'GROQ_ALL_MODELS_UNAVAILABLE': return 'Các model Groq đã bật đang bị giới hạn hoặc chưa khả dụng. Xem thời gian thử lại trong Cài đặt.';
    case 'OPENROUTER_ALL_MODELS_UNAVAILABLE': return 'Các model OpenRouter đã bật hiện bị giới hạn hoặc chưa khả dụng. Xem cấu hình AI để biết lúc thử lại.';
    case 'OPENROUTER_ACCOUNT_QUOTA': return 'Đã hết hạn mức chung OpenRouter; đổi model không vượt được hạn mức này.';
    case 'OPENROUTER_ACCOUNT_CREDIT': return 'OpenRouter từ chối do điều kiện credit; NEXA không tự dùng model trả phí.';
    case 'OPENROUTER_DISABLED':
    case 'OPENROUTER_MODEL_DISABLED': return 'OpenRouter hoặc model đang tắt. Kiểm tra cấu hình AI.';
    case 'PROVIDER_AUTH': return 'Nhà cung cấp AI từ chối xác thực. Kiểm tra khóa trên máy chủ.';
    case 'PROVIDER_CONTENT_FILTER': return 'Nhà cung cấp đã từ chối nội dung; NEXA không chuyển model để thử vượt chặn.';
    case 'PROVIDER_REQUEST_REJECTED': return 'Nhà cung cấp từ chối định dạng yêu cầu. Kiểm tra cấu hình model.';
    case 'PROVIDER_UNAVAILABLE':
    case 'PROVIDER_TIMEOUT': return 'Nhà cung cấp AI chưa phản hồi hoặc đang không khả dụng.';
    case 'AGENT_OFFLINE':
    case 'AGENT_DISCONNECTED': return 'Mất kết nối với Windows Agent.';
    case 'DENIED': return 'Yêu cầu thực thi đã bị từ chối.';
    case 'UNCERTAIN': return 'Chưa biết kết quả thực thi. Kiểm tra trạng thái trước khi thử lại.';
    case 'NAVIGATION_FAILED':
    case 'CONTENT_NOT_READY': return 'Không đọc được danh sách kết quả từ YouTube (trang yêu cầu xác nhận hoặc cấu trúc chưa sẵn sàng).';
    case 'WINDOW_NOT_FOUND': return 'Chưa xác định được duy nhất một cửa sổ hoặc thẻ. Hãy kiểm tra đích đang mở và nêu tên cụ thể hơn.';
    case 'PLAYBACK_NOT_VERIFIED': return 'Chưa xác minh được kết quả trên trình duyệt.';
    default: return 'Yêu cầu chưa hoàn tất.';
  }
}

/** The native browser accepted the open command, but cannot attest to playback. */
export function isNativePlaybackWarning(code: string | null | undefined): boolean {
  return code === 'PLAYBACK_NOT_VERIFIED';
}
