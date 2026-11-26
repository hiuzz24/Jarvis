# NEXA UI/UX Redesign 2.0 — So sánh 3 Concept Thiết kế (Agent A & Agent B)

**Workspace:** `D:\jarvis` · **Phạm vi đánh giá:** Full Workspace, Compact Assistant, NEXA Orb, Chat Composer, Task Execution, Approval Modal, Settings & Control Center.

---

## 1. Tổng quan 3 Concept trước khi triển khai

### Concept A — Minimal Voice Assistant ("Siri Desktop Presence")
- **Tư duy cốt lõi:** Giao diện giống trợ lý giọng nói Apple Intelligence / Siri đặt ở góc dưới hoặc giữa màn hình; mặc định gần như không có chrome hay sidebar.
- **Full Workspace:** Vùng canvas đơn cột siêu tối giản; sidebar hội thoại bị ẩn hoàn toàn thành popup; chủ yếu hiển thị lượt hiện tại và 1 câu phản hồi.
- **Compact Assistant (`420×540`):** Orb lớn ở giữa (`150px`), live caption trạng thái giọng nói, input pill nhỏ bên dưới kèm nút mic/dừng.
- **NEXA Orb:** Hạt ánh sáng đơn sắc dịu nhẹ, ưu tiên hiệu ứng gợn sóng âm thanh.
- **Chat Composer:** Thanh pill 1 dòng tự giãn, chỉ gồm nút Mic, ô nhập và nút Gửi.
- **Task Execution:** Hiển thị 1 dòng progress gọn (`"Đang mở Brave..."`) ngay dưới Orb.
- **Approval Modal:** Banner trượt nổi nhẹ 2 nút `Từ chối` / `Cho phép`.
- **Settings:** Danh sách gộp kiểu popover tối giản.
- **Hạn chế:** Rất xuất sắc cho lệnh thoại nhanh, nhưng yếu khi đọc hội thoại dài, so sánh code/Markdown hay theo dõi tác vụ YouTube/Windows nhiều bước và quản lý quota Gemini.

### Concept B — Premium AI Workspace ("Calm Companion Studio")
- **Tư duy cốt lõi:** Cân bằng giữa độ tinh tế của ChatGPT Desktop / Claude Desktop và quyền điều phối máy tính kiểu JARVIS: hội thoại là trung tâm ở Full Workspace, đồng thời Compact Assistant vẫn giữ bản sắc trợ lý thoại giống Siri.
- **Full Workspace (`1280×820`+):** Sidebar hội thoại bên trái thu gọn linh hoạt (`248px` → đóng hoàn toàn); Header mỏng chỉ hiện tiêu đề, Model pill gọn (`NEXA · Gemini 3.5 Flash-Lite`), trạng thái Agent và nút mở Control Center/Inspector; ở trạng thái trống đặt **NEXA Orb** ở trung tâm kèm 4 gợi ý tinh gọn; khi có hội thoại, Orb thu về Header/trạng thái sống nhỏ bên cạnh luồng đọc Markdown thoáng rộng `740px` max-width.
- **Compact Assistant (`440×600`):** Khung trợ lý nhanh tách biệt hoàn toàn khỏi giao diện quản trị — NEXA Orb ở trung tâm trên, trạng thái thoại/Wake Word (`"Nexa"`), phản hồi gần nhất / Task Timeline thu gọn, nút Hủy & Mở Full Workspace.
- **NEXA Orb:** Lõi vector SVG (`lottie_light`) kết hợp vòng trạng thái SVG tinh tế cho đủ 7 trạng thái thực (`idle`, `listening`, `thinking`, `executing`, `speaking`, `waiting_approval`, `offline/error`), có `audioLevel` khi có dữ liệu âm thanh thật và `reduced motion`.
- **Chat Composer:** Dock rộng rãi tối đa `740px`, multiline auto-resize, `+` Quick Actions, trạng thái Micro/Wake-Word trung thực, Consent inline lịch sự không checkbox thô, nút Gửi / Hủy rõ ràng.
- **Task Execution:** Unified **Task Timeline** (step-by-step từ `GET /api/v1/ai/tasks/{id}` + `ToolRequest`) phân biệt rõ `Succeeded` vs `Not Verified (Mở URL chưa xác minh playback)` và ẩn chi tiết kỹ thuật trong `<details>`.
- **Approval Modal:** Dialog lấy con người làm trung tâm: *NEXA muốn làm gì → Ứng dụng/Đích → Tác động thực tế → Rủi ro → Thiết bị*, chi tiết kỹ thuật gập lại.
- **Settings:** Control Center 8 nhóm mạch lạc với thanh lọc trực quan, Quota bar cho Gemini, Theme Dark/Light.

### Concept C — Futuristic Desktop Companion ("HUD Rail & Context Inspector")
- **Tư duy cốt lõi:** Đậm chất trợ lý sci-fi tinh chỉnh cho màn hình lớn (`1440×900`–`1920×1080`): bố cục 3 cột cố định (`Sidebar | Main Chat | Permanent Right Telemetry/Inspector`), viền mảnh ánh cyan, mini-HUD hiển thị nhịp heartbeat và step log trực tiếp bên phải.
- **Full Workspace:** 3 pane luôn mở; phù hợp màn hình lớn nhưng dễ chật ở `1280×720` hoặc `1366×768`.
- **Compact Assistant (`480×680`):** Giữ một strip trạng thái CPU/Agent nhỏ ngay trên Orb.
- **NEXA Orb:** Orb đa vòng quay đồng tâm, tốc độ quay cao hơn ở trạng thái `thinking` / `executing`.
- **Chat Composer & Task Execution:** Timeline chia nhánh kèm badge thông số realtime; Consent và Model metadata hiển thị trực tiếp bên hông.
- **Approval Modal:** Modal viền sáng nhẹ, hiển thị bảng tác động và danh sách bước sắp chạy.
- **Settings:** Lưới 2 cột dạng control room.
- **Hạn chế:** Dễ trôi về cảm giác dashboard kỹ thuật nếu dùng hằng ngày trên laptop `1366×768` hoặc scaling `125%`/`150%`.

---

## 2. Bảng chấm điểm so sánh 3 Concept (Thang 1–10)

| Tiêu chí đánh giá | Concept A (Minimal Voice) | Concept B (Premium Workspace) | Concept C (Futuristic HUD) | Ghi chú đánh giá |
| --- | :---: | :---: | :---: | --- |
| **Usability (Dễ dùng hằng ngày)** | 8.0 | **9.5** | 7.5 | Concept B hỗ trợ tốt cả lệnh nhanh lẫn hội thoại dài & code |
| **Visual Quality (Thẩm mỹ & Ít nhiễu)** | 9.0 | **9.5** | 8.0 | Concept B & A tránh bẫy dashboard/card tràn lan |
| **Desktop-Native Experience** | 8.5 | **9.2** | 8.2 | Compact `440×600` + Full Workspace thu gọn sidebar rất mượt |
| **Voice-First Experience** | **9.5** | 9.0 | 7.5 | Concept A mạnh nhất ở chế độ thoại thuần túy |
| **Accessibility & Reduced Motion** | 8.5 | **9.4** | 7.8 | Concept B phân cấp tương phản, focus & trạng thái rõ cả Light/Dark |
| **Performance (Idle CPU / GPU GTX 1650)** | **9.5** | **9.2** | 8.0 | SVG + Lottie paused-when-hidden nhẹ hơn HUD animation liên tục |
| **Implementation Feasibility (Bảo toàn API 1027)** | 7.5 | **9.6** | 8.5 | Phù hợp tự nhiên với Router, SSE, `TaskView`, Consent & E2E hiện hữu |
| **Tổng điểm trung bình** | **8.64** | **9.34** | **8.00** | |

---

## 3. Quyết định lựa chọn của Lead Orchestrator

**Hướng được chọn:** **Concept B — Premium AI Workspace** làm kiến trúc nền tảng chủ đạo, **kết hợp tinh hoa từ Concept A và Concept C**:
1. **Từ Concept A (Minimal Voice Assistant):**
   - Áp dụng trọn vẹn cho **Mode A — Compact Assistant (`440×600`)**: loại bỏ hoàn toàn thanh điều hướng quản trị; đưa **NEXA Orb** + trạng thái giọng nói/Wake Word + phản hồi/Task Timeline ngắn + composer gọn làm toàn bộ trải nghiệm.
   - Ở **Full Workspace**, khi cuộc trò chuyện chưa có tin nhắn (Empty state), đưa **NEXA Orb** ra trung tâm sân khấu giống Concept A để giữ đúng linh hồn AI Companion.
2. **Từ Concept B (Premium AI Workspace):**
   - Bố cục **Full Workspace** sạch sẽ với Sidebar hội thoại có thể thu gọn, vùng đọc hội thoại `<= 760px` ở giữa, Header tinh gọn có Model selector pill (`NEXA · Gemini 3.5 Flash-Lite`), Consent banner tinh tế không checkbox thô trên composer chính, Approval Dialog diễn giải theo ý định người dùng, và Control Center phân nhóm rành mạch (hỗ trợ cả **Dark Obsidian/Graphite** và **Light Daylight Pearl**).
3. **Từ Concept C (Futuristic Desktop Companion):**
   - Tích hợp **tùy chọn đóng/mở Context & Task Inspector** (ẩn mặc định ở `1280×720` / `1366×768` để không chật, người dùng mở khi muốn theo dõi chi tiết Device + Active Task Pipeline).
   - Mượn vòng chỉ báo định hướng SVG quanh NEXA Orb (`waiting_approval` amber ring & `executing` orbital arc) mà vẫn giữ mức tiêu thụ CPU/GPU rất thấp.

---

## 4. Preview trực quan 3 Concept

Xem bản dựng trực quan 3 concept đã được xuất thành ảnh kiểm chứng:
- [Concept A Preview](../../.nexa-ui-redesign-2/evidence/screenshots/concepts/concept-a-preview.png) *(đính kèm trong bộ artifact staging `evidence/screenshots/concepts/`)*
- [Concept B Preview](../../.nexa-ui-redesign-2/evidence/screenshots/concepts/concept-b-preview.png)
- [Concept C Preview](../../.nexa-ui-redesign-2/evidence/screenshots/concepts/concept-c-preview.png)
