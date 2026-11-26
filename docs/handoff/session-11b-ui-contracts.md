# Hợp đồng giao diện 11B

| Bề mặt | Inputs / nguồn | Outputs / tương tác |
|---|---|---|
| Workspace shell | Owner, activeConversationId, turns, task, assistantPhase từ WorkspaceState và SSE | Gửi, hủy, đổi hội thoại, mic VoiceSessionService.start, mở Settings |
| Ambient | VoiceObservation, transcript partial/final, approved window geometry và runtime phase | Cancel, gửi theo consent, approve/deny, Stop TTS, hide |
| Silk Entity | phase, reduced motion, audioLevel nullable | Trình bày. Null RMS giữ trạng thái không có mức đo |
| Composer | draft và readiness, provider consent riêng | Submit, voiceClick, giữ draft khi từ chối |
| Messages / Search rows | Turn, TaskView.steps.verifiedResult và legacy text | Copy, nội dung an toàn, ẩn dòng trùng với card, lịch sử lưu nguyên |
| History | authenticated conversation summaries | Chọn ID, tạo hội thoại mới |
| Settings / Login | Config backend, Owner session, read-only native preferences | Consent ASK/ALWAYS/NEVER, opt-in thiết bị, đăng nhập có CSRF |
| Approval dialog | request/approval ID và scope từ backend | Allow/Deny theo ID. Surface flag chỉ điều phối hiển thị |
| Consent dialog | provider, policy, scope, final transcript hoặc draft đã pin | Xác nhận gửi hoặc hủy. Lưu lâu dài chỉ bằng PUT riêng |

Trạng thái phase ưu tiên HIDDEN → OFFLINE → WAITING_APPROVAL → SPEAKING → EXECUTING → LISTENING → THINKING → kết quả. Agent báo LISTENING sau khi mở line, SPEAKING lấy receipt playback. Completion timer điều khiển hiển thị, không quyết định kết quả tool. Room for polish gồm timeout transitions và voice terminal presentation.

Voice API /api/v1/voice/devices/{id} và các lệnh lease, suspend, start, cancel, submit. VoiceObservation có device, id, state, transcript, at. Submit chứa id, conversation, provider, model, cloudConsent. Consent API GET /api/v1/cloud-consents và PUT /api/v1/cloud-consents/{provider}. TaskView.goal mang action, browser, searchTarget, searchContext, output, quyền mở/phát và ambiguity.

Bridge Tauri dùng cùng origin và token trong /_desktop/window. Modes voice, ambient-resize, ambient-hide, exit và workspace. Event nạp bằng native gồm nexa-runtime-heartbeat, nexa-start-voice, nexa-toggle-listening, nexa-exit và nexa-window-visibility. BroadcastChannel đồng bộ presentation, backend giữ thẩm quyền.

Listening khoảng 420×140 logical pixels, ứng với native work area và DPI. Dùng token --nx-*, ba theme hiện có, hỗ trợ reduced motion. Giữ label rõ, focus ring, Escape hủy, trạng thái aria-live phù hợp và không cướp focus lúc wake.
