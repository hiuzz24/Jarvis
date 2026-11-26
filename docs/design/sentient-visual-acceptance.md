# NEXA SENTIENT — Báo cáo Nghiệm thu Thị giác & Đối chiếu Before / Reference / After

**Ngày nghiệm thu:** 2026-11-18\
**Thiết kế gốc tham chiếu:** `D:\jarvis\docs\design\sentient-reference\` (`screen.png`, `code.html`, `DESIGN.md`) *(lưu ý: Stitch MCP không tải được từ `mcp_config.json` lỗi cú pháp JSON nên dùng gói tham chiếu chính thức + ảnh chụp thật)*\
**Cơ sở Before:** `D:\jarvis\.local\desktop-argon-installed\JARVIS.exe` (`sequence: 1027`)\
**Cơ sở After:** `D:\jarvis\jarvis-desktop\src-tauri\target\release\JARVIS.exe` (`SHA-256: F76EB95FE63006B953C19704841863086F9E2D61D21B66244A95130926B1638A`)

---

## 1. Bảng Đối chiếu Thị giác & Đo lường Trực tiếp (Before vs Reference vs After)

| Hạng mục | Before (`desktop-argon-installed`, `1027`) | Stitch Reference (`screen.png` / `code.html`) | After (`NEXA SENTIENT`, `1028`) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- |
| **Chế độ nổi (Compact / Ambient)** | Cửa sổ `460×620` có viền/header thu nhỏ của Workspace (`before-06-compact.png`) | Viên thuốc Obsidian `"Hey Nexa"` lơ lửng phía dưới màn hình | Cửa sổ Windows borderless riêng (`ambient`), `always_on_top`, `skip_taskbar`, `224×56` -> `420×204` (`10-ambient-idle.png`) VÀ giữ gọn `224×56` ngay cả trên route trình duyệt `1280×720` (`10b-ambient-browser-route.png`) | **VISUAL & E2E VERIFIED** |
| **Chủ thể thị giác AI** | Agora Lottie tròn xanh-trắng cũ | Organic 2-ribbon Silk Entity (`#CABEFF`, `#A99AF5`, `#90D1DF`) | `NexaSilkEntityComponent` (`viewBox="4.5 4.5 23 23"`, `92%` scale, viền sáng mảnh `0.28`, hào quang radial) hiện diện rõ (`26px`–`35px` SVG) ở **toàn bộ 10/10 trạng thái** Ambient và `76px` trên Workspace rỗng | **VISUAL & E2E VERIFIED** |
| **Header Workspace** | `7` nút/badge (`Menu`, `JARVIS`, `Thu gọn`, `Hội thoại`, badge `Chưa ghép nối Agent`, tài khoản) (`before-02-workspace-home.png`) | Header tối giản `56px` | Đúng **5 nút** (`Lịch sử`, `NEXA`, `Cuộc trò chuyện mới`, `Mic / Ambient`, `Cài đặt`), không badge kỹ thuật hay dropdown model (`02-workspace-empty.png`) | **VISUAL & E2E VERIFIED** |
| **Empty Workspace State** | Màn hình Home & `/chat` tách đôi; `/chat` hiển thị dropdown Model/Agent & `PROVIDER_DISABLED` (`before-03-chat.png`) | Không gian tối giản, tối đa 3 thành phần trung tâm | Gộp `/` và `/chat`; Empty State đúng **3 thành phần**: Silk Entity (`76px` kèm radial glow), `"Tôi có thể giúp gì cho bạn?"`, và `NexaComposerComponent` (`02-workspace-empty.png`) | **VISUAL & E2E VERIFIED** |
| **Luồng hội thoại, Search & Tác vụ** | Chuyển sang trang `/chat` + History toàn trang tách biệt | Cột văn bản tập trung `760px`, user bubble tinh tế, Task Tree thu gọn | Cột `760px`, card kết quả YouTube/Search `NexaSearchResultsComponent` (`FAPTV`, nút `Mở kênh →`, `Đã xác minh phát` khi có bằng chứng), `NexaTaskSummaryComponent` thu gọn (`1/2`) kèm tỷ lệ bước & `<details>` (`03-workspace-active.png`) | **VISUAL & E2E VERIFIED** |
| **Lịch sử (History)** | Tách luồng, form tạo hội thoại riêng | Drawer trượt `360px` | `ConversationDrawer` trượt từ bên trái, mặc định đóng, `backdrop-filter: none` giữ nội dung hội thoại nền phía sau rõ nét 100% (`04-history-drawer.png`) | **VISUAL & E2E VERIFIED** |
| **Cửa sổ Cài đặt** | Trang cuộn dọc dài hàng nghìn px gom 8+ card (`before-04-settings.png`) | Modal kính `960×720`, cột nav `240px` + `6` danh mục | Cửa sổ Obsidian Glass `960×720`, 6 danh mục gọn gàng; phẳng hóa card lồng nhau thành hairline rows sạch sẽ (`06-settings-ai.png`, `07-settings-appearance.png`) | **VISUAL & E2E VERIFIED** |
| **Chủ đề (Themes)** | Deep Navy / Graphite Slate | Ethereal Minimal / Humanized / Monochrome | Chuyển trực tiếp, viền `.theme-card.selected` dùng `color-mix` theo đúng accent chủ đề (`#CABEFF` / `#DFAD85` / `#D4D4D8`), lưu bền vững (`07`, `08`, `09`) | **VISUAL & E2E VERIFIED** |
| **Typography & Mạng ngoài** | Font hệ thống fallback | `Geist` + `Inter` (link CDN Google Fonts trong prototype) | Bundled offline `@fontsource/geist` + `@fontsource/inter` (có Unicode tiếng Việt), **0** request tới CDN ngoài | **E2E VERIFIED** |

---

## 2. Nghiệm thu 10 Trạng thái Ambient Thực tế (`JARVIS.exe` Window `"ambient"`) & Browser Stage

Tất cả 10 trạng thái được xác minh trực tiếp trên WebView2 của cửa sổ borderless `ambient` (dữ liệu mô phỏng qua SSE `/api/v1/devices/events` & `/api/v1/...` cô lập tại biên test, không gọi API Cloud AI thật và không kích hoạt thao tác Windows):

| Trạng thái Ambient | Kích thước thực đo (`W×H`) | Tọa độ (`X, Y`) | Silk Entity SVG (`W×H`) | Thành phần hiển thị kiểm chứng | Ảnh bằng chứng |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 1. `idle` (Native) | `224 × 56` | `1292, 740` | `26 × 26` | Silk Entity `sm` + `"Hey Nexa"` + chấm xanh trạng thái + nút mở Workspace; `hasTextInput: false` | `10-ambient-idle.png` |
| 1b. `idle` (Browser `/ambient`) | `224 × 56` (trên viewport `1280×720`) | Căn giữa stage | `26 × 26` | Class `.browser-stage` giữ viên thuốc `224×56` cân đối trên nền Obsidian, không phóng đại toàn màn hình | `10b-ambient-browser-route.png` |
| 2. `listening` | `420 × 148` | `1096, 648` | `35 × 35` | Silk Entity `md`, `"Đang nghe..."`, 6 thanh sóng âm, thông báo trung thực về ASR/mic, `Esc`, `"Mở Workspace →"` | `11-ambient-listening.png` |
| 3. `thinking` | `320 × 88` | `1196, 708` | `35 × 35` | Silk Entity `md` trạng thái thinking + `"Đang suy nghĩ..."` | `ambient-thinking.png` |
| 4. `executing` | `391 × 116` | `1126, 680` | `26 × 26` | Silk Entity `sm` vòng tiến trình + `"Đang điều chỉnh âm lượng..."` + thanh lavender-cyan + `"Hủy"` | `ambient-executing.png` |
| 5. `speaking` | `420 × 148` | `1096, 648` | `26 × 26` | Silk Entity `sm` + `"NEXA"` + `"Đang nói"` + tóm tắt 2 dòng + `"Dừng nói"` + `"Mở Workspace →"` | `12-ambient-speaking.png` |
| 6. `completion` | `380 × 100` | `1136, 696` | `26 × 26` | Silk Entity `sm` + tick xanh `"Đã hoàn tất yêu cầu"` + `"Tác vụ đã hoàn tất · Tự đóng sau 3s"` + `"Xong"` | `ambient-completion.png` |
| 7. `partial` | `400 × 132` | `1116, 664` | `26 × 26` | Silk Entity `sm` + `"Hoàn tất một phần"`, phân biệt mở video vs chưa xác minh phát, `"Bỏ qua"` + `"Mở Workspace"` | `ambient-partial.png` |
| 8. `waiting_approval` | `420 × 204` | `1096, 592` | `26 × 26` | Silk Entity `sm` viền vàng đứt + `"Yêu cầu xác nhận tác vụ"` (`DESKTOP-MAIN · set_system_volume`) + `"Từ chối"` / `"Cho phép"` | `13-ambient-approval.png` |
| 9. `error` | `391 × 116` | `1126, 680` | `26 × 26` | Silk Entity `sm` đỏ + `"Không thể hoàn tất yêu cầu"` + `"Thử lại"` + `"Đóng"` | `ambient-error.png` |
| 10. `offline` | `391 × 112` | `1126, 684` | `26 × 26` | Silk Entity `sm` dịu xám + `"Chưa kết nối máy chủ"` + `"Mở Workspace"` + `"Đóng"` | `ambient-offline.png` |

---

## 3. Khác biệt có chủ đích giữa Prototype Stitch (`code.html`) và Production

1. **Loại bỏ hoàn toàn Fake Windows Shell & Prototype Inspector:** Thanh taskbar Windows giả, ảnh nền núi (`lh3.googleusercontent.com`), `cdn.tailwindcss.com`, và nút `Prototype Inspector` trong `code.html` không được đưa vào sản phẩm thật. Thay thế bằng 2 cửa sổ native Tauri 2 (`main` + `ambient`) và System Tray Windows thật.
2. **Bảo toàn 100% Ràng buộc An toàn & Auth Backend:** Giữ nguyên đăng nhập Owner (`username` + `password` + CSRF), cảnh báo Google Gemini Free Tier, đồng bộ danh sách model động từ backend, sửa chính xác mô tả *Temporary Availability Fallback*, và khóa trung thực tùy chọn *Luôn cho phép gửi dữ liệu Cloud AI* kèm giải thích giới hạn backend chưa có persistent storage.
3. **Sửa lỗi visual phát hiện khi tự kiểm tra ảnh thật ở cả 2 lượt kiểm định:**
   - Lượt 1: Tăng chiều cao `partial`, thêm `white-space: nowrap` cho `.pill-mini-btn`, căn `justify-self: start` cho nút `Xem & Duyệt yêu cầu`.
   - Lượt 2 (Refinement `1028`): Sửa `.pill-idle` bị phình thành oval rỗng khi xem `/ambient` bằng `.browser-stage` + `width: min(224px, 100vw)`, đưa `NexaSilkEntityComponent` (`viewBox="4.5 4.5 23 23"`, `92%`) vào 10/10 trạng thái Ambient, tách trạng thái `offline` riêng, bỏ `backdrop-filter: blur(4px)` trên History Drawer (`backdrop-filter: none`), phẳng hóa Settings rows, và bổ sung `color-mix` cho `.theme-card.selected` (`08-theme-humanized.png`, `09-theme-monochrome.png`).

---

## 4. Responsive & Typography Audit (WebView2 Viewport Matrix)

Tất cả 5 kích thước kiểm thử trong Desktop WebView2 đều đạt **0 tràn ngang** (`scrollWidth === innerWidth`) và giữ font `Inter, Geist, "Segoe UI Variable Text"` với dấu tiếng Việt đầy đủ:

- `1280 × 720`: `scrollWidth = 1280` (`02-workspace-empty.png`) — **PASS**
- `1366 × 768`: `scrollWidth = 1366` (`14-responsive-1366x768.png`) — **PASS**
- `1440 × 900`: `scrollWidth = 1440` — **PASS**
- `1920 × 1080`: `scrollWidth = 1920` (`15-responsive-1920x1080.png`) — **PASS**
- `760 × 720` (split screen hẹp): `scrollWidth = 760` — **PASS**

*(Lưu ý: Kho ảnh đối chứng `22` file nằm tại `D:\jarvis\.local\nexa-sentient-production-ui\evidence\screenshots\` và `D:\jarvis\.local\nexa-sentient-before-backup\evidence\screenshots\`.)*
