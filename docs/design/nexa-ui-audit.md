# NEXA UI/UX Redesign 2.0 — Hiện trạng & Kiểm toán Hệ thống (Phase 0 Audit)

**Vai trò phụ trách:** Agent A (Product Designer & UX Researcher) & Agent D (Desktop Experience Engineer)\
**Workspace phân tích:** `D:\jarvis` (Runtime `1025/V12`) & Candidate nguồn `D:\Nexa\.gemini-1027\src` (`1027/V13`)\
**Ngày kiểm toán:** `2026-11-17`

---

## 1. Xác minh nền tảng nguồn & ranh giới phát hành

| Thành phần | Trạng thái xác minh thực tế | Giá trị / SHA-256 |
| --- | --- | --- |
| Active Release (`D:\jarvis\.local\runtime\active-release.json`) | Không thay đổi (`1025 / Flyway V12`) | Server `3CF20E3C...C23D7`, Agent `0724ECEB...BFB50` |
| Staged Gemini Candidate (`D:\jarvis\.local\session-10-2-7-gemini-auto-fallback`) | Đủ `40/40` file khớp `source-manifest.json` (`1027 / V13`) | `jarvis-server-0.0.1.jar` `CF4214F7...5BD4`, `source.patch` `14CE83CA...C137` |
| Candidate Source Working Tree | Sao chép sạch từ `D:\Nexa\.gemini-1027\src` (`0` sai khác ngoài manifest) | Bảo toàn toàn bộ Gemini Interactions, Model Router, Quota Store, Consent & Security |
| Production PostgreSQL (`127.0.0.1:55432`) | Nguyên trạng **Flyway V12** | Mọi kiểm thử cô lập chạy trên container `55440` với schema tạm riêng |

---

## 2. Phát hiện kiểm toán trực quan (dựa trên 7 ảnh Before thực tế)

Qua kiểm tra trực tiếp 7 màn hình chụp từ bản `1027` (`before-01-login.png` → `before-07-devices.png`):

1. **Mâu thuẫn thương hiệu `JARVIS` vs `NEXA`:**
   - Tiêu đề trình duyệt, header, câu chào Chat, nút `Mở Full JARVIS`, Tauri window title (`main.rs`), `/_desktop/start` (`gateway.rs`), `index.html` và màn hình đăng nhập (`owner-form.html`) dùng **JARVIS**, trong khi `README.md`, Wake Word (`"Nexa"`) và định hướng sản phẩm dùng **NEXA**.
2. **Trải nghiệm Workspace chính (`/` vs `/chat`) bị phân mảnh thành 2 nửa khập khiễng:**
   - Trên `/` (`before-02-focus-home.png`), màn hình mặc định là một khoảng trống đen `#111111` rất lớn chỉ có Orb ở giữa và 1 ô input bên dưới; người dùng muốn đọc hội thoại hay chuyển model phải bấm mở drawer ẩn bên phải (`Hội thoại`). Thiếu khả năng vừa nói/nhập lệnh vừa theo dõi luồng hội thoại dài tự nhiên.
   - Ngược lại, `/chat` (`before-04-chat.png`) biến thành một form quản trị kiểu cũ: khối header chứa 3 thẻ `<select>` (`Chọn hội thoại`, `Model`, `Agent`), nút xóa thùng rác đứng lệch dòng, một Orb `96×96` chiếm không gian cố định phía trên vùng cuộn khiến vùng tin nhắn bị bóp nghẹt, kèm khung `Voice đang tắt` cồng kềnh và checkbox thô đặt ngay trong composer.
3. **Compact Mode (`before-03-compact.png`, `440×600`) chưa đạt chuẩn trợ lý giọng nói hằng ngày:**
   - Khi thu gọn, header vẫn giữ nút menu, badge cảnh báo trạng thái vàng nổi bật, nút `Mở Full JARVIS` chiếm nửa thanh đầu. Orb co lại nhỏ, thiếu hiển thị trạng thái Wake Word (`"Nexa"`), thiếu ngữ cảnh phản hồi/tiến trình nhiều bước tinh gọn, và placeholder dài bị gãy 2 dòng trong ô input chật.
4. **Hộp thoại Approval (`approval-dialog.ts`) & Task Execution chưa đủ trực quan:**
   - `ExecutionCard` hiện thông số kiểu kỹ thuật (`device · timestamp`, badge `Đã phê duyệt`, `PID`, `<details>` JSON thô).
   - Dù Backend (`ChatController.java`) đã cung cấp endpoint `GET /api/v1/ai/tasks/{id}` trả về `AgentTasks.TaskView` gồm danh sách từng `StepView` (`position`, `code`, `state`, `permission`, `verifiedResult`, `errorCode`), `ChatService` trên Angular **chưa hề gọi hay render Task Timeline đa bước**.
   - `ApprovalDialog` hiển thị bảng `<dl>` kỹ thuật (`toolCode`, `arguments | keyvalue`) làm nổi bật thông số máy móc hơn là câu trả lời *"NEXA muốn làm gì, tác động gì lên máy tính của bạn?"*.
5. **Cài đặt Gemini (`before-06-settings-gemini.png`) thiếu hoàn thiện trực quan:**
   - `gemini-settings.ts` vừa bổ sung ở candidate `1027` chỉ dùng layout HTML thô (`<p>` xếp dọc, `<select class="j-select">` kéo rộng 100% full chiều ngang card, danh sách `<ol>` không có thanh tiến trình quota hoặc phân nhóm rõ ràng).
6. **Ngôn ngữ & Theme không đồng nhất:**
   - `devices.html` (`before-07-devices.png`) pha trộn tiếng Anh (`Devices`, `Add Device`, `No devices paired.`, `Version`, `Last heartbeat`, `Revoke Device`) với các trang tiếng Việt khác.
   - `styles.scss` chỉ hỗ trợ Dark (`#111111` / `graphite`), chưa có **Light Theme** hoàn chỉnh theo yêu cầu (`Light` + `Dark`).
7. **NEXA Orb chưa có trạng thái `waiting_approval` và chưa phân tách audio thực / trạng thái nghe:**
   - `AiVisualState` trong `workspace-state.ts` chỉ có `idle | thinking | executing | speaking | offline | error` — thiếu `listening` và `waiting_approval` (nên khi chờ Owner bấm Duyệt, Orb rơi về `idle` trông như đang rảnh thay vì đang chờ xác nhận).

---

## 3. Phân tích tham chiếu các AI Assistant hiện đại (Agent A)

| Sản phẩm tham chiếu | Mẫu tương tác nổi bật (Patterns) | Bài học áp dụng cho NEXA 2.0 | Tránh lặp lại nhược điểm |
| --- | --- | --- | --- |
| **Apple Siri / Apple Intelligence** | Presence nhẹ ở rìa/giữa màn hình, chuyển trạng thái mượt (`Listening` → `Thinking` → `Done`), câu trả lời ngắn gọn kèm action trực tiếp, nhấn mạnh tính cá nhân. | Compact Assistant `440×600` đặt NEXA Orb + trạng thái giọng nói làm trọng tâm; phân biệt rõ `Listening`, `Thinking`, `Waiting Approval`, `Speaking`. | Không che phủ toàn màn hình hay làm mất quyền truy cập chat lịch sử ở Full Workspace. |
| **ChatGPT Desktop & Companion Window** | Sidebar hội thoại thu gọn được, thanh tiêu đề tinh gọn hiển thị model đang dùng (`GPT-4o` nhỏ gọn), vùng đọc Markdown rộng rãi, nút Copy / Stop rõ, cửa sổ nhỏ companion đồng bộ chung session. | Full Workspace dùng collapsible Conversation Sidebar + stream trung tâm chuẩn đọc dài + Composer rộng rãi tích hợp Consent inline không checkbox thô; Compact Mode đồng bộ cùng `conversationId`. | Không làm app desktop trông như website bọc khung thiếu kiểm soát Windows Agent & Task Timeline. |
| **Google Gemini Live / Canvas** | Chuyển đổi nhịp nhàng giữa chế độ giọng nói trực tiếp và workspace chi tiết; hiện trạng thái từng bước khi xử lý tác vụ; không phơi JSON thô lên màn hình chính. | Unified **Task Timeline** cho chuỗi hành động Windows (`Phân tích` → `Xác minh kênh` → `Mở Brave` → `Kiểm tra phát video`), đặt JSON/diagnostics vào vùng mở rộng theo nhu cầu. | Không đánh dấu "Hoàn thành" khi bước kiểm chứng (`playback`) chưa xác nhận. |
| **Raycast AI (Desktop-first)** | Khả năng mở nhanh trên Desktop, bàn phím là công dân hạng nhất (`Enter`, `Shift+Enter`, `Ctrl+K`/focus nhanh, `Esc` đóng modal), Control Center phân nhóm rành mạch. | Shortcut & Focus management chuẩn xác trên WebView2, header tối giản, mọi hành động nguy cơ đều qua Approval Dialog rõ tác động. | Không biến chat thành bảng điều khiển dày đặc nút/badge như admin panel. |

---

## 4. Ma trận tính năng Backend cần bảo toàn tuyệt đối

- **Auth & Security:** Session Owner, CSRF token, Origin/Host/Fetch-Metadata + `X-Jarvis-Desktop-Token` trong `gateway.rs`.
- **AI Providers (`1027`):** `mock-fixed`, `qwen-plus`, `qwen-plus-character`, `qwen-flash-character`, và `gemini-4-hydrogen`, `gemini-3.8-flash`, `gemini-3.6-flash`, `gemini-3.5-flash-lite`, `gemini-3.1-flash-lite`; Independent Chat/Planner model; Auto/Temporary quota fallback (`GeminiModelRouter`, `GeminiQuotaStore`); explicit Cloud Consent per turn.
- **Task & Tool Engine:** `GET /api/v1/ai/tasks/{id}`, `AgentTasks` 5-step pipeline (`PARTIALLY_SUCCEEDED`, `PLAYBACK_NOT_VERIFIED`, `REQUIRES_RECONCILIATION`), `ApprovalDialog` Allow/Deny, `Trusted Scope` tại Settings.
- **Voice & Wake Word:** Qwen TTS (`SpeechController` settings/test/replay/stop/usage) & Offline CPU Wake Word (`sherpa-onnx`, `"Nexa"`).
