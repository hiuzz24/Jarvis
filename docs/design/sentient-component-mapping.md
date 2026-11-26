# NEXA SENTIENT — Ánh xạ Design Tokens & Kiến trúc Component (Angular 21 + Tauri 2)

**Nguồn chuẩn:** `D:\jarvis\docs\design\sentient-reference\{DESIGN.md, code.html, screen.png}`\
**Nguyên tắc:** *One Intelligence. Two Modes. Almost Invisible Interface.*

---

## 1. Hệ thống Token & Chủ đề (`jarvis-web/src/styles.scss`)

### Typography Đóng gói Cục bộ (Zero CDN)
- **Headings / Display / Micro-labels:** `'Geist'` (`@fontsource/geist` 300/400/500/600 + `vietnamese`)
- **Body / UI:** `'Inter'` (`@fontsource/inter` 400/500/600 + `vietnamese`)
- **Windows Fallback:** `'Segoe UI Variable Text', 'Segoe UI', system-ui, -apple-system, sans-serif`
- **Line-height:** Tối thiểu `1.55` (body hội thoại `1.65–1.75`) để không cắt dấu tiếng Việt (`ả, ã, ạ, ổ, ữ`).

### Ba Chủ đề Chính thức (`ThemeVariant`: `'ethereal' | 'humanized' | 'monochrome'`)

| Token CSS | `Ethereal Minimal` (Mặc định) | `Humanized` (Tông ấm) | `Monochrome` (Đơn sắc) |
| :--- | :--- | :--- | :--- |
| `--nx-canvas` | `#090A0E` | `#0D0B0A` | `#080809` |
| `--nx-surface` | `#11131A` | `#151210` | `#111113` |
| `--nx-surface-low` | `#191B23` | `#1D1916` | `#18181B` |
| `--nx-surface-container` | `#1D1F27` | `#241F1B` | `#202024` |
| `--nx-primary` | `#CABEFF` | `#F0D4B8` | `#F4F4F5` |
| `--nx-lavender` | `#A99AF5` | `#DFAD85` | `#D4D4D8` |
| `--nx-cyan` | `#90D1DF` | `#D6B6D2` | `#C4C4CC` |
| `--nx-text` | `#E2E2EC` | `#F0EAE3` | `#F4F4F5` |
| `--nx-text-secondary` | `#C9C4D3` | `#D4C8BC` | `#B4B4BD` |

---

## 2. Kho Component Tái sử dụng & Ánh xạ Stitch -> Production

| Thành phần Stitch (`code.html`) | Component / File Angular & Tauri Production | Vai trò & Thay đổi chuẩn hóa |
| :--- | :--- | :--- |
| SVG Silk Ribbons (`#silk_grad_a`, `#silk_grad_b`) | `NexaSilkEntityComponent` (`jarvis-web/src/app/shared/silk-entity.ts`) | Biểu tượng Silk hữu cơ 2 lớp SVG với `<linearGradient>` có ID duy nhất theo instance, 10 trạng thái hiển thị thực, hỗ trợ `[audioLevel]`, Reduced Motion, tự tạm dừng khi ẩn tab (`visibilitychange`) & cleanup `OnDestroy`. |
| Reusable UI Primitives (Buttons, Icon Buttons, Inputs, Composer, Dialog, Drawer, Settings Row, Switch, Select) | `jarvis-web/src/app/shared/ui/` (`nexa-composer.ts`, `nexa-dialog.ts`, `nexa-drawer.ts`, `nexa-settings-row.ts`) + token classes trong `styles.scss` | Tách nhỏ theo nguyên tắc module; `NexaDrawerComponent` bỏ backdrop blur (`backdrop-filter: none`); `NexaSettingsRowComponent` phẳng hóa thành hàng kẻ hairline không lồng card thừa; hỗ trợ IME tiếng Việt, phím tắt `Enter`/`Shift+Enter`/`Esc`. |
| Ambient Pill Layer (`10` states) | `SentientAmbientComponent` (`jarvis-web/src/app/features/ambient/ambient.ts`, route `/ambient`) + `OwnerLayout` `.browser-stage` + Tauri window `"ambient"` (`main.rs`) | Cửa sổ Windows borderless `always_on_top` tách biệt (`224×56` -> `420×204` approval), kích thước giới hạn cố định ngay cả khi mở qua browser (`/ambient`), vị trí `bottom-center` / `bottom-right` / `free-float` theo `work_area()` & DPI; render `<nexa-silk-entity>` ở **tất cả 10 trạng thái** (`idle..offline`). |
| Workspace Shell (`max-w-[760px]`) | `Dashboard` (`jarvis-web/src/app/features/dashboard/{dashboard.ts,dashboard.html,dashboard.scss}`, route `/` & `/chat` qua `Chat`) | Giao diện hội thoại trung tâm: Header tối giản đúng **5 nút** (History, brandmark NEXA, New Chat, Voice/Ambient, Settings); Empty State đúng **3 thành phần** (`Silk Entity` với radial volumetric glow, `"Tôi có thể giúp gì cho bạn?"`, `Composer`); không sidebar thường trực hay status chrome thừa. |
| Structured Search & YouTube Cards | `NexaSearchResultsComponent` (`jarvis-web/src/app/shared/search-results.ts`) | Card kết quả YouTube/Search tối giản (tối đa 5 mục): header kênh chính thức, khung play geometric cục bộ (hoặc `data:image/` nếu thật — **Zero CDN**), link `https://www.youtube.com` an toàn và pill trạng thái phát (`PLAYING_VERIFIED` -> `Đã xác minh phát`). |
| Compact Task Tree (`"Chi tiết tác vụ · N bước"`) | `NexaTaskSummaryComponent` (`jarvis-web/src/app/shared/task-summary.ts`) | Nạp từ `GET /api/v1/ai/tasks/{id}` + `ToolRequest`; mặc định thu gọn 1 dòng kèm tỷ lệ bước (`done/total`) và thanh tiến trình khi đang chạy; mở cấp 1 hiện bước với ký hiệu phân biệt (`✓`, `●`, `!`, `✕`, `○`); mở cấp 2 `<details>` mới hiện evidence kỹ thuật. |
| Sliding History Drawer (`360px`) | `ConversationDrawer` (`jarvis-web/src/app/features/focus/conversation-drawer.ts`) | Mặc định đóng; tìm kiếm trên danh sách hội thoại thật từ `/api/v1/conversations`; tạo mới, chọn và xóa hội thoại thật; không dữ liệu giả. |
| Settings Window (`960×720`, 6 tabs) | `Settings` (`jarvis-web/src/app/features/settings/settings.ts` & `gemini-settings.ts`, route `/settings`) | Một cột điều hướng trái `240px` + vùng nội dung 6 danh mục: `AI và mô hình`, `Giọng nói`, `Quyền riêng tư và bảo mật`, `Thiết bị`, `Giao diện`, `Chẩn đoán`. Hiển thị settings rows, switches và selects gọn gàng. |
| Minimal Owner Login Modal | `OwnerForm` (`jarvis-web/src/app/features/auth/owner-form.ts`, routes `/login`, `/setup`) | Glass card `380px` + Silk Entity + Username & Password thật kết nối `AuthService` + CSRF + validation setup; không bỏ qua auth. |
| Cloud Consent Modal | `NexaConsentDialogComponent` (`jarvis-web/src/app/features/tools/consent-dialog.ts`) | Kết nối per-turn `cloudConsent` thật tới `AiTurns`; cảnh báo rõ Google Gemini Free Tier vs Qwen; chỉ mở khi gửi provider Cloud chưa có persistent consent backend. |
| Tool Approval Sheet | `ApprovalDialog` (`jarvis-web/src/app/features/tools/approval-dialog.ts`) | Dùng chung cho cả Ambient state 8 và Workspace; không tự phê duyệt; phân biệt mức độ rủi ro, mục tiêu và thời hạn. |
| Windows Desktop Shell & Tray | `jarvis-desktop/src-tauri/src/{main.rs, gateway.rs}` | Cửa sổ `main` (Workspace) + cửa sổ native `ambient` (`decorations(false)`, `always_on_top(true)`, `skip_taskbar(true)`); System Tray menu 5 mục chuẩn (*Mở NEXA*, *Kích hoạt trợ lý giọng nói*, *Bật/tắt Always Listening*, *Cài đặt*, *Thoát*); lưu preferences bền vững qua `/_desktop/preferences` & bảo vệ loopback `Origin`/`Sec-Fetch-Site`/Token. |

---

## 3. Đồng bộ Ngữ cảnh giữa Ambient Mode & Workspace Mode

```text
Spring Boot Backend (127.0.0.1:8081) + SSE /api/v1/devices/events
          │                               ▲
          ▼                               │ (REST + CSRF + Idempotency-Key)
 Tauri Gateway (127.0.0.1:8080)           │
   ├── Window "main"    (Workspace / Settings / Login)
   └── Window "ambient" (Native Floating Voice Window)
          │                               │
          └────── WorkspaceState ─────────┘
             + BroadcastChannel('nexa-sentient-sync')
             + /_desktop/preferences + Storage
```

- Khi chuyển từ **Ambient -> Workspace** (hoặc ngược lại):
  - `activeConversationId`, `turns`, `selectedModel`, `selectedDeviceId`, `toolHistory`, `speechJobs`, và `themeVariant` được giữ nguyên tức thì.
  - Không khởi tạo hội thoại mới, không hủy tác vụ đang chạy, không phát sinh lượt gọi AI mới.
