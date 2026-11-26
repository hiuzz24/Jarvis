# NEXA UX Architecture & Interaction Specification (2.0)

**Vai trò phụ trách:** Agent A (Product Designer & UX Researcher), Agent D (Desktop Experience Engineer), Agent E (Motion & Voice Experience Designer)

---

## 1. Kiến trúc Thông tin (Information Architecture)

Thay vì chia cắt trải nghiệm chính giữa `/` ("trống trơn chỉ có Orb") và `/chat` ("công cụ quản trị có 3 dropdown"), NEXA 2.0 thống nhất luồng tương tác thành **3 chế độ cốt lõi**:

1. **Mode A — Compact Assistant (`/` khi viewport `<= 760px` hoặc cửa sổ `440×600`):**
   - Kích hoạt khi bấm nút thu gọn (`Thu gọn`), từ System Tray (`Chế độ thu gọn`), hoặc khi cửa sổ bị resize nhỏ.
   - Chỉ hiển thị: Header tối giản (`NEXA`, trạng thái rút gọn, nút `Mở Full`), **NEXA Orb** (`compact`, `132px`), trạng thái giọng nói/Wake Word (`"Nexa"`), kết quả gần nhất / Task Timeline mini, Action context (`Dừng nói` / `Hủy lượt` / `Xem & Duyệt`), và Composer gọn gàng (`#focus-command`, Mic, `#focus-send-btn`).
2. **Mode B — Full Workspace (`/` và `/chat` ở cửa sổ đầy đủ `1280×820`+):**
   - **Sidebar hội thoại thu gọn được (`nx-sidebar`):** Danh sách hội thoại, `+ Hội thoại mới`, xóa hội thoại, nhóm liên kết gọn tới Control Center (`Cài đặt`, `Công cụ`, `Thiết bị Agent`, `Lịch sử`). Tự ẩn thành overlay khi `< 1080px` và có nút `#sidebar-toggle`.
   - **Thanh tiêu đề Workspace:** Hiển thị tên hội thoại hiện tại, **Model Selector Pill** nhỏ gọn (`NEXA · Gemini 3.5 Flash-Lite`) có chỉ báo khi xảy ra auto-fallback (`actualModel !== model`), nút bật/tắt **Context Inspector**, nút **Compact Assistant**, và popover trạng thái hệ thống.
   - **Luồng hội thoại trung tâm:**
     - *Trạng thái trống:* **NEXA Orb** (`focus`) giữa màn hình, lời chào tự nhiên theo ngữ cảnh (Agent Online / Offline), và 4 prompt khởi đầu.
     - *Hội thoại hoạt động:* Lịch sử lượt hỏi–đáp cuộn mượt theo chuẩn đọc dài (`max-width: 760px`), tin nhắn người dùng tinh gọn bên phải, phản hồi của NEXA bên trái với mini-Orb trạng thái, Markdown & nút chép code, **Unified Task Timeline** cho mọi lượt điều phối Agent, timestamp nhỏ gọn, và chi tiết kỹ thuật (token, lỗi chi tiết) gập mặc định trong `<details>`.
   - **Composer rộng rãi (`composer-dock`):** Textarea đa dòng tự giãn (`Enter` gửi, `Shift+Enter` xuống dòng), nút `+` Tác vụ nhanh, nút Micro trung thực (hiển thị trạng thái `Wake Word 'Nexa' / Chưa bật Cloud ASR` — không có waveform giả), nút Gửi & nút Hủy khi đang chạy. Consent Cloud hiện dưới dạng thanh xác nhận tinh tế ngay trên Composer khi cần (`Đồng ý & gửi tới Gemini` / `Hủy`), giữ nguyên ngữ nghĩa an toàn `cloudConsent` với Backend.
3. **Mode C — Settings & Control Center (`/settings`, `/tools`, `/devices`, `/history`):**
   - Toàn bộ cấu hình kỹ thuật (Gemini Primary/Planner/Fallback Order/Estimated Quotas/Reset Time Pacific & `+07:00`, Qwen Cloud, Alibaba TTS Voice + Wake Word Offline status, Security 3 lớp & Emergency Revoke, Windows Agents, Trusted Scope, Desktop Shell, Dark/Light Themes, Diagnostics) tập trung tại đây, **không rò rỉ xuống màn hình Chat**.
   - Các chức năng chưa có backend (như Cloud ASR / Streaming microphone transcription qua WebSocket) được ghi rõ trạng thái **Chưa khả dụng ở phiên bản hiện tại** (`unavailable`), không tạo nút giả.

---

## 2. Máy trạng thái NEXA Orb (`WorkspaceState.aiState`)

```
                    +--> [listening]        (khi voiceListening thật hoặc fixture)
                    +--> [speaking]         (activeSpeechJob: SYNTHESIZING/SPEAKING)
   [idle] <---------+--> [executing]        (activeRunningTool: QUEUED/RUNNING)
                    +--> [waiting_approval] (pendingApprovalsCount > 0 — vòng hổ phách tĩnh/chậm, KHÔNG giả đang chạy)
                    +--> [thinking]         (chatThinking: AI turn QUEUED/RUNNING)
                    +--> [offline]          (SSE mất kết nối hoặc Windows Agent OFFLINE)
                    +--> [error]            (Turn FAILED hoặc TTS FAILED)
```

- **Reduced Motion & Idle CPU Guard:** `IntersectionObserver` + `document.visibilitychange` + `matchMedia('(prefers-reduced-motion: reduce)')` + cài đặt người dùng (`Tự động` / `60fps` / `Giảm chuyển động`) tự động tạm dừng SVG Lottie ngay khi ẩn xuống System Tray hoặc tab khuất, giữ CPU idle gần `0%`.
- **Audio Reactivity Guard:** Khi `[audioLevel]` không có dữ liệu audio thật từ microphone/output stream (`null`), Orb **không** chạy thanh sóng âm thanh giả lập ngẫu nhiên; chỉ hiển thị chỉ báo trạng thái rõ ràng.

---

## 3. Unified Task Timeline (`GET /api/v1/ai/tasks/{id}` + `ToolRequest`)

Với mỗi lượt có thực thi công cụ hoặc chuỗi đa bước:
1. Angular lấy chi tiết kế hoạch từ `GET /api/v1/ai/tasks/{turn.id}` (khi có) kết hợp dữ liệu realtime từ `ToolRequest` / SSE `DeviceFeed`:
   - Ánh xạ từng bước thành tên người dùng dễ hiểu (ví dụ `youtube_find` → *"Tìm và xác minh kênh / video YouTube công khai"*, `browser_open_in` → *"Mở trang trên trình duyệt mục tiêu"*, `youtube_media` → *"Kiểm tra & điều khiển phát video"*).
   - Ánh xạ 9 trạng thái chính xác theo yêu cầu:
     - `PENDING` (*Đang chờ*)
     - `EXECUTING` (*Đang thực thi*)
     - `WAITING_FOR_APPROVAL` (*Đang chờ xác nhận từ bạn*)
     - `SUCCEEDED` (*Đã xác minh hoàn tất*)
     - `PARTIALLY_SUCCEEDED` (*Hoàn tất một phần*)
     - `FAILED` (*Thất bại*)
     - `DENIED` (*Bạn đã từ chối*)
     - `CANCELLED` (*Đã hủy*)
     - `NOT_VERIFIED` (*Chưa xác minh* — dùng cho `UNCERTAIN`, `REQUIRES_RECONCILIATION`, `PLAYBACK_NOT_VERIFIED`, hoặc khi `browser_open_in` / `browser_open_url` chỉ trả về `launchPid` mà chưa xác minh phát video).
2. **Chi tiết kỹ thuật gập gọn (`<details>`):** Chỉ mở khi người dùng nhấn *Chi tiết kỹ thuật*: hiển thị Mã tool, Thiết bị đích, Cơ chế phê duyệt (`Tin cậy theo phạm vi` hay `Xác nhận thủ công`), Thời gian thực thi, Kết quả xác minh và Mã lỗi kỹ thuật.

---

## 4. Kích thước & Vòng đời Cửa sổ Desktop (`Tauri + WebView2`)

| Chế độ cửa sổ | Kích thước Logic (96 DPI) | Tương đương @125% DPI | Tương đương @150% DPI | Minh họa hành vi Native |
| --- | --- | --- | --- | --- |
| **Compact Assistant (Đề xuất)** | **`440 × 600 px`** | `550 × 750 px` | `660 × 900 px` | Gọn theo chiều dọc như Siri/Raycast companion, đủ Orb + status + phản hồi ngắn + composer (`min 380 × 500`) |
| **Full Workspace** | **`1280 × 820 px`** | `1600 × 1025 px` | `1920 × 1230 px` | Không tràn màn `1366×768` nếu thu vừa khung làm việc Windows; đầy đủ Sidebar + Conversation + Inspector |
| **Đóng cửa sổ (`X` / `Alt+F4`)** | Ẩn xuống System Tray | Giữ cổng `127.0.0.1:8080` sống | Pause Lottie Orb CPU ~0% | Mở lại từ Tray hoặc mở `.exe` lần 2 khôi phục ngay ngữ cảnh đang dở |
